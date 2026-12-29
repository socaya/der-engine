package ug.ac.mak.der.integration.dhis2.emulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

class AnalyticsQueryControllerTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<OrgUnitBindingService> emptyProvider() {
        final ObjectProvider<OrgUnitBindingService> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }

    private static EdgeUserPrincipal principal() {
        return mock(EdgeUserPrincipal.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void groupsStrictlyByOutputAxesWhenOrgUnitIsFilterAndMergesLocalIndicators() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final List<String> capturedSql = new ArrayList<>();
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            capturedSql.add(sql);
            if (sql.contains("der.aggregate_data_value")) {
                return List.of(Map.of("dx", "de1", "pe", "202611", "value", 25.0));
            }
            if (sql.contains("der.analytics_cell")) {
                return List.of(Map.of("dx", "ind1", "pe", "202611", "value", 82.5));
            }
            return List.of();
        });

        final AnalyticsQueryController controller =
                new AnalyticsQueryController(jdbc, emptyProvider());

        final ResponseEntity<Map<String, Object>> resp = controller.analytics(
                principal(),
                List.of("dx:de1;ind1", "pe:202611"),
                List.of("ou:ou1;ou2"),
                "SUM",
                true,
                null);

        assertEquals(200, resp.getStatusCode().value());
        final String aggSql = capturedSql.stream()
                .filter(s -> s.contains("der.aggregate_data_value"))
                .findFirst().orElse("");
        assertTrue(aggSql.contains("GROUP BY dx, pe"), "expected GROUP BY dx, pe but got: " + aggSql);
        assertFalse(aggSql.contains("GROUP BY dx, pe, ou"), "filtered ou must not appear in GROUP BY");

        final List<List<Object>> rows = (List<List<Object>>) resp.getBody().get("rows");
        assertEquals(2, rows.size());
        assertEquals(List.of("de1", "202611", "25"), rows.get(0));
        assertEquals(List.of("ind1", "202611", "82.5"), rows.get(1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void supportsDataElementCategoryOptionComboDisaggregationInDx() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final List<String> capturedSql = new ArrayList<>();
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            capturedSql.add(sql);
            if (sql.contains("der.aggregate_data_value")) {
                return List.of(Map.of("dx", "de1.coc1", "pe", "202611", "ou", "ou1", "value", 12.0));
            }
            return List.of();
        });

        final AnalyticsQueryController controller =
                new AnalyticsQueryController(jdbc, emptyProvider());

        final ResponseEntity<Map<String, Object>> resp = controller.analytics(
                principal(),
                List.of("dx:de1.coc1", "pe:202611", "ou:ou1"),
                null,
                "SUM",
                true,
                null);

        assertEquals(200, resp.getStatusCode().value());
        final String aggSql = capturedSql.get(0);
        assertTrue(aggSql.contains("(data_element_uid = ? AND category_option_combo_uid = ?)"));
        final List<List<Object>> rows = (List<List<Object>>) resp.getBody().get("rows");
        assertEquals(1, rows.size());
        assertEquals(List.of("de1.coc1", "202611", "ou1", "12"), rows.get(0));
    }

    @Test
    @SuppressWarnings("unchecked")
    void metaDataItemsIncludeDimensionTypeAndItemMetadataForDataVisualizerPivotTableEngine() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.aggregate_data_value")) {
                return List.of(Map.of("dx", "de1", "pe", "202610", "value", 143.0));
            }
            return List.of();
        });
        when(jdbc.queryForList(anyString(), any(Class.class), any(Object[].class)))
                .thenReturn(List.of("facChild1"));

        final AnalyticsQueryController controller =
                new AnalyticsQueryController(jdbc, emptyProvider());

        final ResponseEntity<Map<String, Object>> resp = controller.analytics(
                principal(),
                List.of("dx:de1", "pe:202609;202610;202611"),
                List.of("ou:ouDistrict"),
                "SUM",
                false,
                false,
                false,
                true,
                "NAME",
                null);

        assertEquals(200, resp.getStatusCode().value());
        final Map<String, Object> md = (Map<String, Object>) resp.getBody().get("metaData");
        assertNotNull(md);
        final Map<String, Map<String, Object>> items =
                (Map<String, Map<String, Object>>) md.get("items");
        final Map<String, List<String>> dims =
                (Map<String, List<String>>) md.get("dimensions");

        // Dimension-level entries required by @dhis2/analytics PivotTableEngine ZT/JZe
        assertEquals("DATA_X", items.get("dx").get("dimensionType"));
        assertEquals("Data", items.get("dx").get("name"));
        assertEquals("PERIOD", items.get("pe").get("dimensionType"));
        assertEquals("Period", items.get("pe").get("name"));
        assertEquals("ORGANISATION_UNIT", items.get("ou").get("dimensionType"));
        assertEquals("Organisation unit", items.get("ou").get("name"));

        // All requested periods preserved in chronological order even when only 202610 has data
        assertEquals(List.of("202609", "202610", "202611"), dims.get("pe"));
        assertEquals("PERIOD", items.get("202610").get("dimensionItemType"));
        assertEquals("October 2026", items.get("202610").get("name"));
        assertEquals("2026-10-01T00:00:00.000", items.get("202610").get("startDate"));
        assertEquals("2026-10-31T00:00:00.000", items.get("202610").get("endDate"));

        // Item-level dx and ou metadata
        assertEquals("DATA_ELEMENT", items.get("de1").get("dimensionItemType"));
        assertEquals("NUMBER", items.get("de1").get("valueType"));
        assertEquals("SUM", items.get("de1").get("totalAggregationType"));
        assertEquals("ORGANISATION_UNIT", items.get("ouDistrict").get("dimensionItemType"));
        assertEquals(List.of("ouDistrict"), dims.get("ou"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventAnalyticsMetaDataItemsIncludeDimensionType() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final EventAnalyticsController controller = new EventAnalyticsController(jdbc);

        final ResponseEntity<Map<String, Object>> resp = controller.eventsAggregate(
                principal(),
                "prog1",
                List.of("pe:202610;202611"),
                List.of("ou:ou1"),
                null, null, null);

        assertEquals(200, resp.getStatusCode().value());
        final Map<String, Object> md = (Map<String, Object>) resp.getBody().get("metaData");
        final Map<String, Map<String, Object>> items =
                (Map<String, Map<String, Object>>) md.get("items");
        assertEquals("PERIOD", items.get("pe").get("dimensionType"));
        assertEquals("ORGANISATION_UNIT", items.get("ou").get("dimensionType"));
        assertEquals("PERIOD", items.get("202610").get("dimensionItemType"));
        assertEquals("ORGANISATION_UNIT", items.get("ou1").get("dimensionItemType"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void evaluatesMirroredIndicatorFormulaLocallyAndPopulatesIncludeNumDen() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final String indPayload = """
                {
                  "id": "indCov00001",
                  "numerator": "#{de111111111} + #{de222222222.coc11111111}",
                  "denominator": "#{de333333333}",
                  "indicatorType": {"id": "itPct000001", "factor": 100},
                  "decimals": 1
                }
                """;
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("resource = 'indicators'")) {
                return List.of(Map.of("dhis2_uid", "indCov00001", "payload", indPayload));
            }
            if (sql.contains("data_element_uid AS de") && sql.contains("der.aggregate_data_value")) {
                return List.of(
                        Map.of("de", "de111111111", "coc", "cocDefault1", "pe", "202610", "val", 30.0),
                        Map.of("de", "de222222222", "coc", "coc11111111", "pe", "202610", "val", 15.0),
                        Map.of("de", "de333333333", "coc", "cocDefault1", "pe", "202610", "val", 90.0));
            }
            return List.of();
        });

        final AnalyticsQueryController controller =
                new AnalyticsQueryController(jdbc, emptyProvider());

        final ResponseEntity<Map<String, Object>> resp = controller.analytics(
                principal(),
                List.of("dx:indCov00001", "pe:202610"),
                List.of("ou:ou1"),
                "SUM",
                false, false, false, true, true, "NAME", null);

        assertEquals(200, resp.getStatusCode().value());
        final List<Map<String, Object>> headers =
                (List<Map<String, Object>>) resp.getBody().get("headers");
        final List<String> headerNames = headers.stream().map(h -> String.valueOf(h.get("name"))).toList();
        assertEquals(List.of("dx", "pe", "value", "numerator", "denominator", "factor", "multiplier", "divisor"),
                headerNames);
        assertEquals(8, resp.getBody().get("width"));

        final List<List<Object>> rows = (List<List<Object>>) resp.getBody().get("rows");
        assertEquals(1, rows.size());
        assertEquals(List.of("indCov00001", "202610", "50", "45", "90", "100", "100", "1"), rows.get(0));
    }

    @Test
    void indicatorExpressionEvaluatorHandlesConstantsThreePartRefsAndZeroDenominator() {
        final Map<String, Double> vals = Map.of(
                "de111111111", 20.0,
                "de222222222.coc11111111", 5.0);
        final Map<String, Double> consts = Map.of("const111111", 2.0);
        final Double r = LocalAnalyticsEvaluator.evaluateIndicatorExpression(
                "(#{de111111111.*} + #{de222222222.coc11111111.aoc11111111}) * C{const111111}",
                vals, consts);
        assertEquals(50.0, r);
        assertNull(LocalAnalyticsEvaluator.evaluateIndicatorExpression("10 / 0", vals, consts));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aggregatesProgramDataElementsInStandardAnalyticsEndpoint() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Class.class), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.metadata_program")) {
                return List.of("prog1111111");
            }
            return List.of();
        });
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.event_data_value")) {
                return List.of(
                        Map.of("eid", "ev1", "org_unit_uid", "ou1", "occurred_at", "2026-10-05T08:00:00Z",
                                "value_text", "12"),
                        Map.of("eid", "ev2", "org_unit_uid", "ou1", "occurred_at", "2026-10-20T09:00:00Z",
                                "value_text", "8"),
                        Map.of("eid", "ev3", "org_unit_uid", "ou1", "occurred_at", "2026-11-02T10:00:00Z",
                                "value_text", "5"));
            }
            return List.of();
        });

        final AnalyticsQueryController controller =
                new AnalyticsQueryController(jdbc, emptyProvider());

        final ResponseEntity<Map<String, Object>> resp = controller.analytics(
                principal(),
                List.of("dx:prog1111111.evDe1111111", "pe:202610;202611"),
                List.of("ou:ou1"),
                "SUM",
                false, false, false, true, false, "NAME", null);

        assertEquals(200, resp.getStatusCode().value());
        final List<List<Object>> rows = (List<List<Object>>) resp.getBody().get("rows");
        assertEquals(2, rows.size());
        assertEquals(List.of("prog1111111.evDe1111111", "202610", "20"), rows.get(0));
        assertEquals(List.of("prog1111111.evDe1111111", "202611", "5"), rows.get(1));

        final Map<String, Object> md = (Map<String, Object>) resp.getBody().get("metaData");
        final Map<String, Map<String, Object>> items = (Map<String, Map<String, Object>>) md.get("items");
        assertEquals("PROGRAM_DATA_ELEMENT",
                items.get("prog1111111.evDe1111111").get("dimensionItemType"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void slicesAndGroupsByCustomCategoryDimensionLocally() throws Exception {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final String catPayload = """
                {
                  "id": "catSex00001",
                  "categoryOptions": [{"id": "coMale00001"}, {"id": "coFem000001"}]
                }
                """;
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.metadata_catalog_item") && sql.contains("'categories'")) {
                return List.of(Map.of(
                        "resource", "categories",
                        "display_name", "Sex",
                        "payload", catPayload));
            }
            if (sql.contains("der.aggregate_data_value")) {
                return List.of(
                        Map.of("dx", "de1", "pe", "202610", "_c_coc", "cocM1", "value", 10.0, "cnt", 1L),
                        Map.of("dx", "de1", "pe", "202610", "_c_coc", "cocM2", "value", 7.0, "cnt", 1L),
                        Map.of("dx", "de1", "pe", "202610", "_c_coc", "cocF1", "value", 14.0, "cnt", 1L));
            }
            return List.of();
        });
        doAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            final RowCallbackHandler handler = inv.getArgument(1, RowCallbackHandler.class);
            if (sql.contains("der.metadata_category_option_combo")) {
                final List<String[]> cocRows = List.of(
                        new String[] {"cocM1", "{\"categoryOptions\":[{\"id\":\"coMale00001\"}]}"},
                        new String[] {"cocM2", "{\"categoryOptions\":[{\"id\":\"coMale00001\"}]}"},
                        new String[] {"cocF1", "{\"categoryOptions\":[{\"id\":\"coFem000001\"}]}"});
                for (final String[] r : cocRows) {
                    final ResultSet rs = mock(ResultSet.class);
                    when(rs.getString("dhis2_uid")).thenReturn(r[0]);
                    when(rs.getString("payload")).thenReturn(r[1]);
                    handler.processRow(rs);
                }
            }
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class));

        final AnalyticsQueryController controller =
                new AnalyticsQueryController(jdbc, emptyProvider());

        final ResponseEntity<Map<String, Object>> resp = controller.analytics(
                principal(),
                List.of("dx:de1", "pe:202610", "catSex00001:coMale00001;coFem000001"),
                List.of("ou:ou1"),
                "SUM",
                false, false, false, true, false, "NAME", null);

        assertEquals(200, resp.getStatusCode().value());
        final List<List<Object>> rows = (List<List<Object>>) resp.getBody().get("rows");
        assertEquals(2, rows.size());
        assertEquals(List.of("de1", "202610", "coMale00001", "17"), rows.get(0));
        assertEquals(List.of("de1", "202610", "coFem000001", "14"), rows.get(1));

        final Map<String, Object> md = (Map<String, Object>) resp.getBody().get("metaData");
        final Map<String, Map<String, Object>> items = (Map<String, Map<String, Object>>) md.get("items");
        assertEquals("CATEGORY", items.get("catSex00001").get("dimensionType"));
        assertEquals("Sex", items.get("catSex00001").get("name"));
        assertEquals("CATEGORY_OPTION", items.get("coMale00001").get("dimensionItemType"));
        assertEquals("CATEGORY_OPTION", items.get("coFem000001").get("dimensionItemType"));
    }
}
