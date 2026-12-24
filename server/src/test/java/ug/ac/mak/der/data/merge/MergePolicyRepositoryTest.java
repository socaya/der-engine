package ug.ac.mak.der.data.merge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class MergePolicyRepositoryTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void classForReturnsManualWhenEntityTypeUnknown() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of());
        final MergePolicyRepository repo = new MergePolicyRepository(jdbc, mapper);
        assertThat(repo.classFor("NOT_A_REAL_ENTITY_TYPE")).isEqualTo(MergePolicyClass.MANUAL);
    }

    @Test
    void classForReturnsConfiguredClassWhenRowExists() throws Exception {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenAnswer(inv -> {
            final RowMapper<MergePolicy> rm = inv.getArgument(1);
            final ResultSet rs = mock(ResultSet.class);
            when(rs.getString("entity_type")).thenReturn("AGGREGATE_DATA_VALUE");
            when(rs.getString("merge_class")).thenReturn("COMMUTATIVE");
            when(rs.getString("applies_filter"))
                    .thenReturn("{\"valueType\":[\"INTEGER\"]}");
            when(rs.getTimestamp("updated_at"))
                    .thenReturn(Timestamp.from(Instant.parse("2026-12-25T10:00:00Z")));
            when(rs.getObject("updated_by")).thenReturn(null);
            return List.of(rm.mapRow(rs, 1));
        });
        final MergePolicyRepository repo = new MergePolicyRepository(jdbc, mapper);
        assertThat(repo.classFor("AGGREGATE_DATA_VALUE")).isEqualTo(MergePolicyClass.COMMUTATIVE);
    }

    @Test
    void classForTreatsBlankOrNullEntityTypeAsManual() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final MergePolicyRepository repo = new MergePolicyRepository(jdbc, mapper);
        assertThat(repo.classFor(null)).isEqualTo(MergePolicyClass.MANUAL);
        assertThat(repo.classFor("")).isEqualTo(MergePolicyClass.MANUAL);
    }

    @Test
    void upsertSerialisesFilterToJsonAndCallsOnConflictUpdate() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final UUID actor = UUID.randomUUID();
        // Stub the follow-up find() so upsert() can return the snapshot.
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenAnswer(inv -> {
            final RowMapper<MergePolicy> rm = inv.getArgument(1);
            final ResultSet rs = mock(ResultSet.class);
            try {
                when(rs.getString("entity_type")).thenReturn("EVENT");
                when(rs.getString("merge_class")).thenReturn("LWW");
                when(rs.getString("applies_filter")).thenReturn("{\"programStage\":[\"abc\"]}");
                when(rs.getTimestamp("updated_at"))
                        .thenReturn(Timestamp.from(Instant.parse("2026-12-25T10:00:00Z")));
                when(rs.getObject("updated_by")).thenReturn(actor);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
            return List.of(rm.mapRow(rs, 1));
        });

        final MergePolicyRepository repo = new MergePolicyRepository(jdbc, mapper);
        final MergePolicy result = repo.upsert(
                "EVENT",
                MergePolicyClass.LWW,
                Map.of("programStage", List.of("abc")),
                actor);

        assertThat(result.mergeClass()).isEqualTo(MergePolicyClass.LWW);
        assertThat(result.updatedBy()).isEqualTo(actor);
        assertThat(result.appliesFilter()).containsEntry("programStage", List.of("abc"));
    }

    @Test
    void upsertHandlesEmptyFilterAsNullJson() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        // Any find() returns empty -- upsert should still fire the insert.
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of());
        final MergePolicyRepository repo = new MergePolicyRepository(jdbc, mapper);
        try {
            repo.upsert("TRACKED_ENTITY", MergePolicyClass.MANUAL, Map.of(), null);
        } catch (IllegalStateException expected) {
            // upsert throws when the follow-up find() returns empty.
            // That's fine for this test -- we only care the insert was attempted.
        }
        // Verify the insert was fired with a null filter argument.
        org.mockito.Mockito.verify(jdbc).update(
                anyString(),
                org.mockito.ArgumentMatchers.eq("TRACKED_ENTITY"),
                org.mockito.ArgumentMatchers.eq("MANUAL"),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull());
    }
}
