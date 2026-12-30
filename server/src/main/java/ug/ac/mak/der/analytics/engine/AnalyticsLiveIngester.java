package ug.ac.mak.der.analytics.engine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import ug.ac.mak.der.analytics.expression.Evaluator;
import ug.ac.mak.der.analytics.expression.ExpressionContext;
import ug.ac.mak.der.analytics.expression.Parser;

/**
 * Real-time incremental analytics ingester that materialises cells as single
 * events, tracker events, and enrollments commit.
 *
 * <p>Decouples capture latency from analytics work via a bounded, coalescing
 * background micro-batch buffer on a dedicated 2-thread executor: rapid edits
 * to the same record collapse into a single evaluation, capture HTTP threads
 * return immediately after commit, and per-event PI evaluation uses
 * {@link CompiledProgramIndicatorCache} indexed by {@code program_uid} so an
 * edge appliance is never overwhelmed.</p>
 */
@Component
public class AnalyticsLiveIngester {

    private static final Logger LOG =
            LoggerFactory.getLogger(AnalyticsLiveIngester.class);

    private static final int DEFAULT_MAX_BATCH = 200;

    private final AnalyticsEngineRepository engineRepo;
    private final AnalyticsMaterializer materializer;
    private final AnalyticsPeriodEnumerator periods;
    private final JdbcTemplate jdbc;
    private final ObjectMapper jsonMapper;

    private ug.ac.mak.der.analytics.dlq.AnalyticsLiveDlqRepository dlq;
    private CompiledProgramIndicatorCache compiledCache;
    private AnalyticsWriteEpoch writeEpoch;

    private long coalesceMillis = 250L;
    private int maxBatchSize = DEFAULT_MAX_BATCH;

    private final ConcurrentHashMap<String, AnalyticsSourceEvent> pendingQueue =
            new ConcurrentHashMap<>();
    private final AtomicBoolean flushScheduled = new AtomicBoolean(false);
    private final ScheduledExecutorService executor =
            Executors.newScheduledThreadPool(2, r -> {
                final Thread t = new Thread(r, "der-analytics-live");
                t.setDaemon(true);
                return t;
            });

    // Live health counters for /quality + /admin/jobs
    private final AtomicLong applied = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong coalesced = new AtomicLong();
    private final ConcurrentHashMap<AnalyticsSourceEvent.SourceType, Long>
            lastAppliedAt = new ConcurrentHashMap<>();

    public AnalyticsLiveIngester(final AnalyticsEngineRepository engineRepo,
                                   final AnalyticsMaterializer materializer,
                                   final AnalyticsPeriodEnumerator periods,
                                   final JdbcTemplate jdbc,
                                   final ObjectMapper jsonMapper) {
        this.engineRepo = engineRepo;
        this.materializer = materializer;
        this.periods = periods;
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
    }

    @Autowired(required = false)
    public void setDeadLetterQueue(
            final ug.ac.mak.der.analytics.dlq.AnalyticsLiveDlqRepository repo) {
        this.dlq = repo;
    }

    @Autowired(required = false)
    public void setCompiledCache(final CompiledProgramIndicatorCache cache) {
        this.compiledCache = cache;
    }

    @Autowired(required = false)
    public void setWriteEpoch(final AnalyticsWriteEpoch epoch) {
        this.writeEpoch = epoch;
    }

    @Autowired(required = false)
    public void configureCoalescing(
            @Value("${der.analytics.live.coalesce-ms:250}") final long coalesceMs,
            @Value("${der.analytics.live.max-batch:200}") final int batchCap) {
        this.coalesceMillis = Math.max(0L, coalesceMs);
        this.maxBatchSize = Math.max(10, batchCap);
    }

