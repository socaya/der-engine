package ug.ac.mak.der.integration.dhis2;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import ug.ac.mak.der.integration.dhis2.compatibility.CapabilitySnapshot;
import ug.ac.mak.der.integration.dhis2.compatibility.CapabilitySnapshotRepository;
import ug.ac.mak.der.integration.dhis2.compatibility.ProbeOutcome;
import ug.ac.mak.der.metadata.MetadataSnapshot;
import ug.ac.mak.der.metadata.MetadataSnapshotRepository;
import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.network.CentralReachabilityGate;

/**
 * Diagnostic endpoints exposing Central DHIS2 reachability, compatibility,
 * live instance metadata, pairing posture, and mirrored metadata status.
 */
@RestController
@RequestMapping(path = "/edge-api/v1/dhis2", produces = MediaType.APPLICATION_JSON_VALUE)
public class Dhis2CompatibilityController {

    private static final Logger LOG = LoggerFactory.getLogger(Dhis2CompatibilityController.class);
    private static final long PING_TTL_MS = 10_000L;

    private final Dhis2CompatibilityGuard guard;
    private final Dhis2ReferenceClient dhis2;
    private final CentralReachabilityGate reachability;
    private final ObjectProvider<Dhis2ConnectionConfigRepository> configRepoProvider;
    private final ObjectProvider<Dhis2Properties> propertiesProvider;
    private final ObjectProvider<CapabilitySnapshotRepository> capabilityRepoProvider;
    private final ObjectProvider<MetadataSnapshotRepository> metadataRepoProvider;
    private final ObjectProvider<OrgUnitBindingService> orgUnitBindingProvider;
    private final ObjectProvider<RequestMappingHandlerMapping> handlerMappingProvider;

    private final AtomicReference<PingSnapshot> lastPing = new AtomicReference<>();
    private final AtomicReference<CachedInfo> lastSystemInfo = new AtomicReference<>();
    private final AtomicReference<Map<String, Object>> cachedSupportedApis = new AtomicReference<>();

    @Autowired
    public Dhis2CompatibilityController(
            final Dhis2CompatibilityGuard guard,
            final Dhis2ReferenceClient dhis2,
            final CentralReachabilityGate reachability,
            final ObjectProvider<Dhis2ConnectionConfigRepository> configRepoProvider,
            final ObjectProvider<Dhis2Properties> propertiesProvider,
            final ObjectProvider<CapabilitySnapshotRepository> capabilityRepoProvider,
            final ObjectProvider<MetadataSnapshotRepository> metadataRepoProvider,
            final ObjectProvider<OrgUnitBindingService> orgUnitBindingProvider,
            @Qualifier("requestMappingHandlerMapping")
            final ObjectProvider<RequestMappingHandlerMapping> handlerMappingProvider) {
        this.guard = guard;
        this.dhis2 = dhis2;
        this.reachability = reachability;
        this.configRepoProvider = configRepoProvider;
        this.propertiesProvider = propertiesProvider;
        this.capabilityRepoProvider = capabilityRepoProvider;
        this.metadataRepoProvider = metadataRepoProvider;
        this.orgUnitBindingProvider = orgUnitBindingProvider;
        this.handlerMappingProvider = handlerMappingProvider;
    }

    public Dhis2CompatibilityController(
            final Dhis2CompatibilityGuard guard,
            final Dhis2ReferenceClient dhis2,
            final CentralReachabilityGate reachability,
            final ObjectProvider<Dhis2ConnectionConfigRepository> configRepoProvider,
            final ObjectProvider<Dhis2Properties> propertiesProvider,
            final ObjectProvider<CapabilitySnapshotRepository> capabilityRepoProvider,
            final ObjectProvider<MetadataSnapshotRepository> metadataRepoProvider,
            final ObjectProvider<OrgUnitBindingService> orgUnitBindingProvider) {
        this(guard, dhis2, reachability, configRepoProvider, propertiesProvider,
                capabilityRepoProvider, metadataRepoProvider, orgUnitBindingProvider, null);
    }

