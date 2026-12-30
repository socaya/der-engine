package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService.DataValueInput;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflow.SystemWorkflowService;

/**
 * DER's emulation of {@code GET / POST /api/dataValueSets} across DHIS2 2.41–2.44.
 *
 * <p>Supports multi-value {@code dataSet}, {@code orgUnit}, {@code period},
 * {@code startDate}/{@code endDate}, {@code children=true} (OU subtree walk),
 * {@code lastUpdated}, {@code dryRun=true}, {@code importStrategy}, and
 * {@code dataElementIdScheme}/{@code orgUnitIdScheme} ({@code UID}/{@code CODE}).</p>
 */
@RestController
@RequestMapping(path = "/api/dataValueSets", produces = MediaType.APPLICATION_JSON_VALUE)
public class DataValueSetsController {

    private final AggregateDataValueService service;
    private final AggregateDataValueRepository values;
    private final SystemWorkflowService systemWorkflows;
    private final Clock clock;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public DataValueSetsController(final AggregateDataValueService service,
                                    final AggregateDataValueRepository values,
                                    final SystemWorkflowService systemWorkflows,
                                    final Clock clock,
                                    final org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.service = service;
        this.values = values;
        this.systemWorkflows = systemWorkflows;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    /** Backwards-compatible 6-arg overload for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> get(final Authentication authentication,
                                                    final String dataSet,
                                                    final String orgUnit,
                                                    final String period,
                                                    final String attributeOptionCombo,
                                                    final int limit) {
        return get(authentication,
                dataSet == null ? null : List.of(dataSet),
                orgUnit == null ? null : List.of(orgUnit),
                period == null ? null : List.of(period),
                attributeOptionCombo, false, null, null, null, limit);
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(
            final Authentication authentication,
            @RequestParam(name = "dataSet", required = false) final List<String> dataSets,
            @RequestParam(name = "orgUnit", required = false) final List<String> orgUnits,
            @RequestParam(name = "period", required = false) final List<String> periods,
            @RequestParam(name = "attributeOptionCombo", required = false) final String attributeOptionCombo,
            @RequestParam(name = "children", defaultValue = "false") final boolean children,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "lastUpdated", required = false) final String lastUpdated,
            @RequestParam(name = "limit", defaultValue = "500") final int limit) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Set<String> dsSet = cleanSet(dataSets);
        final Set<String> peSet = cleanSet(periods);
        final List<String> seedOus = new ArrayList<>(cleanSet(orgUnits));
        final List<String> effectiveOus = children && !seedOus.isEmpty()
                ? OrgUnitTreeHelper.expand(jdbc, seedOus, "DESCENDANTS", null)
                : seedOus;

        final List<AggregateDataValue> rows;
        if (effectiveOus.size() <= 1 && peSet.size() <= 1) {
            final String singleOu = effectiveOus.isEmpty() ? null : effectiveOus.get(0);
            final String singlePe = peSet.isEmpty() ? null : peSet.iterator().next();
            rows = values.findByFilter(singleOu, singlePe, limit);
        } else {
            final List<AggregateDataValue> merged = new ArrayList<>();
            final List<String> queryOus = effectiveOus.isEmpty() ? List.of("") : effectiveOus;
            final List<String> queryPes = peSet.isEmpty() ? List.of("") : new ArrayList<>(peSet);
            for (final String ou : queryOus) {
                for (final String pe : queryPes) {
                    merged.addAll(values.findByFilter(
                            ou.isEmpty() ? null : ou,
                            pe.isEmpty() ? null : pe, limit));
                }
            }
            rows = merged;
        }

        final List<AggregateDataValue> filtered = new ArrayList<>(rows.size());
        for (final AggregateDataValue v : rows) {
            if (!dsSet.isEmpty()
                    && v.dataSetUid() != null && !v.dataSetUid().isBlank()
                    && !dsSet.contains(v.dataSetUid())) {
                continue;
            }
            if (attributeOptionCombo != null && !attributeOptionCombo.isBlank()
                    && !attributeOptionCombo.equals(v.attributeOptionComboUid())) {
                continue;
            }
            if (lastUpdated != null && !lastUpdated.isBlank()
                    && v.submittedAt() != null
                    && v.submittedAt().toString().compareTo(lastUpdated) < 0) {
                continue;
            }
            if (!matchesDateWindow(v.periodIso(), startDate, endDate)) {
                continue;
            }
            filtered.add(v);
        }

        final Set<UUID> submitterIds = new HashSet<>();
        for (final AggregateDataValue v : filtered) {
            if (v.submittedBy() != null) {
                submitterIds.add(v.submittedBy());
            }
        }
        final Map<UUID, String> usernameByUserId = resolveUsernames(submitterIds);
        final List<Map<String, Object>> dataValues = new ArrayList<>(filtered.size());
        for (final AggregateDataValue v : filtered) {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("dataElement", v.dataElementUid());
            m.put("orgUnit", v.orgUnitUid());
            m.put("period", v.periodIso());
            m.put("categoryOptionCombo", v.categoryOptionComboUid());
            m.put("attributeOptionCombo", v.attributeOptionComboUid());
            m.put("value", v.valueText());
            if (v.comment() != null && !v.comment().isBlank()) {
                m.put("comment", v.comment());
            }
            final String username = v.submittedBy() == null ? null : usernameByUserId.get(v.submittedBy());
            final String subId = v.submittedBy() == null ? "system" : v.submittedBy().toString();
            m.put("stored_by", subId);
            m.put("storedBy", username != null ? username : subId);
            if (username != null) {
                m.put("stored_by_username", username);
            }
            final String ts = v.submittedAt() == null ? Instant.now(clock).toString()
                    : v.submittedAt().toString();
            m.put("created", ts);
            m.put("lastUpdated", ts);
            m.put("followup", false);
            dataValues.add(m);
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        if (dsSet.size() == 1) {
            body.put("dataSet", dsSet.iterator().next());
        }
        if (seedOus.size() == 1) {
            body.put("orgUnit", seedOus.get(0));
        }
        if (peSet.size() == 1) {
            body.put("period", peSet.iterator().next());
        }
        body.put("dataValues", dataValues);
        body.put("derServerDate", Instant.now(clock).toString());
        return ResponseEntity.ok(body);
    }

    /** Backwards-compatible 3-arg overload for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> post(final DataValueSetsRequest body,
                                                     final Authentication authentication,
                                                     final HttpServletRequest http) {
        return post(body, false, "CREATE_AND_UPDATE", "UID", "UID", authentication, http);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> post(
            @RequestBody final DataValueSetsRequest body,
            @RequestParam(name = "dryRun", defaultValue = "false") final boolean dryRun,
            @RequestParam(name = "importStrategy", defaultValue = "CREATE_AND_UPDATE")
                final String importStrategy,
            @RequestParam(name = "dataElementIdScheme", defaultValue = "UID")
                final String dataElementIdScheme,
            @RequestParam(name = "orgUnitIdScheme", defaultValue = "UID")
                final String orgUnitIdScheme,
            final Authentication authentication,
            final HttpServletRequest http) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (body.dataValues() == null || body.dataValues().isEmpty()) {
            return ResponseEntity.badRequest().body(summary(0, 0, List.of(
                    Map.of("object", "root", "value", "dataValues array is required"))));
        }
        if (body.dataSet() == null || body.dataSet().isBlank()) {
            return ResponseEntity.badRequest().body(summary(0, 0, List.of(
                    Map.of("object", "dataSet",
                            "value", "dataSet is required (DER policy)"))));
        }
        final String defaultCoc = body.categoryOptionCombo() == null
                ? AggregateDataValue.DEFAULT_COC : body.categoryOptionCombo();
        final String defaultAoc = body.attributeOptionCombo() == null
                ? AggregateDataValue.DEFAULT_COC : body.attributeOptionCombo();

        final boolean deByCode = "CODE".equalsIgnoreCase(dataElementIdScheme);
        final boolean ouByCode = "CODE".equalsIgnoreCase(orgUnitIdScheme);
        final boolean isDelete = "DELETE".equalsIgnoreCase(importStrategy);

        final String envelopeDataSet = body.dataSet();
        final String envelopeOrgUnit = body.orgUnit() == null ? ""
                : (ouByCode ? resolveUidByCode("der.metadata_organisation_unit", body.orgUnit()) : body.orgUnit());
        final String envelopePeriod = body.period() == null ? "" : body.period();

        if (dryRun) {
            final List<Map<String, Object>> conflicts = new ArrayList<>();
            int valid = 0;
            for (final DataValueRow row : body.dataValues()) {
                final String de = row.dataElement();
                final String ou = row.orgUnit() != null ? row.orgUnit() : envelopeOrgUnit;
                final String pe = row.period() != null ? row.period() : envelopePeriod;
                if (de == null || de.isBlank() || ou == null || ou.isBlank()
                        || pe == null || pe.isBlank()) {
                    conflicts.add(Map.of("object", String.valueOf(de),
                            "value", "dataElement, orgUnit, and period are required"));
                } else {
                    valid++;
                }
            }
            final Map<String, Object> res = summary(
                    isDelete ? 0 : valid, conflicts.size(), isDelete ? valid : 0,
                    conflicts, Instant.now(clock));
            res.put("dryRun", true);
            return ResponseEntity.ok(res);
        }

        final UUID webAppRunId = (envelopeOrgUnit.isBlank() || envelopePeriod.isBlank())
                ? null
                : systemWorkflows.ensureWebAppCaptureRun(
                        envelopeDataSet, envelopeOrgUnit, envelopePeriod, principal.userId());
        final List<DataValueInput> inputs = new ArrayList<>(body.dataValues().size());
        for (final DataValueRow row : body.dataValues()) {
            final String resolvedDe = deByCode && row.dataElement() != null
                    ? resolveUidByCode("der.metadata_data_element", row.dataElement())
                    : row.dataElement();
            final String rawOu = row.orgUnit() != null ? row.orgUnit() : envelopeOrgUnit;
            final String resolvedOu = ouByCode && rawOu != null
                    ? resolveUidByCode("der.metadata_organisation_unit", rawOu)
                    : rawOu;
            inputs.add(new DataValueInput(
                    resolvedDe,
                    resolvedOu,
                    row.period() != null ? row.period() : body.period(),
                    row.categoryOptionCombo() != null ? row.categoryOptionCombo() : defaultCoc,
                    row.attributeOptionCombo() != null ? row.attributeOptionCombo() : defaultAoc,
                    isDelete ? "" : row.value(),
                    row.comment(),
                    envelopeDataSet,
                    webAppRunId
            ));
        }

        final String deviceHeader = http.getHeader("X-DER-Device-Id");
        UUID deviceId = null;
        if (deviceHeader != null && !deviceHeader.isBlank()) {
            try {
                deviceId = UUID.fromString(deviceHeader.trim());
            } catch (IllegalArgumentException ignored) { }
        }
        final String opIdHeader = http.getHeader("X-DER-Operation-Id") != null
                ? http.getHeader("X-DER-Operation-Id")
                : http.getHeader("Idempotency-Key");
        UUID clientOpId = null;
        if (opIdHeader != null && !opIdHeader.isBlank()) {
            try {
                clientOpId = UUID.fromString(opIdHeader.trim());
            } catch (IllegalArgumentException ignored) { }
        }
        final Integer baseRev = parseIntHeader(http.getHeader("X-DER-Base-Revision"));
        final Long metaSnap = parseLongHeader(http.getHeader("X-DER-Metadata-Snapshot"));
        final AggregateDataValueService.ImportSummary result = (clientOpId != null
                || baseRev != null || metaSnap != null)
                ? service.submit(
                        inputs, principal.userId(),
                        http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                        http.getHeader("X-DER-Referral-Next-Hop"),
                        deviceId, clientOpId, baseRev, metaSnap)
                : service.submit(
                        inputs, principal.userId(),
                        http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                        http.getHeader("X-DER-Referral-Next-Hop"),
                        deviceId);

        final Instant now = Instant.now(clock);
        return ResponseEntity.ok(summary(
                result.imported(), result.ignored(), result.deleted(),
                result.conflicts().stream()
                        .map(c -> {
                            final Map<String, Object> m = new LinkedHashMap<>();
                            m.put("object", c.key());
                            m.put("value", c.reason());
                            return m;
                        })
                        .toList(), now));
    }

    private String resolveUidByCode(final String table, final String codeOrUid) {
        if (jdbc == null || codeOrUid == null || codeOrUid.isBlank()) {
            return codeOrUid;
        }
        try {
            final String found = jdbc.queryForObject(
                    "SELECT dhis2_uid FROM " + table + " WHERE payload->>'code' = ? LIMIT 1",
                    String.class, codeOrUid);
            return found != null && !found.isBlank() ? found : codeOrUid;
        } catch (final DataAccessException ignored) {
            return codeOrUid;
        }
    }

    private static Set<String> cleanSet(final List<String> raw) {
        final Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (final String item : raw) {
                if (item == null || item.isBlank()) {
                    continue;
                }
                for (final String part : item.split("[,;]")) {
                    final String trimmed = part.trim();
                    if (!trimmed.isEmpty()) {
                        out.add(trimmed);
                    }
                }
            }
        }
        return out;
    }

    private static boolean matchesDateWindow(final String periodIso,
                                             final String startDate,
                                             final String endDate) {
        if ((startDate == null || startDate.isBlank())
                && (endDate == null || endDate.isBlank())) {
            return true;
        }
        if (periodIso == null || periodIso.length() < 4) {
            return true;
        }
        final String approxDate = periodToApproxDate(periodIso);
        if (approxDate == null) {
            return true;
        }
        if (startDate != null && startDate.length() >= 10
                && approxDate.compareTo(startDate.substring(0, 10)) < 0) {
            return false;
        }
        if (endDate != null && endDate.length() >= 10
                && approxDate.compareTo(endDate.substring(0, 10)) > 0) {
            return false;
        }
        return true;
    }

    private static String periodToApproxDate(final String pe) {
        final String p = pe.trim().toUpperCase(Locale.ROOT);
        if (p.matches("\\d{8}")) {
            return p.substring(0, 4) + "-" + p.substring(4, 6) + "-" + p.substring(6, 8);
        }
        if (p.matches("\\d{6}")) {
            return p.substring(0, 4) + "-" + p.substring(4, 6) + "-01";
        }
        if (p.matches("\\d{4}")) {
            return p + "-01-01";
        }
        if (p.matches("\\d{4}Q[1-4]")) {
            final int q = p.charAt(5) - '0';
            final int m = (q - 1) * 3 + 1;
            return p.substring(0, 4) + "-" + String.format("%02d", m) + "-01";
        }
        if (p.matches("\\d{4}0[1-6]B")) {
            final int b = Integer.parseInt(p.substring(4, 6));
            final int m = (b - 1) * 2 + 1;
            return p.substring(0, 4) + "-" + String.format("%02d", m) + "-01";
        }
        if (p.matches("\\d{4}S[12]")) {
            final int s = p.charAt(5) - '0';
            return p.substring(0, 4) + (s == 1 ? "-01-01" : "-07-01");
        }
        if (p.matches("\\d{4}W\\d{1,2}")) {
            final int yr = Integer.parseInt(p.substring(0, 4));
            final int wk = Math.max(1, Math.min(52, Integer.parseInt(p.substring(5))));
            return java.time.LocalDate.ofYearDay(yr, Math.min(365, (wk - 1) * 7 + 1)).toString();
        }
        if (p.matches("\\d{4}BIW\\d{1,2}")) {
            final int yr = Integer.parseInt(p.substring(0, 4));
            final int bw = Math.max(1, Math.min(26, Integer.parseInt(p.substring(7))));
            return java.time.LocalDate.ofYearDay(yr, Math.min(365, (bw - 1) * 14 + 1)).toString();
        }
        if (p.matches("\\d{4}(APRIL|JULY|OCT|NOV)")) {
            final String yr = p.substring(0, 4);
            final String suffix = p.substring(4);
            return switch (suffix) {
                case "APRIL" -> yr + "-04-01";
                case "JULY" -> yr + "-07-01";
                case "OCT" -> yr + "-10-01";
                default -> yr + "-11-01";
            };
        }
        return null;
    }

    private static Integer parseIntHeader(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long parseLongHeader(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Map<String, Object> summary(final int imported, final int ignored,
                                                final List<Map<String, Object>> conflicts) {
        return summary(imported, ignored, 0, conflicts, Instant.now());
    }

    private static Map<String, Object> summary(final int imported, final int ignored,
                                                final int deleted,
                                                final List<Map<String, Object>> conflicts,
                                                final Instant now) {
        final Map<String, Object> importCount = new LinkedHashMap<>();
        importCount.put("imported", imported);
        importCount.put("updated", 0);
        importCount.put("ignored", ignored);
        importCount.put("deleted", deleted);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", conflicts.isEmpty() ? "SUCCESS" : "WARNING");
        body.put("importCount", importCount);
        body.put("conflicts", conflicts);
        body.put("dataSetComplete", false);
        body.put("responseType", "ImportSummary");
        body.put("derServerDate", now.toString());
        return body;
    }

    private Map<UUID, String> resolveUsernames(final Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        final StringBuilder placeholders = new StringBuilder();
        final Object[] args = new Object[ids.size()];
        int i = 0;
        for (final UUID id : ids) {
            if (i > 0) {
                placeholders.append(',');
            }
            placeholders.append('?');
            args[i++] = id;
        }
        final Map<UUID, String> out = new HashMap<>();
        jdbc.query(
                "SELECT user_id, username FROM der.edge_user WHERE user_id IN ("
                        + placeholders + ")",
                rs -> {
                    out.put(UUID.fromString(rs.getString(1)), rs.getString(2));
                }, args);
        return out;
    }

    public record DataValueSetsRequest(
            @JsonProperty("dataSet") String dataSet,
            @JsonProperty("orgUnit") String orgUnit,
            @JsonProperty("period") String period,
            @JsonProperty("categoryOptionCombo") String categoryOptionCombo,
            @JsonProperty("attributeOptionCombo") String attributeOptionCombo,
            @JsonProperty("dataValues") List<DataValueRow> dataValues
    ) { }

    public record DataValueRow(
            @JsonProperty("dataElement") String dataElement,
            @JsonProperty("orgUnit") String orgUnit,
            @JsonProperty("period") String period,
            @JsonProperty("categoryOptionCombo") String categoryOptionCombo,
            @JsonProperty("attributeOptionCombo") String attributeOptionCombo,
            @JsonProperty("value") String value,
            @JsonProperty("comment") String comment
    ) { }
}
