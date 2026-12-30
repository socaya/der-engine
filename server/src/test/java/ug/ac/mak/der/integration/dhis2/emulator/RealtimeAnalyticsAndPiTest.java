package ug.ac.mak.der.integration.dhis2.emulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import ug.ac.mak.der.analytics.column.governor.GovernorProperties;
import ug.ac.mak.der.analytics.column.governor.QueryGovernor;
import ug.ac.mak.der.analytics.column.governor.QueryToken;
import ug.ac.mak.der.analytics.engine.AnalyticsDefinition;
import ug.ac.mak.der.analytics.engine.AnalyticsDefinitionService;
import ug.ac.mak.der.analytics.engine.AnalyticsEngineRepository;
import ug.ac.mak.der.analytics.engine.AnalyticsLiveIngester;
import ug.ac.mak.der.analytics.engine.AnalyticsMaterializer;
import ug.ac.mak.der.analytics.engine.AnalyticsPeriodEnumerator;
import ug.ac.mak.der.analytics.engine.AnalyticsSeed;
import ug.ac.mak.der.analytics.engine.AnalyticsSourceEvent;
import ug.ac.mak.der.analytics.engine.AnalyticsWriteEpoch;
import ug.ac.mak.der.analytics.engine.CompiledProgramIndicatorCache;
import ug.ac.mak.der.analytics.engine.EnrollmentExpressionContext;
import ug.ac.mak.der.analytics.engine.EventExpressionContext;
import ug.ac.mak.der.analytics.expression.Evaluator;
import ug.ac.mak.der.analytics.expression.ExpressionCompiler;
import ug.ac.mak.der.analytics.expression.ExpressionContext;
import ug.ac.mak.der.analytics.expression.Parser;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * End-to-end verification of real-time on-edge DER analytics, expanded DHIS2
 * Program Indicator expression engine, async coalescing ingestion, filter-flip
 * retraction, QueryGovernor protection, and write-epoch cache invalidation.
 */
class RealtimeAnalyticsAndPiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static EdgeUserPrincipal principal() {
        final EdgeUserPrincipal p = mock(EdgeUserPrincipal.class);
        when(p.getName()).thenReturn("analyst");
        return p;
    }

    @Test
    void evaluatorSupportsFullDhis2ProgramIndicatorFunctionsAndVariables() {
        final EventExpressionContext.EventEnrichment enrich =
                new EventExpressionContext.EventEnrichment(
                        "PROG0000001", "ENRL0000001", "TEI00000001",
                        LocalDate.of(2026, 1, 10),
                        LocalDate.of(2026, 1, 5),
                        null, null,
                        Map.of("TEA_DOB0001", "2000-01-01", "TEA_SEX0001", "Female"),
                        Map.of("CONST000001", new BigDecimal("100")),
                        Set.of("OUG_HOSP001", "HOSPITAL"));
        final ExpressionContext ctx = EventExpressionContext.of(
                "STG00000001",
                Map.of("DE_SCORE001", new BigDecimal("12.345"),
                        "DE_STAT0001", "Positive",
                        "DE_NEG00001", new BigDecimal("-3")),
                LocalDate.of(2026, 4, 15),
                "OU_FAC_0001",
                "COMPLETED",
                enrich);

        final Evaluator ev = new Evaluator(ctx);
        assertThat(ev.eval(Parser.parse("V{event_count}"))).isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("V{enrollment_count}"))).isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("V{tei_count}"))).isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("V{value_count}"))).isEqualTo(BigDecimal.valueOf(3));
        assertThat(ev.eval(Parser.parse("V{zero_pos_value_count}"))).isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("d2:condition('#{DE_STAT0001} == \\'Positive\\'', 1, 0)")))
                .isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("d2:round(#{DE_SCORE001}, 2)")))
                .isEqualTo(new BigDecimal("12.35"));
        assertThat(ev.eval(Parser.parse("d2:yearsBetween(A{TEA_DOB0001}, V{event_date})")))
                .isEqualTo(BigDecimal.valueOf(26));
        assertThat(ev.eval(Parser.parse("d2:monthsBetween(V{enrollment_date}, V{event_date})")))
                .isEqualTo(BigDecimal.valueOf(3));
        assertThat(ev.eval(Parser.parse("d2:weeksBetween(V{enrollment_date}, V{event_date})")))
                .isEqualTo(BigDecimal.valueOf(13));
        assertThat(ev.eval(Parser.parse("d2:inOrgUnitGroup('OUG_HOSP001')"))).isEqualTo(true);
        assertThat(ev.eval(Parser.parse("d2:inOrgUnitGroup('OTHER')"))).isEqualTo(false);
        assertThat(ev.eval(Parser.parse("d2:left(A{TEA_SEX0001}, 1)"))).isEqualTo("F");
        assertThat(ev.eval(Parser.parse("d2:right(A{TEA_SEX0001}, 4)"))).isEqualTo("male");
        assertThat(ev.eval(Parser.parse("d2:concatenate(A{TEA_SEX0001}, '-', #{DE_STAT0001})")))
                .isEqualTo("Female-Positive");
        assertThat(ev.eval(Parser.parse("C{CONST000001} + 5"))).isEqualTo(new BigDecimal("105"));
        assertThat(ev.eval(Parser.parse("V{event_date} >= '2026-04-01'"))).isEqualTo(true);

        // ExpressionCompiler classifies all new d2:* functions as READY
        final ExpressionCompiler compiler = new ExpressionCompiler();
        assertThat(compiler.compile("d2:condition('A{TEA_SEX0001} == \\'Female\\'', V{event_count}, 0)").ready())
                .isTrue();
        assertThat(compiler.compile("d2:countIfValue(#{STG00000001.DE_STAT0001}, 'Positive')").ready())
                .isTrue();
        assertThat(compiler.compile("d2:countIfCondition(#{STG00000001.DE_SCORE001}, '> 10')").ready())
                .isTrue();
    }

    @Test
    void enrollmentContextCountsAcrossRepeatableStageEvents() {
        final EnrollmentExpressionContext.Enrollment en =
                new EnrollmentExpressionContext.Enrollment(
                        "ENRL0000001", "PROG0000001", "TEI00000001", "OU_FAC_0001",
                        LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1), "ACTIVE");
        final List<EnrollmentExpressionContext.EventRow> evs = List.of(
                new EnrollmentExpressionContext.EventRow("EV1", "STG1",
                        LocalDate.of(2026, 1, 10), "t1", "COMPLETED",
                        "{\"DE_VL\": 1500, \"DE_RES\": \"High\"}"),
                new EnrollmentExpressionContext.EventRow("EV2", "STG1",
                        LocalDate.of(2026, 2, 10), "t2", "COMPLETED",
                        "{\"DE_VL\": 400, \"DE_RES\": \"Suppressed\"}"),
                new EnrollmentExpressionContext.EventRow("EV3", "STG1",
                        LocalDate.of(2026, 3, 10), "t3", "COMPLETED",
                        "{\"DE_VL\": 100, \"DE_RES\": \"Suppressed\"}"));
        final ExpressionContext ctx = EnrollmentExpressionContext.of(
                MAPPER, en, evs, Map.of(), Map.of("C1", BigDecimal.TEN), Set.of("G1"));
        final Evaluator ev = new Evaluator(ctx);

        assertThat(ev.eval(Parser.parse("d2:count(#{STG1.DE_VL})"))).isEqualTo(BigDecimal.valueOf(3));
        assertThat(ev.eval(Parser.parse("d2:countIfValue(#{STG1.DE_RES}, 'Suppressed')")))
                .isEqualTo(BigDecimal.valueOf(2));
        assertThat(ev.eval(Parser.parse("d2:countIfCondition(#{STG1.DE_VL}, '< 1000')")))
                .isEqualTo(BigDecimal.valueOf(2));
        assertThat(ev.eval(Parser.parse("V{enrollment_count}"))).isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("V{tei_count}"))).isEqualTo(BigDecimal.ONE);
        assertThat(ev.eval(Parser.parse("C{C1}"))).isEqualTo(BigDecimal.TEN);
        assertThat(ev.eval(Parser.parse("d2:inOrgUnitGroup('G1')"))).isEqualTo(true);
    }

    @Test
    void definitionServicePersistsSourceUidForProgramIndicators() {
        final AnalyticsEngineRepository repo = mock(AnalyticsEngineRepository.class);
        when(repo.findDefinitionByCode("DHIS2_PI_PI000000001")).thenReturn(Optional.empty());
        final AnalyticsDefinition[] captured = new AnalyticsDefinition[1];
        when(repo.findDefinition(any())).thenAnswer(inv -> Optional.ofNullable(captured[0]));
        org.mockito.Mockito.doAnswer(inv -> {
            captured[0] = inv.getArgument(0);
            return null;
        }).when(repo).insertDefinition(any(), any(), any());

        final AnalyticsDefinitionService svc = new AnalyticsDefinitionService(
                repo, new ExpressionCompiler(), MAPPER);
        final AnalyticsDefinitionService.CreateResult res = svc.create(
                new AnalyticsDefinitionService.CreateRequest(
                        "PI000000001", "DHIS2_PI_PI000000001", "Positive Cases",
                        "EVENT", "COUNT", "PROG0000001", List.of("STG00000001"),
                        "EVENT_DATE", "EVENT_ORG_UNIT",
                        "V{event_count}", List.of(), "#{DE_POS00001} == 'Yes'",
                        null, null, null));

        assertThat(res.outcome()).isEqualTo(AnalyticsDefinitionService.CreateOutcome.CREATED);
        assertThat(res.definition().sourceUid()).isEqualTo("PI000000001");
    }

    @Test
    void liveIngesterCoalescesRapidEditsAndRetractsWhenFilterFlipsFalse() {
        final AnalyticsEngineRepository engineRepo = mock(AnalyticsEngineRepository.class);
        final AnalyticsMaterializer materializer = mock(AnalyticsMaterializer.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final AnalyticsPeriodEnumerator periods = new AnalyticsPeriodEnumerator();
        final AnalyticsWriteEpoch epoch = new AnalyticsWriteEpoch();

        final UUID builtInId = UUID.randomUUID();
        final UUID piDefId = UUID.randomUUID();
        final AnalyticsDefinition builtIn = new AnalyticsDefinition(
                builtInId, null, AnalyticsSeed.EVENT_COUNT_CODE, "Events", 1, "h0",
                "EVENT", "COUNT", null, List.of(), "EVENT_DATE", "EVENT_ORG_UNIT",
                "READY", null, Instant.now(), Instant.now(), Instant.now());
        final AnalyticsDefinition piDef = new AnalyticsDefinition(
                piDefId, "PI000000001", "DHIS2_PI_PI000000001", "Positive Cases", 1, "h1",
                "EVENT", "COUNT", "PROG0000001", List.of(), "EVENT_DATE", "EVENT_ORG_UNIT",
                "READY", null, Instant.now(), Instant.now(), Instant.now());

        when(engineRepo.findDefinitionByCode(AnalyticsSeed.EVENT_COUNT_CODE))
                .thenReturn(Optional.of(builtIn));
        when(engineRepo.listDefinitions("READY", 500)).thenReturn(List.of(builtIn, piDef));
        // Event edited so DE_POS00001 changed from 'Yes' -> 'No' (filter now FALSE)
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("EV_00000001")))
                .thenReturn("STG00000001|{\"DE_POS00001\":\"No\"}");
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(piDefId)))
                .thenReturn("{\"expression\":\"V{event_count}\",\"filterExpression\":\"#{DE_POS00001} == 'Yes'\"}");

        final AnalyticsLiveIngester ingester = new AnalyticsLiveIngester(
                engineRepo, materializer, periods, jdbc, MAPPER);
        ingester.setWriteEpoch(epoch);
        ingester.configureCoalescing(5_000L, 200);

        final long beforeEpoch = epoch.current();
        // Rapidly enqueue 3 edits to the SAME event -> should coalesce into 1 execution
        ingester.onCommittedSourceChange(new AnalyticsSourceEvent(
                AnalyticsSourceEvent.SourceType.EVENT, "EV_00000001", 1,
                LocalDate.of(2026, 4, 10), "OU_FAC_0001", "ACTIVE"));
        ingester.onCommittedSourceChange(new AnalyticsSourceEvent(
                AnalyticsSourceEvent.SourceType.EVENT, "EV_00000001", 2,
                LocalDate.of(2026, 4, 10), "OU_FAC_0001", "ACTIVE"));
        ingester.onCommittedSourceChange(new AnalyticsSourceEvent(
                AnalyticsSourceEvent.SourceType.EVENT, "EV_00000001", 3,
                LocalDate.of(2026, 4, 10), "OU_FAC_0001", "COMPLETED"));

        assertThat(epoch.current()).isGreaterThan(beforeEpoch);
        assertThat(ingester.stats().coalescedCount()).isEqualTo(2L);

        final int drained = ingester.flushNow();
        assertThat(drained).isEqualTo(1);
        // Because filter evaluated to FALSE, prior contribution MUST be retracted!
        verify(materializer, atLeastOnce()).retractSource(piDef, piDefId, 1, "EV_00000001");
        ingester.shutdown();
    }

    @Test
    void queryGovernorProtectsAnalyticsAndWriteEpochInvalidatesCacheImmediately() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);

        final AnalyticsQueryController ctrl = new AnalyticsQueryController(jdbc, bindingProvider);
        final QueryGovernor governor = new QueryGovernor(new GovernorProperties(1, 30_000L, 64_000_000L));
        final AnalyticsWriteEpoch epoch = new AnalyticsWriteEpoch();
        ctrl.setQueryGovernor(governor);
        ctrl.setWriteEpoch(epoch);

        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.aggregate_data_value")) {
                return List.of(Map.of("dx", "DE_00000001", "pe", "202604", "ou", "OU_FAC_0001", "value", 10.0));
            }
            return List.of();
        });

        // 1. First request executes SQL and caches result under epoch 1
        final ResponseEntity<Map<String, Object>> r1 = ctrl.analytics(
                principal(),
                List.of("dx:DE_00000001", "pe:202604", "ou:OU_FAC_0001"),
                null, "SUM", true, null);
        assertThat(r1.getStatusCode().value()).isEqualTo(200);
        assertThat(r1.getBody().get("height")).isEqualTo(1);

        // 2. While governor is saturated, cached response is STILL served instantly (zero DB hit!)
        final QueryToken held = governor.begin("other-user");
        try {
            final ResponseEntity<Map<String, Object>> rCached = ctrl.analytics(
                    principal(),
                    List.of("dx:DE_00000001", "pe:202604", "ou:OU_FAC_0001"),
                    null, "SUM", true, null);
            assertThat(rCached.getStatusCode().value()).isEqualTo(200);

            // 3. New capture bumps write epoch -> cache invalidated -> governor rejects with 503 while saturated
            epoch.bumpAggregate();
            final ResponseEntity<Map<String, Object>> r503 = ctrl.analytics(
                    principal(),
                    List.of("dx:DE_00000001", "pe:202604", "ou:OU_FAC_0001"),
                    null, "SUM", true, null);
            assertThat(r503.getStatusCode().value()).isEqualTo(503);
        } finally {
            governor.complete(held);
        }

        // 4. Once governor slot frees up, fresh data under new epoch is served immediately
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.aggregate_data_value")) {
                return List.of(Map.of("dx", "DE_00000001", "pe", "202604", "ou", "OU_FAC_0001", "value", 25.0));
            }
            return List.of();
        });
        final ResponseEntity<Map<String, Object>> rFresh = ctrl.analytics(
                principal(),
                List.of("dx:DE_00000001", "pe:202604", "ou:OU_FAC_0001"),
                null, "SUM", true, null);
        assertThat(rFresh.getStatusCode().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        final List<List<Object>> rows = (List<List<Object>>) rFresh.getBody().get("rows");
        assertThat(rows.get(0).get(3)).isEqualTo("25");
    }

    @Test
    void analyticsQueryRollsUpMonthlyMaterializedCellsToQuarterlyAndYearly() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        final AnalyticsQueryController ctrl = new AnalyticsQueryController(jdbc, bindingProvider);

        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.analytics_cell")) {
                return List.of(
                        Map.of("dx", "PI_AVG_0001", "def_agg", "AVERAGE",
                                "pe", "202601", "ou", "OU_FAC_0001",
                                "cnt", 2L, "sm", 20.0, "val", 10.0),
                        Map.of("dx", "PI_AVG_0001", "def_agg", "AVERAGE",
                                "pe", "202602", "ou", "OU_FAC_0001",
                                "cnt", 3L, "sm", 80.0, "val", 26.67));
            }
            return List.of();
        });

        final ResponseEntity<Map<String, Object>> res = ctrl.analytics(
                principal(),
                List.of("dx:PI_AVG_0001", "pe:2026Q1", "ou:OU_FAC_0001"),
                null, "SUM", true, null);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        final List<List<Object>> rows = (List<List<Object>>) res.getBody().get("rows");
        assertThat(rows).hasSize(1);
        // Weighted average = (20 + 80) / (2 + 3) = 20 (NOT simple avg of 10 and 26.67!)
        assertThat(rows.get(0)).containsExactly("PI_AVG_0001", "2026Q1", "OU_FAC_0001", "20");
    }

    @Test
    void localEvaluatorComputesDistinctTeiCountProgramIndicatorWithoutDoubleCounting() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final LocalAnalyticsEvaluator evaluator = new LocalAnalyticsEvaluator(jdbc);

        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("resource = 'programIndicators'")) {
                return List.of(Map.of(
                        "dhis2_uid", "PI_TEI_0001",
                        "payload", """
                                {
                                  "id": "PI_TEI_0001",
                                  "program": {"id": "PROG0000001"},
                                  "analyticsType": "EVENT",
                                  "aggregationType": "COUNT",
                                  "expression": "V{tei_count}",
                                  "filter": "#{DE_RES00001} == 'Pos'",
                                  "decimals": 0
                                }
                                """));
            }
            return List.of();
        });

        // 3 events in April 2026: TEI_A visited twice (both Pos), TEI_B visited once (Pos) -> distinct TEIs = 2
        org.mockito.Mockito.doAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("FROM der.edge_tracker_event")) {
                final RowCallbackHandler cb = inv.getArgument(1);
                final java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                // Event 1 (TEI_A)
                when(rs.getString("event_uid")).thenReturn("EV1", "EV2", "EV3");
                when(rs.getString("program_stage_uid")).thenReturn("STG1");
                when(rs.getString("org_unit_uid")).thenReturn("OU_FAC_0001");
                when(rs.getDate("occurred_date")).thenReturn(java.sql.Date.valueOf("2026-04-05"));
                when(rs.getString("status")).thenReturn("COMPLETED");
                when(rs.getString("enrollment_uid")).thenReturn("EN1", "EN1", "EN2");
                when(rs.getString("tei_uid")).thenReturn("TEI_A", "TEI_A", "TEI_B");
                when(rs.getString("dv")).thenReturn("{\"DE_RES00001\":\"Pos\"}");
                when(rs.getString("attrs")).thenReturn("{}");
                cb.processRow(rs);
                cb.processRow(rs);
                cb.processRow(rs);
            }
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));

        final List<List<Object>> rows = new java.util.ArrayList<>();
        evaluator.appendProgramIndicatorRows(
                rows,
                List.of("dx", "pe", "ou"),
                List.of("PI_TEI_0001"),
                Set.of(),
                List.of("202604"),
                List.of("OU_FAC_0001"),
                Map.of(),
                false);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsExactly("PI_TEI_0001", "202604", "OU_FAC_0001", "2");
    }

    @Test
    void eventAnalyticsAggregateSupportsValueSumAndGovernor() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final EventAnalyticsController ctrl = new EventAnalyticsController(jdbc);
        final QueryGovernor governor = new QueryGovernor(new GovernorProperties(1, 30_000L, 64_000_000L));
        ctrl.setQueryGovernor(governor);

        org.mockito.Mockito.doAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("FROM der.edge_tracker_event")) {
                final RowCallbackHandler cb = inv.getArgument(1);
                final java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                when(rs.getString("event_uid")).thenReturn("EV1", "EV2");
                when(rs.getString("program_stage_uid")).thenReturn("STG1");
                when(rs.getString("org_unit_uid")).thenReturn("OU_FAC_0001");
                when(rs.getDate("occurred_date")).thenReturn(java.sql.Date.valueOf("2026-04-12"));
                when(rs.getString("status")).thenReturn("COMPLETED");
                when(rs.getString("dv")).thenReturn("{\"DE_DOSE\": \"10\"}", "{\"DE_DOSE\": \"25\"}");
                cb.processRow(rs);
                cb.processRow(rs);
            }
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));

        final ResponseEntity<Map<String, Object>> res = ctrl.eventsAggregate(
                principal(), "PROG0000001",
                List.of("pe:202604", "ou:OU_FAC_0001"),
                null, null, null, null, "DE_DOSE", "SUM");

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        final List<List<Object>> rows = (List<List<Object>>) res.getBody().get("rows");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsExactly("202604", "OU_FAC_0001", "35");

        // Verify governor saturation returns 503
        final QueryToken held = governor.begin("busy-user");
        try {
            final ResponseEntity<Map<String, Object>> r503 = ctrl.eventsAggregate(
                    principal(), "PROG0000001",
                    List.of("pe:202604", "ou:OU_FAC_0001"),
                    null, null, null, null, "DE_DOSE", "SUM");
            assertThat(r503.getStatusCode().value()).isEqualTo(503);
        } finally {
            governor.complete(held);
        }
    }
}
