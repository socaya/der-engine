package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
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

import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflow.SystemWorkflowService;
import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService.DataValueInput;

/**
 * DER's emulation of {@code POST /api/dataValueSets}.
 *
 * <p>Accepts the DHIS2 2.44 {@code dataValueSets} JSON envelope — a top-level
 * {@code dataValues} array where each element carries the full compound key
 * plus a value and optional comment. Values optionally share a dataset-level
 * {@code dataSet / orgUnit / period} default that per-row fields can
 * override; the controller flattens that into per-row inputs before passing
 * to {@link AggregateDataValueService}.</p>
 *
 * <p>Response shape is DHIS2 2.44's {@code ImportSummary} with
 * {@code status / imported / updated / ignored / importOptions / conflicts}
 * so stock DHIS2 clients receive what they expect.</p>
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

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(final Authentication authentication,
                                                    @RequestParam(name = "dataSet", required = false) final String dataSet,
                                                    @RequestParam(name = "orgUnit", required = false) final String orgUnit,
                                                    @RequestParam(name = "period", required = false) final String period,
                                                    @RequestParam(name = "attributeOptionCombo", required = false) final String attributeOptionCombo,
                                                    @RequestParam(name = "limit", defaultValue = "500") final int limit) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<AggregateDataValue> rows = values.findByFilter(orgUnit, period, limit);
        final List<AggregateDataValue> filtered = new ArrayList<>(rows.size());
        for (final AggregateDataValue v : rows) {
            if (dataSet != null && !dataSet.isBlank()
                    && v.dataSetUid() != null && !v.dataSetUid().isBlank()
                    && !dataSet.equals(v.dataSetUid())) {
                continue;
            }
            if (attributeOptionCombo != null && !attributeOptionCombo.isBlank()
                    && !attributeOptionCombo.equals(v.attributeOptionComboUid())) {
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
            final String username = usernameByUserId.get(v.submittedBy());
            m.put("stored_by", v.submittedBy().toString());
            m.put("storedBy", username != null ? username : v.submittedBy().toString());
            if (username != null) {
                m.put("stored_by_username", username);
            }
            m.put("created", v.submittedAt().toString());
            m.put("lastUpdated", v.submittedAt().toString());
            m.put("followup", false);
            dataValues.add(m);
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        if (dataSet != null && !dataSet.isBlank()) {
            body.put("dataSet", dataSet);
        }
        if (orgUnit != null && !orgUnit.isBlank()) {
            body.put("orgUnit", orgUnit);
        }
        if (period != null && !period.isBlank()) {
            body.put("period", period);
        }
        body.put("dataValues", dataValues);
        body.put("derServerDate", Instant.now(clock).toString());
        return ResponseEntity.ok(body);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> post(@RequestBody final DataValueSetsRequest body,
                                                     final Authentication authentication,
                                                     final HttpServletRequest http) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        // Spring guarantees body != null for required @RequestBody; a missing or
        // malformed body produces 400 before this method is invoked.
        if (body.dataValues() == null || body.dataValues().isEmpty()) {
            return ResponseEntity.badRequest().body(summary(0, 0, List.of(
                    Map.of("object", "root", "value", "dataValues array is required"))));
        }
        // §2.3.84 — DER requires a dataSet on every envelope.
        if (body.dataSet() == null || body.dataSet().isBlank()) {
            return ResponseEntity.badRequest().body(summary(0, 0, List.of(
                    Map.of("object", "dataSet",
                            "value", "dataSet is required (DER policy)"))));
        }
        final String defaultCoc = body.categoryOptionCombo() == null
                ? AggregateDataValue.DEFAULT_COC : body.categoryOptionCombo();
        final String defaultAoc = body.attributeOptionCombo() == null
                ? AggregateDataValue.DEFAULT_COC : body.attributeOptionCombo();
        // §2.3.85 — DHIS2 Data Entry web app passthrough gets wrapped
        // in a per-(dataSet, orgUnit, period, submitter) system
        // workflow run so every row carries workflow lineage. The run
        // is upserted — parallel captures for the same cell share it.
        final String envelopeDataSet = body.dataSet();
        final String envelopeOrgUnit = body.orgUnit() == null ? "" : body.orgUnit();
        final String envelopePeriod  = body.period()  == null ? "" : body.period();
        final java.util.UUID webAppRunId = (envelopeOrgUnit.isBlank() || envelopePeriod.isBlank())
                ? null
                : systemWorkflows.ensureWebAppCaptureRun(
                        envelopeDataSet, envelopeOrgUnit, envelopePeriod, principal.userId());
        final List<DataValueInput> inputs = new ArrayList<>(body.dataValues().size());
        for (final DataValueRow row : body.dataValues()) {
            inputs.add(new DataValueInput(
                    row.dataElement(),
                    row.orgUnit() != null ? row.orgUnit() : body.orgUnit(),
                    row.period() != null ? row.period() : body.period(),
                    row.categoryOptionCombo() != null ? row.categoryOptionCombo() : defaultCoc,
                    row.attributeOptionCombo() != null ? row.attributeOptionCombo() : defaultAoc,
                    row.value(),
                    row.comment(),
                    envelopeDataSet,
                    webAppRunId
            ));
        }
        // §2.3.124 distributed-workflow lineage — X-DER-Device-Id is set
        // by every DER device-client on write; parse it best-effort so
        // the journal envelope can stamp the originating device on each
        // dataValues[] row. A malformed header (or missing — stock DHIS2
        // clients) is treated as "unknown device" rather than a 4xx.
        final String deviceHeader = http.getHeader("X-DER-Device-Id");
        java.util.UUID deviceId = null;
        if (deviceHeader != null && !deviceHeader.isBlank()) {
            try {
                deviceId = java.util.UUID.fromString(deviceHeader.trim());
            } catch (IllegalArgumentException ignored) {
                // leave deviceId null — see comment above.
            }
        }
        final String opIdHeader = http.getHeader("X-DER-Operation-Id") != null
                ? http.getHeader("X-DER-Operation-Id")
                : http.getHeader("Idempotency-Key");
        java.util.UUID clientOpId = null;
        if (opIdHeader != null && !opIdHeader.isBlank()) {
            try {
                clientOpId = java.util.UUID.fromString(opIdHeader.trim());
            } catch (IllegalArgumentException ignored) {
                // malformed idempotency header — ignore safely.
            }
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
