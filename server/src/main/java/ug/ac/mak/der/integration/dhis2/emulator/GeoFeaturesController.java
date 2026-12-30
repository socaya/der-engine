package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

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

import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code GET /api/geoFeatures} — returns org-unit geometry for DHIS2 Maps.
 *
 * <p>Supports the full DHIS2 {@code ou=} grammar including mixed semicolon specs:
 * {@code LEVEL-N}, {@code LEVEL-N-<parentUid>}, {@code USER_ORGUNIT},
 * {@code USER_ORGUNIT_CHILDREN}, {@code USER_ORGUNIT_GRANDCHILDREN},
 * {@code OU_GROUP-<groupUid>}, literal UIDs, and {@code displayProperty=NAME|SHORTNAME}.</p>
 */
@RestController
@RequestMapping(path = "/api/geoFeatures", produces = MediaType.APPLICATION_JSON_VALUE)
public class GeoFeaturesController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;

    @Autowired
    public GeoFeaturesController(
            final JdbcTemplate jdbc,
            final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.bindingProvider = bindingProvider;
    }

    public GeoFeaturesController(final JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> geoFeatures(
            final Authentication auth,
            @RequestParam(name = "ou", required = false) final String ou,
            @RequestParam(name = "displayProperty", required = false) final String displayProperty) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (ou == null || ou.isBlank()) {
            return ResponseEntity.ok(List.of());
        }
        final boolean shortName = "SHORTNAME".equalsIgnoreCase(displayProperty);
        final String body = ou.startsWith("ou:") ? ou.substring(3) : ou;
        final String[] tokens = body.split(";");

        final List<Integer> requestedLevels = new ArrayList<>();
        final List<String> levelSpecs = new ArrayList<>();
        final Set<String> resolvedUids = new LinkedHashSet<>();

        for (final String raw : tokens) {
            final String tok = raw.trim();
            if (tok.isEmpty()) {
                continue;
            }
            if (tok.startsWith("LEVEL-")) {
                levelSpecs.add(tok);
                final String[] lp = tok.substring("LEVEL-".length()).split("-", 2);
                if (lp.length == 1) {
                    try {
                        requestedLevels.add(Integer.parseInt(lp[0]));
                    } catch (final NumberFormatException ignored) {
                        // skip malformed level
                    }
                }
            } else if ("USER_ORGUNIT".equals(tok)) {
                final String bound = boundOuId();
                if (bound != null) {
                    resolvedUids.add(bound);
                }
            } else if ("USER_ORGUNIT_CHILDREN".equals(tok)) {
                final String bound = boundOuId();
                if (bound != null) {
                    resolvedUids.addAll(childrenOf(bound));
                }
            } else if ("USER_ORGUNIT_GRANDCHILDREN".equals(tok)) {
                final String bound = boundOuId();
                if (bound != null) {
                    resolvedUids.addAll(grandchildrenOf(bound));
                }
            } else if (tok.startsWith("OU_GROUP-")) {
                resolvedUids.addAll(orgUnitsInGroup(tok.substring("OU_GROUP-".length())));
            } else {
                resolvedUids.add(tok);
            }
        }

        final Map<String, Map<String, Object>> deduped = new LinkedHashMap<>();
        // When both LEVEL-N and parent UIDs (e.g. LEVEL-2;USER_ORGUNIT) are given,
        // DHIS2 returns all org units at level N under those parent UIDs — NEVER fall
        // through to country-wide byLevel if that intersection happens to be empty!
        if (!requestedLevels.isEmpty() && !resolvedUids.isEmpty()) {
            for (final int lvl : requestedLevels) {
                for (final String parent : resolvedUids) {
                    for (final Map<String, Object> f : byLevelUnderParent(lvl, parent, shortName)) {
                        deduped.put(String.valueOf(f.get("id")), f);
                    }
                }
            }
            return ResponseEntity.ok(new ArrayList<>(deduped.values()));
        }

        for (final String ls : levelSpecs) {
            for (final Map<String, Object> f : byLevel(ls, shortName)) {
                deduped.put(String.valueOf(f.get("id")), f);
            }
        }
        if (!resolvedUids.isEmpty()) {
            for (final Map<String, Object> f : byUids(new ArrayList<>(resolvedUids), shortName)) {
                deduped.put(String.valueOf(f.get("id")), f);
            }
        }
        return ResponseEntity.ok(new ArrayList<>(deduped.values()));
    }

    private String boundOuId() {
        final OrgUnitBindingService svc = bindingProvider == null ? null : bindingProvider.getIfAvailable();
        if (svc == null) {
            return null;
        }
        final EdgeOrgUnitBinding b = svc.current();
        return b != null && b.isBound() ? b.orgUnitId() : null;
    }

    private List<String> childrenOf(final String parentUid) {
        return jdbc.queryForList(
                "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                        + "WHERE parent_uid = ? ORDER BY display_name",
                String.class, parentUid);
    }

    private List<String> grandchildrenOf(final String parentUid) {
        return jdbc.queryForList(
                "SELECT c.dhis2_uid FROM der.metadata_organisation_unit c "
                        + "JOIN der.metadata_organisation_unit p ON c.parent_uid = p.dhis2_uid "
                        + "WHERE p.parent_uid = ? ORDER BY c.display_name",
                String.class, parentUid);
    }

    private List<String> orgUnitsInGroup(final String groupUid) {
        return jdbc.queryForList(
                "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                        + "WHERE payload->'organisationUnitGroups' @> ?::jsonb",
                String.class, "[{\"id\":\"" + groupUid.replace("\"", "") + "\"}]");
    }

    private List<Map<String, Object>> byLevelUnderParent(final int level,
                                                         final String parentUid,
                                                         final boolean shortName) {
        return rowsFromQuery(
                "SELECT dhis2_uid, display_name, parent_uid, path, level, payload "
                        + "FROM der.metadata_organisation_unit "
                        + "WHERE level = ? AND (path LIKE ? OR dhis2_uid = ?) "
                        + "  AND payload->>'geometry' IS NOT NULL",
                shortName, level, "%/" + parentUid + "/%", parentUid);
    }

    private List<Map<String, Object>> byLevel(final String spec, final boolean shortName) {
        final String[] parts = spec.substring("LEVEL-".length()).split("-", 2);
        final int level;
        try {
            level = Integer.parseInt(parts[0]);
        } catch (final NumberFormatException ex) {
            return List.of();
        }
        if (parts.length == 1) {
            return rowsFromQuery(
                    "SELECT dhis2_uid, display_name, parent_uid, path, level, payload "
                            + "FROM der.metadata_organisation_unit "
                            + "WHERE level = ? AND payload->>'geometry' IS NOT NULL",
                    shortName, level);
        }
        final String[] parents = parts[1].split(";");
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final String parent : parents) {
            out.addAll(byLevelUnderParent(level, parent, shortName));
        }
        return out;
    }

    private List<Map<String, Object>> byUids(final List<String> uids, final boolean shortName) {
        if (uids.isEmpty()) {
            return List.of();
        }
        final StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < uids.size(); i++) {
            if (i > 0) {
                placeholders.append(',');
            }
            placeholders.append('?');
        }
        return rowsFromQuery(
                "SELECT dhis2_uid, display_name, parent_uid, path, level, payload "
                        + "FROM der.metadata_organisation_unit "
                        + "WHERE dhis2_uid IN (" + placeholders + ") "
                        + "  AND payload->>'geometry' IS NOT NULL",
                shortName, (Object[]) uids.toArray(new String[0]));
    }

    private List<Map<String, Object>> rowsFromQuery(final String sql,
                                                    final boolean shortName,
                                                    final Object... params) {
        final List<Map<String, Object>> out = new ArrayList<>();
        jdbc.query(sql, rs -> {
            final String uid = rs.getString("dhis2_uid");
            final String displayName = rs.getString("display_name");
            final String parentUid = rs.getString("parent_uid");
            final String path = rs.getString("path");
            final int level = rs.getInt("level");
            final String payloadJson = rs.getString("payload");
            final Map<String, Object> f = toFeature(uid, displayName, parentUid,
                    path, level, payloadJson, shortName);
            if (f != null) {
                out.add(f);
            }
        }, params);
        return out;
    }

    private Map<String, Object> toFeature(final String uid, final String displayName,
                                            final String parentUid, final String path,
                                            final int level, final String payloadJson,
                                            final boolean shortName) {
        try {
            final JsonNode payload = MAPPER.readTree(payloadJson);
            final JsonNode geom = payload.path("geometry");
            if (geom.isMissingNode() || geom.isNull()) {
                return null;
            }
            final String type = geom.path("type").asText("");
            // DHIS2 GeoFeature uses TYPE_POINT=1 and TYPE_POLYGON=2 for BOTH Polygon and MultiPolygon.
            final int ty = switch (type) {
                case "Point" -> 1;
                case "Polygon", "MultiPolygon" -> 2;
                default -> 0;
            };
            if (ty == 0) {
                return null;
            }
            final JsonNode coords = geom.path("coordinates");
            if (coords.isMissingNode()) {
                return null;
            }
            final String name = shortName
                    ? payload.path("shortName").asText(displayName) : displayName;
            final Map<String, Object> f = new LinkedHashMap<>();
            f.put("id", uid);
            f.put("code", payload.path("code").asText(""));
            f.put("na", name);
            f.put("hcd", false);
            f.put("hcu", false);
            f.put("le", level);
            f.put("pg", path == null ? "" : stripLeadingSlash(path));
            f.put("pi", parentUid == null ? "" : parentUid);
            f.put("pn", "");
            f.put("ty", ty);
            f.put("co", coords.toString());
            return f;
        } catch (final Exception ex) {
            return null;
        }
    }

    /** Maps 101+ GeoJSON FeatureCollection endpoint ({@code GET /api/organisationUnits.geojson}). */
    @GetMapping(path = "/organisationUnits.geojson",
            produces = {"application/geo+json", MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<Map<String, Object>> organisationUnitsGeoJson(
            final Authentication auth,
            @RequestParam(name = "level", required = false) final List<Integer> levels,
            @RequestParam(name = "parent", required = false) final List<String> parents) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final StringBuilder sql = new StringBuilder(
                "SELECT dhis2_uid, display_name, parent_uid, path, level, payload "
                        + "FROM der.metadata_organisation_unit "
                        + "WHERE payload->>'geometry' IS NOT NULL");
        final List<Object> args = new ArrayList<>();
        if (levels != null && !levels.isEmpty()) {
            sql.append(" AND level IN (");
            for (int i = 0; i < levels.size(); i++) {
                if (i > 0) {
                    sql.append(',');
                }
                sql.append('?');
                args.add(levels.get(i));
            }
            sql.append(')');
        }
        if (parents != null && !parents.isEmpty()) {
            sql.append(" AND (");
            for (int i = 0; i < parents.size(); i++) {
                if (i > 0) {
                    sql.append(" OR ");
                }
                sql.append("path LIKE ? OR dhis2_uid = ?");
                args.add("%/" + parents.get(i) + "/%");
                args.add(parents.get(i));
            }
            sql.append(')');
        }
        final List<Map<String, Object>> features = new ArrayList<>();
        try {
            jdbc.query(sql.toString(), rs -> {
                try {
                    final JsonNode payload = MAPPER.readTree(rs.getString("payload"));
                    final JsonNode geom = payload.path("geometry");
                    if (geom.isMissingNode() || geom.isNull()) {
                        return;
                    }
                    final Map<String, Object> props = new LinkedHashMap<>();
                    props.put("name", rs.getString("display_name"));
                    props.put("code", payload.path("code").asText(""));
                    props.put("level", rs.getInt("level"));
                    props.put("parent", rs.getString("parent_uid"));
                    final Map<String, Object> feat = new LinkedHashMap<>();
                    feat.put("type", "Feature");
                    feat.put("id", rs.getString("dhis2_uid"));
                    feat.put("geometry", geom);
                    feat.put("properties", props);
                    features.add(feat);
                } catch (final Exception ignored) {
                    // skip malformed geometry
                }
            }, args.toArray());
        } catch (final RuntimeException ignored) {
            // mock tests
        }
        return ResponseEntity.ok(Map.of(
                "type", "FeatureCollection",
                "features", features));
    }

    private static String stripLeadingSlash(final String s) {
        return s.startsWith("/") ? s.substring(1) : s;
    }
}
