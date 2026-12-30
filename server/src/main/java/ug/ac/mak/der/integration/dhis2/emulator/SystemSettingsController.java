package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.Map;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DER-APPS-DHIS2-001 FR-EMU-002 — emulated {@code /api/systemSettings}
 * for DHIS2 apps that read or write appliance-wide settings. Any
 * authenticated user can read; writes require the ADMIN role so a
 * compromised dashboard can't rewrite the appliance's branding or
 * default date format.
 */
@RestController
@RequestMapping(path = "/api/systemSettings")
public class SystemSettingsController {

    private final SystemSettingsRepository repo;

    public SystemSettingsController(final SystemSettingsRepository repo) {
        this.repo = Objects.requireNonNull(repo, "repo");
    }

    /** Backward-compatible 0-arg helper for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> readAll() {
        return readAll(null);
    }

    /**
     * DHIS2 central merges the system-level defaults into the bulk
     * {@code /api/systemSettings} response, and supports optional
     * {@code ?key=k1&key=k2} filtering (used by Data Visualizer,
     * Dashboard, Maps, Line Listing, Capture, Aggregate Data Entry,
     * Settings, and User Profile).
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> readAll(
            @RequestParam(name = "key", required = false) final java.util.List<String> keys) {
        final Map<String, String> stored = repo.readAll();
        if (keys != null && !keys.isEmpty()) {
            final Map<String, Object> filtered = new java.util.LinkedHashMap<>();
            for (final String raw : keys) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                for (final String k : raw.split(",")) {
                    final String trimmed = k.trim();
                    if (trimmed.isEmpty() || isInternalKey(trimmed)) {
                        continue;
                    }
                    final String val = stored.containsKey(trimmed)
                            ? stored.get(trimmed) : defaultFor(trimmed);
                    filtered.put(trimmed, typedValue(trimmed, val));
                }
            }
            return ResponseEntity.ok(filtered);
        }
        final Map<String, Object> merged = new java.util.LinkedHashMap<>();
        for (final String k : KNOWN_DEFAULTED_KEYS) {
            merged.put(k, typedValue(k, defaultFor(k)));
        }
        for (final Map.Entry<String, String> e : stored.entrySet()) {
            if (!isInternalKey(e.getKey())) {
                merged.put(e.getKey(), typedValue(e.getKey(), e.getValue()));
            }
        }
        return ResponseEntity.ok(merged);
    }

    private static boolean isInternalKey(final String key) {
        return key == null
                || key.startsWith("staticContent:")
                || key.startsWith("sharing:")
                || key.startsWith("configuration:")
                || key.startsWith("dbLocale:")
                || key.startsWith("maintenance:")
                || key.startsWith("ouProfile:")
                || key.startsWith("stat:")
                || key.startsWith("followup:")
                || key.startsWith("approval:");
    }

    private static Object typedValue(final String key, final String raw) {
        if (raw == null) {
            return "";
        }
        final String trimmed = raw.trim();
        if (BOOLEAN_KEYS.contains(key)) {
            return Boolean.parseBoolean(trimmed);
        }
        if (INTEGER_KEYS.contains(key)) {
            try {
                return Integer.parseInt(trimmed);
            } catch (final NumberFormatException ignored) {
                return trimmed;
            }
        }
        return raw;
    }

    private static final java.util.Set<String> BOOLEAN_KEYS = java.util.Set.of(
            "keyHideDailyPeriods", "keyHideWeeklyPeriods", "keyHideBiWeeklyPeriods",
            "keyHideMonthlyPeriods", "keyHideBiMonthlyPeriods",
            "keyRespectMetaDataStartEndDatesInAnalyticsTableExport",
            "keyHideUnapprovedDataInAnalytics", "keyAcceptanceRequiredForApproval",
            "keyDashboardContextMenuItemSwitchViewType",
            "keyDashboardContextMenuItemOpenInRelevantApp",
            "keyDashboardContextMenuItemShowInterpretationsAndDetails",
            "keyDashboardContextMenuItemViewFullscreen",
            "keyAllowObjectAssignment", "keyCustomTranslationsEnabled",
            "keyDataImportStrictPeriods", "keyDataImportStrictDataElements",
            "keyDataImportStrictCategoryOptionCombos",
            "keyDataImportStrictOrganisationUnits",
            "keyDataImportRequireCategoryOptionCombo",
            "keyDataImportRequireAttributeOptionCombo");

    private static final java.util.Set<String> INTEGER_KEYS = java.util.Set.of(
            "keyIgnoreAnalyticsApprovalYearThreshold",
            "keyMinPasswordLength", "keyMaxPasswordLength");

    private static final java.util.List<String> KNOWN_DEFAULTED_KEYS =
            java.util.List.of(
                    "keyUiLocale", "keyDbLocale",
                    "keyAnalysisDisplayProperty", "keyAnalysisDigitGroupSeparator",
                    "keyAnalysisRelativePeriod",
                    "analyticsFinancialYearStart", "analyticsWeeklyStart",
                    "keyCalendar", "keyDateFormat",
                    "keyStyle", "applicationTitle", "keyFlag",
                    "keyHideDailyPeriods", "keyHideWeeklyPeriods",
                    "keyHideBiWeeklyPeriods", "keyHideMonthlyPeriods",
                    "keyHideBiMonthlyPeriods",
                    "keyDefaultBaseMap",
                    "keyDashboardContextMenuItemSwitchViewType",
                    "keyDashboardContextMenuItemOpenInRelevantApp",
                    "keyDashboardContextMenuItemShowInterpretationsAndDetails",
                    "keyDashboardContextMenuItemViewFullscreen",
                    "keyIgnoreAnalyticsApprovalYearThreshold",
                    "keyRespectMetaDataStartEndDatesInAnalyticsTableExport",
                    "keyHideUnapprovedDataInAnalytics",
                    "keyAcceptanceRequiredForApproval",
                    "keyAllowObjectAssignment",
                    "keyMinPasswordLength", "keyMaxPasswordLength");

    /**
     * DHIS2 central content-negotiates
     * {@code /api/systemSettings/<key>} the same way as
     * {@link UserSettingsController#read}: {@code
     * application/json} gets a JSON-encoded string, text/plain
     * gets the raw value. The d2 app-runtime library sends
     * {@code Accept: application/json}, so both media types must
     * be produced to avoid 404 content-type-mismatch at bootstrap.
     */
    @GetMapping(path = "/{key}", produces = {
            MediaType.APPLICATION_JSON_VALUE,
            MediaType.TEXT_PLAIN_VALUE })
    public ResponseEntity<?> read(@PathVariable("key") final String key,
                                      @org.springframework.web.bind.annotation.RequestHeader(
                                              value = "Accept", required = false)
                                          final String accept) {
        String value = repo.read(key);
        if (value == null) {
            value = defaultFor(key);
        }
        final boolean wantsJson = accept != null && accept.contains("application/json");
        if (wantsJson) {
            // DHIS2 central returns {<key>: value} as the JSON body —
            // the d2 app-runtime resource query unwraps that as
            // data.<queryKey>.<key>, so Data Visualizer's period
            // picker does e.g.
            //   const anchor = data.financialYearStart.analyticsFinancialYearStart
            // Returning a bare "value" leaves data.financialYearStart
            // equal to the string "FINANCIAL_YEAR_JULY", and the
            // nested property access evaluates to undefined — which
            // leaves the Period Type dropdown empty + crashes
            // downstream in hasLevelPrefix.
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(key, typedValue(key, value)));
        }
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_PLAIN)
                .body(value);
    }

    private static String defaultFor(final String key) {
        return switch (key) {
            case "keyUiLocale", "keyDbLocale" -> "en";
            case "keyAnalysisDisplayProperty" -> "name";
            case "keyAnalysisDigitGroupSeparator" -> "SPACE";
            case "keyCalendar" -> "iso8601";
            case "keyDateFormat" -> "yyyy-MM-dd";
            case "keyStyle" -> "light_blue/light_blue.css";
            case "applicationTitle" -> "DHIS 2";
            case "keyFlag" -> "dhis2";
            case "analyticsFinancialYearStart" -> "FINANCIAL_YEAR_JULY";
            case "analyticsWeeklyStart" -> "MONDAY";
            case "keyAnalysisRelativePeriod" -> "LAST_12_MONTHS";
            case "keyDefaultBaseMap" -> "osmLight";
            case "keyDashboardContextMenuItemSwitchViewType",
                 "keyDashboardContextMenuItemOpenInRelevantApp",
                 "keyDashboardContextMenuItemShowInterpretationsAndDetails",
                 "keyDashboardContextMenuItemViewFullscreen",
                 "keyAllowObjectAssignment" -> "true";
            case "keyIgnoreAnalyticsApprovalYearThreshold" -> "-1";
            case "keyMinPasswordLength" -> "8";
            case "keyMaxPasswordLength" -> "72";
            case "keyHideDailyPeriods",
                 "keyHideWeeklyPeriods",
                 "keyHideBiWeeklyPeriods",
                 "keyHideMonthlyPeriods",
                 "keyHideBiMonthlyPeriods",
                 "keyRespectMetaDataStartEndDatesInAnalyticsTableExport",
                 "keyHideUnapprovedDataInAnalytics",
                 "keyAcceptanceRequiredForApproval",
                 "keyDataImportStrictPeriods",
                 "keyDataImportStrictDataElements",
                 "keyDataImportStrictCategoryOptionCombos",
                 "keyDataImportStrictOrganisationUnits",
                 "keyDataImportRequireCategoryOptionCombo",
                 "keyDataImportRequireAttributeOptionCombo" -> "false";
            default -> "";
        };
    }

    @PostMapping(path = "/{key}")
    public ResponseEntity<Map<String, Object>> upsert(
            final Authentication auth,
            @PathVariable("key") final String key,
            @RequestParam(value = "value", required = false) final String queryValue,
            @RequestBody(required = false) final String body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!hasAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden",
                    "message", "ADMIN role required to write system settings"));
        }
        final String value = queryValue != null ? queryValue
                : body != null ? body : "";
        repo.upsert(key, value, principal.user().userId());
        return ResponseEntity.ok(Map.of("httpStatus", "OK",
                "message", "System setting " + key + " saved"));
    }

    @DeleteMapping(path = "/{key}")
    public ResponseEntity<Map<String, Object>> delete(
            final Authentication auth,
            @PathVariable("key") final String key) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!hasAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden",
                    "message", "ADMIN role required to clear system settings"));
        }
        repo.delete(key);
        return ResponseEntity.ok(Map.of("httpStatus", "OK",
                "message", "System setting " + key + " cleared"));
    }

    /**
     * DHIS2 bulk upsert — the Settings app POSTs the full edited
     * form as {@code {"key1": "value1", "key2": "value2"}}. Central
     * walks the map and writes each in a single transaction; DER
     * does the same via per-key upsert for simplicity (each key is
     * independent so there's no cross-key invariant to protect).
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> bulkUpsert(
            final Authentication auth,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!hasAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden",
                    "message", "ADMIN role required to write system settings"));
        }
        if (body == null || body.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest",
                    "message", "body required (JSON object of key/value pairs)"));
        }
        int written = 0;
        for (final Map.Entry<String, Object> e : body.entrySet()) {
            repo.upsert(e.getKey(),
                    e.getValue() == null ? "" : e.getValue().toString(),
                    principal.user().userId());
            written++;
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK",
                "written", written,
                "message", written + " system setting(s) saved"));
    }

    /**
     * 2.42+ bulk delete — the Settings app calls
     * {@code DELETE /api/systemSettings?key=k1,k2} when the operator
     * clears one or more keys. Pre-2.42 clients fall back to per-key
     * {@link #delete(Authentication, String)}; both share the same
     * underlying repo call so behaviour is consistent.
     */
    @DeleteMapping
    public ResponseEntity<Map<String, Object>> bulkDelete(
            final Authentication auth,
            @RequestParam(value = "key", required = false) final String keysCsv,
            @RequestBody(required = false) final Object body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!hasAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden",
                    "message", "ADMIN role required to clear system settings"));
        }
        final java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        if (keysCsv != null && !keysCsv.isBlank()) {
            for (final String k : keysCsv.split(",")) {
                final String t = k.trim();
                if (!t.isEmpty()) {
                    keys.add(t);
                }
            }
        }
        if (body instanceof java.util.List<?> list) {
            for (final Object o : list) {
                if (o instanceof String s && !s.isBlank()) {
                    keys.add(s);
                }
            }
        }
        if (keys.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest",
                    "message", "key(s) required (?key=k1,k2 or JSON body list)"));
        }
        int cleared = 0;
        for (final String k : keys) {
            cleared += repo.delete(k);
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK",
                "cleared", cleared));
    }

    private static boolean hasAdmin(final EdgeUserPrincipal principal) {
        return principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
