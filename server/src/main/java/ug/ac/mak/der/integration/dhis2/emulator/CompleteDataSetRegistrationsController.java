package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.aggregate.DatasetCompletionRepository;
import ug.ac.mak.der.data.aggregate.OperationJournalEntry;
import ug.ac.mak.der.data.aggregate.OperationJournalRepository;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code /api/completeDataSetRegistrations} and
 * {@code POST /api/dataEntry/dataSetCompletion} — lets the official
 * DHIS2 Aggregate Data Entry app mark datasets Complete / Incomplete,
 * persisted in {@code der.dataset_completion} and journaled to Central.
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class CompleteDataSetRegistrationsController {

    private final DatasetCompletionRepository repo;
    private final OperationJournalRepository journal;
    private final JdbcTemplate jdbc;
    private final ObjectMapper jsonMapper;
    private final Clock clock;

    public CompleteDataSetRegistrationsController(final DatasetCompletionRepository repo,
                                                  final OperationJournalRepository journal,
                                                  final JdbcTemplate jdbc,
                                                  final ObjectMapper jsonMapper,
                                                  final Clock clock) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @GetMapping("/completeDataSetRegistrations")
    public ResponseEntity<Map<String, Object>> list(
            final Authentication auth,
            @RequestParam(name = "dataSet", required = false) final List<String> dataSets,
            @RequestParam(name = "period", required = false) final List<String> periods,
            @RequestParam(name = "orgUnit", required = false) final List<String> orgUnits) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final StringBuilder sql = new StringBuilder(
                "SELECT data_set_uid, org_unit_uid, period_iso, attribute_option_combo, "
                        + "completed, completed_by, completed_at "
                        + "FROM der.dataset_completion WHERE completed = true");
        final List<Object> args = new ArrayList<>();
        appendIn(sql, args, "data_set_uid", dataSets);
        appendIn(sql, args, "period_iso", periods);
        appendIn(sql, args, "org_unit_uid", orgUnits);
        sql.append(" ORDER BY completed_at DESC LIMIT 500");

        final List<Map<String, Object>> regs = jdbc.query(sql.toString(), (rs, i) -> {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("dataSet", rs.getString("data_set_uid"));
            m.put("period", rs.getString("period_iso"));
            m.put("organisationUnit", rs.getString("org_unit_uid"));
            m.put("attributeOptionCombo", rs.getString("attribute_option_combo"));
            m.put("completed", rs.getBoolean("completed"));
            final Object by = rs.getObject("completed_by");
            m.put("storedBy", by == null ? "edge" : by.toString());
            final String ts = rs.getTimestamp("completed_at").toInstant().toString();
            m.put("date", ts);
            m.put("lastUpdated", ts);
            return m;
        }, args.toArray());
        return ResponseEntity.ok(Map.of("completeDataSetRegistrations", regs));
    }

    @PostMapping({"/completeDataSetRegistrations", "/dataEntry/dataSetCompletion"})
    public ResponseEntity<Map<String, Object>> create(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String dsParam,
            @RequestParam(name = "pe", required = false) final String peParam,
            @RequestParam(name = "ou", required = false) final String ouParam,
            @RequestParam(name = "ao", required = false) final String aoParam,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final List<Map<String, Object>> items = new ArrayList<>();
        if (body != null && body.get("completeDataSetRegistrations") instanceof List<?> list) {
            for (final Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    final Map<String, Object> copy = new LinkedHashMap<>();
                    m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                    items.add(copy);
                }
            }
        } else if (body != null && !body.isEmpty()) {
            items.add(body);
        } else if (dsParam != null && peParam != null && ouParam != null) {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("dataSet", dsParam);
            m.put("period", peParam);
            m.put("organisationUnit", ouParam);
            if (aoParam != null) {
                m.put("attributeOptionCombo", aoParam);
            }
            m.put("completed", true);
            items.add(m);
        }

        if (items.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest",
                    "httpStatusCode", 400,
                    "status", "ERROR",
                    "message", "completeDataSetRegistrations or dataSet/period/organisationUnit required"));
        }

        final Instant now = Instant.now(clock);
        int imported = 0;
        int ignored = 0;
        for (final Map<String, Object> item : items) {
            final String ds = first(item, "dataSet", "ds");
            final String pe = first(item, "period", "pe");
            final String ou = first(item, "organisationUnit", "orgUnit", "ou");
            final String aoc = first(item, "attributeOptionCombo", "ao");
            final boolean completed = !Boolean.FALSE.equals(item.get("completed"));
            if (ds == null || pe == null || ou == null) {
                ignored++;
                continue;
            }
            final DatasetCompletionRepository.Record rec = repo.upsert(
                    ds, ou, pe, aoc, completed, principal.userId(), now);
            enqueueCompletion(rec, principal, now);
            imported++;
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "SUCCESS",
                "responseType", "ImportSummary",
                "importCount", Map.of(
                        "imported", imported, "updated", 0,
                        "ignored", ignored, "deleted", 0)));
    }

    @DeleteMapping("/completeDataSetRegistrations")
    public ResponseEntity<Map<String, Object>> delete(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String ds,
            @RequestParam(name = "dataSet", required = false) final String dataSet,
            @RequestParam(name = "pe", required = false) final String pe,
            @RequestParam(name = "period", required = false) final String period,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "ao", required = false) final String ao,
            @RequestParam(name = "attributeOptionCombo", required = false) final String aoc) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String effDs = ds != null && !ds.isBlank() ? ds : dataSet;
        final String effPe = pe != null && !pe.isBlank() ? pe : period;
        final String effOu = ou != null && !ou.isBlank() ? ou : orgUnit;
        final String effAoc = ao != null && !ao.isBlank() ? ao : aoc;
        if (effDs == null || effPe == null || effOu == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest",
                    "httpStatusCode", 400,
                    "status", "ERROR",
                    "message", "ds, pe, and ou are required"));
        }
        final Instant now = Instant.now(clock);
        final DatasetCompletionRepository.Record rec = repo.upsert(
                effDs, effOu, effPe, effAoc, false, principal.userId(), now);
        enqueueCompletion(rec, principal, now);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", "Dataset marked incomplete"));
    }

    private void enqueueCompletion(final DatasetCompletionRepository.Record rec,
                                   final EdgeUserPrincipal principal,
                                   final Instant now) {
        final String entityRef = rec.dataSet() + "|" + rec.period()
                + "|" + rec.orgUnit() + "|" + (rec.aoc() == null ? "" : rec.aoc());
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("dataSet", rec.dataSet());
        payload.put("period", rec.period());
        payload.put("orgUnit", rec.orgUnit());
        if (rec.aoc() != null) {
            payload.put("attributeOptionCombo", rec.aoc());
        }
        payload.put("completed", rec.completed());
        payload.put("storedBy", principal.getName());
        payload.put("date", rec.completedAt().toString());
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.AGGREGATE_DATASET_COMPLETION,
                entityRef,
                jsonMapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, principal.userId(), now, now, null, null));
    }

    private static void appendIn(final StringBuilder sql, final List<Object> args,
                                 final String col, final List<String> vals) {
        if (vals == null || vals.isEmpty()) {
            return;
        }
        final List<String> flat = new ArrayList<>();
        for (final String v : vals) {
            if (v == null || v.isBlank()) {
                continue;
            }
            for (final String p : v.split(",")) {
                if (!p.isBlank()) {
                    flat.add(p.trim());
                }
            }
        }
        if (flat.isEmpty()) {
            return;
        }
        sql.append(" AND ").append(col).append(" IN (");
        for (int i = 0; i < flat.size(); i++) {
            if (i > 0) {
                sql.append(',');
            }
            sql.append('?');
            args.add(flat.get(i));
        }
        sql.append(')');
    }

    private static String first(final Map<String, Object> m, final String... keys) {
        for (final String k : keys) {
            final Object v = m.get(k);
            if (v != null && !v.toString().isBlank()) {
                return v.toString().trim();
            }
        }
        return null;
    }
}
