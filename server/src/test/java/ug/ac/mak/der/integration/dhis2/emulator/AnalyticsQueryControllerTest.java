package ug.ac.mak.der.integration.dhis2.emulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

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
}
