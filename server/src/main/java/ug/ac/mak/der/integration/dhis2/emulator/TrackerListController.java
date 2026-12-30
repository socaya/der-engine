package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.Comparator;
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
import org.springframework.jdbc.core.JdbcTemplate;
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
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code /api/tracker/trackedEntities} list &amp; search emulator.
 *
 * <p>Supports DHIS2 2.41–2.44 Capture App working lists &amp; Search queries:
 * {@code program}, {@code orgUnit}/{@code orgUnits} (multi-OU CSV),
 * {@code orgUnitMode}/{@code ouMode} ({@code SELECTED}, {@code CHILDREN},
 * {@code DESCENDANTS}, {@code ACCESSIBLE}, {@code ALL}),
 * {@code trackedEntityType}, {@code trackedEntities}, {@code filter} and
 * legacy {@code attribute} filters, {@code programStatus}/
 * {@code enrollmentStatus}, {@code updatedAfter}, {@code order},
 * {@code page}, {@code pageSize}, and nested {@code enrollments} +
 * {@code events} hydration.</p>
 */
@RestController
@RequestMapping(path = "/api/tracker/trackedEntities",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class TrackerListController {

    private final TrackedEntityRepository teis;
    private final ObjectProvider<EnrollmentRepository> enrollmentRepo;
    private final ObjectProvider<TrackerEventRepository> trackerEventRepo;
    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;

    @Autowired
    public TrackerListController(
            final TrackedEntityRepository teis,
            final ObjectProvider<EnrollmentRepository> enrollmentRepo,
            final ObjectProvider<TrackerEventRepository> trackerEventRepo,
            final ObjectProvider<JdbcTemplate> jdbcProvider,
            final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.teis = Objects.requireNonNull(teis, "teis");
        this.enrollmentRepo = enrollmentRepo;
        this.trackerEventRepo = trackerEventRepo;
        this.jdbcProvider = jdbcProvider;
        this.bindingProvider = bindingProvider;
    }

    public TrackerListController(
            final TrackedEntityRepository teis,
            final ObjectProvider<EnrollmentRepository> enrollmentRepo,
            final ObjectProvider<TrackerEventRepository> trackerEventRepo) {
        this(teis, enrollmentRepo, trackerEventRepo, null, null);
    }

    public TrackerListController(final TrackedEntityRepository teis) {
        this(teis, null, null, null, null);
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
        return list(auth, programUid, orgUnit, null, null, null, trackedEntityType,
                null, null, null, null, null, null, null, page, pageSize, updatedAfter);
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            final Authentication auth,
            @RequestParam(name = "program", required = false) final String programUid,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "orgUnits", required = false) final String orgUnits,
            @RequestParam(name = "orgUnitMode", required = false) final String orgUnitMode,
            @RequestParam(name = "ouMode", required = false) final String ouMode,
            @RequestParam(name = "trackedEntityType", required = false) final String trackedEntityType,
            @RequestParam(name = "trackedEntity", required = false) final String trackedEntitySingle,
            @RequestParam(name = "trackedEntities", required = false) final String trackedEntitiesCsv,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "attribute", required = false) final List<String> legacyAttributes,
            @RequestParam(name = "programStatus", required = false) final String programStatus,
            @RequestParam(name = "enrollmentStatus", required = false) final String enrollmentStatus,
            @RequestParam(name = "order", required = false) final String order,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "updatedAfter", required = false) final String updatedAfter) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, 200));
        final int fetch = Math.max(safePage * safeSize, 2000);

        final JdbcTemplate jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
        final OrgUnitBindingService binding = bindingProvider == null ? null : bindingProvider.getIfAvailable();
        final String mode = (orgUnitMode != null && !orgUnitMode.isBlank()) ? orgUnitMode : ouMode;
        final List<String> expandedOus = OrgUnitTreeHelper.expand(
                jdbc, OrgUnitTreeHelper.parseOrgUnits(orgUnit, orgUnits), mode, binding);

        List<TrackedEntity> rows;
        if (expandedOus.isEmpty()) {
            rows = teis.search(trackedEntityType, null, Map.of(), fetch, programUid);
        } else if (expandedOus.size() == 1) {
            rows = teis.search(trackedEntityType, expandedOus.get(0), Map.of(), fetch, programUid);
        } else {
            final Map<String, TrackedEntity> merged = new LinkedHashMap<>();
            for (final String ou : expandedOus) {
                for (final TrackedEntity t : teis.search(trackedEntityType, ou, Map.of(), fetch, programUid)) {
                    merged.putIfAbsent(t.teiUid(), t);
                }
            }
            rows = new ArrayList<>(merged.values());
        }

        final String combinedTeiFilter = (trackedEntitiesCsv != null && !trackedEntitiesCsv.isBlank())
                ? trackedEntitiesCsv : trackedEntitySingle;
        if (combinedTeiFilter != null && !combinedTeiFilter.isBlank()) {
            final Set<String> wanted = new LinkedHashSet<>();
            for (final String s : combinedTeiFilter.split("[,;]")) {
                if (!s.isBlank()) {
                    wanted.add(s.trim());
                }
            }
            rows = rows.stream().filter(t -> wanted.contains(t.teiUid())).toList();
        }
        final List<String> allFilters = new ArrayList<>();
        if (filters != null) {
            allFilters.addAll(MetadataFilterEngine.normalizeFilters(filters));
        }
        if (legacyAttributes != null) {
            allFilters.addAll(MetadataFilterEngine.normalizeFilters(legacyAttributes));
        }
        if (!allFilters.isEmpty()) {
            rows = rows.stream().filter(t -> matchesAttributeFilters(t, allFilters)).toList();
        }
        if (updatedAfter != null && !updatedAfter.isBlank()) {
            rows = rows.stream()
                    .filter(t -> t.updatedAt() != null
                            && t.updatedAt().toString().compareTo(updatedAfter) >= 0)
                    .toList();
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

        if (order != null && !order.isBlank() && hydrated.size() > 1) {
            final String[] parts = order.split(":", 2);
            final String field = parts[0].trim();
            final boolean desc = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim());
            Comparator<Map<String, Object>> cmp = Comparator.comparing(
                    m -> extractSortKey(m, field), String::compareToIgnoreCase);
            if (desc) {
                cmp = cmp.reversed();
            }
            hydrated.sort(cmp);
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

    @SuppressWarnings("unchecked")
    private static String extractSortKey(final Map<String, Object> dto, final String field) {
        if (dto.containsKey(field) && dto.get(field) != null) {
            return String.valueOf(dto.get(field));
        }
        if ("enrolledAt".equalsIgnoreCase(field) || "enrollmentDate".equalsIgnoreCase(field)) {
            final Object ens = dto.get("enrollments");
            if (ens instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> m) {
                final Object v = m.get("enrolledAt") != null ? m.get("enrolledAt") : m.get("enrollmentDate");
                return v == null ? "" : v.toString();
            }
        }
        final Object attrs = dto.get("attributes");
        if (attrs instanceof List<?> list) {
            for (final Object o : list) {
                if (o instanceof Map<?, ?> a && field.equals(a.get("attribute"))) {
                    return a.get("value") == null ? "" : a.get("value").toString();
                }
            }
        }
        return "";
    }

    private static boolean matchesAttributeFilters(final TrackedEntity tei, final List<String> filters) {
        final Map<String, String> attrs = tei.attributes() == null ? Map.of() : tei.attributes();
        for (final String raw : filters) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            final String[] parts = raw.split(":", 3);
            if (parts.length < 2) {
                continue;
            }
            final String attrUid = parts[0].trim();
            final String op = parts[1].trim().toLowerCase(Locale.ROOT);
            final String val = parts.length > 2 ? parts[2].trim() : "";
            final String actual = attrs.getOrDefault(attrUid, "");
            final boolean ok = switch (op) {
                case "null" -> actual.isEmpty();
                case "!null" -> !actual.isEmpty();
                case "eq" -> actual.equals(val);
                case "ieq" -> actual.equalsIgnoreCase(val);
                case "!eq", "ne" -> !actual.equals(val);
                case "like", "ilike" -> actual.toLowerCase(Locale.ROOT).contains(val.toLowerCase(Locale.ROOT));
                case "sw", "$ilike", "$like" -> actual.toLowerCase(Locale.ROOT).startsWith(val.toLowerCase(Locale.ROOT));
                case "ew", "ilike$", "like$" -> actual.toLowerCase(Locale.ROOT).endsWith(val.toLowerCase(Locale.ROOT));
                case "gt" -> compareAttr(actual, val) > 0;
                case "ge", "gte" -> compareAttr(actual, val) >= 0;
                case "lt" -> !actual.isEmpty() && compareAttr(actual, val) < 0;
                case "le", "lte" -> !actual.isEmpty() && compareAttr(actual, val) <= 0;
                case "in" -> {
                    String inner = val;
                    if (inner.startsWith("[") && inner.endsWith("]") && inner.length() >= 2) {
                        inner = inner.substring(1, inner.length() - 1);
                    }
                    final Set<String> set = new LinkedHashSet<>();
                    for (final String s : inner.split("[;,]")) {
                        if (!s.isBlank()) {
                            set.add(s.trim());
                        }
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

    private static int compareAttr(final String actual, final String expected) {
        if (actual == null || actual.isEmpty()) {
            return -1;
        }
        try {
            return Double.compare(Double.parseDouble(actual), Double.parseDouble(expected));
        } catch (final NumberFormatException ex) {
            return actual.compareToIgnoreCase(expected);
        }
    }

    private Map<String, Object> toDhis2Shape(final TrackedEntity tei, final String programUid) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("trackedEntity", tei.teiUid());
        m.put("trackedEntityType", tei.trackedEntityType());
        m.put("orgUnit", tei.orgUnitUid());
        m.put("createdAt", tei.createdAt() == null ? null : tei.createdAt().toString());
        m.put("updatedAt", tei.updatedAt() == null ? null : tei.updatedAt().toString());
        m.put("inactive", false);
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

        final List<Map<String, Object>> ens = new ArrayList<>();
        final List<Map<String, Object>> programOwners = new ArrayList<>();
        final Set<String> ownedPrograms = new LinkedHashSet<>();
        final EnrollmentRepository eRepo = enrollmentRepo == null ? null : enrollmentRepo.getIfAvailable();
        if (eRepo != null) {
            final TrackerEventRepository evRepo = trackerEventRepo == null ? null : trackerEventRepo.getIfAvailable();
            for (final Enrollment en : eRepo.findByTei(tei.teiUid())) {
                if (en.programUid() != null && ownedPrograms.add(en.programUid())) {
                    final Map<String, Object> po = new LinkedHashMap<>();
                    po.put("orgUnit", en.orgUnitUid() != null ? en.orgUnitUid() : tei.orgUnitUid());
                    po.put("trackedEntity", tei.teiUid());
                    po.put("program", en.programUid());
                    programOwners.add(po);
                }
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
        }
        if (programUid != null && !programUid.isBlank() && ownedPrograms.add(programUid)) {
            final Map<String, Object> po = new LinkedHashMap<>();
            po.put("orgUnit", tei.orgUnitUid());
            po.put("trackedEntity", tei.teiUid());
            po.put("program", programUid);
            programOwners.add(po);
        }
        m.put("enrollments", ens);
        m.put("programOwners", programOwners);
        m.put("relationships", List.of());
        return m;
    }
}