    public Dhis2CompatibilityController(final Dhis2CompatibilityGuard guard,
                                        final Dhis2ReferenceClient dhis2,
                                        final CentralReachabilityGate reachability) {
        this(guard, dhis2, reachability, null, null, null, null, null, null);
    }

    @GetMapping("/compatibility")
    public ResponseEntity<CompatibilityStatus> compatibility() {
        try {
            final Dhis2CompatibilityGuard.Result result = guard.check();
            return ResponseEntity.ok(CompatibilityStatus.of(result));
        } catch (Dhis2CompatibilityGuard.Dhis2VersionMismatchException ex) {
            LOG.warn("DHIS2 version mismatch surfaced on diagnostic endpoint: {}", ex.getMessage());
            final CompatibilityStatus body = new CompatibilityStatus(
                    "MISMATCH",
                    ex.observed(),
                    ex.pin(),
                    null,
                    null,
                    ex.getMessage());
            return ResponseEntity.status(409).body(body);
        } catch (Dhis2ReferenceClient.Dhis2UnreachableException ex) {
            LOG.warn("DHIS2 unreachable on diagnostic endpoint: {}", ex.getMessage());
            return ResponseEntity.status(503).body(new CompatibilityStatus(
                    "UNREACHABLE", null, null, null, null, ex.getMessage()));
        } catch (Dhis2ReferenceClient.Dhis2ResponseException ex) {
            LOG.warn("DHIS2 responded with unexpected payload: {}", ex.getMessage());
            return ResponseEntity.status(502).body(new CompatibilityStatus(
                    "BAD_RESPONSE", null, null, null, null, ex.getMessage()));
        }
    }

    /** Lightweight DHIS2 reachability probe cached for {@link #PING_TTL_MS} ms. */
    @GetMapping("/ping")
    public ResponseEntity<PingSnapshot> ping() {
        return ResponseEntity.ok(probePing(false));
    }

    /**
     * Operator-safe, non-secret summary of the Central DHIS2 instance paired
     * with this DER Server: live {@code /api/system/info}, connection &amp;
     * facility binding, reachability gate, compatibility &amp; endpoint probes,
     * and latest mirrored metadata snapshot.
     */
    @GetMapping("/details")
    public ResponseEntity<Map<String, Object>> details(
            @RequestParam(name = "refresh", defaultValue = "false") final boolean refresh) {
        final CachedInfo liveInfo = probeSystemInfo(refresh);
        final PingSnapshot pingSnap = liveInfo.ping();

        final Dhis2ConnectionConfig cfg = readConnectionConfig();
        final Dhis2Properties props = propertiesProvider == null ? null : propertiesProvider.getIfAvailable();
        final Optional<CapabilitySnapshot> capSnap = readLatestCapability();
        final Optional<MetadataSnapshot> metaSnap = readLatestMetadata();
        final EdgeOrgUnitBinding binding = readOrgUnitBinding();

        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("reachability", buildReachabilitySection(pingSnap));
        out.put("instance", buildInstanceSection(liveInfo.info(), capSnap, metaSnap));
        out.put("connection", buildConnectionSection(cfg, props, binding));
        out.put("compatibility", buildCompatibilitySection(cfg, props, capSnap));
        out.put("metadata", buildMetadataSection(metaSnap));
        out.put("supportedApis", buildSupportedApisSection(cfg, props));
        return ResponseEntity.ok(out);
    }

    /**
     * Dynamically introspected catalog of every DHIS2 Web API endpoint
     * registered on this DER Server emulator across DHIS2 2.41–2.44.
     */
    @GetMapping("/apis")
    public ResponseEntity<Map<String, Object>> supportedApis() {
        final Dhis2ConnectionConfig cfg = readConnectionConfig();
        final Dhis2Properties props = propertiesProvider == null ? null : propertiesProvider.getIfAvailable();
        return ResponseEntity.ok(buildSupportedApisSection(cfg, props));
    }

    @GetMapping("/reachability")
    public ResponseEntity<ReachabilityStatus> reachabilityStatus() {
        final CentralReachabilityGate.Snapshot s = reachability.current();
        return ResponseEntity.ok(new ReachabilityStatus(
                s.state().name(),
                s.since().toString(),
                s.consecutiveSuccess(),
                s.consecutiveFailure(),
                reachability.shouldDrain()
        ));
    }

