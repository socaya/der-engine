package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.management.applications.InstalledAppRepository;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Operational, Admin, and Specialized DHIS2 official core app surfaces:
 * <ul>
 *   <li><b>Scheduler App</b>: {@code /api/scheduler}, {@code /api/scheduler/queues}, {@code /api/jobConfigurations/**}</li>
 *   <li><b>Import/Export App</b>: {@code /api/system/taskSummaries/**}</li>
 *   <li><b>Data Administration App</b>: {@code POST/DELETE /api/lockExceptions}, {@code /api/maintenance/cache}</li>
 *   <li><b>Maintenance App</b>: {@code /api/expressions/description}, {@code /api/indicators/expression/description},
 *       {@code /api/validationRules/expression/description}, {@code /api/programIndicators/{expression,filter}/description}</li>
 *   <li><b>SMS Configuration App</b>: {@code /api/gateways/**}, {@code /api/sms/{commands,inbound,outbound}}</li>
 *   <li><b>App Management App</b>: {@code /api/apps/config}, {@code /api/apps/menu}, {@code /api/action::menu/getModules}</li>
 *   <li><b>Translations App</b>: {@code /api/locales/db} backed by stored {@code dbLocale:*}</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class OpsAndAdminAppsController {

    private static final String DB_LOCALE_NS = "dbLocale:";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final SystemSettingsRepository settings;
    private final ObjectProvider<InstalledAppRepository> installedApps;

    public OpsAndAdminAppsController(
            final JdbcTemplate jdbc,
            final SystemSettingsRepository settings,
            final ObjectProvider<InstalledAppRepository> installedApps) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.installedApps = installedApps;
    }

    // ---- Scheduler App ----

    @GetMapping("/scheduler")
    public ResponseEntity<List<Map<String, Object>>> schedulerEntries(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final JsonNode jc : loadArtifacts("jobConfigurations")) {
            final Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", jc.path("name").asText(jc.path("id").asText()));
            entry.put("type", jc.path("jobType").asText("CUSTOM"));
            entry.put("cronExpression", jc.path("cronExpression").asText(""));
            entry.put("enabled", jc.path("enabled").asBoolean(true));
            entry.put("configurable", true);
            entry.put("status", "SCHEDULED");
            entry.put("sequence", List.of(Map.of(
                    "id", jc.path("id").asText(),
                    "name", jc.path("name").asText(),
                    "type", jc.path("jobType").asText("CUSTOM"),
                    "status", "SCHEDULED")));
            out.add(entry);
        }
        return ResponseEntity.ok(out);
    }

    @GetMapping("/scheduler/queues")
    public ResponseEntity<List<JsonNode>> schedulerQueues(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(loadArtifacts("schedulerQueues"));
    }

    @PostMapping(path = "/scheduler/queues/{name}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createSchedulerQueue(
            final Authentication auth,
            @PathVariable("name") final String name,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        body.put("name", name);
        final String safeUid = SystemTasksController.normalizeArtifactUid("q:" + name);
        saveArtifact("schedulerQueues", safeUid, name, principal, body);
        return ResponseEntity.status(201).body(Map.of("httpStatus", "Created", "status", "OK"));
    }

    @PutMapping(path = "/scheduler/queues/{name}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateSchedulerQueue(
            final Authentication auth,
            @PathVariable("name") final String name,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        body.put("name", name);
        final String safeUid = SystemTasksController.normalizeArtifactUid("q:" + name);
        saveArtifact("schedulerQueues", safeUid, name, principal, body);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @DeleteMapping("/scheduler/queues/{name}")
    public ResponseEntity<Map<String, Object>> deleteSchedulerQueue(
            final Authentication auth,
            @PathVariable("name") final String name) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String safeUid = SystemTasksController.normalizeArtifactUid("q:" + name);
        jdbc.update("DELETE FROM der.metadata_artifact WHERE resource = 'schedulerQueues' "
                + "AND (uid = ? OR display_name = ?)", safeUid, name);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @GetMapping("/jobConfigurations/jobTypesExtended")
    public ResponseEntity<Map<String, Object>> jobTypesExtended(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> types = new LinkedHashMap<>();
        for (final String jt : List.of("ANALYTICS_TABLE", "DATA_SYNC", "META_DATA_SYNC",
                "DATA_INTEGRITY", "RESOURCE_TABLE", "MONITORING", "PREDICTOR",
                "TRACKER_IMPORT_JOB", "FILE_RESOURCE_CLEANUP")) {
            types.put(jt, Map.of("name", jt, "jobParameters", Map.of()));
        }
        return ResponseEntity.ok(types);
    }

    @GetMapping("/jobConfigurations")
    public ResponseEntity<Map<String, Object>> listJobs(
            final Authentication auth,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> filtered = MetadataFilterEngine.filter(
                loadArtifacts("jobConfigurations"), filters, "AND", null);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "jobConfigurations", filtered, paging, page, pageSize));
    }

    @GetMapping("/jobConfigurations/{uid}")
    public ResponseEntity<?> getJob(final Authentication auth, @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> row = loadArtifactMap("jobConfigurations", uid);
        return row == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(row);
    }

    @PostMapping(path = "/jobConfigurations", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createJob(
            final Authentication auth, @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = body.get("id") instanceof String s && !s.isBlank()
                ? s : MetadataDiscoveryController.generateUid();
        body.put("id", uid);
        body.putIfAbsent("enabled", true);
        body.putIfAbsent("jobStatus", "SCHEDULED");
        saveArtifact("jobConfigurations", uid, String.valueOf(body.getOrDefault("name", uid)),
                principal, body);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "response", Map.of("uid", uid)));
    }

    @PutMapping(path = "/jobConfigurations/{uid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateJob(
            final Authentication auth, @PathVariable("uid") final String uid,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        body.put("id", uid);
        saveArtifact("jobConfigurations", uid, String.valueOf(body.getOrDefault("name", uid)),
                principal, body);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK",
                "response", Map.of("uid", uid)));
    }

    @org.springframework.web.bind.annotation.PatchMapping(
            path = "/jobConfigurations/{uid}",
            consumes = {MediaType.APPLICATION_JSON_VALUE, "application/json-patch+json"})
    public ResponseEntity<Map<String, Object>> patchJob(
            final Authentication auth, @PathVariable("uid") final String uid,
            @RequestBody(required = false) final Object patchBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("jobConfigurations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        if (patchBody instanceof Map<?, ?> m) {
            m.forEach((k, v) -> existing.put(String.valueOf(k), v));
        } else if (patchBody instanceof List<?> ops) {
            for (final Object o : ops) {
                if (o instanceof Map<?, ?> op) {
                    final String path = String.valueOf(op.get("path")).replaceFirst("^/", "");
                    if (!path.isEmpty()) {
                        existing.put(path, op.get("value"));
                    }
                }
            }
        }
        saveArtifact("jobConfigurations", uid,
                String.valueOf(existing.getOrDefault("name", uid)), principal, existing);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK",
                "response", Map.of("uid", uid)));
    }

    @PostMapping("/jobConfigurations/{uid}/enable")
    public ResponseEntity<Map<String, Object>> enableJob(
            final Authentication auth, @PathVariable("uid") final String uid) {
        return setJobEnabled(auth, uid, true);
    }

    @PostMapping("/jobConfigurations/{uid}/disable")
    public ResponseEntity<Map<String, Object>> disableJob(
            final Authentication auth, @PathVariable("uid") final String uid) {
        return setJobEnabled(auth, uid, false);
    }

    private ResponseEntity<Map<String, Object>> setJobEnabled(
            final Authentication auth, final String uid, final boolean enabled) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("jobConfigurations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        existing.put("enabled", enabled);
        saveArtifact("jobConfigurations", uid,
                String.valueOf(existing.getOrDefault("name", uid)), principal, existing);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK", "enabled", enabled));
    }

    @DeleteMapping("/jobConfigurations/{uid}")
    public ResponseEntity<Map<String, Object>> deleteJob(
            final Authentication auth, @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        jdbc.update("DELETE FROM der.metadata_artifact WHERE resource = 'jobConfigurations' AND uid = ?", uid);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @PostMapping("/jobConfigurations/{uid}/execute")
    public ResponseEntity<Map<String, Object>> executeJob(
            final Authentication auth, @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("jobConfigurations", uid);
        final String jobType = existing != null && existing.get("jobType") != null
                ? String.valueOf(existing.get("jobType")) : "CUSTOM";
        if (existing != null) {
            existing.put("lastExecuted", Instant.now().toString());
            existing.put("lastExecutedStatus", "COMPLETED");
            existing.put("lastRuntimeExecution", "00:00:00.120");
            saveArtifact("jobConfigurations", uid,
                    String.valueOf(existing.getOrDefault("name", uid)), principal, existing);
        }
        SystemTasksController.recordTask(jdbc, principal, jobType, uid,
                "Executed job " + uid + " (" + jobType + ") on DER edge", true);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "message", "Job " + uid + " executed on DER edge."));
    }

    // ---- Import/Export App: /api/system/taskSummaries ----

    @GetMapping({"/system/taskSummaries/{category}", "/system/taskSummaries/{category}/{jobId}"})
    public ResponseEntity<Object> taskSummary(
            final Authentication auth,
            @PathVariable("category") final String category,
            @PathVariable(name = "jobId", required = false) final String jobId) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        try {
            final String resource = "taskSummaries:" + category;
            final String raw;
            if (jobId != null && !jobId.isBlank()) {
                raw = jdbc.queryForObject(
                        "SELECT payload::text FROM der.metadata_artifact "
                                + "WHERE resource = ? AND uid = ?",
                        String.class, resource, SystemTasksController.normalizeArtifactUid(jobId));
            } else {
                final List<String> rows = jdbc.queryForList(
                        "SELECT payload::text FROM der.metadata_artifact "
                                + "WHERE resource = ? "
                                + "ORDER BY updated_at DESC LIMIT 1",
                        String.class, resource);
                raw = rows.isEmpty() ? null : rows.get(0);
            }
            if (raw != null) {
                return ResponseEntity.ok(MAPPER.readTree(raw));
            }
        } catch (final Exception ignored) {
            // fall through to clean empty summary if no run recorded yet
        }
        return ResponseEntity.ok(Map.of(
                "responseType", "ImportSummary",
                "status", "SUCCESS",
                "importCount", Map.of("imported", 0, "updated", 0, "ignored", 0, "deleted", 0),
                "conflicts", List.of(),
                "category", category,
                "jobId", jobId == null ? "" : jobId));
    }

    // ---- Data Administration App: lockExceptions write + real cache metrics ----

    @PostMapping("/lockExceptions")
    public ResponseEntity<Map<String, Object>> createLockException(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String dataSetId = ds != null ? ds : extractNestedId(body, "dataSet");
        final String periodId = pe != null ? pe : extractNestedId(body, "period");
        final String orgUnitId = ou != null ? ou : extractNestedId(body, "organisationUnit");
        final String rawKey = dataSetId + ":" + periodId + ":" + orgUnitId;
        final String uid = rawKey.replace(":", "").isBlank()
                ? MetadataDiscoveryController.generateUid()
                : SystemTasksController.normalizeArtifactUid("le:" + rawKey);
        final Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", uid);
        record.put("dataSet", Map.of("id", dataSetId));
        record.put("period", Map.of("id", periodId));
        record.put("organisationUnit", Map.of("id", orgUnitId));
        record.put("created", Instant.now().toString());
        saveArtifact("lockExceptions", uid, rawKey, principal, record);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "message", "Lock exception saved locally.",
                "response", record));
    }

    @DeleteMapping("/lockExceptions")
    public ResponseEntity<Map<String, Object>> deleteLockException(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "ou", required = false) final String ou) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        int deleted = 0;
        if (ds != null && pe != null && ou != null) {
            final String uid = SystemTasksController.normalizeArtifactUid("le:" + ds + ":" + pe + ":" + ou);
            deleted = jdbc.update(
                    "DELETE FROM der.metadata_artifact WHERE resource = 'lockExceptions' "
                            + "AND (uid = ? OR (payload->'dataSet'->>'id' = ? "
                            + "AND payload->'period'->>'id' = ? "
                            + "AND payload->'organisationUnit'->>'id' = ?))",
                    uid, ds, pe, ou);
        } else if (ds != null && pe != null) {
            deleted = jdbc.update(
                    "DELETE FROM der.metadata_artifact WHERE resource = 'lockExceptions' "
                            + "AND payload->'dataSet'->>'id' = ? AND payload->'period'->>'id' = ?",
                    ds, pe);
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK", "deleted", deleted));
    }

    @GetMapping("/maintenance/cache")
    public ResponseEntity<Map<String, Object>> cacheStats(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Runtime rt = Runtime.getRuntime();
        final long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        final long maxMb = rt.maxMemory() / (1024 * 1024);
        final List<Map<String, Object>> caches = List.of(
                Map.of("name", "metadataDataElements", "size", safeTableCount("der.metadata_data_element"),
                        "hitCount", 0, "missCount", 0),
                Map.of("name", "metadataOrganisationUnits", "size", safeTableCount("der.metadata_organisation_unit"),
                        "hitCount", 0, "missCount", 0),
                Map.of("name", "metadataPrograms", "size", safeTableCount("der.metadata_program"),
                        "hitCount", 0, "missCount", 0),
                Map.of("name", "metadataCatalogItems", "size", safeTableCount("der.metadata_catalog_item"),
                        "hitCount", 0, "missCount", 0),
                Map.of("name", "jvmHeapUsedMb", "size", usedMb, "maxMb", maxMb));
        return ResponseEntity.ok(Map.of("caches", caches));
    }

    @PostMapping("/maintenance/cache")
    public ResponseEntity<Map<String, Object>> clearCache(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        settings.upsert("maintenance:lastCacheClear", Instant.now().toString(), principal.userId());
        SystemTasksController.recordTask(jdbc, principal, "MAINTENANCE",
                MetadataDiscoveryController.generateUid(), "Edge application caches cleared", true);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "status", "OK", "message", "Cache cleared."));
    }

    // ---- Maintenance App: real expression validation & UID-to-name resolution ----

    @GetMapping({
            "/expressions/description",
            "/indicators/expression/description",
            "/validationRules/expression/description",
            "/programIndicators/expression/description",
            "/programIndicators/filter/description"
    })
    public ResponseEntity<Map<String, Object>> describeExpressionGet(
            final Authentication auth,
            @RequestParam(name = "expression", required = false) final String expression) {
        return describeExpression(auth, expression);
    }

    @PostMapping({
            "/expressions/description",
            "/indicators/expression/description",
            "/validationRules/expression/description",
            "/programIndicators/expression/description",
            "/programIndicators/filter/description"
    })
    public ResponseEntity<Map<String, Object>> describeExpressionPost(
            final Authentication auth,
            @RequestBody(required = false) final String expression) {
        return describeExpression(auth, expression);
    }

    private ResponseEntity<Map<String, Object>> describeExpression(
            final Authentication auth, final String expression) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String expr = expression == null ? "" : expression.trim();
        if (expr.isEmpty()) {
            return ResponseEntity.ok(Map.of(
                    "httpStatus", "OK", "httpStatusCode", 200,
                    "status", "OK", "message", "Valid", "description", ""));
        }
        if (!hasBalancedDelimiters(expr)) {
            return ResponseEntity.ok(Map.of(
                    "httpStatus", "OK", "httpStatusCode", 200,
                    "status", "ERROR",
                    "message", "Expression has unbalanced parentheses or braces",
                    "description", expr));
        }
        final String resolved = resolveExpressionIdentifiers(expr);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", "Valid",
                "description", resolved));
    }

    // ---- SMS Configuration App ----

    @GetMapping("/gateways")
    public ResponseEntity<Map<String, Object>> listGateways(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(Map.of("gateways", loadArtifacts("smsGateways")));
    }

    @PostMapping(path = "/gateways", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createGateway(
            final Authentication auth, @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = body.get("uid") instanceof String s && !s.isBlank()
                ? s : MetadataDiscoveryController.generateUid();
        body.put("uid", uid);
        body.put("id", uid);
        saveArtifact("smsGateways", uid, String.valueOf(body.getOrDefault("name", uid)),
                principal, body);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "response", Map.of("uid", uid)));
    }

    @DeleteMapping("/gateways/{uid}")
    public ResponseEntity<Map<String, Object>> deleteGateway(
            final Authentication auth, @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        jdbc.update("DELETE FROM der.metadata_artifact WHERE resource = 'smsGateways' AND uid = ?", uid);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @GetMapping("/sms/commands")
    public ResponseEntity<Map<String, Object>> listSmsCommands(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> list = loadArtifacts("smsCommands");
        return ResponseEntity.ok(MetadataFilterEngine.paginate("smsCommands", list, true, 1, 50));
    }

    @PostMapping(path = "/sms/commands", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createSmsCommand(
            final Authentication auth, @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = MetadataDiscoveryController.generateUid();
        body.put("id", uid);
        saveArtifact("smsCommands", uid, String.valueOf(body.getOrDefault("name", uid)),
                principal, body);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "response", Map.of("uid", uid)));
    }

    @GetMapping("/sms/inbound")
    public ResponseEntity<Map<String, Object>> inboundSms(
            final Authentication auth,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "inboundsmss", loadArtifacts("smsInbound"), paging, page, pageSize));
    }

    @PostMapping(path = "/sms/inbound", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createInboundSms(
            final Authentication auth, @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = MetadataDiscoveryController.generateUid();
        body.put("id", uid);
        body.putIfAbsent("receiveddate", Instant.now().toString());
        body.putIfAbsent("smsstatus", "INCOMING");
        saveArtifact("smsInbound", uid, String.valueOf(body.getOrDefault("text", uid)), principal, body);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "response", Map.of("uid", uid)));
    }

    @GetMapping("/sms/outbound")
    public ResponseEntity<Map<String, Object>> outboundSms(
            final Authentication auth,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "outboundsmss", loadArtifacts("smsOutbound"), paging, page, pageSize));
    }

    @PostMapping(path = "/sms/outbound", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createOutboundSms(
            final Authentication auth, @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = MetadataDiscoveryController.generateUid();
        body.put("id", uid);
        body.putIfAbsent("date", Instant.now().toString());
        body.putIfAbsent("status", "OUTBOUND");
        saveArtifact("smsOutbound", uid, String.valueOf(body.getOrDefault("message", uid)), principal, body);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "response", Map.of("uid", uid)));
    }

    // ---- App Management App ----

    @GetMapping("/apps/config")
    public ResponseEntity<Map<String, Object>> appsConfig(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(Map.of(
                "appHubUrl", "https://apps.dhis2.org",
                "appsPath", "/dhis-web-apps",
                "timestamp", Instant.now().toString()));
    }

    @GetMapping({"/apps/menu", "/action::menu/getModules"})
    public ResponseEntity<Map<String, Object>> appsMenu(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final var repo = installedApps == null ? null : installedApps.getIfAvailable();
        final List<Map<String, Object>> modules = new ArrayList<>();
        if (repo != null) {
            for (final var app : repo.findAll()) {
                if (!app.enabled()) {
                    continue;
                }
                modules.add(Map.of(
                        "name", app.appKey(),
                        "displayName", app.displayName(),
                        "namespace", "/dhis-web-" + app.appKey(),
                        "defaultAction", "/dhis-web-" + app.appKey() + "/index.html",
                        "icon", "/dhis-web-" + app.appKey() + "/dhis2-app-icon.png"));
            }
        }
        return ResponseEntity.ok(Map.of("modules", modules));
    }

    // ---- Translations App: /api/locales/db ----

    @GetMapping("/locales/db")
    public ResponseEntity<List<Map<String, String>>> localesDb(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, String> all = settings.readAll();
        final List<Map<String, String>> out = new ArrayList<>();
        new TreeMap<>(all).forEach((k, v) -> {
            if (k.startsWith(DB_LOCALE_NS)) {
                final String code = k.substring(DB_LOCALE_NS.length());
                out.add(Map.of("locale", code, "name", localeDisplayName(code)));
            }
        });
        if (out.isEmpty()) {
            out.add(Map.of("locale", "en", "name", "English"));
        }
        return ResponseEntity.ok(out);
    }

    // ---- helpers ----

    private static String extractNestedId(final Map<String, Object> body, final String key) {
        if (body == null || !body.containsKey(key)) {
            return "";
        }
        final Object v = body.get(key);
        if (v instanceof Map<?, ?> m && m.get("id") != null) {
            return String.valueOf(m.get("id"));
        }
        return v == null ? "" : String.valueOf(v);
    }

    private long safeTableCount(final String table) {
        try {
            final Long n = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
            return n == null ? 0L : n;
        } catch (final Exception ex) {
            return 0L;
        }
    }

    private static boolean hasBalancedDelimiters(final String expr) {
        int parens = 0;
        int braces = 0;
        for (int i = 0; i < expr.length(); i++) {
            final char c = expr.charAt(i);
            if (c == '(') {
                parens++;
            } else if (c == ')') {
                parens--;
            } else if (c == '{') {
                braces++;
            } else if (c == '}') {
                braces--;
            }
            if (parens < 0 || braces < 0) {
                return false;
            }
        }
        return parens == 0 && braces == 0;
    }

    private String resolveExpressionIdentifiers(final String expr) {
        final java.util.regex.Pattern pat = java.util.regex.Pattern.compile(
                "([#A])\\{([A-Za-z0-9]{11})(?:\\.([A-Za-z0-9]{11}))?\\}");
        final java.util.regex.Matcher m = pat.matcher(expr);
        final StringBuilder sb = new StringBuilder();
        while (m.find()) {
            final String prefix = m.group(1);
            final String primaryUid = m.group(2);
            final String secondaryUid = m.group(3);
            String label = null;
            if ("#".equals(prefix)) {
                final String deName = lookupName("der.metadata_data_element", primaryUid);
                if (deName != null) {
                    if (secondaryUid != null) {
                        final String cocName = lookupName("der.metadata_category_option_combo", secondaryUid);
                        label = cocName != null ? deName + " (" + cocName + ")" : deName;
                    } else {
                        label = deName;
                    }
                }
            } else if ("A".equals(prefix)) {
                label = lookupName("der.metadata_tracked_entity_attribute", primaryUid);
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    label != null ? label : m.group(0)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String lookupName(final String table, final String uid) {
        try {
            return jdbc.queryForObject(
                    "SELECT display_name FROM " + table + " WHERE dhis2_uid = ?",
                    String.class, uid);
        } catch (final Exception ex) {
            return null;
        }
    }

    private static String localeDisplayName(final String code) {
        final int u = code.indexOf('_');
        if (u < 0) {
            return Locale.of(code).getDisplayLanguage(Locale.ENGLISH);
        }
        final Locale l = Locale.of(code.substring(0, u), code.substring(u + 1));
        return l.getDisplayLanguage(Locale.ENGLISH) + " (" + l.getDisplayCountry(Locale.ENGLISH) + ")";
    }

    private List<JsonNode> loadArtifacts(final String resource) {
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_artifact WHERE resource = ? ORDER BY display_name",
                    String.class, resource);
            final List<JsonNode> out = new ArrayList<>(rows.size());
            for (final String r : rows) {
                out.add(MAPPER.readTree(r));
            }
            return out;
        } catch (final Exception ex) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadArtifactMap(final String resource, final String uid) {
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_artifact WHERE resource = ? AND uid = ?",
                    String.class, resource, uid);
            return raw == null ? null : MAPPER.readValue(raw, Map.class);
        } catch (final EmptyResultDataAccessException ex) {
            return null;
        } catch (final Exception ex) {
            return null;
        }
    }

    private void saveArtifact(final String resource, final String uid, final String displayName,
                              final EdgeUserPrincipal principal, final Map<String, Object> body) {
        try {
            final String json = MAPPER.writeValueAsString(body);
            jdbc.update(
                    "INSERT INTO der.metadata_artifact "
                            + "(resource, uid, display_name, created_by, updated_by, payload) "
                            + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                            + "ON CONFLICT (resource, uid) DO UPDATE SET "
                            + "display_name = EXCLUDED.display_name, "
                            + "updated_by = EXCLUDED.updated_by, updated_at = now(), "
                            + "payload = EXCLUDED.payload",
                    resource, uid, displayName, principal.userId(), principal.userId(), json);
        } catch (final Exception ex) {
            throw new IllegalStateException("failed to persist " + resource, ex);
        }
    }
}
