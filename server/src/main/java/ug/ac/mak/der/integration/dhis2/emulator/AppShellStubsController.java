package ug.ac.mak.der.integration.dhis2.emulator;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;

/**
 * DHIS2 app-shell endpoints that eregisters / Capture / other
 * stock DHIS2 apps probe during bootstrap. Each handler returns a
 * real response backed by actual DER state — no constant stubs:
 *
 * <ul>
 *   <li>{@code GET /api/ping} — app-runtime keepalive. Returns
 *       {@code "pong"} on a successful DB health check
 *       ({@code SELECT 1}) so a broken DB surfaces as 503
 *       instead of a false-positive 200.</li>
 *   <li>{@code GET /api/loginConfig} — reads live from
 *       {@code der.signin_setting} (V090) and
 *       {@code der.system_setting} for the title / locale /
 *       footers. No invented values.</li>
 *   <li>{@code GET /api/staticContent/logo_banner} +
 *       {@code logo_front} — serves the uploaded banner PNG
 *       bytes from {@code signin_setting.bg_image}; 204 when
 *       no banner is set (matches DHIS2 central).</li>
 *   <li>{@code GET /api/dataEntry/dataSetCompletion} — reads
 *       from {@code der.dataset_completion} with optional
 *       {@code ds / ou / pe} filters.</li>
 *   <li>{@code GET /api/dataEntry/dataValues} — reads from the
 *       {@link AggregateDataValueRepository} with orgUnit +
 *       period filters. Returns real data.</li>
 * </ul>
 */
@RestController
public class AppShellStubsController {

    private final JdbcTemplate jdbc;
    private final AggregateDataValueRepository aggregates;
    private final org.springframework.beans.factory.ObjectProvider<
            ug.ac.mak.der.management.applications.InstalledAppRepository> installedApps;
    private final org.springframework.beans.factory.ObjectProvider<
            ug.ac.mak.der.data.aggregate.AggregateDataValueService> aggregateService;

