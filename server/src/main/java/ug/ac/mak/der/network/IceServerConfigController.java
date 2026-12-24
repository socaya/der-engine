package ug.ac.mak.der.network;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes the WebRTC ICE-server list (STUN + TURN) to authenticated
 * DER clients. Returned shape matches the
 * {@code RTCPeerConnection({iceServers})} constructor input directly
 * so PWA + Android can pass it through untouched.
 *
 * <p>Response body:</p>
 * <pre>{@code
 * {
 *   "iceServers": [
 *     { "urls": ["stun:stun.l.google.com:19302"] },
 *     { "urls": ["turn:der.example.org:3478?transport=udp",
 *                 "turn:der.example.org:3478?transport=tcp"],
 *       "username":   "1734981234:device-abc123",
 *       "credential": "aGFzaC1iYXNlNjQ=",
 *       "ttlSeconds": 3600 }
 *   ],
 *   "hasTurn": true,
 *   "turnMode": "rest"
 * }
 * }</pre>
 */
@RestController
@RequestMapping(path = "/edge-api/v1/webrtc",
                 produces = MediaType.APPLICATION_JSON_VALUE)
public class IceServerConfigController {

    private final IceServerConfig config;

    public IceServerConfigController(final IceServerConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    @GetMapping("/ice-servers")
    public ResponseEntity<Map<String, Object>> iceServers(final HttpServletRequest http) {
        final String deviceId = http.getHeader("X-DER-Device-Id");
        final List<Map<String, Object>> servers = config.iceServersFor(deviceId);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("iceServers", servers);
        body.put("hasTurn", config.hasTurn());
        body.put("turnMode",
                config.isTurnRest() ? "rest"
                        : config.hasTurn() ? "long-term"
                        : "none");
        return ResponseEntity.ok(body);
    }
}
