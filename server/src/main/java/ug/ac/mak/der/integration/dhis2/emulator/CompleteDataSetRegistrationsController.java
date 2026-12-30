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
            @RequestParam(name = "orgUnit", required = false) final List<String> orgUnits,
            @RequestParam(name = "children", defaultValue = "false") final boolean children,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "limit", defaultValue = "500") final int limit) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<String> effectiveOus = (children && orgUnits != null && !orgUnits.isEmpty())
                ? OrgUnitTreeHelper.expand(jdbc, orgUnits, "DESCENDANTS", null)
                : orgUnits;
        final StringBuilder sql = new StringBuilder(
                "SELECT c.data_set_uid, c.org_unit_uid, c.period_iso, c.attribute_option_combo, "
                        + "c.completed, c.completed_by, c.completed_at, u.username "
                        + "FROM der.dataset_completion c "
                        + "LEFT JOIN der.edge_user u ON u.user_id = c.completed_by "
                        + "WHERE c.completed = true");
        final List<Object> args = new ArrayList<>();
        appendIn(sql, args, "c.data_set_uid", dataSets);
        appendIn(sql, args, "c.period_iso", periods);
        appendIn(sql, args, "c.org_unit_uid", effectiveOus);
        final int safeLimit = Math.max(1, Math.min(limit, 5000));
        sql.append(" ORDER BY c.completed_at DESC LIMIT ").append(safeLimit);

        final List<Map<String, Object>> regs = new ArrayList<>();
        jdbc.query(sql.toString(), rs -> {
            final String pe = rs.getString("period_iso");
            if (!matchesRange(pe, startDate, endDate)) {
                return;
            }
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("dataSet", rs.getString("data_set_uid"));
            m.put("period", pe);
            m.put("organisationUnit", rs.getString("org_unit_uid"));
            m.put("attributeOptionCombo", rs.getString("attribute_option_combo"));
            m.put("completed", rs.getBoolean("completed"));
            final String uname = rs.getString("username");
            final Object by = rs.getObject("completed_by");
            m.put("storedBy", uname != null && !uname.isBlank()
                    ? uname : (by == null ? "edge" : by.toString()));
            final String ts = rs.getTimestamp("completed_at").toInstant().toString();
            m.put("date", ts);
            m.put("lastUpdated", ts);
            regs.add(m);
        }, args.toArray());
        return ResponseEntity.ok(Map.of("completeDataSetRegistrations", regs));
    }

    private static boolean matchesRange(final String pe, final String startDate, final String endDate) {
        if ((startDate == null || startDate.isBlank()) && (endDate == null || endDate.isBlank())) {
            return true;
        }
        if (pe == null || pe.length() < 4) {
            return true;
        }
        final String approx = pe.matches("\\d{8}")
                ? pe.substring(0, 4) + "-" + pe.substring(4, 6) + "-" + pe.substring(6, 8)
                : pe.matches("\\d{6}") ? pe.substring(0, 4) + "-" + pe.substring(4, 6) + "-01"
                : pe.matches("\\d{4}") ? pe + "-01-01" : null;
        if (approx == null) {
            return true;
        }
        if (startDate != null && startDate.length() >= 10
                && approx.compareTo(startDate.substring(0, 10)) < 0) {
            return false;
        }
        if (endDate != null && endDate.length() >= 10
                && approx.compareTo(endDate.substring(0, 10)) > 0) {
            return false;
        }
        return true;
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
