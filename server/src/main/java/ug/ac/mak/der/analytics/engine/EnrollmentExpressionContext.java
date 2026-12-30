package ug.ac.mak.der.analytics.engine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ug.ac.mak.der.analytics.expression.ExpressionContext;

/**
 * Multi-event {@link ExpressionContext} for ENROLLMENT-type program
 * indicators.
 *
 * <p>Resolves {@code #{stage.de}} to the latest event of that stage (newest
 * {@code occurredDate}, then newest {@code updatedAt}) and exposes
 * {@link ExpressionContext#dataElementValues(String, String)} across all
 * events of the stage so repeatable-stage functions ({@code d2:count},
 * {@code d2:countIfValue}, {@code d2:countIfCondition}) count every event.</p>
 */
public final class EnrollmentExpressionContext {

    private EnrollmentExpressionContext() { }

    /** One event summary the context pulls data from. */
    public record EventRow(
            String eventUid,
            String programStageUid,
            LocalDate occurredDate,
            String updatedAtKey,
            String status,
            String dataValuesJson) {

        public EventRow {
            Objects.requireNonNull(eventUid, "eventUid");
            Objects.requireNonNull(programStageUid, "programStageUid");
        }
    }

    /** Enrollment summary — minimum the context needs. */
    public record Enrollment(
            String enrollmentUid,
            String programUid,
            String teiUid,
            String orgUnitUid,
            LocalDate enrollmentDate,
            LocalDate incidentDate,
            String status) {

        public Enrollment {
            Objects.requireNonNull(enrollmentUid, "enrollmentUid");
        }
    }

    /** 3-arg convenience overload (attributes/constants/OU groups empty). */
    public static ExpressionContext of(final ObjectMapper mapper,
                                         final Enrollment enrollment,
                                         final List<EventRow> events) {
        return of(mapper, enrollment, events, Map.of(), Map.of(), Set.of());
    }

    /** 4-arg convenience overload with tracked-entity attributes. */
    public static ExpressionContext of(final ObjectMapper mapper,
                                         final Enrollment enrollment,
                                         final List<EventRow> events,
                                         final Map<String, Object> attributes) {
        return of(mapper, enrollment, events, attributes, Map.of(), Set.of());
    }

