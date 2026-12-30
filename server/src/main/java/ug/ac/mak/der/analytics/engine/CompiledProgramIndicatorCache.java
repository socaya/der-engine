package ug.ac.mak.der.analytics.engine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import ug.ac.mak.der.analytics.expression.Expression;
import ug.ac.mak.der.analytics.expression.ExpressionCompiler;
import ug.ac.mak.der.analytics.expression.Parser;

/**
 * Thread-safe, in-memory registry of compiled {@code READY} analytics
 * definitions indexed by {@code programUid} and {@code analyticsType}, together
 * with cached DHIS2 constants and org-unit group memberships.
 *
 * <p>Eliminates per-capture N+1 SQL queries and repeated AST parsing in
 * {@link AnalyticsLiveIngester}, reducing per-event live analytics work from
 * {@code O(all_PIs)} DB round-trips to {@code O(program_PIs)} pure CPU
 * evaluation.</p>
 */
@Component
public class CompiledProgramIndicatorCache {

    private static final Logger LOG = LoggerFactory.getLogger(CompiledProgramIndicatorCache.class);
    private static final long TTL_MILLIS = 30_000L;

    public record CompiledMetric(
            AnalyticsDefinition definition,
            Expression expressionAst,
            Expression filterAst,
            Expression numeratorAst,
            Expression denominatorAst,
            List<AnalyticsDimension> dimensions,
            BigDecimal factor,
            boolean referencesAttributesOrEnrollment) {

        public boolean matchesStage(final String stageUid) {
            final List<String> stages = definition.stageUids();
            if (stages == null || stages.isEmpty() || stageUid == null || stageUid.isBlank()) {
                return true;
            }
            return stages.contains(stageUid);
        }
    }

    public record Snapshot(
            long loadedAtMillis,
            Map<String, List<CompiledMetric>> eventByProgram,
            List<CompiledMetric> eventUnscoped,
            Map<String, List<CompiledMetric>> enrollmentByProgram,
            List<CompiledMetric> enrollmentUnscoped,
            List<CompiledMetric> allOperatorMetrics,
            Map<String, Object> constants,
            Map<String, Set<String>> orgUnitGroupsByOu) {

        public List<CompiledMetric> eventMetricsFor(final String programUid) {
            if (programUid == null || programUid.isBlank()) {
                return eventUnscoped;
            }
            final List<CompiledMetric> scoped = eventByProgram.get(programUid);
            if (scoped == null || scoped.isEmpty()) {
                return eventUnscoped;
            }
            if (eventUnscoped.isEmpty()) {
                return scoped;
            }
            final List<CompiledMetric> combined = new ArrayList<>(scoped.size() + eventUnscoped.size());
            combined.addAll(scoped);
            combined.addAll(eventUnscoped);
            return combined;
        }

        public List<CompiledMetric> enrollmentMetricsFor(final String programUid) {
            if (programUid == null || programUid.isBlank()) {
                return enrollmentUnscoped;
            }
            final List<CompiledMetric> scoped = enrollmentByProgram.get(programUid);
            if (scoped == null || scoped.isEmpty()) {
                return enrollmentUnscoped;
            }
            if (enrollmentUnscoped.isEmpty()) {
                return scoped;
            }
            final List<CompiledMetric> combined = new ArrayList<>(scoped.size() + enrollmentUnscoped.size());
            combined.addAll(scoped);
            combined.addAll(enrollmentUnscoped);
            return combined;
        }

        public Set<String> orgUnitGroups(final String orgUnitUid) {
            if (orgUnitUid == null) {
                return Set.of();
            }
            return orgUnitGroupsByOu.getOrDefault(orgUnitUid, Set.of());
        }
    }

    private final AnalyticsEngineRepository engineRepo;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AtomicReference<Snapshot> cache = new AtomicReference<>();

