package ug.ac.mak.der.network.peer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** Post-Phase-6 P2P hardening -- unit tests for the revoked-device repo. */
class RevokedDeviceRepositoryTest {

    @Test
    void revokeIssuesInsertAndReturnsTrueWhenRowAdded() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any())).thenReturn(1);
        final RevokedDeviceRepository r = new RevokedDeviceRepository(jdbc);
        assertThat(r.revoke("device-X", null, "lost")).isTrue();
    }

    @Test
    void revokeReturnsFalseOnDuplicateInsert() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any())).thenReturn(0);
        final RevokedDeviceRepository r = new RevokedDeviceRepository(jdbc);
        assertThat(r.revoke("device-X", null, null)).isFalse();
    }

    @Test
    void revokeShortCircuitsOnNullOrBlankDeviceId() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final RevokedDeviceRepository r = new RevokedDeviceRepository(jdbc);
        assertThat(r.revoke(null, null, null)).isFalse();
        assertThat(r.revoke("", null, null)).isFalse();
    }

    @Test
    void isRevokedTrueWhenRowCountGreaterThanZero() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.<Class<Integer>>any(), any(Object.class)))
                .thenReturn(1);
        final RevokedDeviceRepository r = new RevokedDeviceRepository(jdbc);
        assertThat(r.isRevoked("device-X")).isTrue();
    }

    @Test
    void isRevokedFalseOnBlankDeviceId() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final RevokedDeviceRepository r = new RevokedDeviceRepository(jdbc);
        assertThat(r.isRevoked("")).isFalse();
        assertThat(r.isRevoked(null)).isFalse();
    }

    @Test
    void unrevokeReturnsTrueWhenRowRemoved() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), anyString())).thenReturn(1);
        final RevokedDeviceRepository r = new RevokedDeviceRepository(jdbc);
        assertThat(r.unrevoke("device-X")).isTrue();
    }

}