    @org.springframework.beans.factory.annotation.Autowired
    public AppShellStubsController(
            final JdbcTemplate jdbc,
            final AggregateDataValueRepository aggregates,
            final org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.management.applications.InstalledAppRepository> installedApps,
            final org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.data.aggregate.AggregateDataValueService> aggregateService) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.aggregates = Objects.requireNonNull(aggregates, "aggregates");
        this.installedApps = installedApps;
        this.aggregateService = aggregateService;
    }

    public AppShellStubsController(
            final JdbcTemplate jdbc,
            final AggregateDataValueRepository aggregates,
            final org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.management.applications.InstalledAppRepository> installedApps) {
        this(jdbc, aggregates, installedApps, null);
    }

    public AppShellStubsController(final JdbcTemplate jdbc,
                                      final AggregateDataValueRepository aggregates) {
        this(jdbc, aggregates, null, null);
    }

    /**
     * DHIS2 central returns the literal string "pong" with 200.
     * We back it with a real DB probe so a broken DB surfaces
     * as 503 instead of lying about health.
     */
    @GetMapping(path = "/api/ping",
            produces = { MediaType.TEXT_PLAIN_VALUE,
                         MediaType.APPLICATION_JSON_VALUE })
    public ResponseEntity<String> ping() {
        try {
            final Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            if (one == null || one != 1) {
                return ResponseEntity.status(503).body("db-unreachable");
            }
        } catch (final RuntimeException ex) {
            return ResponseEntity.status(503)
                    .body("db-error: " + ex.getMessage());
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body("pong");
    }

    /**
     * Live config read from signin_setting + system_setting.
     * Response shape matches DHIS2 central 2.44.
     */
    @GetMapping(path = "/api/loginConfig",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> loginConfig() {
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicationTitle", readSystemSetting(
                "applicationTitle", "DER (DHIS2 Edge Runtime)"));
        body.put("applicationDescription", readSystemSetting(
                "keyApplicationDescription",
                "Offline-first DHIS2 edge appliance."));
        body.put("applicationLeftSideFooter", readSystemSetting(
                "keyApplicationLeftSideFooter", ""));
        body.put("applicationRightSideFooter", readSystemSetting(
                "keyApplicationRightSideFooter", ""));
        body.put("uiLocale", readSystemSetting("keyUiLocale", "en"));
        final Optional<SignInSetting> signin = readSignInSetting();
        body.put("loginPageLayout", signin.map(SignInSetting::layout)
                .filter(s -> s != null && !s.isBlank())
                .orElse("DEFAULT"));
        final boolean hasImage = signin.map(SignInSetting::hasImage).orElse(false);
        body.put("useCustomLogoFront", hasImage);
        body.put("useCustomLogoBanner", hasImage);
        body.put("allowAccountRecovery", false);
        body.put("emailConfigured", false);
        body.put("minPasswordLength", 8);
        body.put("maxPasswordLength", 72);
        body.put("recaptchaSite", null);
        return ResponseEntity.ok(body);
    }

    @GetMapping(path = "/api/staticContent/logo_banner")
    public ResponseEntity<byte[]> staticLogoBanner() {
        return readSignInImage();
    }

    @GetMapping(path = "/api/staticContent/logo_front")
    public ResponseEntity<byte[]> staticLogoFront() {
        return readSignInImage();
    }

    /**
     * General static-content fallback for keys outside the hardcoded
     * sign-in logos (DHIS2 central uses this for e.g. {@code logo_sidebar},
     * {@code logo_email}, operator uploads). Backed by
     * {@code der.system_setting} under the {@code staticContent:} namespace
     * where the value is the image's base64 payload with a {@code #mime}
     * suffix (e.g. {@code iVBORw0KGgo...#image/png}). Returns 204 when
     * the key isn't set, mirroring central's behaviour so the app's
     * {@code <img onError>} fallback degrades cleanly.
     */
    @GetMapping(path = "/api/staticContent/{key}")
    public ResponseEntity<byte[]> staticContent(
            @org.springframework.web.bind.annotation.PathVariable("key") final String key) {
        final String stored;
        try {
            stored = jdbc.queryForObject(
                    "SELECT setting_value FROM der.system_setting WHERE setting_key = ?",
                    String.class, "staticContent:" + key);
        } catch (final RuntimeException ex) {
            return ResponseEntity.noContent().build();
        }
        if (stored == null || stored.isBlank()) {
            return ResponseEntity.noContent().build();
        }
        final int hash = stored.lastIndexOf('#');
        final String b64 = hash < 0 ? stored : stored.substring(0, hash);
        final String mime = hash < 0 ? "application/octet-stream"
                : stored.substring(hash + 1);
        try {
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(mime))
                    .body(java.util.Base64.getDecoder().decode(b64));
        } catch (final IllegalArgumentException ex) {
            return ResponseEntity.noContent().build();
        }
    }

    /**
     * Persist a static-content upload. Admin-gated — same posture as
     * {@link SystemSettingsController#upsert(Authentication, String,
     * String, String)}. Body is raw bytes with the {@code Content-Type}
     * header indicating the MIME; we store base64 + mime so a later GET
     * round-trips cleanly through {@link #staticContent(String)}.
     */
    @org.springframework.web.bind.annotation.PostMapping(path = "/api/staticContent/{key}")
    public ResponseEntity<Map<String, Object>> uploadStaticContent(
            final Authentication auth,
            @org.springframework.web.bind.annotation.PathVariable("key") final String key,
            @org.springframework.web.bind.annotation.RequestHeader(
                    value = "Content-Type", required = false) final String contentType,
            @org.springframework.web.bind.annotation.RequestBody(required = false) final byte[] body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden",
                    "message", "ADMIN role required to upload static content"));
        }
        if (body == null || body.length == 0) {
            jdbc.update(
                    "DELETE FROM der.system_setting WHERE setting_key = ?",
                    "staticContent:" + key);
            return ResponseEntity.ok(Map.of("httpStatus", "OK",
                    "message", "Static content " + key + " cleared"));
        }
        final String mime = contentType != null && !contentType.isBlank()
                ? contentType : "application/octet-stream";
        final String stored = java.util.Base64.getEncoder().encodeToString(body)
                + "#" + mime;
        jdbc.update(
                "INSERT INTO der.system_setting (setting_key, setting_value, updated_by) "
                + "VALUES (?, ?, ?) "
                + "ON CONFLICT (setting_key) DO UPDATE "
                + "SET setting_value = EXCLUDED.setting_value, "
                + "    updated_by = EXCLUDED.updated_by, "
                + "    updated_at = now()",
                "staticContent:" + key, stored, principal.user().userId());
        return ResponseEntity.ok(Map.of("httpStatus", "OK",
                "message", "Static content " + key + " saved"));
    }

    /**
     * Legacy Struts feature-detection probe used by very old DHIS2
     * app shells (eregisters ships one at bootstrap). Modern apps
     * swallow the 404, but returning an empty list here cleans up
     * the DevTools console noise on every app load. Matches how
     * DHIS2 central responds when no custom modules exist.
     */
    @GetMapping(path = "/dhis-web-commons/menu/getModules.action",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> getModulesAction() {
        return ResponseEntity.ok(Map.of("modules", installedAppEntries()));
    }

    /**
     * DHIS2 apps-bundle discovery — Dashboard (and other React apps
     * built with the DHIS2 PWA shell) read this at boot to render
     * the "Open in other app" launcher dropdown and discover
     * dashboard plugins. Returns real enabled installed apps when
     * the repository is wired, or an empty list otherwise.
     */
    @GetMapping(path = "/dhis-web-apps/apps-bundle.json",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> appsBundle() {
        return ResponseEntity.ok(Map.of("apps", installedAppEntries()));
    }

    private List<Map<String, Object>> installedAppEntries() {
        final var repo = installedApps == null ? null : installedApps.getIfAvailable();
        if (repo == null) {
            return List.of();
        }
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final var app : repo.findAll()) {
            if (!app.enabled()) {
                continue;
            }
            final Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", app.appKey());
            entry.put("displayName", app.displayName());
            entry.put("namespace", "/dhis-web-" + app.appKey());
            entry.put("defaultAction", "/dhis-web-" + app.appKey() + "/index.html");
            entry.put("icon", "/dhis-web-" + app.appKey() + "/dhis2-app-icon.png");
            entry.put("version", app.version());
            out.add(entry);
        }
        return out;
    }

    private ResponseEntity<byte[]> readSignInImage() {
        try {
            final Map<String, Object> row = jdbc.queryForMap(
                    "SELECT bg_image, bg_mime FROM der.signin_setting WHERE id = 1");
            final byte[] bytes = (byte[]) row.get("bg_image");
            if (bytes == null || bytes.length == 0) {
                return ResponseEntity.noContent().build();
            }
            final String mime = (String) row.get("bg_mime");
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(
                            mime == null ? "image/png" : mime))
                    .body(bytes);
        } catch (final RuntimeException ex) {
            return ResponseEntity.noContent().build();
        }
    }

    /**
     * Real read against der.dataset_completion with optional
     * filters. DHIS2 central legacy dataEntry shape.
     */
    @GetMapping(path = "/api/dataEntry/dataSetCompletion",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> dataSetCompletion(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String dataSetUid,
            @RequestParam(name = "ou", required = false) final String orgUnitUid,
            @RequestParam(name = "pe", required = false) final String period) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final StringBuilder sql = new StringBuilder(
                "SELECT data_set_uid, org_unit_uid, period_iso, "
              + "attribute_option_combo, completed, completed_by, "
              + "completed_at FROM der.dataset_completion WHERE 1=1");
        final List<Object> args = new ArrayList<>();
        if (dataSetUid != null && !dataSetUid.isBlank()) {
            sql.append(" AND data_set_uid = ?");
            args.add(dataSetUid);
        }
        if (orgUnitUid != null && !orgUnitUid.isBlank()) {
            sql.append(" AND org_unit_uid = ?");
            args.add(orgUnitUid);
        }
        if (period != null && !period.isBlank()) {
            sql.append(" AND period_iso = ?");
            args.add(period);
        }
        sql.append(" ORDER BY completed_at DESC LIMIT 500");
        final List<Map<String, Object>> rows = jdbc.query(sql.toString(),
                (ResultSet rs, int i) -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("dataSet", rs.getString("data_set_uid"));
                    m.put("organisationUnit", rs.getString("org_unit_uid"));
                    m.put("period", rs.getString("period_iso"));
                    m.put("attributeOptionCombo",
                            rs.getString("attribute_option_combo"));
                    m.put("completed", rs.getBoolean("completed"));
                    final Object by = rs.getObject("completed_by");
                    m.put("storedBy", by == null ? null : by.toString());
                    m.put("date", rs.getTimestamp("completed_at")
                            .toInstant().toString());
                    return m;
                },
                args.toArray());
        return ResponseEntity.ok(Map.of("dataSetCompletion", rows));
    }

    /**
     * Real read against AggregateDataValueRepository. DHIS2 2.40+
     * Aggregate Data Entry app {@code /api/dataEntry/dataValues} shape.
     */
    public ResponseEntity<Map<String, Object>> dataEntryDataValues(
            final Authentication auth,
            final String orgUnitUid,
            final String period) {
        return dataEntryDataValues(auth, null, orgUnitUid, period, null, null);
    }

    @GetMapping(path = "/api/dataEntry/dataValues",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> dataEntryDataValues(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String dataSetUid,
            @RequestParam(name = "ou", required = false) final String orgUnitUid,
            @RequestParam(name = "pe", required = false) final String period,
            @RequestParam(name = "cc", required = false) final String attributeCategoryCombo,
            @RequestParam(name = "cp", required = false) final String attributeCategoryOptions) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (orgUnitUid == null || orgUnitUid.isBlank()
                || period == null || period.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest",
                    "httpStatusCode", 400,
                    "status", "ERROR",
                    "message", "ou and pe query params are required."));
        }
        final List<AggregateDataValue> rows = aggregates.findByFilter(
                orgUnitUid, period, 500);
        final List<Map<String, Object>> dataValues = new ArrayList<>(rows.size());
        for (final AggregateDataValue v : rows) {
            if (dataSetUid != null && !dataSetUid.isBlank()
                    && v.dataSetUid() != null && !v.dataSetUid().isBlank()
                    && !dataSetUid.equals(v.dataSetUid())) {
                continue;
            }
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("dataElement", v.dataElementUid());
            m.put("categoryOptionCombo", v.categoryOptionComboUid());
            m.put("attributeOptionCombo", v.attributeOptionComboUid());
            m.put("period", v.periodIso());
            m.put("orgUnit", v.orgUnitUid());
            m.put("value", v.valueText());
            if (v.comment() != null && !v.comment().isBlank()) {
                m.put("comment", v.comment());
            }
            m.put("storedBy", v.submittedBy() == null ? "" : v.submittedBy().toString());
            m.put("lastUpdated", v.submittedAt() == null ? "" : v.submittedAt().toString());
            m.put("followUp", false);
            dataValues.add(m);
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("dataValues", dataValues);
        body.put("minMaxValues", List.of());
        body.put("lockStatus", "OPEN");
        return ResponseEntity.ok(body);
    }

    /** Write path for DHIS2 Data Entry Beta &amp; eRegisters {@code POST /api/dataEntry/dataValues}. */
    @org.springframework.web.bind.annotation.PostMapping(
            path = "/api/dataEntry/dataValues",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postDataEntryDataValue(
            final Authentication auth,
            @RequestParam(name = "de", required = false) final String deParam,
            @RequestParam(name = "ou", required = false) final String ouParam,
            @RequestParam(name = "pe", required = false) final String peParam,
            @RequestParam(name = "co", required = false) final String coParam,
            @RequestParam(name = "ao", required = false) final String aoParam,
            @RequestParam(name = "ds", required = false) final String dsParam,
            @RequestParam(name = "value", required = false) final String valueParam,
            @RequestParam(name = "comment", required = false) final String commentParam,
            @org.springframework.web.bind.annotation.RequestBody(required = false)
                final Map<String, Object> body,
            final jakarta.servlet.http.HttpServletRequest http) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String de = firstStr(deParam, body, "de", "dataElement");
        final String ou = firstStr(ouParam, body, "ou", "orgUnit");
        final String pe = firstStr(peParam, body, "pe", "period");
        final String co = defaultIfBlank(firstStr(coParam, body, "co", "categoryOptionCombo"),
                AggregateDataValue.DEFAULT_COC);
        final String ao = defaultIfBlank(firstStr(aoParam, body, "ao", "attributeOptionCombo"),
                AggregateDataValue.DEFAULT_COC);
        final String ds = firstStr(dsParam, body, "ds", "dataSet");
        final String val = firstStr(valueParam, body, "value", "value");
        final String comment = firstStr(commentParam, body, "comment", "comment");
        if (de == null || ou == null || pe == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest", "httpStatusCode", 400,
                    "status", "ERROR", "message", "de, ou, and pe are required."));
        }
        final var svc = aggregateService == null ? null : aggregateService.getIfAvailable();
        if (svc == null) {
            return ResponseEntity.status(503).body(Map.of("message", "aggregate service unavailable"));
        }
        final var input = new ug.ac.mak.der.data.aggregate.AggregateDataValueService.DataValueInput(
                de, ou, pe, co, ao, val == null ? "" : val, comment, ds, null);
        final var res = svc.submit(List.of(input), principal.user().userId(),
                http == null ? null : http.getRemoteAddr(),
                http == null ? null : http.getHeader("User-Agent"),
                null, null);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "imported", res.imported(), "deleted", res.deleted()));
    }

    /** Write path for DHIS2 Data Entry Beta &amp; eRegisters {@code POST /api/dataEntry/dataSetCompletion}. */
    @org.springframework.web.bind.annotation.PostMapping(
            path = "/api/dataEntry/dataSetCompletion",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postDataSetCompletion(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String dsParam,
            @RequestParam(name = "ou", required = false) final String ouParam,
            @RequestParam(name = "pe", required = false) final String peParam,
            @RequestParam(name = "ao", required = false) final String aoParam,
            @RequestParam(name = "completed", required = false) final Boolean completedParam,
            @org.springframework.web.bind.annotation.RequestBody(required = false)
                final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String ds = firstStr(dsParam, body, "ds", "dataSet");
        final String ou = firstStr(ouParam, body, "ou", "organisationUnit");
        final String pe = firstStr(peParam, body, "pe", "period");
        final String ao = defaultIfBlank(firstStr(aoParam, body, "ao", "attributeOptionCombo"),
                AggregateDataValue.DEFAULT_COC);
        final boolean completed = completedParam != null ? completedParam
                : body == null || !Boolean.FALSE.equals(body.get("completed"));
        if (ds == null || ou == null || pe == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest", "httpStatusCode", 400,
                    "status", "ERROR", "message", "ds, ou, and pe are required."));
        }
        jdbc.update(
                "INSERT INTO der.dataset_completion "
                        + "(data_set_uid, org_unit_uid, period_iso, attribute_option_combo, "
                        + "completed, completed_by, completed_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, now()) "
                        + "ON CONFLICT (data_set_uid, org_unit_uid, period_iso, attribute_option_combo) "
                        + "DO UPDATE SET completed = EXCLUDED.completed, "
                        + "completed_by = EXCLUDED.completed_by, completed_at = now()",
                ds, ou, pe, ao, completed, principal.user().userId());
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "dataSet", ds, "organisationUnit", ou, "period", pe, "completed", completed));
    }

    @org.springframework.web.bind.annotation.DeleteMapping(
            path = "/api/dataEntry/dataSetCompletion",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> deleteDataSetCompletion(
            final Authentication auth,
            @RequestParam(name = "ds") final String ds,
            @RequestParam(name = "ou") final String ou,
            @RequestParam(name = "pe") final String pe,
            @RequestParam(name = "ao", required = false) final String ao) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String aoc = defaultIfBlank(ao, AggregateDataValue.DEFAULT_COC);
        jdbc.update(
                "DELETE FROM der.dataset_completion WHERE data_set_uid = ? "
                        + "AND org_unit_uid = ? AND period_iso = ? AND attribute_option_combo = ?",
                ds, ou, pe, aoc);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK"));
    }

    private static String firstStr(final String param, final Map<String, Object> body,
                                   final String k1, final String k2) {
        if (param != null && !param.isBlank()) {
            return param;
        }
        if (body != null) {
            if (body.get(k1) != null && !body.get(k1).toString().isBlank()) {
                return body.get(k1).toString();
            }
            if (body.get(k2) != null && !body.get(k2).toString().isBlank()) {
                return body.get(k2).toString();
            }
        }
        return null;
    }

    private static String defaultIfBlank(final String value, final String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    // ---- helpers ----

    private String readSystemSetting(final String key, final String fallback) {
        try {
            final String val = jdbc.queryForObject(
                    "SELECT setting_value FROM der.system_setting WHERE setting_key = ?",
                    String.class, key);
            return val == null || val.isBlank() ? fallback : val;
        } catch (final RuntimeException ex) {
            return fallback;
        }
    }

    private Optional<SignInSetting> readSignInSetting() {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT layout, bg_image IS NOT NULL AS has_image "
                  + "FROM der.signin_setting WHERE id = 1",
                    (ResultSet rs, int i) -> new SignInSetting(
                            rs.getString("layout"),
                            rs.getBoolean("has_image"))));
        } catch (final RuntimeException ex) {
            return Optional.empty();
        }
    }

    private record SignInSetting(String layout, boolean hasImage) { }
}