    private PingSnapshot probePing(final boolean forceRefresh) {
        final PingSnapshot cached = lastPing.get();
        if (!forceRefresh && cached != null
                && (System.currentTimeMillis() - cached.probedAtMillis) < PING_TTL_MS) {
            return cached;
        }
        final long t0 = System.nanoTime();
        boolean reachable = false;
        String message = null;
        String observedVersion = null;
        try {
            final Dhis2Version v = dhis2.fetchVersion();
            reachable = true;
            observedVersion = v == null ? null : v.version();
        } catch (Dhis2ReferenceClient.Dhis2UnreachableException ex) {
            message = ex.getMessage();
        } catch (Dhis2ReferenceClient.Dhis2ResponseException ex) {
            reachable = true;
            message = "Central reachable but response unexpected: " + ex.getMessage();
        } catch (Exception ex) {
            message = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
        final long infoMs = (System.nanoTime() - t0) / 1_000_000L;
        long rttMs = infoMs;
        if (reachable) {
            final long warmPing = dhis2.measurePingMillis();
            if (warmPing > 0) {
                rttMs = warmPing;
            }
        }
        final PingSnapshot snap = new PingSnapshot(reachable, observedVersion,
                rttMs, Instant.now().toString(), System.currentTimeMillis(), message);
        lastPing.set(snap);
        reachability.observe(reachable);
        return snap;
    }

    private CachedInfo probeSystemInfo(final boolean forceRefresh) {
        final CachedInfo cached = lastSystemInfo.get();
        if (!forceRefresh && cached != null
                && (System.currentTimeMillis() - cached.ping().probedAtMillis) < PING_TTL_MS) {
            return cached;
        }
        final long t0 = System.nanoTime();
        boolean reachable = false;
        String message = null;
        String observedVersion = null;
        JsonNode info = null;
        try {
            info = dhis2.fetchJson("/api/system/info");
            if (info != null && info.isObject()) {
                reachable = true;
                observedVersion = textOrNull(info.get("version"));
            } else {
                // Fallback for mock setups that only stub fetchVersion()
                final Dhis2Version v = dhis2.fetchVersion();
                reachable = true;
                observedVersion = v == null ? null : v.version();
            }
        } catch (Dhis2ReferenceClient.Dhis2UnreachableException ex) {
            message = ex.getMessage();
        } catch (Dhis2ReferenceClient.Dhis2ResponseException ex) {
            reachable = true;
            message = "Central reachable but response unexpected: " + ex.getMessage();
        } catch (Exception ex) {
            message = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
        final long infoMs = (System.nanoTime() - t0) / 1_000_000L;
        long rttMs = infoMs;
        if (reachable) {
            final long warmPing = dhis2.measurePingMillis();
            if (warmPing > 0) {
                rttMs = warmPing;
            }
        }
        final PingSnapshot snap = new PingSnapshot(reachable, observedVersion,
                rttMs, Instant.now().toString(), System.currentTimeMillis(), message);
        lastPing.set(snap);
        reachability.observe(reachable);
        final CachedInfo entry = new CachedInfo(snap, info);
        lastSystemInfo.set(entry);
        return entry;
    }

    private Map<String, Object> buildReachabilitySection(final PingSnapshot pingSnap) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("reachable", pingSnap.reachable());
        m.put("observedVersion", pingSnap.observedVersion());
        m.put("latencyMs", pingSnap.latencyMs());
        m.put("probedAt", pingSnap.probedAt());
        m.put("message", pingSnap.message());
        final CentralReachabilityGate.Snapshot gate = reachability == null ? null : reachability.current();
        if (gate != null) {
            m.put("gateState", gate.state().name());
            m.put("gateSince", gate.since().toString());
            m.put("consecutiveSuccess", gate.consecutiveSuccess());
            m.put("consecutiveFailure", gate.consecutiveFailure());
            m.put("drainsAllowed", reachability.shouldDrain());
        }
        return m;
    }

    private Map<String, Object> buildInstanceSection(
            final JsonNode info,
            final Optional<CapabilitySnapshot> capSnap,
            final Optional<MetadataSnapshot> metaSnap) {
        final Map<String, Object> m = new LinkedHashMap<>();
        final String fallbackVersion = capSnap.map(CapabilitySnapshot::centralVersion)
                .or(() -> metaSnap.map(MetadataSnapshot::centralVersion))
                .orElse(null);
        final String fallbackRevision = capSnap.map(CapabilitySnapshot::centralRevision)
                .or(() -> metaSnap.map(MetadataSnapshot::centralRevision))
                .orElse(null);
        final String fallbackBuildTime = capSnap.map(CapabilitySnapshot::centralBuildTime).orElse(null);

        m.put("systemName", info == null ? null : textOrNull(info.get("systemName")));
        m.put("systemId", info == null ? null : textOrNull(info.get("systemId")));
        m.put("version", firstNonBlank(info == null ? null : textOrNull(info.get("version")), fallbackVersion));
        m.put("revision", firstNonBlank(info == null ? null : textOrNull(info.get("revision")), fallbackRevision));
        m.put("buildTime", firstNonBlank(info == null ? null : textOrNull(info.get("buildTime")), fallbackBuildTime));
        m.put("contextPath", info == null ? null
                : firstNonBlank(textOrNull(info.get("contextPath")), textOrNull(info.get("instanceBaseUrl"))));
        m.put("calendar", info == null ? null : textOrNull(info.get("calendar")));
        m.put("dateFormat", info == null ? null : textOrNull(info.get("dateFormat")));
        m.put("serverTimeZoneId", info == null ? null : textOrNull(info.get("serverTimeZoneId")));
        m.put("serverTimeZoneDisplayName", info == null ? null : textOrNull(info.get("serverTimeZoneDisplayName")));
        m.put("serverDate", info == null ? null : textOrNull(info.get("serverDate")));
        m.put("lastAnalyticsTableSuccess", info == null ? null : textOrNull(info.get("lastAnalyticsTableSuccess")));
        m.put("lastAnalyticsTableRuntime", info == null ? null : textOrNull(info.get("lastAnalyticsTableRuntime")));
        final JsonNode db = info == null ? null : info.get("databaseInfo");
        m.put("databaseName", db != null && db.isObject() ? textOrNull(db.get("name")) : null);
        m.put("spatialSupport", db != null && db.isObject() && db.has("spatialSupport")
                && db.get("spatialSupport").isBoolean() ? db.get("spatialSupport").asBoolean() : null);
        return m;
    }

    private Map<String, Object> buildConnectionSection(
            final Dhis2ConnectionConfig cfg,
            final Dhis2Properties props,
            final EdgeOrgUnitBinding binding) {
        final Map<String, Object> m = new LinkedHashMap<>();
        final String configuredUrl = firstNonBlank(
                cfg == null ? null : cfg.baseUrl(),
                props == null || props.central() == null ? null : props.central().baseUrl());
        final boolean hasPat = cfg != null && cfg.patTokenSealed() != null && !cfg.patTokenSealed().isBlank();
        final boolean hasDbPass = cfg != null && cfg.passwordSealed() != null && !cfg.passwordSealed().isBlank();
        final boolean hasPropPass = props != null && props.central() != null
                && props.central().password() != null && !props.central().password().isBlank();
        final String authMode = hasPat ? "PAT" : (hasDbPass || hasPropPass ? "Basic" : "None");
        final String serviceAccount = "Basic".equals(authMode)
                ? firstNonBlank(cfg == null ? null : cfg.username(),
                        props == null || props.central() == null ? null : props.central().username())
                : null;
        final Integer timeoutMs = cfg != null && cfg.connectTimeoutMillis() != null
                ? cfg.connectTimeoutMillis()
                : (props != null && props.central() != null ? props.central().connectTimeoutMillis() : null);

        m.put("configuredUrl", configuredUrl);
        m.put("authMode", authMode);
        m.put("serviceAccount", serviceAccount);
        m.put("connectTimeoutMs", timeoutMs);
        m.put("proxyEnabled", cfg == null ? null : cfg.proxyEnabled());
        m.put("proxyAllowWrites", cfg == null ? null : cfg.proxyAllowWrites());
        m.put("updatedAt", cfg == null || cfg.updatedAt() == null ? null : cfg.updatedAt().toString());

        final Map<String, Object> ou = new LinkedHashMap<>();
        if (binding != null && binding.isBound()) {
            ou.put("bound", true);
            ou.put("orgUnitId", binding.orgUnitId());
            ou.put("displayName", binding.orgUnitDisplayName());
            ou.put("path", binding.orgUnitPath());
        } else {
            ou.put("bound", false);
            ou.put("orgUnitId", null);
            ou.put("displayName", null);
            ou.put("path", null);
        }
        m.put("boundOrgUnit", ou);
        return m;
    }

    private Map<String, Object> buildCompatibilitySection(
            final Dhis2ConnectionConfig cfg,
            final Dhis2Properties props,
            final Optional<CapabilitySnapshot> capSnap) {
        final Map<String, Object> m = new LinkedHashMap<>();
        CompatibilityStatus compat;
        try {
            compat = CompatibilityStatus.of(guard.check());
        } catch (Dhis2CompatibilityGuard.Dhis2VersionMismatchException ex) {
            compat = new CompatibilityStatus("MISMATCH", ex.observed(), ex.pin(), null, null, ex.getMessage());
        } catch (Dhis2ReferenceClient.Dhis2UnreachableException ex) {
            compat = new CompatibilityStatus("UNREACHABLE", null, null, null, null, ex.getMessage());
        } catch (Dhis2ReferenceClient.Dhis2ResponseException ex) {
            compat = new CompatibilityStatus("BAD_RESPONSE", null, null, null, null, ex.getMessage());
        } catch (Exception ex) {
            compat = new CompatibilityStatus("UNKNOWN", null, null, null, null, ex.getMessage());
        }

        final Dhis2Properties.Compatibility cp = props == null ? null : props.compatibility();
        m.put("status", compat.status());
        m.put("observedVersion", firstNonBlank(
                compat.observedVersion(), capSnap.map(CapabilitySnapshot::centralVersion).orElse(null)));
        m.put("pinnedVersion", firstNonBlank(
                compat.pinnedVersion(), cfg == null ? null : cfg.pinnedVersion(),
                cp == null ? null : cp.pinnedVersion()));
        m.put("revision", firstNonBlank(
                compat.revision(), capSnap.map(CapabilitySnapshot::centralRevision).orElse(null)));
        m.put("buildTime", firstNonBlank(
                compat.buildTime(), capSnap.map(CapabilitySnapshot::centralBuildTime).orElse(null)));
        m.put("message", compat.message());
        m.put("minSupportedVersion", firstNonBlank(
                cfg == null ? null : cfg.minSupportedVersion(), cp == null ? null : cp.minSupportedVersion()));
        m.put("maxTestedVersion", firstNonBlank(
                cfg == null ? null : cfg.maxTestedVersion(), cp == null ? null : cp.maxTestedVersion()));
        m.put("compatMode", firstNonBlank(
                cfg == null ? null : cfg.compatMode(), cp == null ? null : cp.mode()));
        m.put("allowMismatch", cfg != null ? cfg.allowMismatch() : (cp != null && cp.allowUnsupported()));
        m.put("snapshotTtlHours", cfg != null && cfg.snapshotTtlHours() != null
                ? cfg.snapshotTtlHours() : (cp == null ? null : cp.snapshotTtlHours()));

        if (capSnap.isPresent()) {
            final CapabilitySnapshot s = capSnap.get();
            m.put("profileName", s.profileName());
            m.put("probeCapturedAt", s.capturedAt().toString());
            m.put("probeDurationMs", s.probeDurationMs());
            m.put("probeReachable", s.probeReachable());
            final List<Map<String, Object>> endpoints = s.probeReport().outcomes().stream()
                    .map(Dhis2CompatibilityController::probeOutcomeJson)
                    .toList();
            m.put("endpoints", endpoints);
        } else {
            m.put("profileName", null);
            m.put("probeCapturedAt", null);
            m.put("probeDurationMs", null);
            m.put("probeReachable", null);
            m.put("endpoints", List.of());
        }
        return m;
    }

    private Map<String, Object> buildMetadataSection(final Optional<MetadataSnapshot> metaSnap) {
        final Map<String, Object> m = new LinkedHashMap<>();
        if (metaSnap.isEmpty()) {
            m.put("available", false);
            return m;
        }
        final MetadataSnapshot s = metaSnap.get();
        m.put("available", true);
        m.put("snapshotId", s.snapshotId());
        m.put("importedAt", s.importedAt().toString());
        m.put("importedFrom", s.importedFrom());
        m.put("centralVersion", s.centralVersion());
        m.put("centralRevision", s.centralRevision());
        m.put("fingerprint", s.fingerprint());
        final Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("organisationUnits", s.counts().organisationUnits());
        counts.put("dataElements", s.counts().dataElements());
        counts.put("dataSets", s.counts().dataSets());
        counts.put("programs", s.counts().programs());
        counts.put("trackedEntityTypes", s.counts().trackedEntityTypes());
        m.put("counts", counts);
        return m;
    }

    private Map<String, Object> buildSupportedApisSection(
            final Dhis2ConnectionConfig cfg,
            final Dhis2Properties props) {
        final Map<String, Object> cached = cachedSupportedApis.get();
        if (cached != null) {
            return cached;
        }
        final RequestMappingHandlerMapping mapping = handlerMappingProvider == null
                ? null : handlerMappingProvider.getIfAvailable();
        final Map<String, ApiRouteAccumulator> byPath = new TreeMap<>();
        if (mapping != null) {
            for (final Map.Entry<RequestMappingInfo, HandlerMethod> entry
                    : mapping.getHandlerMethods().entrySet()) {
                final RequestMappingInfo info = entry.getKey();
                final HandlerMethod handler = entry.getValue();
                final String controller = handler.getBeanType().getSimpleName();
                final Set<String> patterns = info.getPatternValues();
                final Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
                for (final String rawPattern : patterns) {
                    if (rawPattern == null || rawPattern.isBlank()) {
                        continue;
                    }
                    final boolean isDhis2Surface = rawPattern.startsWith("/api/")
                            || rawPattern.equals("/api")
                            || rawPattern.startsWith("/dhis-web-commons/")
                            || rawPattern.startsWith("/dhis-web-apps/");
                    if (!isDhis2Surface) {
                        continue;
                    }
                    final String normalized = rawPattern.length() > 1 && rawPattern.endsWith("/")
                            ? rawPattern.substring(0, rawPattern.length() - 1) : rawPattern;
                    if ("/api/404".equals(normalized) || normalized.startsWith("/api/v")) {
                        continue;
                    }
                    final ApiRouteAccumulator acc = byPath.computeIfAbsent(
                            normalized, p -> new ApiRouteAccumulator(p, classifyApiDomain(p, controller), controller));
                    if (methods.isEmpty()) {
                        acc.methods.add("GET");
                    } else {
                        for (final RequestMethod m : methods) {
                            acc.methods.add(m.name());
                        }
                    }
                }
            }
        }

        final List<Map<String, Object>> endpoints = new ArrayList<>(byPath.size());
        final Set<String> domains = new TreeSet<>();
        byPath.values().stream()
                .sorted(Comparator.comparing((ApiRouteAccumulator a) -> a.domain)
                        .thenComparing(a -> a.path))
                .forEach(acc -> {
                    domains.add(acc.domain);
                    final Map<String, Object> row = new LinkedHashMap<>();
                    row.put("path", acc.path);
                    row.put("methods", new ArrayList<>(acc.methods));
                    row.put("domain", acc.domain);
                    row.put("controller", acc.controller);
                    row.put("versioned", acc.path.startsWith("/api/"));
                    endpoints.add(row);
                });

        final Dhis2Properties.Compatibility cp = props == null ? null : props.compatibility();
        final String minVer = firstNonBlank(
                cfg == null ? null : cfg.minSupportedVersion(),
                cp == null ? null : cp.minSupportedVersion(),
                "2.41");
        final String maxVer = firstNonBlank(
                cfg == null ? null : cfg.maxTestedVersion(),
                cp == null ? null : cp.maxTestedVersion(),
                "2.44");

        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalEndpoints", endpoints.size());
        out.put("supportedDhis2Versions", minVer + " – " + maxVer);
        out.put("supportedApiVersions", List.of("40", "41", "42", "43", "44"));
        out.put("domains", new ArrayList<>(domains));
        out.put("endpoints", endpoints);
        if (mapping != null) {
            cachedSupportedApis.compareAndSet(null, out);
        }
        return out;
    }

    private static String classifyApiDomain(final String path, final String controller) {
        final String p = path.toLowerCase(Locale.ROOT);
        if (p.startsWith("/api/analytics") || p.startsWith("/api/geofeatures")
                || p.startsWith("/api/organisationunits.geojson")
                || p.startsWith("/api/organisationunitprofile")
                || p.startsWith("/api/maps") || p.startsWith("/api/externalmaplayers")
                || p.startsWith("/api/period")) {
            return "Analytics & Maps";
        }
        if (p.startsWith("/api/tracker") || p.startsWith("/api/events")
                || p.startsWith("/api/trackedentity") || p.startsWith("/api/enrollments")
                || p.startsWith("/api/relationships")) {
            return "Tracker & Events";
        }
        if (p.startsWith("/api/datavalue") || p.startsWith("/api/dataentry")
                || p.startsWith("/api/completedataset") || p.startsWith("/api/dataapproval")
                || p.startsWith("/api/minmax") || p.startsWith("/api/datasets/")
                || p.startsWith("/api/lockexception")) {
            return "Aggregate Data";
        }
        if (p.startsWith("/api/dashboard") || p.startsWith("/api/visualization")
                || p.startsWith("/api/eventvisualization") || p.startsWith("/api/eventchart")
                || p.startsWith("/api/eventreport") || p.startsWith("/api/reporttable")
                || p.startsWith("/api/dimension") || p.startsWith("/api/routes")) {
            return "Dashboards & Visualizations";
        }
        if (p.startsWith("/api/datastore") || p.startsWith("/api/userdatastore")) {
            return "Data Store";
        }
        if (p.startsWith("/api/users") || p.startsWith("/api/userroles")
                || p.startsWith("/api/usergroups") || p.startsWith("/api/sharing")
                || p.startsWith("/api/account")) {
            return "Users & Sharing";
        }
        if (p.startsWith("/api/interpretation") || p.startsWith("/api/messageconversation")
                || p.startsWith("/api/comment")) {
            return "Collaboration";
        }
        if (p.startsWith("/api/apps") || p.startsWith("/api/apphub")
                || p.startsWith("/api/fileresource") || p.startsWith("/api/staticcontent")
                || p.startsWith("/dhis-web-")) {
            return "Apps & Files";
        }
        if (p.startsWith("/api/validation") || p.startsWith("/api/report")
                || p.startsWith("/api/sqlview") || p.startsWith("/api/dataintegrity")
                || p.startsWith("/api/datasummary") || p.startsWith("/api/audit")) {
            return "Reports & Validation";
        }
        if (p.startsWith("/api/scheduler") || p.startsWith("/api/jobconfiguration")
                || p.startsWith("/api/maintenance") || p.startsWith("/api/resourcetable")
                || p.startsWith("/api/gateway") || p.startsWith("/api/sms")
                || p.startsWith("/api/expression") || p.startsWith("/api/predictor")) {
            return "Administration & Ops";
        }
        if (p.startsWith("/api/me") || p.startsWith("/api/system")
                || p.startsWith("/api/ping") || p.startsWith("/api/login")
                || p.startsWith("/api/auth") || p.startsWith("/api/configuration")
                || p.startsWith("/api/usersettings") || p.startsWith("/api/i18n")
                || p.startsWith("/api/locales") || p.startsWith("/api/tokens")) {
            return "System & Auth";
        }
        if (controller.contains("Metadata") || controller.contains("Schema")
                || p.startsWith("/api/metadata") || p.startsWith("/api/schema")) {
            return "Metadata & Schemas";
        }
        return "Metadata & Schemas";
    }

    private static final class ApiRouteAccumulator {
        final String path;
        final String domain;
        final String controller;
        final Set<String> methods = new TreeSet<>();

        ApiRouteAccumulator(final String path, final String domain, final String controller) {
            this.path = path;
            this.domain = domain;
            this.controller = controller;
        }
    }

    private static Map<String, Object> probeOutcomeJson(final ProbeOutcome o) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("endpoint", o.endpoint());
        m.put("method", o.method());
        m.put("status", o.status());
        m.put("durationMs", o.durationMs());
        m.put("reachable", o.reachable());
        m.put("notes", o.notes());
        return m;
    }

