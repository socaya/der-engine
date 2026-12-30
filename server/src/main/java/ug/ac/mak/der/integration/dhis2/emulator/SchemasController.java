package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DER-APPS-DHIS2-001 FR-EMU-006 — {@code /api/schemas} endpoint.
 *
 * <p>DHIS2 apps use this surface to discover the shape of metadata
 * objects they're about to read or write (what properties exist,
 * which are required/unique, which are references vs collections).
 * DER mirrors enough of DHIS2's shape for apps to introspect without
 * failing closed — see {@link SchemaDefinitions} for the registry.</p>
 *
 * <p>Two shapes:
 * <ul>
 *   <li>{@code GET /api/schemas} — {@code { schemas: [...] }}.</li>
 *   <li>{@code GET /api/schemas/{singular}} — one schema, 404 with
 *       the FR-EMU-007 envelope when not in DER's registry.</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api/schemas",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class SchemasController {

    public ResponseEntity<Map<String, Object>> list(final HttpServletRequest request) {
        return list(request, null, null);
    }

    @GetMapping
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> list(
            final HttpServletRequest request,
            @org.springframework.web.bind.annotation.RequestParam(
                    name = "fields", required = false) final String fields,
            @org.springframework.web.bind.annotation.RequestParam(
                    name = "filter", required = false) final List<String> filters) {
        final String base = resolveBase(request);
        if ((filters == null || filters.isEmpty()) && (fields == null || fields.isBlank())) {
            final List<Map<String, Object>> out = SchemaDefinitions.all().stream()
                    .map(s -> toJson(s, base)).toList();
            return ResponseEntity.ok(Map.of("schemas", out));
        }
        final com.fasterxml.jackson.databind.ObjectMapper mapper =
                new com.fasterxml.jackson.databind.ObjectMapper();
        List<com.fasterxml.jackson.databind.JsonNode> nodes = SchemaDefinitions.all().stream()
                .map(s -> (com.fasterxml.jackson.databind.JsonNode) mapper.valueToTree(toJson(s, base)))
                .toList();
        if (filters != null && !filters.isEmpty()) {
            nodes = MetadataFilterEngine.filter(
                    nodes, MetadataFilterEngine.normalizeFilters(filters), "AND", null);
        }
        nodes = MetadataFilterEngine.postProcess(nodes, fields);
        final List<Map<String, Object>> out = nodes.stream()
                .map(n -> (Map<String, Object>) mapper.convertValue(n, Map.class))
                .toList();
        return ResponseEntity.ok(Map.of("schemas", out));
    }

    @GetMapping("/{singular}")
    public ResponseEntity<Map<String, Object>> one(
            @PathVariable("singular") final String singular,
            final HttpServletRequest request) {
        final Optional<SchemaDefinitions.Schema> match =
                SchemaDefinitions.bySingular(singular);
        if (match.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound",
                    "httpStatusCode", 404,
                    "status", "ERROR",
                    "code", "EMULATOR_NOT_IMPLEMENTED",
                    "endpoint", "/api/schemas/" + singular,
                    "message", "Schema not mirrored by the DER emulator"));
        }
        return ResponseEntity.ok(toJson(match.get(), resolveBase(request)));
    }

    /**
     * DHIS2 central's {@code POST /api/schemas/{type}} and
     * {@code PUT /api/schemas/{type}} validate a candidate metadata
     * payload against the schema without persisting it — the form
     * builder in the Maintenance app calls these to surface validation
     * errors inline before the real save. DER's schema registry is
     * read-only (it describes DER's own mirror shape, not operator-
     * editable schemas), so we return a 200 "valid" ack when the
     * schema exists, or the standard EMULATOR_NOT_IMPLEMENTED 404 when
     * the type is unknown. This is the same posture central takes when
     * the payload parses cleanly.
     */
    @PostMapping("/{singular}")
    public ResponseEntity<Map<String, Object>> validatePost(
            @PathVariable("singular") final String singular,
            @RequestBody(required = false) final Map<String, Object> body) {
        return validateInternal(singular, body);
    }

    @PutMapping("/{singular}")
    public ResponseEntity<Map<String, Object>> validatePut(
            @PathVariable("singular") final String singular,
            @RequestBody(required = false) final Map<String, Object> body) {
        return validateInternal(singular, body);
    }

    private ResponseEntity<Map<String, Object>> validateInternal(
            final String singular, final Map<String, Object> body) {
        final Optional<SchemaDefinitions.Schema> match =
                SchemaDefinitions.bySingular(singular);
        if (match.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound",
                    "httpStatusCode", 404,
                    "status", "ERROR",
                    "code", "EMULATOR_NOT_IMPLEMENTED",
                    "endpoint", "/api/schemas/" + singular,
                    "message", "Schema not mirrored by the DER emulator"));
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "status", "OK",
                "message", "Schema " + singular + " accepted (validation passed)"));
    }

    /**
     * Single-property introspection — the Maintenance app calls this
     * when rendering the form field for one property in isolation
     * (e.g. hovering the help tooltip). Returns the property's
     * {@link SchemaDefinitions.Property} entry or 404 when either the
     * schema or the named property doesn't exist in DER's registry.
     */
    @GetMapping("/{singular}/{property}")
    public ResponseEntity<Map<String, Object>> property(
            @PathVariable("singular") final String singular,
            @PathVariable("property") final String property,
            final HttpServletRequest request) {
        final Optional<SchemaDefinitions.Schema> match =
                SchemaDefinitions.bySingular(singular);
        if (match.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound",
                    "message", "Schema " + singular + " not mirrored"));
        }
        return match.get().properties().stream()
                .filter(p -> property.equals(p.name())
                        || property.equals(p.fieldName()))
                .findFirst()
                .map(p -> ResponseEntity.ok(propertyJson(p, resolveBase(request))))
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of(
                        "httpStatus", "NotFound",
                        "message", "Property " + property + " not found on "
                                + singular)));
    }

    private static final java.util.Set<String> SHAREABLE_SINGULARS = java.util.Set.of(
            "dashboard", "visualization", "map", "eventVisualization", "eventChart",
            "eventReport", "report", "reportTable", "chart", "program", "programStage",
            "dataSet", "dataElement", "dataElementGroup", "indicator", "indicatorGroup",
            "programIndicator", "category", "categoryCombo", "categoryOption",
            "categoryOptionGroup", "categoryOptionGroupSet", "legendSet", "optionSet",
            "organisationUnitGroup", "organisationUnitGroupSet", "userGroup",
            "trackedEntityType", "trackedEntityAttribute", "sqlView", "document",
            "validationRule", "validationRuleGroup", "expressionDimensionItem",
            "externalMapLayer", "route");

    private static final java.util.Set<String> DATA_SHAREABLE_SINGULARS = java.util.Set.of(
            "program", "programStage", "dataSet", "categoryOption", "trackedEntityType");

    private static final Map<String, List<String>> ENUM_CONSTANTS = Map.ofEntries(
            Map.entry("valueType", List.of("TEXT", "LONG_TEXT", "LETTER", "PHONE_NUMBER", "EMAIL",
                    "BOOLEAN", "TRUE_ONLY", "DATE", "DATETIME", "TIME", "NUMBER", "UNIT_INTERVAL",
                    "PERCENTAGE", "INTEGER", "INTEGER_POSITIVE", "INTEGER_NEGATIVE",
                    "INTEGER_ZERO_OR_POSITIVE", "TRACKER_ASSOCIATE", "USERNAME", "COORDINATE",
                    "ORGANISATION_UNIT", "REFERENCE", "AGE", "URL", "FILE_RESOURCE", "IMAGE", "GEOJSON")),
            Map.entry("aggregationType", List.of("SUM", "AVERAGE", "AVERAGE_SUM_ORG_UNIT", "LAST",
                    "LAST_AVERAGE_ORG_UNIT", "LAST_IN_PERIOD", "LAST_IN_PERIOD_AVERAGE_ORG_UNIT",
                    "FIRST", "FIRST_AVERAGE_ORG_UNIT", "COUNT", "STDDEV", "VARIANCE", "MIN", "MAX",
                    "NONE", "CUSTOM", "DEFAULT")),
            Map.entry("domainType", List.of("AGGREGATE", "TRACKER")),
            Map.entry("programType", List.of("WITH_REGISTRATION", "WITHOUT_REGISTRATION")),
            Map.entry("periodType", List.of("Daily", "Weekly", "WeeklyWednesday", "WeeklyThursday",
                    "WeeklySaturday", "WeeklySunday", "BiWeekly", "Monthly", "BiMonthly",
                    "Quarterly", "QuarterlyNov", "SixMonthly", "SixMonthlyApril", "SixMonthlyNov",
                    "Yearly", "FinancialApril", "FinancialJuly", "FinancialOct", "FinancialNov")),
            Map.entry("operator", List.of("equal_to", "not_equal_to", "greater_than",
                    "greater_than_or_equal_to", "less_than", "less_than_or_equal_to",
                    "compulsory_pair", "exclusive_pair")),
            Map.entry("importance", List.of("HIGH", "MEDIUM", "LOW")));

    private static Map<String, Object> toJson(final SchemaDefinitions.Schema s,
                                                 final String base) {
        final Map<String, Object> m = new LinkedHashMap<>();
        final boolean shareable = SHAREABLE_SINGULARS.contains(s.singular());
        final boolean dataShareable = DATA_SHAREABLE_SINGULARS.contains(s.singular());
        m.put("klass", s.klass());
        m.put("singular", s.singular());
        m.put("plural", s.plural());
        m.put("name", s.singular());
        m.put("displayName", humaniseDisplayName(s.singular()));
        m.put("metadata", s.metadata());
        m.put("identifiableObject", s.identifiableObject());
        m.put("nameableObject", s.nameableObject());
        m.put("persisted", s.persisted());
        m.put("shareable", shareable);
        m.put("dataShareable", dataShareable);
        m.put("defaultPrivate", false);
        m.put("relativeApiEndpoint", "/" + s.plural());
        m.put("apiEndpoint", base + "/api/" + s.plural());
        m.put("href", base + "/api/schemas/" + s.singular());
        m.put("authorities", List.of(
                Map.of("type", "CREATE_PUBLIC", "authorities", List.of("ALL")),
                Map.of("type", "UPDATE", "authorities", List.of("ALL")),
                Map.of("type", "DELETE", "authorities", List.of("ALL"))));
        m.put("properties", s.properties().stream()
                .map(p -> propertyJson(p, base))
                .toList());
        return m;
    }

    private static Map<String, Object> propertyJson(
            final SchemaDefinitions.Property p, final String base) {
        final Map<String, Object> m = new LinkedHashMap<>();
        final boolean isColl = "COLLECTION".equals(p.propertyType());
        m.put("name", p.name());
        m.put("fieldName", p.fieldName());
        m.put("propertyType", p.propertyType());
        m.put("simple", p.simple());
        m.put("writable", p.writable());
        m.put("required", p.required());
        m.put("unique", p.unique());
        m.put("persisted", true);
        m.put("owner", true);
        m.put("collection", isColl);
        if (isColl) {
            m.put("collectionName", p.name());
            m.put("itemPropertyType", "REFERENCE");
        }
        if ("CONSTANT".equals(p.propertyType()) && ENUM_CONSTANTS.containsKey(p.name())) {
            m.put("constants", ENUM_CONSTANTS.get(p.name()));
        }
        if (p.length() != null) {
            m.put("length", p.length());
        }
        return m;
    }

    /** Best-effort camelCase→Title Case for the DHIS2 UI's display
     *  label. Keeps us from maintaining a parallel i18n table for a
     *  cosmetic field. */
    private static String humaniseDisplayName(final String singular) {
        if (singular == null || singular.isEmpty()) {
            return singular;
        }
        final StringBuilder out = new StringBuilder();
        out.append(Character.toUpperCase(singular.charAt(0)));
        for (int i = 1; i < singular.length(); i++) {
            final char c = singular.charAt(i);
            if (Character.isUpperCase(c)) {
                out.append(' ').append(Character.toLowerCase(c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Scheme + host + port. Scheme comes from the request as seen
     *  by the servlet — upstream reverse-proxies that inject
     *  X-Forwarded-* get picked up by the Spring container when
     *  {@code server.forward-headers-strategy=framework}. */
    private static String resolveBase(final HttpServletRequest request) {
        final StringBuilder b = new StringBuilder();
        b.append(request.getScheme()).append("://").append(request.getServerName());
        final int port = request.getServerPort();
        if ((("http".equals(request.getScheme())) && port != 80)
                || (("https".equals(request.getScheme())) && port != 443)) {
            b.append(':').append(port);
        }
        return b.toString();
    }
}
