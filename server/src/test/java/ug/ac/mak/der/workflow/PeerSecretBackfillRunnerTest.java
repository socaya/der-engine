package ug.ac.mak.der.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Post-Phase-6 P2P hardening -- one-shot backfill re-encrypts legacy
 *  plaintext {@code workflow_peer.auth_password} rows and skips the
 *  ones already prefixed with {@code ENC:}. */
class PeerSecretBackfillRunnerTest {

    @Test
    void rewrapsPlaintextRowAndUpdatesInPlace() {
        final UUID peerId = UUID.randomUUID();
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
            final RowMapper<Map.Entry<UUID, String>> rm = inv.getArgument(1);
            // Simulate one row: (peerId, "plaintext-password")
            final java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
            when(rs.getObject(1)).thenReturn(peerId);
            when(rs.getString(2)).thenReturn("plaintext-password");
            return List.of(rm.mapRow(rs, 1));
        });
        // The backfill uses a real PeerSecretCrypto; provide a key so
        // encrypt() actually seals (prefix ENC:).
        final PeerSecretCrypto crypto = new PeerSecretCrypto("test-key-32-chars-xxxxxxxxxxxxxxxx");

        final PeerSecretBackfillRunner runner = new PeerSecretBackfillRunner(jdbc, crypto, true);
        final int rewrapped = runner.runOnce();
        assertThat(rewrapped).isEqualTo(1);
        verify(jdbc).update(
                argThat(sql -> sql.contains("UPDATE der.workflow_peer SET auth_password")),
                argThat((Object v) -> v instanceof String s && s.startsWith("ENC:")),
                any());
    }

    @Test
    void skipsWhenDisabled() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final PeerSecretCrypto crypto = new PeerSecretCrypto("");
        final PeerSecretBackfillRunner runner = new PeerSecretBackfillRunner(jdbc, crypto, false);
        runner.backfill();
        // No query, no update.
        verify(jdbc, org.mockito.Mockito.never()).query(anyString(), any(RowMapper.class));
    }
}
