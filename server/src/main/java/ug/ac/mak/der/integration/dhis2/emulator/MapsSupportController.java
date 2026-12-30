package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 2.41–2.44 Maps App support endpoints:
 * <ul>
 *   <li>{@code GET/POST /api/organisationUnitProfile} — persisted profile item configuration</li>
 *   <li>{@code GET /api/organisationUnitProfile/{uid}/data} — live facility profile attributes,
 *       group memberships, and local aggregate data values for Maps popups</li>
 *   <li>{@code GET /api/tokens/google} — Google Maps API key lookup from {@code der.system_setting}</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class MapsSupportController {

    private static final String PROFILE_SETTING_KEY = "ouProfile:config";
    private static final String GOOGLE_KEY_SETTING = "googleMapsApiKey";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final SystemSettingsRepository settings;

    public MapsSupportController(final JdbcTemplate jdbc,
                                 final SystemSettingsRepository settings) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @GetMapping("/organisationUnitProfile")
    public ResponseEntity<Map<String, Object>> getProfile(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(readProfileConfig());
    }

    @PostMapping(path = "/organisationUnitProfile", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> saveProfile(
            final Authentication auth,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> config = new LinkedHashMap<>();
        config.put("attributes", body != null && body.get("attributes") instanceof List<?> a ? a : List.of());
        config.put("dataItems", body != null && body.get("dataItems") instanceof List<?> d ? d : List.of());
        config.put("groupSets", body != null && body.get("groupSets") instanceof List<?> g ? g : List.of());
        try {
            settings.upsert(PROFILE_SETTING_KEY, MAPPER.writeValueAsString(config),
                    principal.user().userId());
        } catch (final Exception ex) {
            return ResponseEntity.status(500).body(Map.of("message", ex.getMessage()));
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", "Organisation unit profile saved"));
    }

    @GetMapping("/organisationUnitProfile/{uid}/data")
    public ResponseEntity<Map<String, Object>> profileData(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "period", required = false) final String period) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final JsonNode ouNode = loadOrgUnit(uid);
        if (ouNode == null) {
            return ResponseEntity.notFound().build();
        }
        final Map<String, Object> info = new LinkedHashMap<>();
        info.put("id", uid);
        info.put("name", ouNode.path("displayName").asText(ouNode.path("name").asText(uid)));
        info.put("shortName", ouNode.path("shortName").asText(info.get("name").toString()));
        info.put("code", ouNode.path("code").asText(""));
        info.put("openingDate", ouNode.path("openingDate").asText(null));
        info.put("closedDate", ouNode.path("closedDate").asText(null));
        info.put("level", ouNode.path("level").asInt(0));
        if (ouNode.has("parent") && ouNode.get("parent").hasNonNull("id")) {
            info.put("parentName", ouNode.path("parent").path("displayName")
                    .asText(ouNode.path("parent").path("id").asText("")));
        }

        final Map<String, Object> config = readProfileConfig();
        final java.util.Set<String> allowedAttrIds = new java.util.LinkedHashSet<>();
        if (config.get("attributes") instanceof List<?> configuredAttrs) {
            for (final Object a : configuredAttrs) {
                if (a != null && !a.toString().isBlank()) {
                    allowedAttrIds.add(a.toString());
                }
            }
        }
        final List<Map<String, Object>> attributes = new ArrayList<>();
        if (ouNode.has("attributeValues") && ouNode.get("attributeValues").isArray()) {
            for (final JsonNode av : ouNode.get("attributeValues")) {
                final String attrId = av.path("attribute").path("id").asText("");
                if (!allowedAttrIds.isEmpty() && !allowedAttrIds.contains(attrId)) {
                    continue;
                }
                attributes.add(Map.of(
                        "id", attrId,
                        "label", av.path("attribute").path("displayName").asText(attrId),
                        "value", av.path("value").asText("")));
            }
        }

        final List<Map<String, Object>> groupSets = resolveGroupSets(ouNode, config);

        final List<Map<String, Object>> dataItems = new ArrayList<>();
        if (config.get("dataItems") instanceof List<?> configuredItems) {
            for (final Object rawId : configuredItems) {
                final String deId = String.valueOf(rawId);
                if (deId.isBlank()) {
                    continue;
                }
                final Map<String, Object> itemRow = resolveLatestDataItemValue(deId, uid, period);
                if (itemRow != null) {
                    dataItems.add(itemRow);
                }
            }
        }

        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("info", info);
        out.put("attributes", attributes);
        out.put("groupSets", groupSets);
        out.put("dataItems", dataItems);
        return ResponseEntity.ok(out);
    }

    private List<Map<String, Object>> resolveGroupSets(final JsonNode ouNode,
                                                       final Map<String, Object> config) {
        final List<Map<String, Object>> out = new ArrayList<>();
        if (!(config.get("groupSets") instanceof List<?> configuredGs) || configuredGs.isEmpty()) {
            return out;
        }
        final java.util.Set<String> ouGroupIds = new java.util.LinkedHashSet<>();
        if (ouNode.has("organisationUnitGroups") && ouNode.get("organisationUnitGroups").isArray()) {
            for (final JsonNode g : ouNode.get("organisationUnitGroups")) {
                final String gid = g.path("id").asText("");
                if (!gid.isEmpty()) {
                    ouGroupIds.add(gid);
                }
            }
        }
        for (final Object rawGsId : configuredGs) {
            final String gsId = rawGsId == null ? "" : rawGsId.toString().trim();
            if (gsId.isEmpty()) {
                continue;
            }
            try {
                final String raw = jdbc.queryForObject(
                        "SELECT payload::text FROM der.metadata_catalog_item "
                                + "WHERE resource = 'organisationUnitGroupSets' AND dhis2_uid = ?",
                        String.class, gsId);
                if (raw == null) {
                    continue;
                }
                final JsonNode gs = MAPPER.readTree(raw);
                final String label = gs.path("displayName").asText(gs.path("name").asText(gsId));
                String matched = "";
                final JsonNode groups = gs.get("organisationUnitGroups");
                if (groups != null && groups.isArray()) {
                    for (final JsonNode g : groups) {
                        final String gid = g.path("id").asText("");
                        if (ouGroupIds.contains(gid)) {
                            matched = g.path("displayName").asText(g.path("name").asText(gid));
                            break;
                        }
                    }
                }
                out.add(Map.of("id", gsId, "label", label, "value", matched));
            } catch (final Exception ignored) {
                // group set absent
            }
        }
        return out;
    }

    @GetMapping("/tokens/google")
    public ResponseEntity<Map<String, Object>> googleToken(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String key = settings.read(GOOGLE_KEY_SETTING);
        if (key == null || key.isBlank()) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound",
                    "httpStatusCode", 404,
                    "status", "ERROR",
                    "message", "Google Maps API key is not configured on this edge server."));
        }
        return ResponseEntity.ok(Map.of("key", key));
    }

    // ---- helpers ----

    @SuppressWarnings("unchecked")
    private Map<String, Object> readProfileConfig() {
        final String raw = settings.read(PROFILE_SETTING_KEY);
        if (raw != null && !raw.isBlank()) {
            try {
                final Map<String, Object> parsed = MAPPER.readValue(raw, Map.class);
                parsed.putIfAbsent("attributes", List.of());
                parsed.putIfAbsent("dataItems", List.of());
                parsed.putIfAbsent("groupSets", List.of());
                return parsed;
            } catch (final Exception ignored) {
                // fallback to default empty config
            }
        }
        final Map<String, Object> def = new LinkedHashMap<>();
        def.put("attributes", List.of());
        def.put("dataItems", List.of());
        def.put("groupSets", List.of());
        return def;
    }

    private JsonNode loadOrgUnit(final String uid) {
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_organisation_unit WHERE dhis2_uid = ?",
                    String.class, uid);
            return raw == null ? null : MAPPER.readTree(raw);
        } catch (final Exception ignored) {
            return null;
        }
    }

    private Map<String, Object> resolveLatestDataItemValue(final String deUid,
                                                           final String ouUid,
                                                           final String period) {
        try {
            final String sql = (period != null && !period.isBlank())
                    ? "SELECT value_text, period_iso FROM der.aggregate_data_value "
                            + "WHERE data_element_uid = ? AND org_unit_uid = ? AND period_iso = ? "
                            + "ORDER BY submitted_at DESC LIMIT 1"
                    : "SELECT value_text, period_iso FROM der.aggregate_data_value "
                            + "WHERE data_element_uid = ? AND org_unit_uid = ? "
                            + "ORDER BY period_iso DESC, submitted_at DESC LIMIT 1";
            final List<Map<String, Object>> rows = (period != null && !period.isBlank())
                    ? jdbc.queryForList(sql, deUid, ouUid, period)
                    : jdbc.queryForList(sql, deUid, ouUid);
            final String label = lookupDeName(deUid);
            final Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", deUid);
            out.put("label", label);
            if (!rows.isEmpty()) {
                out.put("value", rows.get(0).get("value_text"));
                out.put("period", rows.get(0).get("period_iso"));
            } else {
                out.put("value", null);
                out.put("period", period);
            }
            return out;
        } catch (final DataAccessException ignored) {
            return null;
        }
    }

    private String lookupDeName(final String deUid) {
        try {
            final String name = jdbc.queryForObject(
                    "SELECT display_name FROM der.metadata_data_element WHERE dhis2_uid = ?",
                    String.class, deUid);
            return name != null && !name.isBlank() ? name : deUid;
        } catch (final DataAccessException ignored) {
            return deUid;
        }
    }
}
