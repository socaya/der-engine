package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.tracker.Enrollment;
import ug.ac.mak.der.data.tracker.EnrollmentRepository;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 2.41–2.44 {@code GET /api/tracker/enrollments} list endpoint.
 *
 * <p>Supports {@code program}, {@code programStatus} / {@code enrollmentStatus},
 * {@code trackedEntity}, {@code enrollments} CSV, {@code orgUnit} /
 * {@code orgUnits} with {@code orgUnitMode} / {@code ouMode} subtree expansion,
 * {@code enrollmentDateAfter/Before} / {@code enrolledAfter/Before},
 * {@code incidentDateAfter/Before} / {@code occurredAfter/Before},
 * {@code page}, {@code pageSize}, and {@code order}.</p>
 */
@RestController
@RequestMapping(path = "/api/tracker/enrollments",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class TrackerEnrollmentsApiController {

    private static final int MAX_PAGE_SIZE = 500;

    private final EnrollmentRepository repo;
    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;

    @Autowired
    public TrackerEnrollmentsApiController(
            final EnrollmentRepository repo,
            final ObjectProvider<JdbcTemplate> jdbcProvider,
            final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.repo = repo;
        this.jdbcProvider = jdbcProvider;
        this.bindingProvider = bindingProvider;
    }

    public TrackerEnrollmentsApiController(final EnrollmentRepository repo) {
        this(repo, null, null);
    }

    /** Backwards-compatible 12-arg overload for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> list(
            final Authentication authentication,
            final String program,
            final String programStatus,
            final String trackedEntity,
            final String orgUnit,
            final String enrollmentDateFrom,
            final String enrollmentDateTo,
            final String incidentDateFrom,
            final String incidentDateTo,
            final int page,
            final int pageSize,
            final String order) {
        return list(authentication, program, programStatus, null, trackedEntity, null,
                orgUnit, null, null, null, enrollmentDateFrom, enrollmentDateTo,
                null, null, incidentDateFrom, incidentDateTo, null, null,
                page, pageSize, order);
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            final Authentication authentication,
            @RequestParam(value = "program", required = false) final String program,
            @RequestParam(value = "programStatus", required = false) final String programStatus,
            @RequestParam(value = "enrollmentStatus", required = false) final String enrollmentStatus,
            @RequestParam(value = "trackedEntity", required = false) final String trackedEntity,
            @RequestParam(value = "enrollments", required = false) final String enrollmentsCsv,
            @RequestParam(value = "orgUnit", required = false) final String orgUnit,
            @RequestParam(value = "orgUnits", required = false) final String orgUnits,
            @RequestParam(value = "orgUnitMode", required = false) final String orgUnitMode,
            @RequestParam(value = "ouMode", required = false) final String ouMode,
            @RequestParam(value = "enrollmentDateAfter", required = false) final String enrollmentDateFrom,
            @RequestParam(value = "enrollmentDateBefore", required = false) final String enrollmentDateTo,
            @RequestParam(value = "enrolledAfter", required = false) final String enrolledAfter,
            @RequestParam(value = "enrolledBefore", required = false) final String enrolledBefore,
            @RequestParam(value = "incidentDateAfter", required = false) final String incidentDateFrom,
            @RequestParam(value = "incidentDateBefore", required = false) final String incidentDateTo,
            @RequestParam(value = "occurredAfter", required = false) final String occurredAfter,
            @RequestParam(value = "occurredBefore", required = false) final String occurredBefore,
            @RequestParam(value = "page", defaultValue = "1") final int page,
            @RequestParam(value = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(value = "order", defaultValue = "enrollmentDate:desc") final String order) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String effectiveStatus = firstNonBlank(enrollmentStatus, programStatus);
        if (effectiveStatus != null
                && !List.of("ACTIVE", "COMPLETED", "CANCELLED").contains(
                        effectiveStatus.toUpperCase(Locale.ROOT))) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_PARAM",
                    "message", "programStatus must be ACTIVE, COMPLETED or CANCELLED"));
        }
        final LocalDate edFrom = parseDate(firstNonBlank(enrolledAfter, enrollmentDateFrom));
        final LocalDate edTo   = parseDate(firstNonBlank(enrolledBefore, enrollmentDateTo));
        final LocalDate idFrom = parseDate(firstNonBlank(occurredAfter, incidentDateFrom));
        final LocalDate idTo   = parseDate(firstNonBlank(occurredBefore, incidentDateTo));

        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        final String upperStatus = effectiveStatus == null ? null : effectiveStatus.toUpperCase(Locale.ROOT);

        final JdbcTemplate jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
        final OrgUnitBindingService binding = bindingProvider == null ? null : bindingProvider.getIfAvailable();
        final String mode = firstNonBlank(orgUnitMode, ouMode);
        final List<String> expandedOus = OrgUnitTreeHelper.expand(
                jdbc, OrgUnitTreeHelper.parseOrgUnits(orgUnit, orgUnits), mode, binding);

        final Set<String> idFilter = new LinkedHashSet<>();
        if (enrollmentsCsv != null && !enrollmentsCsv.isBlank()) {
            for (final String s : enrollmentsCsv.split("[,;]")) {
                if (!s.isBlank()) {
                    idFilter.add(s.trim());
                }
            }
        }

        final int total;
        final List<Enrollment> rows;
        if (expandedOus.size() <= 1 && idFilter.isEmpty()) {
            final String singleOu = expandedOus.isEmpty() ? null : expandedOus.get(0);
            final EnrollmentRepository.Filter filter = new EnrollmentRepository.Filter(
                    program, upperStatus, trackedEntity, singleOu,
                    edFrom, edTo, idFrom, idTo, order);
            total = repo.countBy(filter);
            rows = repo.findBy(filter, (safePage - 1) * safeSize, safeSize);
        } else {
            final Map<String, Enrollment> merged = new LinkedHashMap<>();
            final List<String> queryOus = expandedOus.isEmpty() ? List.of("") : expandedOus;
            for (final String ou : queryOus) {
                final EnrollmentRepository.Filter f = new EnrollmentRepository.Filter(
                        program, upperStatus, trackedEntity, ou.isEmpty() ? null : ou,
                        edFrom, edTo, idFrom, idTo, order);
                for (final Enrollment e : repo.findBy(f, 0, MAX_PAGE_SIZE)) {
                    if (!idFilter.isEmpty() && !idFilter.contains(e.enrollmentUid())) {
                        continue;
                    }
                    merged.putIfAbsent(e.enrollmentUid(), e);
                }
            }
            final List<Enrollment> all = new ArrayList<>(merged.values());
            total = all.size();
            final int from = Math.min((safePage - 1) * safeSize, total);
            final int to = Math.min(from + safeSize, total);
            rows = new ArrayList<>(all.subList(from, to));
        }

        final Map<String, Object> pager = new LinkedHashMap<>();
        pager.put("page", safePage);
        pager.put("pageSize", safeSize);
        pager.put("pageCount", total == 0 ? 1 : (total + safeSize - 1) / safeSize);
        pager.put("total", total);

        final List<Map<String, Object>> payloadRows = rows.stream()
                .map(TrackerEnrollmentsApiController::toJson)
                .toList();
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("pager", pager);
        body.put("enrollments", payloadRows);
        body.put("instances", payloadRows);
        return ResponseEntity.ok(body);
    }

    private static String firstNonBlank(final String a, final String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return (b != null && !b.isBlank()) ? b : null;
    }

    private static LocalDate parseDate(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final String trimmed = raw.trim();
        final String datePart = trimmed.length() >= 10 ? trimmed.substring(0, 10) : trimmed;
        try {
            return LocalDate.parse(datePart);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Map<String, Object> toJson(final Enrollment e) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("enrollment", e.enrollmentUid());
        out.put("trackedEntity", e.teiUid());
        out.put("program", e.programUid());
        out.put("orgUnit", e.orgUnitUid());
        out.put("status", e.status().name());
        out.put("enrolledAt", e.enrollmentDate().toString());
        out.put("enrollmentDate", e.enrollmentDate().toString());
        if (e.incidentDate() != null) {
            out.put("occurredAt", e.incidentDate().toString());
            out.put("incidentDate", e.incidentDate().toString());
        }
        if (e.storedByDhis2Uid() != null) {
            out.put("storedBy", e.storedByDhis2Uid());
        }
        out.put("createdAt", e.createdAt().toString());
        out.put("updatedAt", e.updatedAt().toString());
        return out;
    }
}
