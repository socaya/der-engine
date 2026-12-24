package ug.ac.mak.der.network;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Verifies the three deployment modes for the ICE-server config:
 *  STUN-only, TURN with long-term credentials, and TURN-REST. */
class IceServerConfigTest {

    private static final Clock FIXED = Clock.fixed(
            Instant.parse("2026-12-24T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void stunOnlyModeByDefault() {
        final IceServerConfig cfg = new IceServerConfig(
                "stun:stun.l.google.com:19302",
                "", "", "", "",
                3600, FIXED);
        final List<Map<String, Object>> servers = cfg.iceServersFor("dev-1");
        assertThat(servers).hasSize(1);
        assertThat(((List<?>) servers.get(0).get("urls")).toString())
                .contains("stun:stun.l.google.com:19302");
        assertThat(servers.get(0)).doesNotContainKey("username");
        assertThat(cfg.hasTurn()).isFalse();
        assertThat(cfg.isTurnRest()).isFalse();
    }

    @Test
    void longTermTurnCredentialsAreReturnedUnmodified() {
        final IceServerConfig cfg = new IceServerConfig(
                "stun:stun.l.google.com:19302",
                "turn:der.example.org:3478?transport=udp,turn:der.example.org:3478?transport=tcp",
                "pilot-user", "static-cred", "",
                3600, FIXED);
        final List<Map<String, Object>> servers = cfg.iceServersFor("dev-1");
        assertThat(servers).hasSize(2);
        final Map<String, Object> turn = servers.get(1);
        assertThat(turn.get("username")).isEqualTo("pilot-user");
        assertThat(turn.get("credential")).isEqualTo("static-cred");
        assertThat(cfg.hasTurn()).isTrue();
        assertThat(cfg.isTurnRest()).isFalse();
    }

    @Test
    void turnRestGeneratesTimeBoundHmacCredential() {
        final IceServerConfig cfg = new IceServerConfig(
                "stun:stun.l.google.com:19302",
                "turn:der.example.org:3478?transport=udp",
                "", "",
                "rest-secret-32-chars-xxxxxxxxxxxxxxxx",
                1800, FIXED);
        final Map<String, Object> turn = cfg.iceServersFor("device-abc").get(1);
        final String username = (String) turn.get("username");
        // Expiry baked into username is now + ttl (fixed clock = 2026-12-24T12:00Z)
        // Unix epoch of 2026-12-24T12:30Z = 1798546800
        assertThat(username).startsWith("1798115400:device-abc");
        assertThat(turn).containsKey("credential");
        assertThat((String) turn.get("credential")).isNotEmpty();
        assertThat(turn.get("ttlSeconds")).isEqualTo(1800L);
        assertThat(cfg.isTurnRest()).isTrue();
    }

    @Test
    void turnRestWinsOverStaticCredentialsWhenBothProvided() {
        final IceServerConfig cfg = new IceServerConfig(
                "stun:stun.l.google.com:19302",
                "turn:der.example.org:3478",
                "legacy", "legacy-pass",
                "rest-secret-32-chars-xxxxxxxxxxxxxxxx",
                3600, FIXED);
        final Map<String, Object> turn = cfg.iceServersFor("dev-x").get(1);
        assertThat((String) turn.get("username")).contains(":dev-x");
        assertThat(turn.get("ttlSeconds")).isEqualTo(3600L);
        assertThat(cfg.isTurnRest()).isTrue();
    }

    @Test
    void ttlFlooredToSixtySecondsMinimum() {
        final IceServerConfig cfg = new IceServerConfig(
                "", "turn:der.example.org:3478", "", "",
                "rest-secret-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
                1, FIXED);
        final Map<String, Object> turn = cfg.iceServersFor("x").get(0);
        assertThat(turn.get("ttlSeconds")).isEqualTo(60L);
    }

    @Test
    void emptyStunCsvOmitsStunEntryEntirely() {
        final IceServerConfig cfg = new IceServerConfig(
                "", "", "", "", "",
                3600, FIXED);
        assertThat(cfg.iceServersFor("dev")).isEmpty();
    }
}
