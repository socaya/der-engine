package ug.ac.mak.der.network;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Builds the ICE-server list returned by
 * {@link IceServerConfigController}. Supports three deployment modes:
 *
 * <ol>
 *   <li><b>STUN only</b> (default, dev) -- Google's public STUN so
 *       flat-LAN peers reach each other via host + srflx candidates.</li>
 *
 *   <li><b>TURN with long-term credentials</b> -- static {@code username}
 *       + {@code credential} returned to every client. Suited to
 *       trusted pilot deployments where the operator rotates the
 *       credential out-of-band.</li>
 *
 *   <li><b>TURN-REST (short-lived HMAC credentials)</b> -- the
 *       {@code coturn use-auth-secret} flow. The server generates a
 *       per-call ephemeral username of the form {@code
 *       <expiry>:<deviceId>} and derives {@code credential =
 *       base64(HMAC-SHA1(secret, username))}. Expires after
 *       {@code der.webrtc.turn.ttl-seconds} (default 3600). Preferred
 *       for pilots where credentials shouldn't live forever.</li>
 * </ol>
 *
 * <p>Switches between (2) and (3) by whether {@code
 * der.webrtc.turn.rest-secret} or {@code der.webrtc.turn.credential}
 * is set. If both are set, TURN-REST wins (it's safer).</p>
 */
@Component
public class IceServerConfig {

    private final List<String> stunUrls;
    private final List<String> turnUrls;
    private final String turnUsername;
    private final String turnCredential;
    private final String turnRestSecret;
    private final long turnTtlSeconds;
    private final Clock clock;

    public IceServerConfig(
            @Value("${der.webrtc.stun.urls:stun:stun.l.google.com:19302}")
            final String stunUrlsCsv,
            @Value("${der.webrtc.turn.urls:}") final String turnUrlsCsv,
            @Value("${der.webrtc.turn.username:}") final String turnUsername,
            @Value("${der.webrtc.turn.credential:}") final String turnCredential,
            @Value("${der.webrtc.turn.rest-secret:}") final String turnRestSecret,
            @Value("${der.webrtc.turn.ttl-seconds:3600}") final long turnTtlSeconds,
            final Clock clock) {
        this.stunUrls = split(stunUrlsCsv);
        this.turnUrls = split(turnUrlsCsv);
        this.turnUsername = nullIfBlank(turnUsername);
        this.turnCredential = nullIfBlank(turnCredential);
        this.turnRestSecret = nullIfBlank(turnRestSecret);
        this.turnTtlSeconds = Math.max(60, turnTtlSeconds);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Build the ICE-server list for a specific device. The deviceId is
     * only used in TURN-REST mode (baked into the ephemeral username
     * so coturn's logs show which device opened the relay session).
     */
    public List<Map<String, Object>> iceServersFor(final String deviceId) {
        final List<Map<String, Object>> out = new ArrayList<>();
        if (!stunUrls.isEmpty()) {
            final Map<String, Object> stun = new LinkedHashMap<>();
            stun.put("urls", stunUrls);
            out.add(stun);
        }
        if (!turnUrls.isEmpty()) {
            final Map<String, Object> turn = new LinkedHashMap<>();
            turn.put("urls", turnUrls);
            if (turnRestSecret != null) {
                final long expiry = clock.instant().plus(Duration.ofSeconds(turnTtlSeconds)).getEpochSecond();
                final String username = expiry + ":" + (deviceId == null ? "unknown" : deviceId);
                turn.put("username", username);
                turn.put("credential", hmacSha1Base64(turnRestSecret, username));
                turn.put("ttlSeconds", turnTtlSeconds);
            } else if (turnUsername != null && turnCredential != null) {
                turn.put("username", turnUsername);
                turn.put("credential", turnCredential);
            }
            out.add(turn);
        }
        return Collections.unmodifiableList(out);
    }

    public boolean hasTurn() {
        return !turnUrls.isEmpty();
    }

    public boolean isTurnRest() {
        return turnRestSecret != null && !turnUrls.isEmpty();
    }

    private static List<String> split(final String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String nullIfBlank(final String s) {
        return (s == null || s.isBlank()) ? null : s;
    }

    private static String hmacSha1Base64(final String secret, final String data) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return java.util.Base64.getEncoder().encodeToString(
                    mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("TURN-REST credential derivation failed", ex);
        }
    }
}
