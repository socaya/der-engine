package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.tracker.Enrollment;
import ug.ac.mak.der.data.tracker.EnrollmentRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository.TrackedEntity;
import ug.ac.mak.der.data.tracker.TrackerEventRepository;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code /api/tracker/trackedEntities} list &amp; search emulator.
 *
 * <p>Supports DHIS2 2.41-2.44 Capture App working lists &amp; Search queries:
 * {@code program}, {@code orgUnit}/{@code orgUnits}, {@code trackedEntityType},
 * {@code trackedEntities}, {@code filter} (attribute filters like
 * {@code attrUid:like:val} / {@code attrUid:eq:val}), {@code programStatus}/
 * {@code enrollmentStatus}, {@code page}, {@code pageSize}, and nested
 * {@code enrollments} + {@code events} hydration.</p>
 */
@RestController
@RequestMapping(path = "/api/tracker/trackedEntities",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class TrackerListController {

    private final TrackedEntityRepository teis;
    private final ObjectProvider<EnrollmentRepository> enrollmentRepo;
    private final ObjectProvider<TrackerEventRepository> trackerEventRepo;

    @Autowired
    public TrackerListController(
            final TrackedEntityRepository teis,
            final ObjectProvider<EnrollmentRepository> enrollmentRepo,
            final ObjectProvider<TrackerEventRepository> trackerEventRepo) {
        this.teis = Objects.requireNonNull(teis, "teis");
        this.enrollmentRepo = enrollmentRepo;
        this.trackerEventRepo = trackerEventRepo;
    }

    public TrackerListController(final TrackedEntityRepository teis) {
        this(teis, null, null);
    }

    /** Backward-compatible 7-arg helper for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> list(
            final Authentication auth,
            final String programUid,
            final String orgUnit,
            final String trackedEntityType,
            final int page,
            final int pageSize,
            final String updatedAfter) {
        return list(auth, programUid, orgUnit, null, trackedEntityType,
                null, null, null, null, page, pageSize, updatedAfter);
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            final Authentication auth,
            @RequestParam(name = "program", required = false) final String programUid,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "orgUnits", required = false) final String orgUnits,
            @RequestParam(name = "trackedEntityType", required = false) final String trackedEntityType,
            @RequestParam(name = "trackedEntities", required = false) final String trackedEntitiesCsv,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "programStatus", required = false) final String programStatus,
            @RequestParam(name = "enrollmentStatus", required = false) final String enrollmentStatus,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "updatedAfter", required = false) final String updatedAfter) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, 200));
        final int fetch = Math.max(safePage * safeSize, 200);
        final String effectiveOu = firstOrgUnit(orgUnit, orgUnits);
        List<TrackedEntity> rows = teis.search(
                trackedEntityType, effectiveOu, Map.of(), fetch, programUid);

        if (trackedEntitiesCsv != null && !trackedEntitiesCsv.isBlank()) {
            final Set<String> wanted = new LinkedHashSet<>();
            for (final String s : trackedEntitiesCsv.split("[,;]")) {
                if (!s.isBlank()) {
                    wanted.add(s.trim());
                }
            }
            rows = rows.stream().filter(t -> wanted.contains(t.teiUid())).toList();
        }
        if (filters != null && !filters.isEmpty()) {
            rows = rows.stream().filter(t -> matchesAttributeFilters(t, filters)).toList();
        }

        final String statusFilter = enrollmentStatus != null && !enrollmentStatus.isBlank()
                ? enrollmentStatus : programStatus;
        final List<Map<String, Object>> hydrated = new ArrayList<>(rows.size());
        for (final TrackedEntity tei : rows) {
            final Map<String, Object> dto = toDhis2Shape(tei, programUid);
            if (statusFilter != null && !statusFilter.isBlank()) {
                @SuppressWarnings("unchecked")
                final List<Map<String, Object>> ens = (List<Map<String, Object>>) dto.get("enrollments");
                if (ens == null || ens.stream().noneMatch(e ->
                        statusFilter.equalsIgnoreCase(String.valueOf(e.get("status"))))) {
                    continue;
                }
            }
            hydrated.add(dto);
        }

        final int total = hydrated.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<Map<String, Object>> pageSlice = new ArrayList<>(hydrated.subList(from, to));

        final Map<String, Object> pager = new LinkedHashMap<>();
        pager.put("page", safePage);
        pager.put("pageSize", safeSize);
        pager.put("pageCount", (int) Math.ceil(total / (double) safeSize));
        pager.put("total", total);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("pager", pager);
        body.put("trackedEntities", pageSlice);
        body.put("instances", pageSlice);
        return ResponseEntity.ok(body);
    }

    private static String firstOrgUnit(final String singular, final String plural) {
        if (singular != null && !singular.isBlank()) {
            return singular.trim();
        }
        if (plural != null && !plural.isBlank()) {
            final String[] parts = plural.split("[,;]");
            if (parts.length > 0 && !parts[0].isBlank()) {
                return parts[0].trim();
            }
        }
        return null;
    }

    private static boolean matchesAttributeFilters(final TrackedEntity tei, final List<String> filters) {
        final Map<String, String> attrs = tei.attributes() == null ? Map.of() : tei.attributes();
        for (final String raw : filters) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            final String[] parts = raw.split(":", 3);
            if (parts.length < 3) {
                continue;
            }
            final String attrUid = parts[0].trim();
            final String op = parts[1].trim().toLowerCase(Locale.ROOT);
            final String val = parts[2].trim();
            final String actual = attrs.getOrDefault(attrUid, "");
            final boolean ok = switch (op) {
                case "eq" -> actual.equals(val);
                case "ieq" -> actual.equalsIgnoreCase(val);
                case "like", "ilike" -> actual.toLowerCase(Locale.ROOT).contains(val.toLowerCase(Locale.ROOT));
                case "sw" -> actual.toLowerCase(Locale.ROOT).startsWith(val.toLowerCase(Locale.ROOT));
                case "ew" -> actual.toLowerCase(Locale.ROOT).endsWith(val.toLowerCase(Locale.ROOT));
                case "in" -> {
                    final Set<String> set = new LinkedHashSet<>();
                    for (final String s : val.split(";")) {
                        set.add(s.trim());
                    }
                    yield set.contains(actual);
                }
                default -> true;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private Map<String, Object> toDhis2Shape(final TrackedEntity tei, final String programUid) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("trackedEntity", tei.teiUid());
        m.put("trackedEntityType", tei.trackedEntityType());
        m.put("orgUnit", tei.orgUnitUid());
        m.put("createdAt", tei.createdAt() == null ? null : tei.createdAt().toString());
        m.put("updatedAt", tei.updatedAt() == null ? null : tei.updatedAt().toString());
        m.put("deleted", false);
        final List<Map<String, Object>> attrs = new ArrayList<>();
        if (tei.attributes() != null) {
            tei.attributes().forEach((k, v) -> {
                final Map<String, Object> a = new LinkedHashMap<>();
                a.put("attribute", k);
                a.put("value", v);
                attrs.add(a);
            });
        }
        m.put("attributes", attrs);

        final EnrollmentRepository eRepo = enrollmentRepo == null ? null : enrollmentRepo.getIfAvailable();
        if (eRepo != null) {
            final TrackerEventRepository evRepo = trackerEventRepo == null ? null : trackerEventRepo.getIfAvailable();
            final List<Map<String, Object>> ens = new ArrayList<>();
            for (final Enrollment en : eRepo.findByTei(tei.teiUid())) {
                if (programUid != null && !programUid.isBlank() && !programUid.equals(en.programUid())) {
                    continue;
                }
                final Map<String, Object> ed = new LinkedHashMap<>();
                ed.put("enrollment", en.enrollmentUid());
                ed.put("trackedEntity", en.teiUid());
                ed.put("program", en.programUid());
                ed.put("orgUnit", en.orgUnitUid());
                ed.put("status", en.status().name());
                ed.put("enrolledAt", en.enrollmentDate().toString());
                ed.put("enrollmentDate", en.enrollmentDate().toString());
                if (en.incidentDate() != null) {
                    ed.put("occurredAt", en.incidentDate().toString());
                }
                if (evRepo != null) {
                    ed.put("events", evRepo.findByEnrollment(en.enrollmentUid()).stream()
                            .map(TrackerEntityLookupController::toTrackerEventDto).toList());
                }
                ens.add(ed);
            }
            m.put("enrollments", ens);
        }
        return m;
    }
}
