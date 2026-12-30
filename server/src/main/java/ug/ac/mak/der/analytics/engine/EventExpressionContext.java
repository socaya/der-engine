package ug.ac.mak.der.analytics.engine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ug.ac.mak.der.analytics.expression.ExpressionContext;

/**
 * Factory + glue that turns one event row (from {@code der.edge_tracker_event}
 * or {@code der.event}) into a read-only {@link ExpressionContext} for DHIS2
 * {@code EVENT}-grain program indicator evaluation.
 *
 * <p>Surfaces the complete DHIS2 event-grain variable set:
 * {@code V{event_count}}, {@code V{enrollment_count}}, {@code V{tei_count}},
 * {@code V{value_count}}, {@code V{zero_pos_value_count}},
 * {@code V{event_date}}, {@code V{occurredDate}}, {@code V{execution_date}},
 * {@code V{due_date}}, {@code V{scheduled_date}}, {@code V{completed_date}},
 * {@code V{enrollment_date}}, {@code V{incident_date}}, {@code V{event_status}},
 * {@code V{org_unit_uid}}, {@code V{program_stage}}, {@code V{program_stage_id}},
 * {@code V{program_uid}}, {@code V{enrollment_uid}}, {@code V{tei_uid}},
 * {@code V{current_date}}, plus {@code A{teaUid}}, {@code C{constUid}}, and
 * {@code d2:inOrgUnitGroup}.</p>
 */
public final class EventExpressionContext {

    private EventExpressionContext() { }

    /** Optional parent/metadata enrichment for event-grain PI evaluation. */
    public record EventEnrichment(
            String programUid,
            String enrollmentUid,
            String teiUid,
            LocalDate enrollmentDate,
            LocalDate incidentDate,
            LocalDate completedDate,
            LocalDate scheduledDate,
            Map<String, Object> attributes,
            Map<String, Object> constants,
            Set<String> orgUnitGroups) {

        public static final EventEnrichment EMPTY = new EventEnrichment(
                null, null, null, null, null, null, null,
                Map.of(), Map.of(), Set.of());
    }

    /** Build a context from one event row (backward-compatible 6-arg overload). */
    public static ExpressionContext of(final ObjectMapper mapper,
                                         final String stageUid,
                                         final String dataValuesJson,
                                         final LocalDate occurredDate,
                                         final String orgUnitUid,
                                         final String status) {
        return of(mapper, stageUid, dataValuesJson, occurredDate,
                orgUnitUid, status, EventEnrichment.EMPTY);
    }

    /** Full enriched event context with attributes, constants, enrollment dates &amp; OU groups. */
    public static ExpressionContext of(final ObjectMapper mapper,
                                         final String stageUid,
                                         final String dataValuesJson,
                                         final LocalDate occurredDate,
                                         final String orgUnitUid,
                                         final String status,
                                         final EventEnrichment enrichment) {
        final Map<String, Object> de = parseDataValues(mapper, dataValuesJson);
        return of(stageUid, de, occurredDate, orgUnitUid, status, enrichment);
    }

    /** Overload for tests + drilldown that already have the parsed data-values map. */
    public static ExpressionContext of(final String stageUid,
                                         final Map<String, Object> dataValues,
                                         final LocalDate occurredDate,
                                         final String orgUnitUid,
                                         final String status) {
        return of(stageUid, dataValues, occurredDate, orgUnitUid, status, EventEnrichment.EMPTY);
    }

