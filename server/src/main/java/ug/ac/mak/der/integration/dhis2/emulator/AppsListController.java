package ug.ac.mak.der.integration.dhis2.emulator;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import ug.ac.mak.der.management.applications.AppInstaller;
import ug.ac.mak.der.management.applications.InstalledApp;
import ug.ac.mak.der.management.applications.InstalledAppRepository;
import ug.ac.mak.der.management.applications.central.AppHubClient;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2-compatible {@code GET /api/apps} — lists installed custom
 * apps so DHIS2 app-loaders (and the DER launcher / Dashboard plugin host)
 * can discover apps and their dashboard plugins ({@code pluginLaunchUrl}).
 * ADR-0005 + alpha.3 upgrade.
 *
 * <p>Shape matches DHIS2 2.44 so stock {@code @dhis2/app-runtime}
 * clients (including Dashboard App plugin resolution by {@code short_name}
 * and {@code key}) work without modification. Only enabled apps are returned.</p>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class AppsListController {

    private final InstalledAppRepository repository;
    private final ObjectMapper mapper;
    private final ObjectProvider<AppInstaller> installerProvider;
    private final ObjectProvider<AppHubClient> hubProvider;

    @Autowired
    public AppsListController(final InstalledAppRepository repository,
                                final ObjectMapper mapper,
                                final ObjectProvider<AppInstaller> installerProvider,
                                final ObjectProvider<AppHubClient> hubProvider) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.installerProvider = installerProvider;
        this.hubProvider = hubProvider;
    }

    public AppsListController(final InstalledAppRepository repository,
                                final ObjectMapper mapper) {
        this(repository, mapper, null, null);
    }

    @GetMapping(path = { "/api/apps", "/api/apps/" })
    public ResponseEntity<List<Map<String, Object>>> list(final Authentication authentication,
                                                            final HttpServletRequest request) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String base = baseUrl(request);
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final InstalledApp app : repository.findAll()) {
            if (!app.enabled()) {
                continue;
            }
            out.add(toDhis2Shape(app, base));
        }
        return ResponseEntity.ok(out);
    }

    /** Official DHIS2 App Management app ZIP upload: {@code POST /api/apps}. */
    @PostMapping(path = { "/api/apps", "/api/apps/" },
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Object> uploadApp(final Authentication authentication,
                                             @RequestParam("file") final MultipartFile file,
                                             final HttpServletRequest request) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden", "httpStatusCode", 403, "status", "ERROR",
                    "message", "ADMIN role required to install DHIS2 apps"));
        }
        final AppInstaller installer = installerProvider == null ? null : installerProvider.getIfAvailable();
        if (installer == null) {
            return ResponseEntity.status(503).body(Map.of(
                    "httpStatus", "Service Unavailable", "httpStatusCode", 503,
                    "status", "ERROR", "message", "App installer unavailable"));
        }
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "Bad Request", "httpStatusCode", 400,
                    "status", "ERROR", "message", "file is required"));
        }
        try {
            final InstalledApp installed = installer.install(file.getBytes(), principal.userId());
            return ResponseEntity.status(201).body(toDhis2Shape(installed, baseUrl(request)));
        } catch (AppInstaller.AppInstallException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "Bad Request", "httpStatusCode", 400,
                    "status", "ERROR", "message", ex.getMessage()));
        } catch (IOException ex) {
            return ResponseEntity.status(500).body(Map.of(
                    "httpStatus", "Internal Server Error", "httpStatusCode", 500,
                    "status", "ERROR", "message", ex.getMessage()));
        }
    }

    /** Official DHIS2 App Management app reload: {@code PUT /api/apps}. */
    @PutMapping(path = { "/api/apps", "/api/apps/" })
    public ResponseEntity<Map<String, Object>> reloadApps(final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "message", "Apps reloaded", "count", repository.findAll().size()));
    }

    /** Official DHIS2 App Management app uninstall: {@code DELETE /api/apps/{appKey}}. */
    @DeleteMapping(path = "/api/apps/{appKey}")
    public ResponseEntity<Object> uninstallApp(final Authentication authentication,
                                                @PathVariable("appKey") final String appKey) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)) {
            return ResponseEntity.status(403).build();
        }
        final Optional<InstalledApp> maybe = repository
                .findByKeyAndHostKindAny(appKey, InstalledApp.HostKind.DHIS2_IFRAME)
                .or(() -> repository.findByKey(appKey));
        if (maybe.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        final InstalledApp app = maybe.get();
        final AppInstaller installer = installerProvider == null ? null : installerProvider.getIfAvailable();
        try {
            if (installer != null && app.installPath() != null
                    && !app.installPath().startsWith("db://")
                    && !app.installPath().startsWith("zip://")) {
                installer.uninstall(app);
            } else {
                repository.delete(app.appId());
            }
            return ResponseEntity.noContent().build();
        } catch (IOException | AppInstaller.AppInstallException ex) {
            return ResponseEntity.status(500).body(Map.of(
                    "httpStatus", "Internal Server Error", "httpStatusCode", 500,
                    "status", "ERROR", "message", ex.getMessage()));
        }
    }

    /** Official DHIS2 App Management app Hub browser proxy: {@code GET /api/appHub/**}. */
    @GetMapping(path = { "/api/appHub", "/api/appHub/**" })
    public ResponseEntity<byte[]> appHubProxy(final Authentication authentication,
                                               final HttpServletRequest request) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final AppHubClient hub = hubProvider == null ? null : hubProvider.getIfAvailable();
        if (hub == null) {
            return ResponseEntity.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"httpStatus\":\"Service Unavailable\",\"message\":\"App Hub unavailable\"}"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        final String uri = request.getRequestURI();
        String rel = uri.length() > "/api/appHub".length()
                ? uri.substring("/api/appHub".length()) : "apps";
        if (rel.isBlank() || "/".equals(rel)) {
            rel = "apps";
        }
        final String qs = request.getQueryString();
        if (qs != null && !qs.isBlank()) {
            rel = rel + "?" + qs;
        }
        try {
            final HttpResponse<byte[]> resp = hub.proxyGet(rel);
            final MediaType ct = resp.headers().firstValue("Content-Type")
                    .map(MediaType::parseMediaType)
                    .orElse(MediaType.APPLICATION_JSON);
            return ResponseEntity.status(resp.statusCode())
                    .contentType(ct)
                    .body(resp.body() == null ? new byte[0] : resp.body());
        } catch (IOException ex) {
            return ResponseEntity.status(502)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(("{\"httpStatus\":\"Bad Gateway\",\"message\":\"App Hub unreachable: "
                            + ex.getMessage().replace("\"", "'") + "\"}")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** Official DHIS2 App Management app Hub one-click install: {@code POST /api/appHub/{versionId}}. */
    @PostMapping(path = "/api/appHub/{versionId}")
    public ResponseEntity<Object> installFromAppHub(final Authentication authentication,
                                                     @PathVariable("versionId") final String versionId,
                                                     final HttpServletRequest request) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)) {
            return ResponseEntity.status(403).build();
        }
        final AppHubClient hub = hubProvider == null ? null : hubProvider.getIfAvailable();
        final AppInstaller installer = installerProvider == null ? null : installerProvider.getIfAvailable();
        if (hub == null || installer == null) {
            return ResponseEntity.status(503).body(Map.of("message", "App Hub installer unavailable"));
        }
        try {
            final String downloadUrl = hub.resolveDownloadUrlForVersion(versionId);
            if (downloadUrl == null) {
                return ResponseEntity.status(404).body(Map.of(
                        "httpStatus", "Not Found", "httpStatusCode", 404,
                        "status", "ERROR", "message", "App Hub version not found: " + versionId));
            }
            final byte[] bundle = hub.fetchBundle(downloadUrl);
            final InstalledApp installed = installer.install(bundle, principal.userId());
            return ResponseEntity.status(201).body(toDhis2Shape(installed, baseUrl(request)));
        } catch (AppInstaller.AppInstallException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "Bad Request", "httpStatusCode", 400,
                    "status", "ERROR", "message", ex.getMessage()));
        } catch (IOException ex) {
            return ResponseEntity.status(502).body(Map.of(
                    "httpStatus", "Bad Gateway", "httpStatusCode", 502,
                    "status", "ERROR", "message", ex.getMessage()));
        }
    }

    private Map<String, Object> toDhis2Shape(final InstalledApp app, final String base) {
        final Map<String, Object> out = new LinkedHashMap<>();
        String shortName = app.appKey();
        String launchPath = "index.html";
        String pluginLaunchPath = null;
        String pluginType = null;
        String appType = "APP";
        String appHubId = null;
        Boolean coreApp = null;
        JsonNode manifest = null;
        try {
            if (app.manifestJson() != null && !app.manifestJson().isBlank()) {
                manifest = mapper.readTree(app.manifestJson());
                if (manifest.hasNonNull("short_name") && !manifest.get("short_name").asText().isBlank()) {
                    shortName = manifest.get("short_name").asText();
                }
                if (manifest.hasNonNull("launch_path") && !manifest.get("launch_path").asText().isBlank()) {
                    launchPath = manifest.get("launch_path").asText();
                }
                if (manifest.hasNonNull("plugin_launch_path")
                        && !manifest.get("plugin_launch_path").asText().isBlank()) {
                    pluginLaunchPath = manifest.get("plugin_launch_path").asText();
                }
                if (manifest.hasNonNull("plugin_type") && !manifest.get("plugin_type").asText().isBlank()) {
                    pluginType = manifest.get("plugin_type").asText();
                }
                if (manifest.hasNonNull("appType") && !manifest.get("appType").asText().isBlank()) {
                    appType = manifest.get("appType").asText();
                }
                if (manifest.hasNonNull("app_hub_id") && !manifest.get("app_hub_id").asText().isBlank()) {
                    appHubId = manifest.get("app_hub_id").asText();
                }
                if (manifest.has("core_app") && manifest.get("core_app").isBoolean()) {
                    coreApp = manifest.get("core_app").asBoolean();
                }
            }
        } catch (IOException ignored) {
            // manifest unparseable — serve the core identity only.
        }

        out.put("key", app.appKey());
        out.put("name", app.displayName());
        out.put("shortName", shortName);
        out.put("short_name", shortName);
        out.put("version", app.version());
        out.put("appType", appType);
        final String appBase = base + "/dhis-web-" + app.appKey();
        out.put("baseUrl", appBase);
        out.put("launch_path", launchPath);
        out.put("launchUrl", appBase + "/" + stripLeadingSlash(launchPath));
        if (pluginLaunchPath != null) {
            out.put("plugin_launch_path", pluginLaunchPath);
            out.put("pluginLaunchUrl", appBase + "/" + stripLeadingSlash(pluginLaunchPath));
        }
        if (pluginType != null) {
            out.put("plugin_type", pluginType);
        }
        if (coreApp != null) {
            out.put("core_app", coreApp);
        }
        out.put("appHubId", appHubId);
        out.put("installedAt", app.installedAt().toString());
        if (manifest != null) {
            if (manifest.has("description")) {
                out.put("description", manifest.get("description").asText());
            }
            if (manifest.has("developer")) {
                out.put("developer", mapper.convertValue(manifest.get("developer"), Map.class));
            }
            if (manifest.has("icons")) {
                out.put("icons", mapper.convertValue(manifest.get("icons"), Map.class));
            }
            if (manifest.has("activities")) {
                out.put("activities", mapper.convertValue(manifest.get("activities"), Map.class));
            }
        }
        return out;
    }

    private static String stripLeadingSlash(final String path) {
        String p = path;
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }

    /**
     * Resolve the browser-visible origin so {@code launchUrl} and
     * {@code pluginLaunchUrl} remain same-origin behind reverse proxies
     * (nginx) and dev proxies (Vite on :5174 proxying to DER on :8085).
     */
    static String baseUrl(final HttpServletRequest req) {
        final String fwdHost = firstHeaderValue(req.getHeader("X-Forwarded-Host"));
        if (fwdHost != null) {
            final String fwdProto = firstHeaderValue(req.getHeader("X-Forwarded-Proto"));
            final String scheme = fwdProto != null ? fwdProto : req.getScheme();
            return scheme + "://" + fwdHost;
        }
        final String origin = extractOrigin(req.getHeader("Origin"));
        if (origin != null) {
            return origin;
        }
        final String refererOrigin = extractOrigin(req.getHeader("Referer"));
        if (refererOrigin != null) {
            return refererOrigin;
        }
        final StringBuilder sb = new StringBuilder();
        sb.append(req.getScheme()).append("://").append(req.getServerName());
        final int port = req.getServerPort();
        final boolean defaultPort = ("http".equals(req.getScheme()) && port == 80)
                || ("https".equals(req.getScheme()) && port == 443);
        if (!defaultPort) {
            sb.append(':').append(port);
        }
        return sb.toString();
    }

    private static String firstHeaderValue(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final int comma = raw.indexOf(',');
        final String first = (comma >= 0 ? raw.substring(0, comma) : raw).trim();
        return first.isEmpty() ? null : first;
    }

    private static String extractOrigin(final String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || "null".equalsIgnoreCase(rawUrl.trim())) {
            return null;
        }
        try {
            final URI uri = URI.create(rawUrl.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            final int port = uri.getPort();
            final boolean defaultPort = port < 0
                    || ("http".equalsIgnoreCase(uri.getScheme()) && port == 80)
                    || ("https".equalsIgnoreCase(uri.getScheme()) && port == 443);
            return defaultPort
                    ? uri.getScheme() + "://" + uri.getHost()
                    : uri.getScheme() + "://" + uri.getHost() + ":" + port;
        } catch (final IllegalArgumentException ex) {
            return null;
        }
    }
}