    /** Full form with attributes, constants, and org-unit group memberships. */
    public static ExpressionContext of(final ObjectMapper mapper,
                                         final Enrollment enrollment,
                                         final List<EventRow> events,
                                         final Map<String, Object> attributes,
                                         final Map<String, Object> constants,
                                         final Set<String> orgUnitGroups) {
        Objects.requireNonNull(mapper, "mapper");
        Objects.requireNonNull(enrollment, "enrollment");
        final List<EventRow> sorted = new ArrayList<>(
                events == null ? List.of() : events);
        sorted.sort(Comparator
                .comparing(EventRow::occurredDate,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(EventRow::updatedAtKey,
                        Comparator.nullsLast(Comparator.reverseOrder())));
        // Pre-parse each event's data_values JSON once.
        final List<Map<String, Object>> parsed =
                new ArrayList<>(sorted.size());
        long valueCount = 0L;
        long zeroPosCount = 0L;
        LocalDate latestEventDate = null;
        for (final EventRow r : sorted) {
            if (latestEventDate == null && r.occurredDate() != null) {
                latestEventDate = r.occurredDate();
            }
            final Map<String, Object> dv = parseDataValues(mapper, r.dataValuesJson());
            parsed.add(dv);
            for (final Object v : dv.values()) {
                if (v != null && !(v instanceof String s && s.isBlank())) {
                    valueCount++;
                    if (isZeroOrPositive(v)) {
                        zeroPosCount++;
                    }
                }
            }
        }

        final Map<String, Object> vars = buildVariables(
                enrollment, sorted.size(), valueCount, zeroPosCount, latestEventDate);
        final Map<String, Object> safeConstants = constants == null ? Map.of() : constants;
        final Set<String> safeGroups = orgUnitGroups == null ? Set.of() : orgUnitGroups;

        return new ExpressionContext() {
            @Override
            public Optional<Object> dataElement(final String stage,
                                                  final String de) {
                if (de == null) {
                    return Optional.empty();
                }
                for (int i = 0; i < sorted.size(); i++) {
                    final EventRow r = sorted.get(i);
                    if (stage != null && !stage.isBlank()
                            && !stage.equals(r.programStageUid())) {
                        continue;
                    }
                    final Object v = parsed.get(i).get(de);
                    if (v != null) {
                        return Optional.of(v);
                    }
                }
                return Optional.empty();
            }

            @Override
            public List<Object> dataElementValues(final String stage,
                                                  final String de) {
                if (de == null) {
                    return List.of();
                }
                final List<Object> vals = new ArrayList<>();
                for (int i = 0; i < sorted.size(); i++) {
                    final EventRow r = sorted.get(i);
                    if (stage != null && !stage.isBlank()
                            && !stage.equals(r.programStageUid())) {
                        continue;
                    }
                    final Object v = parsed.get(i).get(de);
                    if (v != null && !(v instanceof String s && s.isBlank())) {
                        vals.add(v);
                    }
                }
                return vals;
            }

            @Override
            public Optional<Object> attribute(final String uid) {
                if (uid == null || attributes == null) {
                    return Optional.empty();
                }
                return Optional.ofNullable(attributes.get(uid));
            }

            @Override
            public Optional<Object> variable(final String name) {
                return name == null
                        ? Optional.empty()
                        : Optional.ofNullable(vars.get(name));
            }

            @Override
            public Optional<Object> constant(final String uid) {
                return uid == null
                        ? Optional.empty()
                        : Optional.ofNullable(safeConstants.get(uid));
            }

            @Override
            public boolean inOrgUnitGroup(final String groupUidOrCode) {
                return groupUidOrCode != null && safeGroups.contains(groupUidOrCode);
            }
        };
    }

    private static Map<String, Object> buildVariables(
            final Enrollment e,
            final int eventCount,
            final long valueCount,
            final long zeroPosCount,
            final LocalDate latestEventDate) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("enrollment_count", BigDecimal.ONE);
        m.put("tei_count", BigDecimal.ONE);
        m.put("event_count", BigDecimal.valueOf(eventCount));
        m.put("value_count", BigDecimal.valueOf(valueCount));
        m.put("zero_pos_value_count", BigDecimal.valueOf(zeroPosCount));
        if (e.enrollmentDate() != null) {
            m.put("enrollment_date", e.enrollmentDate());
            m.put("creation_date", e.enrollmentDate());
        }
        if (e.incidentDate() != null) {
            m.put("incident_date", e.incidentDate());
        }
        if (latestEventDate != null) {
            m.put("event_date", latestEventDate);
            m.put("execution_date", latestEventDate);
            m.put("due_date", latestEventDate);
            m.put("scheduled_date", latestEventDate);
        }
        if ("COMPLETED".equalsIgnoreCase(e.status())) {
            m.put("completed_date", latestEventDate != null ? latestEventDate : e.enrollmentDate());
        }
        if (e.status() != null) {
            m.put("enrollment_status", e.status());
        }
        if (e.orgUnitUid() != null) {
            m.put("org_unit_uid", e.orgUnitUid());
        }
        if (e.programUid() != null) {
            m.put("program_uid", e.programUid());
        }
        if (e.teiUid() != null) {
            m.put("tei_uid", e.teiUid());
        }
        m.put("enrollment_uid", e.enrollmentUid());
        m.put("current_date", LocalDate.now());
        return m;
    }

    private static boolean isZeroOrPositive(final Object v) {
        if (v instanceof BigDecimal bd) {
            return bd.signum() >= 0;
        }
        if (v instanceof Number n) {
            return n.doubleValue() >= 0.0;
        }
        if (v instanceof CharSequence cs) {
            try {
                return new BigDecimal(cs.toString().trim()).signum() >= 0;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    /** Parse a {@code der.tracked_entity.attributes} JSONB blob into
     *  a {@code teaUid → value} map with typed coercion matching the
     *  event data_values parser. */
    public static Map<String, Object> parseAttributes(
            final ObjectMapper mapper, final String raw) {
        return parseDataValues(mapper, raw);
    }

    private static Map<String, Object> parseDataValues(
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
}