    public CompiledProgramIndicatorCache(final AnalyticsEngineRepository engineRepo,
                                         final JdbcTemplate jdbc,
                                         final ObjectMapper json) {
        this.engineRepo = Objects.requireNonNull(engineRepo, "engineRepo");
        this.jdbc = jdbc;
        this.json = json;
    }

    public Snapshot current() {
        final Snapshot s = cache.get();
        final long now = System.currentTimeMillis();
        if (s != null && (now - s.loadedAtMillis()) < TTL_MILLIS) {
            return s;
        }
        final Snapshot fresh = reload(now);
        cache.set(fresh);
        return fresh;
    }

    public void invalidate() {
        cache.set(null);
    }

    private Snapshot reload(final long now) {
        final Map<String, List<CompiledMetric>> eventByProg = new HashMap<>();
        final List<CompiledMetric> eventUnscoped = new ArrayList<>();
        final Map<String, List<CompiledMetric>> enrollByProg = new HashMap<>();
        final List<CompiledMetric> enrollUnscoped = new ArrayList<>();
        final List<CompiledMetric> allOperator = new ArrayList<>();

        final List<AnalyticsDefinition> ready = engineRepo.listDefinitions("READY", 1000);
        final Map<UUID, String> bodies = loadAllBodies();

        for (final AnalyticsDefinition def : ready) {
            if (AnalyticsSeed.EVENT_COUNT_CODE.equals(def.code())
                    || AnalyticsSeed.ENROLLMENT_COUNT_CODE.equals(def.code())) {
                continue;
            }
            final String body = bodies.get(def.id());
            if (body == null || body.isBlank()) {
                continue;
            }
            final CompiledMetric compiled = compileOne(def, body);
            if (compiled == null) {
                continue;
            }
            allOperator.add(compiled);
            final String prog = def.programUid();
            if ("EVENT".equals(def.analyticsType())) {
                if (prog == null || prog.isBlank()) {
                    eventUnscoped.add(compiled);
                } else {
                    eventByProg.computeIfAbsent(prog, k -> new ArrayList<>()).add(compiled);
                }
            } else if ("ENROLLMENT".equals(def.analyticsType())) {
                if (prog == null || prog.isBlank()) {
                    enrollUnscoped.add(compiled);
                } else {
                    enrollByProg.computeIfAbsent(prog, k -> new ArrayList<>()).add(compiled);
                }
            }
        }

        final Map<String, Object> constants = loadConstants();
        final Map<String, Set<String>> ouGroups = loadOrgUnitGroups();
        return new Snapshot(
                now,
                freezeMap(eventByProg),
                List.copyOf(eventUnscoped),
                freezeMap(enrollByProg),
                List.copyOf(enrollUnscoped),
                List.copyOf(allOperator),
                constants,
                ouGroups);
    }

    private CompiledMetric compileOne(final AnalyticsDefinition def, final String body) {
        if (json == null) {
            return null;
        }
        try {
            final JsonNode node = json.readTree(body);
            final String exprStr = text(node, "expression");
            if (exprStr == null || exprStr.isBlank()) {
                return null;
            }
            final Expression exprAst = Parser.parse(exprStr);
            final String filterStr = AnalyticsDefinitionService.parseFilterExpression(json, body);
            final Expression filterAst = (filterStr != null && !filterStr.isBlank())
                    ? Parser.parse(filterStr) : null;
            final String numStr = AnalyticsDefinitionService.parseNumeratorExpression(json, body);
            final String denStr = AnalyticsDefinitionService.parseDenominatorExpression(json, body);
            final Expression numAst = (numStr != null && !numStr.isBlank()) ? Parser.parse(numStr) : null;
            final Expression denAst = (denStr != null && !denStr.isBlank()) ? Parser.parse(denStr) : null;
            final List<AnalyticsDimension> dims = AnalyticsDefinitionService.parseDimensions(json, body);
            final BigDecimal factor = AnalyticsDefinitionService.parseFactor(json, body);

            final boolean needsEnrichment = referencesAttributesOrEnrollment(exprStr)
                    || referencesAttributesOrEnrollment(filterStr)
                    || referencesAttributesOrEnrollment(numStr)
                    || referencesAttributesOrEnrollment(denStr);
            return new CompiledMetric(def, exprAst, filterAst, numAst, denAst, dims, factor, needsEnrichment);
        } catch (Exception ex) {
            LOG.warn("skipping unparsable analytics definition {} ({}): {}",
                    def.code(), def.id(), ex.getMessage());
            return null;
        }
    }

