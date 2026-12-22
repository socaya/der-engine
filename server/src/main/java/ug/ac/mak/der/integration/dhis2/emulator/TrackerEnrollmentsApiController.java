package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.data.tracker.Enrollment;
import ug.ac.mak.der.data.tracker.EnrollmentRepository;

/**
 * Gap-#2 — DHIS2 2.44 {@code GET /api/tracker/enrollments}.
 *
 * <p>Full-filter list endpoint for stock DHIS2 apps (Capture, Data
 * Entry, Dashboard, Maintenance). Supports every filter + pager
 * shape central would — {@code program},
 * {@code programStatus} (ACTIVE / COMPLETED / CANCELLED),
 * {@code trackedEntity}, {@code orgUnit}, {@code enrollmentDate*},
 * {@code incidentDate*}, {@code page}, {@code pageSize},
 * {@code order} — and wraps the result in the DHIS2
 * {@code { pager: { page, pageSize, pageCount, total }, enrollments: [...] }}
 * envelope.
 *
 * <p>The DER-native {@code /edge-api/v1/tracker/enrollments} route
 * on {@link ug.ac.mak.der.data.tracker.EnrollmentController} is left
 * unchanged so the admin UI's existing calls keep working; this
 * controller shares the {@link EnrollmentRepository} underneath.
 *
 * <p>DER is single-OU per site, so row-level ACL beyond
 * authentication is not imposed — the audit's "ACL missing" item
 * applies to central's per-user / per-program grants, which DER
 * does not replicate (every authenticated operator at a site sees
 * every row the mirror carries for that site).
 */
@RestController
@RequestMapping(path = "/api/tracker/enrollments",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class TrackerEnrollmentsApiController {

    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 500;

    private final EnrollmentRepository repo;

    public TrackerEnrollmentsApiController(final EnrollmentRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            final Authentication authentication,
            @RequestParam(value = "program", required = false) final String program,
            @RequestParam(value = "programStatus", required = false) final String programStatus,
            @RequestParam(value = "trackedEntity", required = false) final String trackedEntity,
            @RequestParam(value = "orgUnit", required = false) final String orgUnit,
            @RequestParam(value = "enrollmentDateAfter", required = false) final String enrollmentDateFrom,
            @RequestParam(value = "enrollmentDateBefore", required = false) final String enrollmentDateTo,
            @RequestParam(value = "incidentDateAfter", required = false) final String incidentDateFrom,
            @RequestParam(value = "incidentDateBefore", required = false) final String incidentDateTo,
            @RequestParam(value = "page", defaultValue = "1") final int page,
            @RequestParam(value = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(value = "order", defaultValue = "enrollmentDate:desc") final String order) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (programStatus != null && !programStatus.isBlank()
                && !List.of("ACTIVE", "COMPLETED", "CANCELLED").contains(
                        programStatus.toUpperCase(java.util.Locale.ROOT))) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_PARAM",
                    "message", "programStatus must be ACTIVE, COMPLETED or CANCELLED"));
        }
        final LocalDate edFrom = parseDate(enrollmentDateFrom);
        final LocalDate edTo   = parseDate(enrollmentDateTo);
        final LocalDate idFrom = parseDate(incidentDateFrom);
        final LocalDate idTo   = parseDate(incidentDateTo);

        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        final int offset   = (safePage - 1) * safeSize;

        final EnrollmentRepository.Filter filter = new EnrollmentRepository.Filter(
                program, programStatus == null ? null
                        : programStatus.toUpperCase(java.util.Locale.ROOT),
                trackedEntity, orgUnit,
                edFrom, edTo, idFrom, idTo, order);
        final int total = repo.countBy(filter);
        final List<Enrollment> rows = repo.findBy(filter, offset, safeSize);

        final Map<String, Object> pager = new LinkedHashMap<>();
        pager.put("page", safePage);
        pager.put("pageSize", safeSize);
        pager.put("pageCount", total == 0 ? 1 : (total + safeSize - 1) / safeSize);
        pager.put("total", total);

        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("pager", pager);
        body.put("enrollments", rows.stream()
                .map(TrackerEnrollmentsApiController::toJson)
                .toList());
        return ResponseEntity.ok(body);
    }

    private static LocalDate parseDate(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            /* An unparseable date is a client error, but dropping it
             * silently matches DHIS2's permissive filter behaviour. */
            return null;
        }
    }

    /**
     * DHIS2 2.44 enrolment JSON shape (same projection as
     * {@link ug.ac.mak.der.data.tracker.EnrollmentController#toJson}, exposed
     * here so the DHIS2-endpoint route doesn't leak DER-native
     * field names like {@code teiUid}).
     */
    private static Map<String, Object> toJson(final Enrollment e) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("enrollment", e.enrollmentUid());
        out.put("trackedEntity", e.teiUid());
        out.put("program", e.programUid());
        out.put("orgUnit", e.orgUnitUid());
        out.put("status", e.status().name());
        out.put("enrollmentDate", e.enrollmentDate().toString());
        if (e.incidentDate() != null) {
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