    /** Full enriched overload taking a pre-parsed dataValues map. */
    public static ExpressionContext of(final String stageUid,
                                         final Map<String, Object> dataValues,
                                         final LocalDate occurredDate,
                                         final String orgUnitUid,
                                         final String status,
                                         final EventEnrichment enrichment) {
        final EventEnrichment en = enrichment == null ? EventEnrichment.EMPTY : enrichment;
        final Map<String, Object> safeDe = dataValues == null ? Map.of() : dataValues;
        final Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("event_count", BigDecimal.ONE);
        vars.put("enrollment_count", BigDecimal.ONE);
        vars.put("tei_count", BigDecimal.ONE);
        vars.put("value_count", BigDecimal.valueOf(countNonNullValues(safeDe)));
        vars.put("zero_pos_value_count", BigDecimal.valueOf(countZeroPosValues(safeDe)));
        vars.put("event_date", occurredDate);
        vars.put("occurredDate", occurredDate);
        vars.put("execution_date", occurredDate);
        vars.put("event_status", status);
        vars.put("org_unit_uid", orgUnitUid);
        vars.put("current_date", LocalDate.now());
        if (stageUid != null) {
            vars.put("program_stage", stageUid);
            vars.put("program_stage_id", stageUid);
        }
        if (en.programUid() != null) {
            vars.put("program_uid", en.programUid());
        }
        if (en.enrollmentUid() != null) {
            vars.put("enrollment_uid", en.enrollmentUid());
        }
        if (en.teiUid() != null) {
            vars.put("tei_uid", en.teiUid());
        }
        if (en.enrollmentDate() != null) {
            vars.put("enrollment_date", en.enrollmentDate());
        }
        if (en.incidentDate() != null) {
            vars.put("incident_date", en.incidentDate());
        }
        if (en.completedDate() != null) {
            vars.put("completed_date", en.completedDate());
        } else if ("COMPLETED".equalsIgnoreCase(status) && occurredDate != null) {
            vars.put("completed_date", occurredDate);
        }
        if (en.scheduledDate() != null) {
            vars.put("due_date", en.scheduledDate());
            vars.put("scheduled_date", en.scheduledDate());
        } else if (occurredDate != null) {
            vars.put("due_date", occurredDate);
            vars.put("scheduled_date", occurredDate);
        }
        return ExpressionContext.of(
                safeDe,
                en.attributes() == null ? Map.of() : en.attributes(),
                vars,
                en.constants() == null ? Map.of() : en.constants(),
                en.orgUnitGroups() == null ? Set.of() : en.orgUnitGroups());
    }

    private static long countNonNullValues(final Map<String, Object> de) {
        long count = 0L;
        for (final Object v : de.values()) {
            if (v != null && !(v instanceof String s && s.isBlank())) {
                count++;
            }
        }
        return count;
    }

    private static long countZeroPosValues(final Map<String, Object> de) {
        long count = 0L;
        for (final Object v : de.values()) {
            if (v == null) {
                continue;
            }
            if (v instanceof BigDecimal bd) {
                if (bd.signum() >= 0) {
                    count++;
                }
            } else if (v instanceof Number n) {
                if (n.doubleValue() >= 0.0) {
                    count++;
                }
            } else if (v instanceof CharSequence cs) {
                try {
                    if (new BigDecimal(cs.toString().trim()).signum() >= 0) {
                        count++;
                    }
                } catch (NumberFormatException ignored) { }
            }
        }
        return count;
    }

    public static Map<String, Object> parseDataValues(
            final ObjectMapper mapper, final String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            final JsonNode root = mapper.readTree(raw);
            if (!root.isObject()) {
                return Map.of();
            }
            final Map<String, Object> out = new LinkedHashMap<>();
            root.fields().forEachRemaining(e -> {
                final JsonNode v = e.getValue();
                out.put(e.getKey(), nodeValue(v));
            });
            return out;
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    private static Object nodeValue(final JsonNode v) {
        if (v == null || v.isNull()) {
            return null;
        }
        if (v.isNumber()) {
            return v.decimalValue();
        }
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        return v.asText();
    }

    /** Resolve a reference in an already-built context. */
    public static Object resolve(final ExpressionContext ctx,
                                   final String key) {
        Objects.requireNonNull(ctx, "ctx");
        final Optional<Object> v = ctx.variable(key);
        return v.orElse(null);
    }
}
