package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.management.system.BuildInfoProvider;
import ug.ac.mak.der.integration.dhis2.Dhis2Properties;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityUnavailableException;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DER's emulation of {@code GET /api/system/info}. Shape-compatible with
 * DHIS2 2.44 so {@code @dhis2/app-runtime}'s Data Engine accepts DER as the
 * backend without changes.
 *
 * <p>Deliberately returns DER's identity rather than impersonating central:
 * {@code systemId} is DER's build commit, {@code systemName} is "DER …". The
 * {@code version} field carries the pinned central version so client code
 * that gates on DHIS2 version strings behaves correctly.</p>
 */
/*
 * {@code /api/system/info} (slash) is DHIS2 2.4x's canonical path.
 * Older DHIS2 custom apps (and the HeaderBar in {@code @dhis2/ui})
 * still read the pre-2.4 alias {@code /api/systemInfo} (no slash).
 * Both routes are mapped to the same handler so embedded apps
 * don't crash with {@code undefined - <appKey>} titles or
 * {@code Cannot read properties of undefined (reading 'map')}
 * from iterating over an unresolved systemInfo payload.
 */
@RestController
@RequestMapping(path = { "/api/system/info", "/api/systemInfo" },
        produces = MediaType.APPLICATION_JSON_VALUE)
public class SystemInfoController {

    private final BuildInfoProvider build;
    private final Dhis2Properties props;
    private final Dhis2CompatibilityEngine engine;
    private final Clock clock;

    public SystemInfoController(final BuildInfoProvider build,
                                 final Dhis2Properties props,
                                 final Dhis2CompatibilityEngine engine,
                                 final Clock clock) {
        this.build = build;
        this.props = props;
        this.engine = engine;
        this.clock = clock;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> info(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final var info = build.buildInfo();
        final Map<String, Object> body = new LinkedHashMap<>();
        String observedVersion = props.compatibility().pinnedVersion();
        try {
            observedVersion = engine.current().centralVersion();
        } catch (Dhis2CompatibilityUnavailableException ignored) {
            // Engine not initialised yet; fall back to the configured
            // pinned value. The compat admin endpoint reports the real
            // state to operators.
        }
        final Instant now = Instant.now(clock);
        final java.time.ZoneId tz = clock.getZone();
        // Browser Intl.DateTimeFormat rejects "Z" (ZoneOffset.UTC.getId());
        // emit canonical IANA "UTC" so DHIS2 Capture/DV time-offset math works.
        final String tzId = "Z".equals(tz.getId()) ? "UTC" : tz.getId();
        body.put("version", observedVersion);
        body.put("revision", info.commit());
        body.put("buildTime", info.buildTime().toString());
        body.put("serverDate", now.toString());
        body.put("serverTimeZoneId", tzId);
        body.put("serverTimeZoneDisplayName",
                tz.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH));
        // Required by @dhis2/app-runtime, @dhis2/multi-calendar-dates, Capture,
        // Aggregate Data Entry, Data Visualizer, Maps, Line Listing, Reports.
        body.put("calendar", "iso8601");
        body.put("dateFormat", "yyyy-MM-dd");
        body.put("systemId", info.commit());
        body.put("systemName", "DER Edge Runtime " + info.release());
        body.put("instanceBaseUrl", "/");
        body.put("contextPath", "");
        body.put("systemMetadataVersion", "");
        body.put("lastAnalyticsTableSuccess", now.toString());
        body.put("intervalSinceLastAnalyticsTableSuccess", "0 m, 0 s");
        body.put("javaVersion", System.getProperty("java.version", "21"));
        body.put("osName", System.getProperty("os.name", "Linux"));
        body.put("osArchitecture", System.getProperty("os.arch", "amd64"));
        body.put("osVersion", System.getProperty("os.version", ""));
        body.put("cpuCores", Runtime.getRuntime().availableProcessors());
        final long maxMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        final long totalMb = Runtime.getRuntime().totalMemory() / (1024L * 1024L);
        final long freeMb = Runtime.getRuntime().freeMemory() / (1024L * 1024L);
        body.put("memoryInfo", "Mem Total in JVM: " + totalMb + " Free in JVM: "
                + freeMb + " Max Limit: " + maxMb);
        body.put("databaseInfo", Map.of(
                "type", "PostgreSQL",
                "spatialSupport", false));
        // DER-specific fields are prefixed so a stock DHIS2 client ignores them
        // while a DER-aware client can observe the emulation.
        body.put("derRelease", info.release());
        body.put("derDhis2ReferenceVersion", info.dhis2ReferenceVersion());
        body.put("derServedAt", "edge");
        return ResponseEntity.ok(body);
    }
}