    private Dhis2ConnectionConfig readConnectionConfig() {
        try {
            final Dhis2ConnectionConfigRepository repo =
                    configRepoProvider == null ? null : configRepoProvider.getIfAvailable();
            return repo == null ? null : repo.read();
        } catch (Exception ex) {
            LOG.debug("Could not read connection config for details: {}", ex.getMessage());
            return null;
        }
    }

    private Optional<CapabilitySnapshot> readLatestCapability() {
        try {
            final CapabilitySnapshotRepository repo =
                    capabilityRepoProvider == null ? null : capabilityRepoProvider.getIfAvailable();
            return repo == null ? Optional.empty() : repo.findLatest();
        } catch (Exception ex) {
            LOG.debug("Could not read latest capability snapshot: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private Optional<MetadataSnapshot> readLatestMetadata() {
        try {
            final MetadataSnapshotRepository repo =
                    metadataRepoProvider == null ? null : metadataRepoProvider.getIfAvailable();
            return repo == null ? Optional.empty() : repo.findLatest();
        } catch (Exception ex) {
            LOG.debug("Could not read latest metadata snapshot: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private EdgeOrgUnitBinding readOrgUnitBinding() {
        try {
            final OrgUnitBindingService svc =
                    orgUnitBindingProvider == null ? null : orgUnitBindingProvider.getIfAvailable();
            return svc == null ? null : svc.current();
        } catch (Exception ex) {
            LOG.debug("Could not read bound org unit: {}", ex.getMessage());
            return null;
        }
    }

    private static String textOrNull(final JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        final String s = node.asText().trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstNonBlank(final String... values) {
        for (final String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    private record CachedInfo(PingSnapshot ping, JsonNode info) { }

    public record PingSnapshot(
            @JsonProperty("reachable") boolean reachable,
            @JsonProperty("observedVersion") String observedVersion,
            @JsonProperty("latencyMs") long latencyMs,
            @JsonProperty("probedAt") String probedAt,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) long probedAtMillis,
            @JsonProperty("message") String message
    ) { }

    public record ReachabilityStatus(
            @JsonProperty("state") String state,
            @JsonProperty("since") String since,
            @JsonProperty("consecutiveSuccess") int consecutiveSuccess,
            @JsonProperty("consecutiveFailure") int consecutiveFailure,
            @JsonProperty("drainsAllowed") boolean drainsAllowed
    ) { }

    public record CompatibilityStatus(
            @JsonProperty("status") String status,
            @JsonProperty("observedVersion") String observedVersion,
            @JsonProperty("pinnedVersion") String pinnedVersion,
            @JsonProperty("revision") String revision,
            @JsonProperty("buildTime") String buildTime,
            @JsonProperty("message") String message
    ) {
        public static CompatibilityStatus of(final Dhis2CompatibilityGuard.Result result) {
            final Dhis2Version v = result.observed();
            return new CompatibilityStatus(
                    result.status().name(),
                    v == null ? null : v.version(),
                    result.pin(),
                    v == null ? null : v.revision(),
                    v == null ? null : v.buildTime(),
                    null
            );
        }
    }
}