    @PreDestroy
    public void shutdown() {
        try {
            flushNow();
        } catch (RuntimeException ignored) { }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    /**
     * Transactional listener — runs AFTER_COMMIT and enqueues the change onto
     * the non-blocking coalescing micro-batch worker so capture HTTP latency
     * stays completely decoupled from analytics materialisation.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT,
                                 fallbackExecution = true)
    public void onCommittedSourceChange(final AnalyticsSourceEvent event) {
        if (event == null) {
            return;
        }
        if (writeEpoch != null) {
            writeEpoch.bumpEvent();
        }
        final String dedupKey = event.sourceType().name() + ":" + event.sourceKey();
        final AnalyticsSourceEvent prev = pendingQueue.put(dedupKey, event);
        if (prev != null) {
            coalesced.incrementAndGet();
        }
        if (pendingQueue.size() >= maxBatchSize) {
            if (flushScheduled.compareAndSet(false, true)) {
                executor.execute(this::drainQueue);
            }
            return;
        }
        if (flushScheduled.compareAndSet(false, true)) {
            if (coalesceMillis <= 0L) {
                executor.execute(this::drainQueue);
            } else {
                executor.schedule(this::drainQueue, coalesceMillis, TimeUnit.MILLISECONDS);
            }
        }
    }

    /** Synchronously drains all queued events — used in tests &amp; graceful shutdown. */
    public int flushNow() {
        int processed = 0;
        while (!pendingQueue.isEmpty()) {
            final List<String> keys = new ArrayList<>(pendingQueue.keySet());
            for (final String k : keys) {
                final AnalyticsSourceEvent ev = pendingQueue.remove(k);
                if (ev != null) {
                    handle(ev);
                    processed++;
                }
            }
        }
        return processed;
    }

    private void drainQueue() {
        try {
            int drained = 0;
            final List<String> keys = new ArrayList<>(pendingQueue.keySet());
            for (final String k : keys) {
                final AnalyticsSourceEvent ev = pendingQueue.remove(k);
                if (ev != null) {
                    handle(ev);
                    drained++;
                }
                if (drained >= maxBatchSize) {
                    break;
                }
            }
            if (drained > 0 && writeEpoch != null) {
                writeEpoch.bumpEvent();
            }
        } finally {
            flushScheduled.set(false);
            if (!pendingQueue.isEmpty() && flushScheduled.compareAndSet(false, true)) {
                executor.schedule(this::drainQueue, Math.max(50L, coalesceMillis),
                        TimeUnit.MILLISECONDS);
            }
        }
    }

    /** Synchronous handler — exposed for tests, DLQ retry worker, and background drainer. */
    public void handle(final AnalyticsSourceEvent event) {
        try {
            final String code = codeFor(event.sourceType());
            final Optional<AnalyticsDefinition> defOpt =
                    engineRepo.findDefinitionByCode(code);
            if (defOpt.isEmpty()) {
                skipped.incrementAndGet();
                return;
            }
            final AnalyticsDefinition def = defOpt.get();
            if (event.isTombstone()) {
                materializer.retractSource(def, def.id(),
                        def.definitionVersion(), event.sourceKey());
                retractOperatorDefinitions(event);
                applied.incrementAndGet();
                lastAppliedAt.put(event.sourceType(), System.currentTimeMillis());
                if (writeEpoch != null) {
                    writeEpoch.bumpEvent();
                }
                return;
            }
            final String periodKey = periods.windowContaining(
                    AnalyticsPeriodEnumerator.Type.MONTHLY,
                    event.occurredOn()).id();
            final boolean eligible = isEligible(event);
            final AnalyticsContribution contribution =
                    new AnalyticsContribution(def.id(),
                            def.definitionVersion(),
                            event.sourceKey(),
                            String.valueOf(event.sourceVersion()),
                            periodKey,
                            event.orgUnitUid(),
                            "",
                            BigDecimal.ONE,
                            eligible,
                            "COMMITTED",
                            null, null);
            materializer.applyContribution(def, contribution);
            applied.incrementAndGet();
            lastAppliedAt.put(event.sourceType(), System.currentTimeMillis());

            if (event.sourceType() == AnalyticsSourceEvent.SourceType.EVENT) {
                applyOperatorDefinitions(event, periodKey);
            }
            applyEnrollmentOperatorDefinitions(event);
            if (writeEpoch != null) {
                writeEpoch.bumpEvent();
            }
        } catch (RuntimeException ex) {
            failed.incrementAndGet();
            LOG.warn("analytics live ingest failed for {} {} v{}: {}",
                    event.sourceType(), event.sourceKey(),
                    event.sourceVersion(), ex.getMessage());
            enqueueDeadLetter(event, ex);
        }
    }

    private void retractOperatorDefinitions(final AnalyticsSourceEvent event) {
        if (compiledCache != null) {
            final CompiledProgramIndicatorCache.Snapshot snap = compiledCache.current();
            final String targetType = event.sourceType() == AnalyticsSourceEvent.SourceType.EVENT
                    ? "EVENT" : "ENROLLMENT";
            for (final CompiledProgramIndicatorCache.CompiledMetric m : snap.allOperatorMetrics()) {
                if (targetType.equals(m.definition().analyticsType())) {
                    try {
                        materializer.retractSource(m.definition(), m.definition().id(),
                                m.definition().definitionVersion(), event.sourceKey());
                    } catch (RuntimeException ignored) { }
                }
            }
            return;
        }
        final String targetType = event.sourceType() == AnalyticsSourceEvent.SourceType.EVENT
                ? "EVENT" : "ENROLLMENT";
        for (final AnalyticsDefinition def : engineRepo.listDefinitions("READY", 500)) {
            if (targetType.equals(def.analyticsType())
                    && !AnalyticsSeed.EVENT_COUNT_CODE.equals(def.code())
                    && !AnalyticsSeed.ENROLLMENT_COUNT_CODE.equals(def.code())) {
                try {
                    materializer.retractSource(def, def.id(),
                            def.definitionVersion(), event.sourceKey());
                } catch (RuntimeException ignored) { }
            }
        }
    }

    private void enqueueDeadLetter(final AnalyticsSourceEvent event,
                                      final RuntimeException ex) {
        if (dlq == null) {
            return;
        }
        try {
            final java.time.Instant now = java.time.Instant.now();
            dlq.enqueue(new ug.ac.mak.der.analytics.dlq.AnalyticsLiveDlqEntry(
                    java.util.UUID.randomUUID(),
                    event.sourceType(), event.sourceKey(),
                    event.sourceVersion(),
                    event.occurredOn(),
                    event.orgUnitUid(), event.status(),
                    ex.getClass().getSimpleName() + ": "
                          + (ex.getMessage() == null ? "" : ex.getMessage()),
                    1, now.plusSeconds(60L), false,
                    now, now));
        } catch (RuntimeException enqueueFailure) {
            LOG.error("analytics DLQ enqueue failed for {} {} v{}: {}",
                    event.sourceType(), event.sourceKey(),
                    event.sourceVersion(),
                    enqueueFailure.getMessage());
        }
    }

    /** Evaluate READY EVENT-type definitions scoped strictly to this event's program &amp; stage. */
    private void applyOperatorDefinitions(
            final AnalyticsSourceEvent event, final String defaultPeriodKey) {
        if (jdbc == null || jsonMapper == null) {
            return;
        }
        final LoadedEvent loaded = loadEventDetails(event.sourceKey());
        if (loaded == null) {
            return;
        }

        if (compiledCache != null) {
            final CompiledProgramIndicatorCache.Snapshot snap = compiledCache.current();
            final List<CompiledProgramIndicatorCache.CompiledMetric> candidates =
                    snap.eventMetricsFor(loaded.programUid());
            if (candidates.isEmpty()) {
                return;
            }
            final boolean needsEnrichment = candidates.stream()
                    .anyMatch(CompiledProgramIndicatorCache.CompiledMetric::referencesAttributesOrEnrollment);
            final EventExpressionContext.EventEnrichment enrichment = buildEventEnrichment(
                    loaded, snap.constants(), snap.orgUnitGroups(event.orgUnitUid()), needsEnrichment);
            final ExpressionContext ctx = EventExpressionContext.of(
                    loaded.stageUid(), loaded.dataValues(), event.occurredOn(),
                    event.orgUnitUid(), event.status(), enrichment);

            for (final CompiledProgramIndicatorCache.CompiledMetric cm : candidates) {
                if (!cm.matchesStage(loaded.stageUid())) {
                    continue;
                }
                final AnalyticsDefinition def = cm.definition();
                try {
                    final Evaluator ev = new Evaluator(ctx);
                    if (cm.filterAst() != null && !isTruthy(ev.eval(cm.filterAst()))) {
                        // Retract any prior contribution when an edit flips filter true -> false
                        materializer.retractSource(def, def.id(),
                                def.definitionVersion(), event.sourceKey());
                        continue;
                    }
                    final Object value = ev.eval(cm.expressionAst());
                    final String dimensionKey = DimensionKey.encode(cm.dimensions(), ctx);
                    BigDecimal numVal = null;
                    BigDecimal denVal = null;
                    if (cm.numeratorAst() != null && cm.denominatorAst() != null) {
                        numVal = toBigDecimal(ev.eval(cm.numeratorAst()));
                        denVal = toBigDecimal(ev.eval(cm.denominatorAst()));
                    }
                    final String periodKey = resolveAnchoredPeriod(
                            def.dateAnchor(), event.occurredOn(),
                            enrichment.enrollmentDate(), enrichment.incidentDate(),
                            defaultPeriodKey);
                    final AnalyticsContribution c = contributionFor(def,
                            event.sourceKey(), event.sourceVersion(),
                            periodKey, event.orgUnitUid(),
                            dimensionKey, value, numVal, denVal);
                    if (c != null) {
                        materializer.applyContribution(def, c, cm.factor());
                    } else {
                        materializer.retractSource(def, def.id(),
                                def.definitionVersion(), event.sourceKey());
                    }
                } catch (RuntimeException ex) {
                    failed.incrementAndGet();
                    LOG.warn("operator-defined metric {} failed on {} v{}: {}",
                            def.code(), event.sourceKey(),
                            event.sourceVersion(), ex.getMessage());
                }
            }
            return;
        }

        // Legacy fallback path (used by lightweight unit tests that don't wire CompiledProgramIndicatorCache)
        final List<AnalyticsDefinition> defs = engineRepo
                .listDefinitions("READY", 500).stream()
                .filter(d -> "EVENT".equals(d.analyticsType()))
                .filter(d -> !AnalyticsSeed.EVENT_COUNT_CODE.equals(d.code())
                          && !AnalyticsSeed.ENROLLMENT_COUNT_CODE.equals(d.code()))
                .filter(d -> d.programUid() == null || d.programUid().isBlank()
                          || loaded.programUid() == null
                          || d.programUid().equals(loaded.programUid()))
                .toList();
        if (defs.isEmpty()) {
            return;
        }
        final ExpressionContext ctx = EventExpressionContext.of(
                loaded.stageUid(), loaded.dataValues(), event.occurredOn(),
                event.orgUnitUid(), event.status());
        for (final AnalyticsDefinition def : defs) {
            final String body = loadDefinitionBody(def);
            final String expr = extractExpressionFromBody(body);
            if (expr == null || expr.isBlank()) {
                continue;
            }
            try {
                final String filterExpr = AnalyticsDefinitionService
                        .parseFilterExpression(jsonMapper, body);
                final Evaluator ev = new Evaluator(ctx);
                if (filterExpr != null && !filterExpr.isBlank()) {
                    final Object fv = ev.eval(Parser.parse(filterExpr));
                    if (!isTruthy(fv)) {
                        materializer.retractSource(def, def.id(),
                                def.definitionVersion(), event.sourceKey());
                        continue;
                    }
                }
                final Object value = ev.eval(Parser.parse(expr));
                final List<AnalyticsDimension> dims =
                        AnalyticsDefinitionService.parseDimensions(jsonMapper, body);
                final String dimensionKey = DimensionKey.encode(dims, ctx);
                final String numExpr = AnalyticsDefinitionService
                        .parseNumeratorExpression(jsonMapper, body);
                final String denExpr = AnalyticsDefinitionService
                        .parseDenominatorExpression(jsonMapper, body);
                final BigDecimal factor = AnalyticsDefinitionService
                        .parseFactor(jsonMapper, body);
                BigDecimal numVal = null;
                BigDecimal denVal = null;
                if (numExpr != null && denExpr != null) {
                    numVal = toBigDecimal(ev.eval(Parser.parse(numExpr)));
                    denVal = toBigDecimal(ev.eval(Parser.parse(denExpr)));
                }
                final AnalyticsContribution c = contributionFor(def,
                        event.sourceKey(), event.sourceVersion(),
                        defaultPeriodKey, event.orgUnitUid(),
                        dimensionKey, value, numVal, denVal);
                if (c != null) {
                    materializer.applyContribution(def, c, factor);
                } else {
                    materializer.retractSource(def, def.id(),
                            def.definitionVersion(), event.sourceKey());
                }
            } catch (RuntimeException ex) {
                failed.incrementAndGet();
                LOG.warn("operator-defined metric {} failed on {} v{}: {}",
                        def.code(), event.sourceKey(),
                        event.sourceVersion(), ex.getMessage());
            }
        }
    }

    private EventExpressionContext.EventEnrichment buildEventEnrichment(
            final LoadedEvent loaded,
            final Map<String, Object> constants,
            final Set<String> ouGroups,
            final boolean loadParentEnrollment) {
        if (!loadParentEnrollment || loaded.enrollmentUid() == null || loaded.enrollmentUid().isBlank()) {
            return new EventExpressionContext.EventEnrichment(
                    loaded.programUid(), loaded.enrollmentUid(), null,
                    null, null, null, null, Map.of(), constants, ouGroups);
        }
        final EnrollmentExpressionContext.Enrollment enRow = loadEnrollment(loaded.enrollmentUid());
        if (enRow == null) {
            return new EventExpressionContext.EventEnrichment(
                    loaded.programUid(), loaded.enrollmentUid(), null,
                    null, null, null, null, Map.of(), constants, ouGroups);
        }
        final Map<String, Object> attrs = loadAttributesFor(enRow.teiUid());
        return new EventExpressionContext.EventEnrichment(
                loaded.programUid(), enRow.enrollmentUid(), enRow.teiUid(),
                enRow.enrollmentDate(), enRow.incidentDate(), null, null,
                attrs, constants, ouGroups);
    }

    private record LoadedEvent(
            String programUid,
            String stageUid,
            String enrollmentUid,
            Map<String, Object> dataValues) { }

    /**
     * Loads event metadata &amp; data values from {@code der.edge_tracker_event},
     * falling back to single-event {@code der.event} + {@code der.event_data_value}.
     */
    private LoadedEvent loadEventDetails(final String eventUid) {
        try {
            final LoadedEvent found = jdbc.queryForObject(
                    "SELECT program_uid, program_stage_uid, enrollment_uid, data_values::text AS dv "
                  + "  FROM der.edge_tracker_event "
                  + " WHERE event_uid = ?",
                    (rs, i) -> new LoadedEvent(
                            rs.getString("program_uid"),
                            rs.getString("program_stage_uid"),
                            rs.getString("enrollment_uid"),
                            EventExpressionContext.parseDataValues(jsonMapper, rs.getString("dv"))),
                    eventUid);
            if (found != null) {
                return found;
            }
        } catch (EmptyResultDataAccessException ignored) {
            // Fall through to legacy single-event table der.event
        } catch (RuntimeException ignored) {
            // Fall through to legacy mock / single-event fallback
        }
        final String legacy = loadLegacyTrackerEventPayload(eventUid);
        if (legacy != null) {
            final String[] parts = legacy.split("\\|", 2);
            final String stageUid = parts.length > 1 ? parts[0] : null;
            final String dvJson = parts.length > 1 ? parts[1] : parts[0];
            return new LoadedEvent(null, stageUid, null,
                    EventExpressionContext.parseDataValues(jsonMapper, dvJson));
        }
        return loadSingleEventDetails(eventUid);
    }

    private String loadLegacyTrackerEventPayload(final String eventUid) {
        try {
            return jdbc.queryForObject(
                    "SELECT program_stage_uid || '|' || data_values::text "
                  + "  FROM der.edge_tracker_event "
                  + " WHERE event_uid = ?",
                    String.class, eventUid);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private LoadedEvent loadSingleEventDetails(final String eventUid) {
        try {
            final Map<String, Object> row = jdbc.queryForMap(
                    "SELECT event_id, program_uid, program_stage_uid, enrollment_id::text AS en_id "
                  + "  FROM der.event WHERE event_id::text = ?",
                    eventUid);
            final Map<String, Object> dvs = new LinkedHashMap<>();
            jdbc.query(
                    "SELECT data_element_uid, value_text FROM der.event_data_value "
                  + " WHERE event_id = ?",
                    rs -> {
                        final String de = rs.getString("data_element_uid");
                        final String val = rs.getString("value_text");
                        dvs.put(de, parseTypedScalar(val));
                    },
                    row.get("event_id"));
            return new LoadedEvent(
                    row.get("program_uid") == null ? null : row.get("program_uid").toString(),
                    row.get("program_stage_uid") == null ? null : row.get("program_stage_uid").toString(),
                    row.get("en_id") == null ? null : row.get("en_id").toString(),
                    dvs);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Object parseTypedScalar(final String raw) {
        if (raw == null) {
            return null;
        }
        final String s = raw.trim();
        if ("true".equalsIgnoreCase(s)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(s)) {
            return Boolean.FALSE;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException ex) {
            return raw;
        }
    }

    /** Evaluate READY ENROLLMENT-type definitions scoped strictly to this enrollment's program. */
    private void applyEnrollmentOperatorDefinitions(
            final AnalyticsSourceEvent event) {
        if (jdbc == null || jsonMapper == null) {
            return;
        }
        final String enrollmentUid = resolveEnrollmentFor(event);
        if (enrollmentUid == null) {
            return;
        }
        final EnrollmentExpressionContext.Enrollment enRow = loadEnrollment(enrollmentUid);
        if (enRow == null) {
            return;
        }

        final String orgUnit = enRow.orgUnitUid() == null ? event.orgUnitUid() : enRow.orgUnitUid();
        final String defaultPeriodKey = periods.windowContaining(
                AnalyticsPeriodEnumerator.Type.MONTHLY,
                enRow.enrollmentDate() == null ? LocalDate.now() : enRow.enrollmentDate()).id();
        // Monotonic version so stage-event edits always advance past prior ledger revisions
        final long monotonicVersion = Math.max(
                System.currentTimeMillis(),
                (long) Math.max(1, event.sourceVersion()));

        if (compiledCache != null) {
            final CompiledProgramIndicatorCache.Snapshot snap = compiledCache.current();
            final List<CompiledProgramIndicatorCache.CompiledMetric> candidates =
                    snap.enrollmentMetricsFor(enRow.programUid());
            if (candidates.isEmpty()) {
                return;
            }
            final List<EnrollmentExpressionContext.EventRow> events =
                    loadEnrollmentEvents(enrollmentUid);
            final Map<String, Object> attributes = loadAttributesFor(enRow.teiUid());
            final ExpressionContext ctx = EnrollmentExpressionContext.of(
                    jsonMapper, enRow, events, attributes,
                    snap.constants(), snap.orgUnitGroups(orgUnit));

            for (final CompiledProgramIndicatorCache.CompiledMetric cm : candidates) {
                final AnalyticsDefinition def = cm.definition();
                try {
                    final Evaluator ev = new Evaluator(ctx);
                    if (cm.filterAst() != null && !isTruthy(ev.eval(cm.filterAst()))) {
                        materializer.retractSource(def, def.id(),
                                def.definitionVersion(), enrollmentUid);
                        continue;
                    }
                    final Object value = ev.eval(cm.expressionAst());
                    final String dimensionKey = DimensionKey.encode(cm.dimensions(), ctx);
                    BigDecimal numVal = null;
                    BigDecimal denVal = null;
                    if (cm.numeratorAst() != null && cm.denominatorAst() != null) {
                        numVal = toBigDecimal(ev.eval(cm.numeratorAst()));
                        denVal = toBigDecimal(ev.eval(cm.denominatorAst()));
                    }
                    final String periodKey = resolveAnchoredPeriod(
                            def.dateAnchor(), event.occurredOn(),
                            enRow.enrollmentDate(), enRow.incidentDate(),
                            defaultPeriodKey);
                    final AnalyticsContribution c = contributionFor(def,
                            enrollmentUid, monotonicVersion, periodKey, orgUnit,
                            dimensionKey, value, numVal, denVal);
                    if (c != null) {
                        materializer.applyContribution(def, c, cm.factor());
                    } else {
                        materializer.retractSource(def, def.id(),
                                def.definitionVersion(), enrollmentUid);
                    }
                } catch (RuntimeException ex) {
                    failed.incrementAndGet();
                    LOG.warn("enrollment metric {} failed on enrollment {}: {}",
                            def.code(), enrollmentUid, ex.getMessage());
                }
            }
            return;
        }

        // Legacy fallback path when CompiledProgramIndicatorCache isn't wired
        final List<AnalyticsDefinition> defs = engineRepo
                .listDefinitions("READY", 500).stream()
                .filter(d -> "ENROLLMENT".equals(d.analyticsType()))
                .filter(d -> !AnalyticsSeed.EVENT_COUNT_CODE.equals(d.code())
                          && !AnalyticsSeed.ENROLLMENT_COUNT_CODE.equals(d.code()))
                .filter(d -> d.programUid() == null || d.programUid().isBlank()
                          || enRow.programUid() == null
                          || d.programUid().equals(enRow.programUid()))
                .toList();
        if (defs.isEmpty()) {
            return;
        }
        final List<EnrollmentExpressionContext.EventRow> events =
                loadEnrollmentEvents(enrollmentUid);
        final Map<String, Object> attributes = loadAttributesFor(enRow.teiUid());
        final ExpressionContext ctx = EnrollmentExpressionContext.of(
                jsonMapper, enRow, events, attributes);

        for (final AnalyticsDefinition def : defs) {
            final String body = loadDefinitionBody(def);
            final String expr = extractExpressionFromBody(body);
            if (expr == null || expr.isBlank()) {
                continue;
            }
            try {
                final Evaluator ev = new Evaluator(ctx);
                final String filterExpr = AnalyticsDefinitionService
                        .parseFilterExpression(jsonMapper, body);
                if (filterExpr != null && !filterExpr.isBlank()) {
                    final Object fv = ev.eval(Parser.parse(filterExpr));
                    if (!isTruthy(fv)) {
                        materializer.retractSource(def, def.id(),
                                def.definitionVersion(), enrollmentUid);
                        continue;
                    }
                }
                final Object value = ev.eval(Parser.parse(expr));
                final List<AnalyticsDimension> dims =
                        AnalyticsDefinitionService.parseDimensions(jsonMapper, body);
                final String dimensionKey = DimensionKey.encode(dims, ctx);
                final String numExpr = AnalyticsDefinitionService
                        .parseNumeratorExpression(jsonMapper, body);
                final String denExpr = AnalyticsDefinitionService
                        .parseDenominatorExpression(jsonMapper, body);
                final BigDecimal factor = AnalyticsDefinitionService
                        .parseFactor(jsonMapper, body);
                BigDecimal numVal = null;
                BigDecimal denVal = null;
                if (numExpr != null && denExpr != null) {
                    numVal = toBigDecimal(ev.eval(Parser.parse(numExpr)));
                    denVal = toBigDecimal(ev.eval(Parser.parse(denExpr)));
                }
                final AnalyticsContribution c = contributionFor(def,
                        enrollmentUid, monotonicVersion, defaultPeriodKey, orgUnit,
                        dimensionKey, value, numVal, denVal);
                if (c != null) {
                    materializer.applyContribution(def, c, factor);
                } else {
                    materializer.retractSource(def, def.id(),
                            def.definitionVersion(), enrollmentUid);
                }
            } catch (RuntimeException ex) {
                failed.incrementAndGet();
                LOG.warn("enrollment metric {} failed on enrollment {}: {}",
                        def.code(), enrollmentUid, ex.getMessage());
            }
        }
    }

    private String resolveAnchoredPeriod(final String dateAnchor,
                                         final LocalDate eventDate,
                                         final LocalDate enrollmentDate,
                                         final LocalDate incidentDate,
                                         final String fallbackPeriodKey) {
        final LocalDate chosen = switch (dateAnchor == null ? "" : dateAnchor) {
            case "ENROLLMENT_DATE" -> enrollmentDate != null ? enrollmentDate : eventDate;
            case "INCIDENT_DATE" -> incidentDate != null
                    ? incidentDate : (enrollmentDate != null ? enrollmentDate : eventDate);
            default -> eventDate != null ? eventDate : enrollmentDate;
        };
        if (chosen == null) {
            return fallbackPeriodKey;
        }
        return periods.windowContaining(AnalyticsPeriodEnumerator.Type.MONTHLY, chosen).id();
    }

    private String resolveEnrollmentFor(final AnalyticsSourceEvent event) {
        if (event.sourceType() == AnalyticsSourceEvent.SourceType.ENROLLMENT) {
            return event.sourceKey();
        }
        try {
            return jdbc.queryForObject(
                    "SELECT enrollment_uid FROM der.edge_tracker_event "
                  + " WHERE event_uid = ?", String.class,
                    event.sourceKey());
        } catch (EmptyResultDataAccessException ex) {
            return null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private EnrollmentExpressionContext.Enrollment loadEnrollment(
            final String enrollmentUid) {
        try {
            return jdbc.queryForObject(
                    "SELECT enrollment_uid, tei_uid, program_uid, "
                  + "       org_unit_uid, enrollment_date, "
                  + "       incident_date, status "
                  + "  FROM der.edge_enrollment WHERE enrollment_uid = ?",
                    (rs, i) -> new EnrollmentExpressionContext.Enrollment(
                            rs.getString("enrollment_uid"),
                            rs.getString("program_uid"),
                            rs.getString("tei_uid"),
                            rs.getString("org_unit_uid"),
                            rs.getDate("enrollment_date") == null
                                    ? null
                                    : rs.getDate("enrollment_date").toLocalDate(),
                            rs.getDate("incident_date") == null
                                    ? null
                                    : rs.getDate("incident_date").toLocalDate(),
                            rs.getString("status")),
                    enrollmentUid);
        } catch (EmptyResultDataAccessException ex) {
            return null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private Map<String, Object> loadAttributesFor(final String teiUid) {
        if (teiUid == null || teiUid.isBlank() || jdbc == null
                || jsonMapper == null) {
            return Map.of();
        }
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT attributes::text FROM der.tracked_entity "
                  + " WHERE tei_uid = ?", String.class, teiUid);
            return EnrollmentExpressionContext.parseAttributes(jsonMapper, raw);
        } catch (RuntimeException ex) {
            return Map.of();
        }
    }

    private List<EnrollmentExpressionContext.EventRow> loadEnrollmentEvents(
            final String enrollmentUid) {
        final List<EnrollmentExpressionContext.EventRow> out = new ArrayList<>();
        try {
            jdbc.query(
                    "SELECT event_uid, program_stage_uid, occurred_date, "
                  + "       updated_at, status, "
                  + "       data_values::text AS data_values "
                  + "  FROM der.edge_tracker_event "
                  + " WHERE enrollment_uid = ? "
                  + " ORDER BY occurred_date DESC, updated_at DESC",
                    (rs, i) -> {
                        out.add(new EnrollmentExpressionContext.EventRow(
                                rs.getString("event_uid"),
                                rs.getString("program_stage_uid"),
                                rs.getDate("occurred_date") == null
                                        ? null
                                        : rs.getDate("occurred_date").toLocalDate(),
                                rs.getTimestamp("updated_at") == null
                                        ? null
                                        : rs.getTimestamp("updated_at").toInstant().toString(),
                                rs.getString("status"),
                                rs.getString("data_values")));
                        return null;
                    }, enrollmentUid);
        } catch (RuntimeException ex) {
            // tolerate — return whatever we accumulated
        }
        return out;
    }

    private String loadDefinitionBody(final AnalyticsDefinition def) {
        try {
            return jdbc.queryForObject(
                    "SELECT definition::text FROM der.analytics_definition "
                  + " WHERE id = ?", String.class, def.id());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String extractExpressionFromBody(final String body) {
        if (body == null) {
            return null;
        }
        try {
            final com.fasterxml.jackson.databind.JsonNode node =
                    jsonMapper.readTree(body);
            final com.fasterxml.jackson.databind.JsonNode e = node.get("expression");
            return e == null ? null : e.asText(null);
        } catch (RuntimeException | java.io.IOException ex) {
            return null;
        }
    }

    private static AnalyticsContribution contributionFor(
            final AnalyticsDefinition def, final String key,
            final long version, final String periodKey,
            final String orgUnit, final String dimensionKey,
            final Object value,
            final BigDecimal numerator, final BigDecimal denominator) {
        if (numerator != null && denominator != null) {
            return AnalyticsContribution.ratio(def.id(),
                    def.definitionVersion(), key, String.valueOf(version),
                    periodKey, orgUnit,
                    dimensionKey == null ? "" : dimensionKey,
                    numerator, denominator);
        }
        final String agg = def.aggregationType() == null
                ? "COUNT" : def.aggregationType();
        final BigDecimal numeric;
        final boolean eligible;
        if ("COUNT".equals(agg) || "COUNT_DISTINCT".equals(agg)
                || "NONE".equals(agg)) {
            eligible = isTruthy(value);
            numeric = eligible ? BigDecimal.ONE : BigDecimal.ZERO;
        } else {
            if (value == null) {
                return null;
            }
            final BigDecimal n = toBigDecimal(value);
            if (n == null) {
                return null;
            }
            numeric = n;
            eligible = true;
        }
        return new AnalyticsContribution(def.id(), def.definitionVersion(),
                key, String.valueOf(version), periodKey, orgUnit,
                dimensionKey == null ? "" : dimensionKey,
                numeric, eligible, "COMMITTED", null, null);
    }

    private static boolean isTruthy(final Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof BigDecimal d) {
            return d.signum() != 0;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0.0;
        }
        return !v.toString().isBlank();
    }

    private static BigDecimal toBigDecimal(final Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof BigDecimal d) {
            return d;
        }
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        try {
            return new BigDecimal(v.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String codeFor(final AnalyticsSourceEvent.SourceType t) {
        return switch (t) {
            case EVENT -> AnalyticsSeed.EVENT_COUNT_CODE;
            case ENROLLMENT -> AnalyticsSeed.ENROLLMENT_COUNT_CODE;
        };
    }

    private static boolean isEligible(final AnalyticsSourceEvent e) {
        return switch (e.sourceType()) {
            case EVENT -> !"SKIPPED".equalsIgnoreCase(e.status());
            case ENROLLMENT -> !"CANCELLED".equalsIgnoreCase(e.status());
        };
    }

    /** Snapshot of the live counters for /quality + /admin/jobs endpoints. */
    public LiveStats stats() {
        return new LiveStats(
                applied.get(), skipped.get(), failed.get(),
                lastAppliedAt.getOrDefault(AnalyticsSourceEvent.SourceType.EVENT, 0L),
                lastAppliedAt.getOrDefault(AnalyticsSourceEvent.SourceType.ENROLLMENT, 0L),
                pendingQueue.size(),
                coalesced.get());
    }

    public record LiveStats(long applied, long skipped, long failed,
                              long lastEventAppliedAt,
                              long lastEnrollmentAppliedAt,
                              int queuedCount,
                              long coalescedCount) {
        /** Backward-compatible 5-arg constructor. */
        public LiveStats(final long applied, final long skipped, final long failed,
                         final long lastEventAppliedAt, final long lastEnrollmentAppliedAt) {
            this(applied, skipped, failed, lastEventAppliedAt, lastEnrollmentAppliedAt, 0, 0L);
        }
    }
}