    private static boolean referencesAttributesOrEnrollment(final String s) {
        if (s == null || s.isBlank()) {
            return false;
        }
        return s.contains("A{")
                || s.contains("V{enrollment_")
                || s.contains("V{incident_")
                || s.contains("V{tei_");
    }

    private Map<UUID, String> loadAllBodies() {
        final Map<UUID, String> out = new HashMap<>();
        if (jdbc == null) {
            return out;
        }
        try {
            jdbc.query(
                    "SELECT id, definition::text AS body FROM der.analytics_definition "
                            + "WHERE support_state = 'READY'",
                    rs -> {
                        final Object idObj = rs.getObject("id");
                        if (idObj instanceof UUID uid) {
                            out.put(uid, rs.getString("body"));
                        } else if (idObj != null) {
                            out.put(UUID.fromString(idObj.toString()), rs.getString("body"));
                        }
                    });
        } catch (RuntimeException ex) {
            // tolerate in lightweight tests without full schema
        }
        return out;
    }

    private Map<String, Object> loadConstants() {
        final Map<String, Object> out = new LinkedHashMap<>();
        if (jdbc == null) {
            return out;
        }
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload->>'value' AS val "
                            + "FROM der.metadata_catalog_item WHERE resource = 'constants'",
                    rs -> {
                        final String v = rs.getString("val");
                        if (v != null && !v.isBlank()) {
                            try {
                                out.put(rs.getString("dhis2_uid"), new BigDecimal(v.trim()));
                            } catch (NumberFormatException ignored) { }
                        }
                    });
        } catch (RuntimeException ignored) { }
        return Map.copyOf(out);
    }

    private Map<String, Set<String>> loadOrgUnitGroups() {
        final Map<String, Set<String>> out = new HashMap<>();
        if (jdbc == null || json == null) {
            return Map.of();
        }
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload->>'code' AS code, "
                            + "(payload->'organisationUnits')::text AS ous "
                            + "FROM der.metadata_catalog_item "
                            + "WHERE resource = 'organisationUnitGroups'",
                    rs -> {
                        final String gid = rs.getString("dhis2_uid");
                        final String code = rs.getString("code");
                        final String ousJson = rs.getString("ous");
                        if (ousJson == null || ousJson.isBlank()) {
                            return;
                        }
                        try {
                            final JsonNode arr = json.readTree(ousJson);
                            if (arr != null && arr.isArray()) {
                                for (final JsonNode ou : arr) {
                                    final String ouId = ou.path("id").asText("");
                                    if (!ouId.isEmpty()) {
                                        final Set<String> s = out.computeIfAbsent(
                                                ouId, k -> new LinkedHashSet<>());
                                        s.add(gid);
                                        if (code != null && !code.isBlank()) {
                                            s.add(code);
                                        }
                                    }
                                }
                            }
                        } catch (Exception ignored) { }
                    });
        } catch (RuntimeException ignored) { }
        return out;
    }

    private static Map<String, List<CompiledMetric>> freezeMap(
            final Map<String, List<CompiledMetric>> in) {
        final Map<String, List<CompiledMetric>> out = new HashMap<>(in.size());
        in.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return Map.copyOf(out);
    }

    private static String text(final JsonNode n, final String field) {
        final JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText(null);
    }

    /** Utility for tests validating compiler support coverage. */
    public static ExpressionCompiler.CompileResult compileCheck(
            final ExpressionCompiler compiler, final String expr) {
        return compiler.compile(expr);
    }
}
