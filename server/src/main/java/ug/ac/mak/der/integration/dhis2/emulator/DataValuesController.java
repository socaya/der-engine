package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService.DataValueInput;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataSet;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code /api/dataValues}, {@code /api/audits/dataValue},
 * {@code /api/minMaxDataElements}, and {@code /api/dataApprovals} —
 * the core write, audit, min-max, follow-up, and approval surfaces
 * used by the official DHIS2 Aggregate Data Entry app and Data Quality app.
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class DataValuesController {

    private static final String FOLLOWUP_NS = "followup:";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AggregateDataValueService service;
    private final AggregateDataValueRepository repo;
    private final MetadataMirrorRepository mirror;
    private final SystemSettingsRepository settings;
    private final JdbcTemplate jdbc;

    public DataValuesController(final AggregateDataValueService service,
                                final AggregateDataValueRepository repo,
                                final MetadataMirrorRepository mirror,
                                final SystemSettingsRepository settings,
                                final JdbcTemplate jdbc) {
        this.service = Objects.requireNonNull(service, "service");
        this.repo = Objects.requireNonNull(repo, "repo");
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    // ---- /api/dataValues (single-cell GET, POST, DELETE) ----

    @GetMapping("/dataValues")
    public ResponseEntity<?> getSingle(
            final Authentication auth,
            @RequestParam("de") final String de,
            @RequestParam("pe") final String pe,
            @RequestParam("ou") final String ou,
            @RequestParam(name = "co", required = false) final String co,
            @RequestParam(name = "ao", required = false) final String ao) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String coc = blankOrDefault(co, AggregateDataValue.DEFAULT_COC);
        final String aoc = blankOrDefault(ao, AggregateDataValue.DEFAULT_COC);
        final Optional<AggregateDataValue> found = repo.findByCompoundKey(de, ou, pe, coc, aoc);
        if (found.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound",
                    "httpStatusCode", 404,
                    "status", "ERROR",
                    "message", "Data value does not exist"));
        }
        return ResponseEntity.ok(List.of(found.get().valueText()));
    }

    /**
     * Primary cell-save endpoint of DHIS2 Aggregate Data Entry.
     * Supports query-param submission ({@code POST /api/dataValues?de=X&pe=Y&ou=Z&value=42}),
     * form-urlencoded, and JSON request bodies.
     */
    @PostMapping("/dataValues")
    public ResponseEntity<Map<String, Object>> saveSingle(
            final Authentication auth,
            @RequestParam(name = "de", required = false) final String deParam,
            @RequestParam(name = "pe", required = false) final String peParam,
            @RequestParam(name = "ou", required = false) final String ouParam,
            @RequestParam(name = "co", required = false) final String coParam,
            @RequestParam(name = "ao", required = false) final String aoParam,
            @RequestParam(name = "ds", required = false) final String dsParam,
            @RequestParam(name = "value", required = false) final String valueParam,
            @RequestParam(name = "comment", required = false) final String commentParam,
            @RequestParam(name = "followUp", required = false) final Boolean followUpParam,
            @RequestBody(required = false) final Map<String, Object> body,
            final HttpServletRequest http) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String de = firstNonBlank(deParam, str(body, "de"), str(body, "dataElement"));
        final String pe = firstNonBlank(peParam, str(body, "pe"), str(body, "period"));
        final String ou = firstNonBlank(ouParam, str(body, "ou"), str(body, "orgUnit"));
        final String co = blankOrDefault(
                firstNonBlank(coParam, str(body, "co"), str(body, "categoryOptionCombo")),
                AggregateDataValue.DEFAULT_COC);
        final String ao = blankOrDefault(
                firstNonBlank(aoParam, str(body, "ao"), str(body, "attributeOptionCombo")),
                AggregateDataValue.DEFAULT_COC);
        final String ds = firstNonBlank(dsParam, str(body, "ds"), str(body, "dataSet"),
                inferDataSetFor(de));
        final String val = valueParam != null ? valueParam : str(body, "value");
        final String comment = commentParam != null ? commentParam : str(body, "comment");
        final Boolean followUp = followUpParam != null ? followUpParam : bool(body, "followUp");

        if (de == null || pe == null || ou == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest",
                    "httpStatusCode", 400,
                    "status", "ERROR",
                    "message", "de, pe, and ou are required"));
        }

        if (followUp != null) {
            final String fk = followupKey(de, pe, ou, co, ao);
            if (followUp) {
                settings.upsert(fk, "true", principal.userId());
            } else {
                settings.delete(fk);
            }
        }

        // Follow-up or comment-only update on an existing value.
        final Optional<AggregateDataValue> existingOpt = repo.findByCompoundKey(de, ou, pe, co, ao);
        final String effectiveValue;
        final String effectiveComment;
        if (val == null && (comment != null || followUp != null)) {
            if (existingOpt.isEmpty()) {
                return ResponseEntity.status(201).body(Map.of(
                        "httpStatus", "Created",
                        "httpStatusCode", 201,
                        "status", "OK",
                        "message", "Follow-up / comment updated"));
            }
            effectiveValue = existingOpt.get().valueText();
            effectiveComment = comment != null ? comment : existingOpt.get().comment();
        } else {
            effectiveValue = val == null ? "" : val;
            effectiveComment = comment != null ? comment
                    : existingOpt.map(AggregateDataValue::comment).orElse(null);
        }

        final DataValueInput input = new DataValueInput(
                de, ou, pe, co, ao, effectiveValue, effectiveComment, ds, null);
        final AggregateDataValueService.ImportSummary summary = service.submit(
                List.of(input), principal.userId(),
                http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                http.getHeader("X-DER-Referral-Next-Hop"), null);

        if (!summary.conflicts().isEmpty()) {
            return ResponseEntity.status(409).body(Map.of(
                    "httpStatus", "Conflict",
                    "httpStatusCode", 409,
                    "status", "ERROR",
                    "message", summary.conflicts().get(0).reason()));
        }
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created",
                "httpStatusCode", 201,
                "status", "OK",
                "message", "Data value saved"));
    }

    @DeleteMapping("/dataValues")
    public ResponseEntity<Map<String, Object>> deleteSingle(
            final Authentication auth,
            @RequestParam("de") final String de,
            @RequestParam("pe") final String pe,
            @RequestParam("ou") final String ou,
            @RequestParam(name = "co", required = false) final String co,
            @RequestParam(name = "ao", required = false) final String ao,
            final HttpServletRequest http) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String coc = blankOrDefault(co, AggregateDataValue.DEFAULT_COC);
        final String aoc = blankOrDefault(ao, AggregateDataValue.DEFAULT_COC);
        final DataValueInput deleteInput = new DataValueInput(
                de, ou, pe, coc, aoc, "", null, inferDataSetFor(de), null);
        final AggregateDataValueService.ImportSummary summary = service.submit(
                List.of(deleteInput), principal.userId(),
                http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                null, null);
        if (!summary.conflicts().isEmpty()) {
            return ResponseEntity.status(409).body(Map.of(
                    "httpStatus", "Conflict",
                    "httpStatusCode", 409,
                    "status", "ERROR",
                    "message", summary.conflicts().get(0).reason()));
        }
        settings.delete(followupKey(de, pe, ou, coc, aoc));
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", "Data value deleted"));
    }

    @GetMapping("/dataValues/files")
    public ResponseEntity<?> getDataValueFile(
            final Authentication auth,
            @RequestParam("de") final String de,
            @RequestParam("pe") final String pe,
            @RequestParam("ou") final String ou,
            @RequestParam(name = "co", required = false) final String co,
            @RequestParam(name = "ao", required = false) final String ao) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String coc = blankOrDefault(co, AggregateDataValue.DEFAULT_COC);
        final String aoc = blankOrDefault(ao, AggregateDataValue.DEFAULT_COC);
        final Optional<AggregateDataValue> cell = repo.findByCompoundKey(de, ou, pe, coc, aoc);
        if (cell.isEmpty() || cell.get().valueText() == null || cell.get().valueText().isBlank()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of(
                "fileResource", cell.get().valueText(),
                "dataElement", de, "period", pe, "orgUnit", ou));
    }

    // ---- /api/dataValues/followups (Data Quality App Follow-Up Analysis) ----

    @GetMapping("/dataValues/followups")
    public ResponseEntity<Map<String, Object>> listFollowups(
            final Authentication auth,
            @RequestParam(name = "ou", required = false) final String orgUnit,
            @RequestParam(name = "pe", required = false) final String period) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, String> all = settings.readAll();
        final List<Map<String, Object>> rows = new ArrayList<>();
        for (final Map.Entry<String, String> e : all.entrySet()) {
            if (!e.getKey().startsWith(FOLLOWUP_NS) || !"true".equalsIgnoreCase(e.getValue())) {
                continue;
            }
            final String[] parts = e.getKey().substring(FOLLOWUP_NS.length()).split("\\|", -1);
            if (parts.length < 5) {
                continue;
            }
            final String de = parts[0];
            final String pe = parts[1];
            final String ou = parts[2];
            final String co = parts[3];
            final String ao = parts[4];
            if (orgUnit != null && !orgUnit.isBlank() && !orgUnit.equals(ou)) {
                continue;
            }
            if (period != null && !period.isBlank() && !period.equals(pe)) {
                continue;
            }
            final Optional<AggregateDataValue> dv = repo.findByCompoundKey(de, ou, pe, co, ao);
            final Map<String, Object> row = new LinkedHashMap<>();
            row.put("de", de);
            row.put("pe", pe);
            row.put("ou", ou);
            row.put("co", co);
            row.put("ao", ao);
            row.put("value", dv.map(AggregateDataValue::valueText).orElse(""));
            row.put("comment", dv.map(AggregateDataValue::comment).orElse(""));
            row.put("lastUpdated", dv.map(v -> v.submittedAt().toString()).orElse(""));
            rows.add(row);
        }
        return ResponseEntity.ok(Map.of(
                "followupValues", rows,
                "metadata", Map.of("total", rows.size())));
    }

    @PutMapping(path = "/dataValues/followups", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateFollowups(
            final Authentication auth,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        int updated = 0;
        if (body != null && body.get("values") instanceof List<?> values) {
            for (final Object o : values) {
                if (!(o instanceof Map<?, ?> m)) {
                    continue;
                }
                final String de = asStr(m.get("dataElement"), m.get("de"));
                final String pe = asStr(m.get("period"), m.get("pe"));
                final String ou = asStr(m.get("orgUnit"), m.get("ou"));
                final String co = blankOrDefault(asStr(m.get("categoryOptionCombo"), m.get("co")),
                        AggregateDataValue.DEFAULT_COC);
                final String ao = blankOrDefault(asStr(m.get("attributeOptionCombo"), m.get("ao")),
                        AggregateDataValue.DEFAULT_COC);
                if (de == null || pe == null || ou == null) {
                    continue;
                }
                final boolean flag = Boolean.TRUE.equals(m.get("followup"))
                        || Boolean.TRUE.equals(m.get("followUp"));
                final String key = followupKey(de, pe, ou, co, ao);
                if (flag) {
                    settings.upsert(key, "true", principal.userId());
                } else {
                    settings.delete(key);
                }
                updated++;
            }
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "updated", updated));
    }

    // ---- /api/audits/dataValue (Aggregate Data Entry cell history) ----

    @GetMapping("/audits/dataValue")
    public ResponseEntity<Map<String, Object>> dataValueAudits(
            final Authentication auth,
            @RequestParam(name = "de", required = false) final String de,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "co", required = false) final String co,
            @RequestParam(name = "ao", required = false) final String ao) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<Map<String, Object>> audits = new ArrayList<>();
        if (de != null && pe != null && ou != null) {
            final String coc = blankOrDefault(co, AggregateDataValue.DEFAULT_COC);
            final String aoc = blankOrDefault(ao, AggregateDataValue.DEFAULT_COC);
            repo.findByCompoundKey(de, ou, pe, coc, aoc).ifPresent(v -> {
                final Map<String, Object> a = new LinkedHashMap<>();
                a.put("dataElement", Map.of("id", v.dataElementUid()));
                a.put("period", Map.of("id", v.periodIso()));
                a.put("organisationUnit", Map.of("id", v.orgUnitUid()));
                a.put("categoryOptionCombo", Map.of("id", v.categoryOptionComboUid()));
                a.put("attributeOptionCombo", Map.of("id", v.attributeOptionComboUid()));
                a.put("value", v.valueText());
                a.put("modifiedBy", v.submittedBy() == null ? "edge" : v.submittedBy().toString());
                a.put("created", v.submittedAt().toString());
                a.put("auditType", "UPDATE");
                audits.add(a);
            });
        }
        return ResponseEntity.ok(Map.of(
                "pager", Map.of("page", 1, "pageSize", 50,
                        "pageCount", audits.isEmpty() ? 0 : 1, "total", audits.size()),
                "dataValueAudits", audits));
    }

    // ---- /api/minMaxDataElements & /api/minMaxValues (Aggregate Data Entry + Data Admin + Data Quality) ----

    @GetMapping({"/minMaxDataElements", "/minMaxValues"})
    public ResponseEntity<Map<String, Object>> listMinMax(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> all = new ArrayList<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_artifact "
                            + "WHERE resource = 'minMaxDataElements'",
                    String.class);
            for (final String r : rows) {
                all.add(MAPPER.readTree(r));
            }
        } catch (final Exception ignored) {
            // empty in mocks
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(
                all, MetadataFilterEngine.normalizeFilters(filters), "AND", null);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "minMaxDataElements", filtered, paging, page, pageSize));
    }

    @PostMapping({"/minMaxDataElements", "/minMaxValues"})
    public ResponseEntity<Map<String, Object>> saveMinMax(
            final Authentication auth,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        // Single MinMaxDataElement save (Aggregate Data Entry)
        if (body != null && body.containsKey("dataElement")) {
            final String de = nestedId(body.get("dataElement"));
            final String ou = nestedId(body.get("source"));
            final String co = blankOrDefault(nestedId(body.get("optionCombo")),
                    AggregateDataValue.DEFAULT_COC);
            if (de == null || ou == null) {
                return ResponseEntity.badRequest().body(Map.of(
                        "httpStatus", "BadRequest",
                        "message", "dataElement and source are required"));
            }
            final String uid = stableShortUid(de + ":" + ou + ":" + co);
            final Map<String, Object> record = new LinkedHashMap<>(body);
            record.put("id", uid);
            record.putIfAbsent("generated", false);
            try {
                final String json = MAPPER.writeValueAsString(record);
                jdbc.update(
                        "INSERT INTO der.metadata_artifact "
                                + "(resource, uid, display_name, created_by, updated_by, payload) "
                                + "VALUES ('minMaxDataElements', ?, ?, ?, ?, ?::jsonb) "
                                + "ON CONFLICT (resource, uid) DO UPDATE SET "
                                + "updated_by = EXCLUDED.updated_by, updated_at = now(), "
                                + "payload = EXCLUDED.payload",
                        uid, de + "/" + ou, principal.userId(), principal.userId(), json);
            } catch (final Exception ex) {
                return ResponseEntity.status(500).body(Map.of("message", ex.getMessage()));
            }
            return ResponseEntity.status(201).body(Map.of(
                    "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                    "response", Map.of("uid", uid)));
        }

        // Batch statistical min/max generation (Data Administration app)
        final String jobId = MetadataDiscoveryController.generateUid();
        final String ouFilter = body != null && body.get("organisationUnit") instanceof String s ? s : null;
        final List<AggregateDataValue> history = repo.findByFilter(ouFilter, null, 5000);
        final Map<String, List<Double>> series = new LinkedHashMap<>();
        final Map<String, AggregateDataValue> sampleMeta = new LinkedHashMap<>();
        for (final AggregateDataValue v : history) {
            if (v.valueText() == null) {
                continue;
            }
            try {
                final double num = Double.parseDouble(v.valueText().trim());
                final String key = v.dataElementUid() + ":" + v.orgUnitUid() + ":" + v.categoryOptionComboUid();
                series.computeIfAbsent(key, k -> new ArrayList<>()).add(num);
                sampleMeta.putIfAbsent(key, v);
            } catch (final NumberFormatException ignored) {
                // skip non-numeric
            }
        }
        int generated = 0;
        for (final Map.Entry<String, List<Double>> entry : series.entrySet()) {
            final List<Double> vals = entry.getValue();
            final double mean = vals.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            double variance = 0.0;
            for (final double x : vals) {
                variance += (x - mean) * (x - mean);
            }
            final double sd = vals.size() > 1 ? Math.sqrt(variance / vals.size()) : Math.max(1.0, mean * 0.25);
            final int minVal = (int) Math.max(0, Math.floor(mean - 2.0 * sd));
            final int maxVal = (int) Math.max(minVal + 1, Math.ceil(mean + 2.0 * sd));
            final AggregateDataValue sample = sampleMeta.get(entry.getKey());
            final String uid = stableShortUid(entry.getKey());
            final Map<String, Object> record = new LinkedHashMap<>();
            record.put("id", uid);
            record.put("dataElement", Map.of("id", sample.dataElementUid()));
            record.put("source", Map.of("id", sample.orgUnitUid()));
            record.put("optionCombo", Map.of("id", sample.categoryOptionComboUid()));
            record.put("min", minVal);
            record.put("max", maxVal);
            record.put("generated", true);
            try {
                final String json = MAPPER.writeValueAsString(record);
                jdbc.update(
                        "INSERT INTO der.metadata_artifact "
                                + "(resource, uid, display_name, created_by, updated_by, payload) "
                                + "VALUES ('minMaxDataElements', ?, ?, ?, ?, ?::jsonb) "
                                + "ON CONFLICT (resource, uid) DO UPDATE SET "
                                + "updated_by = EXCLUDED.updated_by, updated_at = now(), "
                                + "payload = EXCLUDED.payload",
                        uid, sample.dataElementUid() + "/" + sample.orgUnitUid(),
                        principal.userId(), principal.userId(), json);
                generated++;
            } catch (final Exception ignored) {
                // skip failed row
            }
        }
        SystemTasksController.recordTask(jdbc, principal, "MIN_MAX_GENERATION", jobId,
                "Generated " + generated + " statistical min-max bounds from local data", true);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "message", "Generated " + generated + " min-max data element bounds.",
                "response", Map.of("name", "minMaxValueGeneration", "id", jobId, "generated", generated)));
    }

    @DeleteMapping({"/minMaxDataElements", "/minMaxValues"})
    public ResponseEntity<Map<String, Object>> deleteMinMax(
            final Authentication auth,
            @RequestParam(name = "de", required = false) final String de,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "co", required = false) final String co) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int deleted;
        if (de != null && !de.isBlank() && ou != null && !ou.isBlank()) {
            final String uid = stableShortUid(de + ":" + ou + ":"
                    + blankOrDefault(co, AggregateDataValue.DEFAULT_COC));
            deleted = jdbc.update("DELETE FROM der.metadata_artifact "
                    + "WHERE resource = 'minMaxDataElements' AND uid = ?", uid);
        } else if (ou != null && !ou.isBlank()) {
            deleted = jdbc.update("DELETE FROM der.metadata_artifact "
                    + "WHERE resource = 'minMaxDataElements' AND payload->'source'->>'id' = ?", ou);
        } else {
            deleted = jdbc.update("DELETE FROM der.metadata_artifact "
                    + "WHERE resource = 'minMaxDataElements'");
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK", "deleted", deleted));
    }

    // ---- /api/dataApprovals (Aggregate Data Entry + Data Approval App) ----

    private static final String APPROVAL_NS = "approval:";

    @GetMapping({"/dataApprovals", "/dataApprovals/status"})
    public ResponseEntity<Map<String, Object>> dataApprovals(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final String wf,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "ao", required = false) final String ao) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String key = approvalKey(firstNonBlank(wf, ds, "default"),
                blankOrDefault(pe, ""), blankOrDefault(ou, ""),
                blankOrDefault(ao, AggregateDataValue.DEFAULT_COC));
        return ResponseEntity.ok(buildApprovalState(principal, wf, pe, ou, ao, settings.read(key)));
    }

    @GetMapping("/dataApprovals/multiple")
    public ResponseEntity<List<Map<String, Object>>> dataApprovalsMultiple(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final List<String> wfs,
            @RequestParam(name = "pe", required = false) final List<String> pes,
            @RequestParam(name = "ou", required = false) final List<String> ous,
            @RequestParam(name = "ao", required = false) final String ao) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final List<String> wfList = (wfs == null || wfs.isEmpty()) ? List.of("default") : wfs;
        final List<String> peList = (pes == null || pes.isEmpty()) ? List.of("") : pes;
        final List<String> ouList = (ous == null || ous.isEmpty()) ? List.of("") : ous;
        final String effAo = blankOrDefault(ao, AggregateDataValue.DEFAULT_COC);
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final String w : wfList) {
            for (final String p : peList) {
                for (final String o : ouList) {
                    final String stored = settings.read(approvalKey(w, p, o, effAo));
                    out.add(buildApprovalState(principal, w, p, o, effAo, stored));
                }
            }
        }
        return ResponseEntity.ok(out);
    }

    @PostMapping({"/dataApprovals", "/dataApprovals/approvals"})
    public ResponseEntity<Map<String, Object>> approveData(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final String wf,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "ao", required = false) final String ao,
            @RequestBody(required = false) final Map<String, Object> body) {
        return updateApprovalState(auth, wf, ds, pe, ou, ao, body, "APPROVED_HERE");
    }

    @DeleteMapping("/dataApprovals")
    public ResponseEntity<Map<String, Object>> unapproveDataDelete(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final String wf,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "ao", required = false) final String ao) {
        return updateApprovalState(auth, wf, ds, pe, ou, ao, null, "UNAPPROVED_READY");
    }

    @PostMapping("/dataApprovals/unapprovals")
    public ResponseEntity<Map<String, Object>> unapproveDataPost(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final String wf,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "ao", required = false) final String ao,
            @RequestBody(required = false) final Map<String, Object> body) {
        return updateApprovalState(auth, wf, ds, pe, ou, ao, body, "UNAPPROVED_READY");
    }

    @PostMapping("/dataApprovals/acceptances")
    public ResponseEntity<Map<String, Object>> acceptData(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final String wf,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "ao", required = false) final String ao,
            @RequestBody(required = false) final Map<String, Object> body) {
        return updateApprovalState(auth, wf, ds, pe, ou, ao, body, "ACCEPTED_HERE");
    }

    @PostMapping("/dataApprovals/unacceptances")
    public ResponseEntity<Map<String, Object>> unacceptData(
            final Authentication auth,
            @RequestParam(name = "wf", required = false) final String wf,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "ao", required = false) final String ao,
            @RequestBody(required = false) final Map<String, Object> body) {
        return updateApprovalState(auth, wf, ds, pe, ou, ao, body, "APPROVED_HERE");
    }

    private ResponseEntity<Map<String, Object>> updateApprovalState(
            final Authentication auth, final String wf, final String ds,
            final String pe, final String ou, final String ao,
            final Map<String, Object> body, final String newState) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final boolean canApprove = principal.user().roles().contains(EdgeRole.ADMIN)
                || principal.user().roles().contains(EdgeRole.REVIEWER);
        if (!canApprove) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden", "httpStatusCode", 403,
                    "status", "ERROR", "message", "ADMIN or REVIEWER role required for data approvals"));
        }
        final String effWf = firstNonBlank(wf, ds, str(body, "wf"), str(body, "ds"), "default");
        final String effPe = blankOrDefault(firstNonBlank(pe, str(body, "pe")), "");
        final String effOu = blankOrDefault(firstNonBlank(ou, str(body, "ou")), "");
        final String effAo = blankOrDefault(firstNonBlank(ao, str(body, "ao"), str(body, "aoc")),
                AggregateDataValue.DEFAULT_COC);
        final String key = approvalKey(effWf, effPe, effOu, effAo);
        if ("UNAPPROVED_READY".equals(newState)) {
            settings.delete(key);
        } else {
            settings.upsert(key, newState, principal.userId());
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "state", newState));
    }

    private static String approvalKey(final String wf, final String pe, final String ou, final String ao) {
        return APPROVAL_NS + wf + "|" + pe + "|" + ou + "|" + ao;
    }

    private static Map<String, Object> buildApprovalState(final EdgeUserPrincipal principal,
                                                          final String wf, final String pe,
                                                          final String ou, final String ao,
                                                          final String storedState) {
        final boolean canApprove = principal.user().roles().contains(EdgeRole.ADMIN)
                || principal.user().roles().contains(EdgeRole.REVIEWER);
        final String current = storedState == null || storedState.isBlank()
                ? "UNAPPROVED_READY" : storedState;
        final Map<String, Object> state = new LinkedHashMap<>();
        if (wf != null && !wf.isBlank()) {
            state.put("wf", wf);
        }
        if (pe != null && !pe.isBlank()) {
            state.put("pe", pe);
        }
        if (ou != null && !ou.isBlank()) {
            state.put("ou", ou);
        }
        if (ao != null && !ao.isBlank()) {
            state.put("aoc", ao);
        }
        state.put("state", current);
        state.put("mayApprove", canApprove && "UNAPPROVED_READY".equals(current));
        state.put("mayUnapprove", canApprove && !"UNAPPROVED_READY".equals(current));
        state.put("mayAccept", canApprove && "APPROVED_HERE".equals(current));
        state.put("mayUnaccept", canApprove && "ACCEPTED_HERE".equals(current));
        state.put("mayReadData", true);
        state.put("mayReadAcceptedBy", true);
        state.put("approvedDate", Instant.now().toString());
        return state;
    }

    // ---- helpers ----

    private String inferDataSetFor(final String deUid) {
        if (deUid == null || deUid.isBlank()) {
            return null;
        }
        for (final MirroredDataSet ds : mirror.findAllDataSets()) {
            final JsonNode dses = ds.payload().get("dataSetElements");
            if (dses != null && dses.isArray()) {
                for (final JsonNode dse : dses) {
                    if (deUid.equals(dse.path("dataElement").path("id").asText(""))) {
                        return ds.dhis2Uid();
                    }
                }
            }
        }
        return null;
    }

    private static String followupKey(final String de, final String pe, final String ou,
                                      final String co, final String ao) {
        return FOLLOWUP_NS + de + "|" + pe + "|" + ou + "|" + co + "|" + ao;
    }

    private static String blankOrDefault(final String s, final String def) {
        return s == null || s.isBlank() ? def : s.trim();
    }

    private static String firstNonBlank(final String... vals) {
        for (final String v : vals) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String str(final Map<String, Object> m, final String key) {
        if (m == null) {
            return null;
        }
        final Object v = m.get(key);
        return v == null ? null : v.toString();
    }

    private static Boolean bool(final Map<String, Object> m, final String key) {
        if (m == null || !m.containsKey(key)) {
            return null;
        }
        final Object v = m.get(key);
        if (v instanceof Boolean b) {
            return b;
        }
        return v == null ? null : Boolean.parseBoolean(v.toString());
    }

    private static String asStr(final Object a, final Object b) {
        final Object v = a != null ? a : b;
        return v == null ? null : v.toString().trim();
    }

    private static String nestedId(final Object raw) {
        if (raw instanceof Map<?, ?> m) {
            final Object id = m.get("id");
            return id == null ? null : id.toString().trim();
        }
        return raw == null ? null : raw.toString().trim();
    }

    /** Deterministic 11-char key for composite minMaxDataElement records. */
    private static String stableShortUid(final String seed) {
        final int h = Math.abs(seed.hashCode());
        final String hex = String.format("%010x", (long) h & 0xFFFFFFFFFFL);
        return "M" + hex.substring(0, 10);
    }
}
