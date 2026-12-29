package ug.ac.mak.der.management.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class ActivityServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void mergesMultipleSourcesSortedNewestFirst() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final UUID uid = UUID.randomUUID();
        when(jdbc.query(anyString(), any(RowMapper.class), eq(uid), eq(10))).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.security_audit")) {
                return List.of(new ActivityService.ActivityEntry(1L, "SIGN_IN_SUCCESS", "SUCCESS",
                        NOW.minusSeconds(60)));
            }
            if (sql.contains("der.operation_journal")) {
                return List.of(new ActivityService.ActivityEntry(
                        "journal:op-1", 0L, "JOURNAL", "Data capture",
                        "AGGREGATE_DATA_VALUE_SUBMITTED", "Aggregate data submitted",
                        "BCG doses · Period 202611 · Value 15", "de1:202611:ou1",
                        "SYNCED", NOW, Map.of("entityType", "AGGREGATE_DATA_VALUE")));
            }
            return List.of();
        });

        final List<ActivityService.ActivityEntry> result = new ActivityService(jdbc).recentForUser(uid, 10);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).source()).isEqualTo("JOURNAL");
        assertThat(result.get(0).title()).isEqualTo("Aggregate data submitted");
        assertThat(result.get(1).source()).isEqualTo("AUDIT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void capsLimitTo100() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of());
        new ActivityService(jdbc).recentForUser(UUID.randomUUID(), 10_000);
        final ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(jdbc, org.mockito.Mockito.atLeastOnce())
                .query(anyString(), any(RowMapper.class), any(), limit.capture());
        assertThat(limit.getValue()).isEqualTo(100);
    }

    @Test
    @SuppressWarnings("unchecked")
    void floorsLimitAt1() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of());
        new ActivityService(jdbc).recentForUser(UUID.randomUUID(), 0);
        final ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(jdbc, org.mockito.Mockito.atLeastOnce())
                .query(anyString(), any(RowMapper.class), any(), limit.capture());
        assertThat(limit.getValue()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rowMapperReadsAuditDetailAndClientInfo() throws Exception {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("audit_id")).thenReturn(42L);
        when(rs.getString("event_type")).thenReturn("WORKFLOW_APP_LAUNCHED");
        when(rs.getString("outcome")).thenReturn("SUCCESS");
        when(rs.getTimestamp("observed_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getString("client_ip")).thenReturn("192.168.50.12");
        when(rs.getString("user_agent")).thenReturn("Mozilla/5.0 Chrome/120.0");
        when(rs.getString("detail")).thenReturn("{\"appKey\":\"data-visualizer\"}");
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenAnswer(inv -> {
            final String sql = inv.getArgument(0, String.class);
            if (sql.contains("der.security_audit")) {
                return List.of(((RowMapper<?>) inv.getArgument(1)).mapRow(rs, 1));
            }
            return List.of();
        });

        final List<ActivityService.ActivityEntry> result = new ActivityService(jdbc)
                .recentForUser(UUID.randomUUID(), 20);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).id()).isEqualTo("audit:42");
        assertThat(result.get(0).category()).isEqualTo("Apps");
        assertThat(result.get(0).summary()).contains("App: data-visualizer").contains("192.168.50.12");
        assertThat(result.get(0).details()).containsEntry("appKey", "data-visualizer");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findDetailByPrefixedJournalId() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final UUID uid = UUID.randomUUID();
        final UUID opId = UUID.randomUUID();
        final ActivityService.ActivityEntry entry = new ActivityService.ActivityEntry(
                "journal:" + opId, 0L, "JOURNAL", "Data capture",
                "EVENT_SUBMITTED", "Event captured", "ANC Visit", "ev1",
                "PENDING", NOW, Map.of("operationId", opId.toString()));
        when(jdbc.query(anyString(), any(RowMapper.class), eq(opId), eq(uid)))
                .thenReturn(List.of(entry));

        final Optional<ActivityService.ActivityEntry> found =
                new ActivityService(jdbc).findDetailForUser(uid, false, "journal:" + opId);
        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo("journal:" + opId);
    }

    @Test
    void entryRejectsNullFields() {
        assertThatThrownBy(() -> new ActivityService.ActivityEntry(1L, null, "S", NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ActivityService.ActivityEntry(1L, "T", null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ActivityService.ActivityEntry(1L, "T", "S", null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
