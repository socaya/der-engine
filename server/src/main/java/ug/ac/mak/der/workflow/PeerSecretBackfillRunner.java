package ug.ac.mak.der.workflow;

import java.util.Objects;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Post-Phase-6 P2P hardening -- one-shot backfill that re-encrypts any
 * {@code workflow_peer.auth_password} rows that are still plaintext
 * from pre-section 2.3.42 installs. Runs once at startup, idempotent,
 * safe to re-run (encrypted rows are skipped by
 * {@link PeerSecretCrypto#isEncrypted}).
 *
 * <p>Disabled by setting {@code der.peer.backfill.enabled=false} (useful
 * for test slices that don't care about this runner).</p>
 */
@Component
public class PeerSecretBackfillRunner {

    private static final Logger LOG = LoggerFactory.getLogger(PeerSecretBackfillRunner.class);

    private final JdbcTemplate jdbc;
    private final PeerSecretCrypto crypto;
    private final boolean enabled;

    public PeerSecretBackfillRunner(final JdbcTemplate jdbc,
                                      final PeerSecretCrypto crypto,
                                      @Value("${der.peer.backfill.enabled:true}")
                                      final boolean enabled) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.crypto = Objects.requireNonNull(crypto, "crypto");
        this.enabled = enabled;
    }

    @PostConstruct
    public void backfill() {
        if (!enabled) {
            return;
        }
        try {
            final int rewrapped = runOnce();
            if (rewrapped > 0) {
                LOG.info("peer-secret backfill: re-encrypted {} legacy plaintext row(s)",
                        rewrapped);
            }
        } catch (RuntimeException ex) {
            // Schema may not exist yet during early Flyway runs, or
            // the table may be absent in sliced test contexts. Log at
            // debug, don't block startup.
            LOG.debug("peer-secret backfill skipped: {}", ex.toString());
        }
    }

    /** Scans {@code workflow_peer} for rows whose auth_password is set
     *  and NOT prefixed with the envelope marker, re-encrypts each one
     *  in place. Returns the number of rows rewrapped. Exposed as
     *  package-private for tests. */
    int runOnce() {
        final java.util.List<java.util.Map.Entry<java.util.UUID, String>> plaintext = jdbc.query(
                "SELECT peer_id, auth_password FROM der.workflow_peer "
                        + "WHERE auth_password IS NOT NULL "
                        + "  AND auth_password <> '' "
                        + "  AND NOT auth_password LIKE 'ENC:%'",
                (rs, n) -> java.util.Map.entry(
                        (java.util.UUID) rs.getObject(1),
                        rs.getString(2)));
        int rewrapped = 0;
        for (final var row : plaintext) {
            final String sealed = crypto.encrypt(row.getValue());
            if (sealed == null || !sealed.startsWith("ENC:")) {
                // Crypto disabled -- nothing we can do; stop so we
                // don't rewrite a weaker form.
                LOG.warn("peer-secret backfill: encrypt() returned a non-sealed value, "
                        + "skipping (is DER_PEER_SECRET_KEY set?)");
                break;
            }
            jdbc.update(
                    "UPDATE der.workflow_peer SET auth_password = ? WHERE peer_id = ?",
                    sealed, row.getKey());
            rewrapped++;
        }
        return rewrapped;
    }
}
