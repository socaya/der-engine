package ug.ac.mak.der.integration.dhis2.emulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService;
import ug.ac.mak.der.data.aggregate.DatasetCompletionRepository;
import ug.ac.mak.der.data.aggregate.OperationJournalRepository;
import ug.ac.mak.der.data.event.EventRepository;
import ug.ac.mak.der.data.tracker.Enrollment;
import ug.ac.mak.der.data.tracker.EnrollmentRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository.TrackedEntity;
import ug.ac.mak.der.data.tracker.TrackerEvent;
import ug.ac.mak.der.data.tracker.TrackerEventRepository;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataElement;
import ug.ac.mak.der.metadata.MirroredDataSet;
import ug.ac.mak.der.metadata.MirroredOrganisationUnit;
import ug.ac.mak.der.metadata.MirroredProgram;
import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeSession;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.validation.ValidationRuleEvaluator;

/**
 * End-to-end contract tests verifying the official DHIS2 core apps
 * compatibility fixes across Aggregate Data Entry, Capture, Dashboard,
 * Data Visualizer, Maps, Line Listing, Reports, Data Quality, User,
 * User Profile, Datastore, Messaging, Interpretations, Scheduler,
 * Data Administration, Maintenance, SMS Configuration, and Translations.
 */
class Dhis2CoreAppsCompatibilityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-29T12:00:00Z"), ZoneOffset.UTC);

    private static EdgeUserPrincipal principal(final EdgeRole... roles) {
        final Instant now = Instant.now(FIXED_CLOCK);
        final EnumSet<EdgeRole> set = roles.length == 0
                ? EnumSet.of(EdgeRole.OPERATOR)
                : EnumSet.copyOf(List.of(roles));
        final EdgeUser u = new EdgeUser(UUID.randomUUID(), "alice", "Alice",
                EdgeUser.Origin.DHIS2, "x1", false, set, now, now);
        final EdgeSession s = new EdgeSession(UUID.randomUUID(), u.userId(), "h",
                now, now, now.plusSeconds(3600), null, null, null);
        return new EdgeUserPrincipal(u, s);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(final T value) {
        final ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    // ---- 1. MetadataFilterEngine ----

    @Test
    void metadataFilterEngineSupportsInTokenNestedOrPagingFalse() throws Exception {
        final List<JsonNode> items = List.of(
                MAPPER.readTree("{\"id\":\"A1\",\"displayName\":\"Malaria Cases\",\"optionSet\":{\"id\":\"OS1\"}}"),
                MAPPER.readTree("{\"id\":\"B2\",\"displayName\":\"ANC Visits\",\"optionSet\":{\"id\":\"OS2\"}}"),
                MAPPER.readTree("{\"id\":\"C3\",\"displayName\":\"Malaria Deaths\",\"optionSet\":{\"id\":\"OS1\"}}"));

        final List<JsonNode> byIn = MetadataFilterEngine.filter(
                items, List.of("id:in:[A1,C3]"), "AND", null);
        assertThat(byIn).hasSize(2);

        final List<JsonNode> byNested = MetadataFilterEngine.filter(
                items, List.of("optionSet.id:eq:OS2"), "AND", null);
        assertThat(byNested).hasSize(1);
        assertThat(byNested.get(0).path("id").asText()).isEqualTo("B2");

        final List<JsonNode> byToken = MetadataFilterEngine.filter(
                items, List.of("identifiable:token:malaria cases"), "AND", null);
        assertThat(byToken).hasSize(1);
        assertThat(byToken.get(0).path("id").asText()).isEqualTo("A1");

        final List<JsonNode> byOr = MetadataFilterEngine.filter(
                items, List.of("id:eq:A1", "id:eq:B2"), "OR", null);
        assertThat(byOr).hasSize(2);

        final Map<String, Object> unpaged = MetadataFilterEngine.paginate(
                "dataElements", items, false, 1, 1);
        assertThat(unpaged).doesNotContainKey("pager");
        assertThat((List<?>) unpaged.get("dataElements")).hasSize(3);
    }

    // ---- 2. MeController authorities, sub-endpoints & profile PUT ----

    @Test
    @SuppressWarnings("unchecked")
    void meControllerExposesDhis2AuthoritiesAndProfileUpdate() {
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        when(mirror.findAllPrograms()).thenReturn(List.of());
        when(mirror.findAllDataSets()).thenReturn(List.of());
        final UserSettingsRepository settings = mock(UserSettingsRepository.class);
        when(settings.readAll(any())).thenReturn(Map.of("keyUiLocale", "en"));

        final MeController ctl = new MeController(providerOf(null), mirror, providerOf(settings));
        final EdgeUserPrincipal admin = principal(EdgeRole.ADMIN);

        final var meRes = ctl.me(admin);
        assertThat(meRes.getStatusCode().value()).isEqualTo(200);
        final List<String> auths = (List<String>) meRes.getBody().get("authorities");
        assertThat(auths).contains("ALL", "DER_ADMIN", "F_DATAVALUE_ADD", "M_dhis-web-capture");

        assertThat(ctl.hasAuthority(admin, "F_ANYTHING").getBody()).isTrue();
        assertThat(ctl.dashboardSummary(admin).getBody())
                .containsKeys("unreadMessageConversations", "unreadInterpretations");

        ctl.updateMe(admin, Map.of("firstName", "Alice", "jobTitle", "Data Officer"));
        verify(settings).upsert(eq(admin.user().userId()), eq("profile:jobTitle"), eq("Data Officer"));
    }

    // ---- 3. SystemSettingsController key filtering & core defaults ----

    @Test
    void systemSettingsSupportsKeyFilteringAndAnalyticsDefaults() {
        final SystemSettingsRepository repo = mock(SystemSettingsRepository.class);
        when(repo.readAll()).thenReturn(Map.of());
        final SystemSettingsController ctl = new SystemSettingsController(repo);
        final var res = ctl.readAll(List.of("keyCalendar,keyDefaultBaseMap", "keyDateFormat"));
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody())
                .containsEntry("keyCalendar", "iso8601")
                .containsEntry("keyDefaultBaseMap", "osmLight")
                .containsEntry("keyDateFormat", "yyyy-MM-dd");
    }

    // ---- 4. Aggregate Data Entry: DataValuesController & CompleteDataSetRegistrations ----

    @Test
    void dataValuesControllerSavesAndReadsSingleCellAndFollowups() throws Exception {
        final AggregateDataValueService svc = mock(AggregateDataValueService.class);
        final AggregateDataValueRepository repo = mock(AggregateDataValueRepository.class);
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final SystemSettingsRepository settings = mock(SystemSettingsRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);

        when(mirror.findAllDataSets()).thenReturn(List.of(new MirroredDataSet(
                "DS000000001", "HMIS 105", "Monthly",
                MAPPER.readTree("{\"id\":\"DS000000001\",\"dataSetElements\":[{\"dataElement\":{\"id\":\"DE000000001\"}}]}"))));
        when(svc.submit(any(), any(), any(), any(), any(), any()))
                .thenReturn(new AggregateDataValueService.ImportSummary(1, 0, List.of()));

        final DataValuesController ctl = new DataValuesController(svc, repo, mirror, settings, jdbc);
        final EdgeUserPrincipal op = principal(EdgeRole.OPERATOR);
        final MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/dataValues");

        final var saveRes = ctl.saveSingle(op, "DE000000001", "202611", "OU000000001",
                null, null, null, "42", "verified", true, null, req);
        assertThat(saveRes.getStatusCode().value()).isEqualTo(201);
        verify(settings).upsert(
                eq("followup:DE000000001|202611|OU000000001|HllvX50cXC0|HllvX50cXC0"),
                eq("true"), eq(op.userId()));

        when(repo.findByCompoundKey("DE000000001", "OU000000001", "202611",
                "HllvX50cXC0", "HllvX50cXC0"))
                .thenReturn(Optional.of(new AggregateDataValue(
                        UUID.randomUUID(), "DE000000001", "OU000000001", "202611",
                        "HllvX50cXC0", "HllvX50cXC0", "42", "verified",
                        op.userId(), Instant.now(FIXED_CLOCK), 1, "DS000000001")));
        final var getRes = ctl.getSingle(op, "DE000000001", "202611", "OU000000001", null, null);
        assertThat(getRes.getStatusCode().value()).isEqualTo(200);
        assertThat(getRes.getBody()).isEqualTo(List.of("42"));

        assertThat(ctl.dataApprovals(op, null, null, null, null, null).getBody())
                .containsEntry("mayReadData", true);
    }

    @Test
    void completeDataSetRegistrationsPersistsAndJournals() {
        final DatasetCompletionRepository repo = mock(DatasetCompletionRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final EdgeUserPrincipal op = principal(EdgeRole.OPERATOR);
        final Instant now = Instant.now(FIXED_CLOCK);

        when(repo.upsert(eq("DS1"), eq("OU1"), eq("202611"), any(), eq(true), eq(op.userId()), eq(now)))
                .thenReturn(new DatasetCompletionRepository.Record("DS1", "OU1", "202611",
                        "HllvX50cXC0", true, op.userId(), now));
        when(repo.upsert(eq("DS1"), eq("OU1"), eq("202611"), any(), eq(false), eq(op.userId()), eq(now)))
                .thenReturn(new DatasetCompletionRepository.Record("DS1", "OU1", "202611",
                        "HllvX50cXC0", false, op.userId(), now));

        final var ctl = new CompleteDataSetRegistrationsController(repo, journal, jdbc, MAPPER, FIXED_CLOCK);
        final var postRes = ctl.create(op, null, null, null, null, Map.of(
                "completeDataSetRegistrations", List.of(Map.of(
                        "dataSet", "DS1", "period", "202611",
                        "organisationUnit", "OU1", "completed", true))));
        assertThat(postRes.getStatusCode().value()).isEqualTo(200);
        verify(journal).insert(any());

        final var delRes = ctl.delete(op, "DS1", null, "202611", null, "OU1", null, null, null);
        assertThat(delRes.getStatusCode().value()).isEqualTo(200);
    }

    // ---- 5. Data Quality: Outlier Detection ----

    @Test
    @SuppressWarnings("unchecked")
    void validationApiDetectsZScoreOutliers() {
        final AggregateDataValueRepository repo = mock(AggregateDataValueRepository.class);
        final ValidationRuleEvaluator eval = mock(ValidationRuleEvaluator.class);
        final UUID uid = UUID.randomUUID();
        final Instant now = Instant.now(FIXED_CLOCK);
        final List<AggregateDataValue> series = List.of(
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202601", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202602", "COC1", "AOC1", "11", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202603", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202604", "COC1", "AOC1", "9", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202605", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202606", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202607", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202608", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202609", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202610", "COC1", "AOC1", "10", null, uid, now, 1, "DS1"),
                new AggregateDataValue(UUID.randomUUID(), "DE1", "OU1", "202611", "COC1", "AOC1", "999", null, uid, now, 1, "DS1"));
        when(repo.findByFilter(any(), any(), anyInt())).thenReturn(series);

        final ValidationApiController ctl = new ValidationApiController(repo, eval);
        final var res = ctl.outlierDetection(principal(), List.of("DS1"), List.of("OU1"),
                null, null, "Z_SCORE", 2.5, 50);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        final List<Map<String, Object>> outliers = (List<Map<String, Object>>) res.getBody().get("outlierValues");
        assertThat(outliers).hasSize(1);
        assertThat(outliers.get(0)).containsEntry("pe", "202611").containsEntry("value", 999.0);
    }

    // ---- 6. MetadataDiscoveryController (DV, Maps, Capture, Import/Export) ----

    @Test
    @SuppressWarnings("unchecked")
    void metadataDiscoveryServesDataItemsProgramOrgUnitsAndSystemIds() throws Exception {
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(mirror.findAllDataElements()).thenReturn(List.of(
                new MirroredDataElement("DE000000001", "OPD Visits", "NUMBER", "AGGREGATE",
                        MAPPER.readTree("{\"id\":\"DE000000001\",\"displayName\":\"OPD Visits\"}"))));
        when(mirror.findAllDataSets()).thenReturn(List.of(
                new MirroredDataSet("DS000000001", "HMIS 105", "Monthly",
                        MAPPER.readTree("{\"id\":\"DS000000001\",\"displayName\":\"HMIS 105\"}"))));
        when(mirror.findAllPrograms()).thenReturn(List.of(
                new MirroredProgram("PR000000001", "ANC", "WITH_REGISTRATION", "TET1",
                        MAPPER.readTree("{\"id\":\"PR000000001\",\"organisationUnits\":[{\"id\":\"OU1\"}]}"))));
        when(jdbc.queryForList(anyString(), eq(String.class), anyString())).thenReturn(List.of());

        final var ctl = new MetadataDiscoveryController(mirror, jdbc, providerOf(null));
        final EdgeUserPrincipal op = principal();

        final var dataItems = ctl.dataItems(op, "id,displayName~rename(name),dimensionItemType",
                null, null, null, null, false, 1, 50);
        assertThat(dataItems.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) dataItems.getBody().get("dataItems")).hasSize(6); // 1 DE + 5 reporting rate metrics

        final var progOus = ctl.programsOrgUnits(op, "PR000000001");
        assertThat(progOus.getBody()).containsEntry("PR000000001", List.of("OU1"));

        final var ids = ctl.generateIds(op, 5);
        final List<String> codes = (List<String>) ids.getBody().get("codes");
        assertThat(codes).hasSize(5);
        assertThat(codes).allMatch(c -> c.matches("^[A-Za-z][A-Za-z0-9]{10}$"));

        assertThat(ctl.icons(op).getBody()).isNotEmpty();
        assertThat(ctl.exportMetadata(op, Map.of("dataElements", "true")).getBody())
                .containsKey("dataElements");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dataVisualizerDataItemsOperandsGroupsAndDimensionsWorkEndToEnd() throws Exception {
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(mirror.findAllDataElements()).thenReturn(List.of(
                new MirroredDataElement("DE_AGG_0001", "EPI BCG Doses", "NUMBER", "AGGREGATE",
                        MAPPER.readTree("{\"id\":\"DE_AGG_0001\",\"displayName\":\"EPI BCG Doses\","
                                + "\"categoryCombo\":{\"id\":\"CC_SEX\"}}")),
                new MirroredDataElement("DE_TRK_0001", "AHD CD4 Count", "NUMBER", "TRACKER",
                        MAPPER.readTree("{\"id\":\"DE_TRK_0001\",\"displayName\":\"AHD CD4 Count\"}"))));
        when(mirror.findAllDataSets()).thenReturn(List.of());
        when(mirror.findAllPrograms()).thenReturn(List.of(
                new MirroredProgram("PR_ART_0001", "TX - ART Care", "WITH_REGISTRATION", "TET1",
                        MAPPER.readTree("{\"id\":\"PR_ART_0001\",\"displayName\":\"TX - ART Care\","
                                + "\"programStages\":[{\"id\":\"PS_ART_0001\","
                                + "\"programStageDataElements\":[{\"dataElement\":{\"id\":\"DE_TRK_0001\"}}]}],"
                                + "\"programTrackedEntityAttributes\":[{\"trackedEntityAttribute\":"
                                + "{\"id\":\"TEA_AGE_001\",\"displayName\":\"Age\",\"valueType\":\"INTEGER\"}}]}"))));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("dataElementGroups")))
                .thenReturn(List.of("{\"id\":\"GRP_EPI_001\",\"displayName\":\"EPI Group\","
                        + "\"dataElements\":[{\"id\":\"DE_AGG_0001\"}]}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("programIndicators")))
                .thenReturn(List.of("{\"id\":\"PI_ART_0001\",\"displayName\":\"Active on ART\","
                        + "\"program\":{\"id\":\"PR_ART_0001\"}}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("categories")))
                .thenReturn(List.of("{\"id\":\"CAT_SEX_001\",\"displayName\":\"Sex\","
                        + "\"dataDimension\":true,\"dataDimensionType\":\"DISAGGREGATION\","
                        + "\"categoryOptions\":[{\"id\":\"CO_F\",\"displayName\":\"Female\"}]}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("categoryOptions")))
                .thenReturn(List.of("{\"id\":\"CO_F\",\"displayName\":\"Female\"}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("indicators"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("indicatorGroups"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("categoryOptionGroupSets"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("dataElementGroupSets"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("organisationUnitGroupSets"))).thenReturn(List.of());
        when(jdbc.queryForList(eq("SELECT payload::text FROM der.metadata_category_option_combo ORDER BY display_name"),
                eq(String.class)))
                .thenReturn(List.of(
                        "{\"id\":\"COC_DEF\",\"name\":\"default\",\"displayName\":\"default\","
                                + "\"categoryCombo\":{\"id\":\"CC_SEX\"}}",
                        "{\"id\":\"COC_FEM\",\"name\":\"Female\",\"displayName\":\"Female\","
                                + "\"categoryCombo\":{\"id\":\"CC_SEX\"}}"));
        when(jdbc.queryForList(eq("SELECT payload::text FROM der.metadata_program_stage"), eq(String.class)))
                .thenReturn(List.of());
        when(jdbc.queryForList(eq("SELECT payload::text FROM der.metadata_tracked_entity_attribute"), eq(String.class)))
                .thenReturn(List.of());

        final var ctl = new MetadataDiscoveryController(mirror, jdbc, providerOf(null));
        final EdgeUserPrincipal op = principal();

        // 1. Event data items (PROGRAM_DATA_ELEMENT + PROGRAM_ATTRIBUTE filtered by programId)
        final var eventItems = ctl.dataItems(op, "id,displayName~rename(name),dimensionItemType",
                List.of("dimensionItemType:in:[PROGRAM_DATA_ELEMENT,PROGRAM_ATTRIBUTE]",
                        "programId:eq:PR_ART_0001"),
                "AND", null, null, true, 1, 50);
        final List<JsonNode> evList = (List<JsonNode>) eventItems.getBody().get("dataItems");
        assertThat(evList).hasSize(2);
        assertThat(evList).extracting(n -> n.path("dimensionItemType").asText())
                .containsExactlyInAnyOrder("PROGRAM_DATA_ELEMENT", "PROGRAM_ATTRIBUTE");

        // 2. Program indicators filtered by programId
        final var piItems = ctl.dataItems(op, null,
                List.of("dimensionItemType:eq:PROGRAM_INDICATOR", "programId:eq:PR_ART_0001"),
                "AND", null, null, true, 1, 50);
        assertThat((List<?>) piItems.getBody().get("dataItems")).hasSize(1);

        // 3. Disaggregated dataElementOperands excluding default COC and filtering by DE group
        final var operands = ctl.dataElementOperands(op,
                "dimensionItem~rename(id),displayName~rename(name),dimensionItemType",
                List.of("categoryOptionCombo.name:ne:default",
                        "dataElement.dataElementGroups.id:eq:GRP_EPI_001"),
                "AND", null, null, true, 1, 50);
        final List<JsonNode> opList = (List<JsonNode>) operands.getBody().get("dataElementOperands");
        assertThat(opList).hasSize(1);
        assertThat(opList.get(0).path("id").asText()).isEqualTo("DE_AGG_0001.COC_FEM");
        assertThat(opList.get(0).path("name").asText()).isEqualTo("EPI BCG Doses Female");

        // 4. Custom dimensions & items
        final var dims = ctl.dimensions(op, "id,displayName~rename(name),dimensionType,dataDimensionType",
                null, null, null, null, false, 1, 50);
        final List<JsonNode> dimList = (List<JsonNode>) dims.getBody().get("dimensions");
        assertThat(dimList).hasSize(1);
        assertThat(dimList.get(0).path("id").asText()).isEqualTo("CAT_SEX_001");

        final var dimItems = ctl.dimensionItems(op, "CAT_SEX_001", null, null, null, null, null, false, 1, 50);
        assertThat((List<?>) dimItems.getBody().get("items")).hasSize(1);
    }

    // ---- 7. Capture App: Single-entity Tracker Lookups & Pattern ID Generation ----

    @Test
    @SuppressWarnings("unchecked")
    void trackerEntityLookupHydratesTeiAndEvaluatesIdPattern() {
        final TrackedEntityRepository teiRepo = mock(TrackedEntityRepository.class);
        final EnrollmentRepository enrolRepo = mock(EnrollmentRepository.class);
        final TrackerEventRepository teRepo = mock(TrackerEventRepository.class);
        final EventRepository evRepo = mock(EventRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final Instant now = Instant.now(FIXED_CLOCK);

        when(teiRepo.findById("TEI00000001")).thenReturn(Optional.of(new TrackedEntity(
                "TEI00000001", "TET1", "OU1", Map.of("ATTR1", "Jane"),
                UUID.randomUUID(), now, now, 1, null)));
        when(enrolRepo.findByTei("TEI00000001")).thenReturn(List.of(new Enrollment(
                "ENR00000001", "TEI00000001", "PR1", "OU1", Enrollment.Status.ACTIVE,
                LocalDate.of(2026, 11, 1), null, null, UUID.randomUUID(), now, now, 1, null)));
        when(teRepo.findByEnrollment("ENR00000001")).thenReturn(List.of(new TrackerEvent(
                "EV000000001", "ENR00000001", "PR1", "PS1", "OU1", TrackerEvent.Status.COMPLETED,
                LocalDate.of(2026, 11, 2), Map.of("DE1", "yes"), null, UUID.randomUUID(), now, now, 1, null)));

        final var ctl = new TrackerEntityLookupController(
                teiRepo, enrolRepo, teRepo, evRepo, providerOf(null), jdbc);
        final var res = ctl.getTrackedEntity(principal(), "TEI00000001", "PR1");
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        final List<Map<String, Object>> enrollments =
                (List<Map<String, Object>>) res.getBody().get("enrollments");
        assertThat(enrollments).hasSize(1);
        assertThat((List<?>) enrollments.get(0).get("events")).hasSize(1);

        final String generated = TrackerEntityLookupController.evaluatePattern(
                "ORG_UNIT_CODE(...) + \"-\" + RANDOM(####)", Map.of("ORG_UNIT_CODE", "KLA"));
        assertThat(generated).matches("^KLA-\\d{4}$");
    }

    // ---- 8. Line Listing (eventVisualizations) & Dashboard Search ----

    @Test
    @SuppressWarnings("unchecked")
    void analyticsArtifactsSupportsEventVisualizationsAndDashboardSearch() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class), eq("eventVisualizations")))
                .thenReturn(List.of("{\"id\":\"EVV00000001\",\"displayName\":\"ANC Line List\",\"type\":\"LINE_LIST\"}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("visualizations")))
                .thenReturn(List.of("{\"id\":\"VIS00000001\",\"displayName\":\"Malaria Chart\",\"type\":\"COLUMN\"}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("maps"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("eventCharts"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("eventReports"))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), eq("reports"))).thenReturn(List.of());

        final var ctl = new AnalyticsArtifactsController(jdbc, providerOf(null));
        final var listRes = ctl.list(principal(), "eventVisualizations",
                "id,displayName~rename(name),type", 50, 1, true,
                List.of("displayName:ilike:anc"), "AND", null, null);
        assertThat(listRes.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) listRes.getBody().get("eventVisualizations")).hasSize(1);

        final var searchRes = ctl.searchDashboardItems(principal(), "Malaria", 10);
        assertThat(searchRes.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) searchRes.getBody().get("visualizations")).hasSize(1);
        assertThat((List<?>) searchRes.getBody().get("eventVisualizations")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void systemicHrefSanitizationFieldRenamesReverseJoinsAndHydrationWorkAcrossApps() throws Exception {
        // 1. MetadataFilterEngine: href rewrite + ~rename + case-insensitive displayName sort
        final List<JsonNode> raw = List.of(
                MAPPER.readTree("{\"id\":\"B1\",\"dimensionItem\":\"B1\",\"displayName\":\"zebra\","
                        + "\"href\":\"http://localhost:8080/dhis/api/44/dataElements/B1\"}"),
                MAPPER.readTree("{\"id\":\"A1\",\"dimensionItem\":\"A1\",\"displayName\":\"Alpha\","
                        + "\"href\":\"https://central.example.org/api/44/dataElements/A1\"}"),
                MAPPER.readTree("{\"id\":\"M1\",\"dimensionItem\":\"M1\",\"name\":\"middle\"}"));
        final List<JsonNode> sorted = MetadataFilterEngine.sort(raw, List.of("displayName:asc"));
        assertThat(sorted).extracting(n -> n.path("id").asText())
                .containsExactly("A1", "M1", "B1");
        final List<JsonNode> processed = MetadataFilterEngine.postProcess(
                sorted, "dimensionItem~rename(id),displayName~rename(name)");
        assertThat(processed.get(0).path("href").asText()).isEqualTo("/api/44/dataElements/A1");
        assertThat(processed.get(0).path("name").asText()).isEqualTo("Alpha");
        assertThat(processed.get(1).path("displayName").asText()).isEqualTo("middle");
        assertThat(processed.get(2).path("href").asText()).isEqualTo("/api/44/dataElements/B1");

        // 2. MetadataListController: OU reverse-join + level:le, DE dataSetElements/groups,
        //    programs dedup/blank filter, categoryCombos & programIndicators enrichment
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(mirror.findAllOrganisationUnits()).thenReturn(List.of(
                new MirroredOrganisationUnit("OU_L2", "Kampala District", "/ROOT/OU_L2", 2, "ROOT",
                        MAPPER.readTree("{\"id\":\"OU_L2\",\"displayName\":\"Kampala District\"}")),
                new MirroredOrganisationUnit("OU_L4", "Mulago Clinic", "/ROOT/OU_L2/OU_L4", 4, "OU_L2",
                        MAPPER.readTree("{\"id\":\"OU_L4\",\"displayName\":\"Mulago Clinic\"}"))));
        when(mirror.findAllDataElements()).thenReturn(List.of(
                new MirroredDataElement("DE_01", "BCG Doses", "NUMBER", "AGGREGATE",
                        MAPPER.readTree("{\"id\":\"DE_01\",\"displayName\":\"BCG Doses\"}")),
                new MirroredDataElement("DE_02", "CD4 Count", "NUMBER", "TRACKER",
                        MAPPER.readTree("{\"id\":\"DE_02\",\"displayName\":\"CD4 Count\"}"))));
        when(mirror.findAllDataSets()).thenReturn(List.of(
                new MirroredDataSet("DS_EPI", "EPI Monthly", "Monthly",
                        MAPPER.readTree("{\"id\":\"DS_EPI\",\"displayName\":\"EPI Monthly\","
                                + "\"dataSetElements\":[{\"dataElement\":{\"id\":\"DE_01\"}}]}"))));
        when(mirror.findAllPrograms()).thenReturn(List.of(
                new MirroredProgram("PR_01", "HIV Care", "WITH_REGISTRATION", "TET1",
                        MAPPER.readTree("{\"id\":\"PR_01\",\"displayName\":\"HIV Care\"}")),
                new MirroredProgram("PR_01", "HIV Care", "WITH_REGISTRATION", "TET1",
                        MAPPER.readTree("{\"id\":\"PR_01\",\"displayName\":\"HIV Care\"}")),
                new MirroredProgram("PR_BLANK", "", "WITHOUT_REGISTRATION", null,
                        MAPPER.readTree("{\"id\":\"PR_BLANK\",\"displayName\":\"\"}"))));

        when(jdbc.queryForList(anyString(), eq(String.class), eq("organisationUnitGroups")))
                .thenReturn(List.of("{\"id\":\"OUG_HOSP\",\"organisationUnits\":[{\"id\":\"OU_L2\"}]}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("dataElementGroups")))
                .thenReturn(List.of("{\"id\":\"DEG_EPI\",\"dataElements\":[{\"id\":\"DE_01\"}]}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("programIndicators")))
                .thenReturn(List.of("{\"id\":\"PI_01\",\"displayName\":\"TX_CURR\","
                        + "\"program\":{\"id\":\"PR_01\"}}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("programIndicatorGroups")))
                .thenReturn(List.of("{\"id\":\"PIG_01\",\"programIndicators\":[{\"id\":\"PI_01\"}]}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("categoryCombos")))
                .thenReturn(List.of("{\"id\":\"CC_01\",\"displayName\":\"Sex\","
                        + "\"categories\":[{\"id\":\"CAT_01\"}]}"));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("categories")))
                .thenReturn(List.of("{\"id\":\"CAT_01\",\"displayName\":\"Sex Category\"}"));
        when(jdbc.queryForList(eq("SELECT payload::text FROM der.metadata_category_option_combo ORDER BY display_name"),
                eq(String.class)))
                .thenReturn(List.of("{\"id\":\"COC_01\",\"name\":\"Female\",\"displayName\":\"Female\","
                        + "\"categoryCombo\":{\"id\":\"CC_01\"}}"));

        final var listCtl = new MetadataListController(mirror, jdbc, providerOf(null));
        final EdgeUserPrincipal op = principal();

        // OU level:le:3 + organisationUnitGroups.id:eq:OUG_HOSP
        final var ous = listCtl.organisationUnits(op, "id,displayName~rename(name)", 50, 1, false,
                List.of("level:le:3", "organisationUnitGroups.id:eq:OUG_HOSP"),
                "AND", null, null, null, null, false, false, false, false);
        assertThat((List<?>) ous.getBody().get("organisationUnits")).hasSize(1);

        // DE filter by domainType + dataElementGroups.id + dataSetElements.dataSet.id
        final var des = listCtl.dataElements(op, "dimensionItem~rename(id),displayName~rename(name)",
                50, 1, false,
                List.of("domainType:eq:AGGREGATE", "dataElementGroups.id:eq:DEG_EPI",
                        "dataSetElements.dataSet.id:eq:DS_EPI"),
                "AND", null, null);
        final List<JsonNode> deRows = (List<JsonNode>) des.getBody().get("dataElements");
        assertThat(deRows).hasSize(1);
        assertThat(deRows.get(0).path("dimensionItemType").asText()).isEqualTo("DATA_ELEMENT");

        // Programs dedup + blank filter
        final var progs = listCtl.programs(op, "id,displayName~rename(name)", 50, 1, false,
                null, null, null, null);
        assertThat((List<?>) progs.getBody().get("programs")).hasSize(1);

        // CategoryCombos hydration (categories + categoryOptionCombos)
        final jakarta.servlet.http.HttpServletRequest ccReq = mock(jakarta.servlet.http.HttpServletRequest.class);
        when(ccReq.getRequestURI()).thenReturn("/api/categoryCombos");
        final var ccs = listCtl.catalogList(op, ccReq, null, 50, 1, false, null, null, null, null);
        final List<JsonNode> ccRows = (List<JsonNode>) ccs.getBody().get("categoryCombos");
        assertThat(ccRows).hasSize(1);
        assertThat(ccRows.get(0).path("categories").get(0).path("displayName").asText())
                .isEqualTo("Sex Category");
        assertThat(ccRows.get(0).path("categoryOptionCombos")).hasSize(1);

        // ProgramIndicators enrichment (programId + programIndicatorGroups)
        final jakarta.servlet.http.HttpServletRequest piReq = mock(jakarta.servlet.http.HttpServletRequest.class);
        when(piReq.getRequestURI()).thenReturn("/api/programIndicators");
        final var pis = listCtl.catalogList(op, piReq, null, 50, 1, false,
                List.of("programId:eq:PR_01", "programIndicatorGroups.id:eq:PIG_01"),
                "AND", null, null);
        assertThat((List<?>) pis.getBody().get("programIndicators")).hasSize(1);
    }

    // ---- 9. Maps: GeoFeatures USER_ORGUNIT resolution ----

    @Test
    void geoFeaturesResolvesUserOrgUnit() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final OrgUnitBindingService binding = mock(OrgUnitBindingService.class);
        when(binding.current()).thenReturn(EdgeOrgUnitBinding.bound(
                "OU_CLINIC", "Clinic", "/ROOT/OU_CLINIC", UUID.randomUUID()));

        final var ctl = new GeoFeaturesController(jdbc, providerOf(binding));
        final var res = ctl.geoFeatures(principal(), "ou:USER_ORGUNIT", "SHORTNAME");
        assertThat(res.getStatusCode().value()).isEqualTo(200);
    }

    // ---- 10. Reports App: DataSetReport & OrgUnitAnalytics ----

    @Test
    void reportsApiBuildsDataSetReportAndOrgUnitAnalytics() throws Exception {
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(mirror.findDataSet("DS1")).thenReturn(Optional.of(new MirroredDataSet(
                "DS1", "HMIS 105", "Monthly", MAPPER.readTree("{\"id\":\"DS1\"}"))));
        when(mirror.findOrganisationUnit("OU1")).thenReturn(Optional.of(new MirroredOrganisationUnit(
                "OU1", "Clinic A", "/OU1", 1, null, MAPPER.readTree("{\"id\":\"OU1\"}"))));
        when(mirror.findAllOrganisationUnits()).thenReturn(List.of(new MirroredOrganisationUnit(
                "OU1", "Clinic A", "/OU1", 1, null, MAPPER.readTree("{\"id\":\"OU1\"}"))));
        when(mirror.findAllDataElements()).thenReturn(List.of(new MirroredDataElement(
                "DE1", "OPD Visits", "NUMBER", "AGGREGATE", MAPPER.readTree("{\"id\":\"DE1\"}"))));
        when(values.findByFilter("OU1", "202611", 500)).thenReturn(List.of(new AggregateDataValue(
                UUID.randomUUID(), "DE1", "OU1", "202611", "HllvX50cXC0", "HllvX50cXC0",
                "17", null, UUID.randomUUID(), Instant.now(FIXED_CLOCK), 1, "DS1")));

        final var ctl = new ReportsApiController(mirror, values, jdbc);
        final var dsr = ctl.dataSetReport(principal(), "DS1", "202611", "OU1");
        assertThat(dsr.getStatusCode().value()).isEqualTo(200);
        assertThat(dsr.getBody()).hasSize(1);
        assertThat(dsr.getBody().get(0).get("height")).isEqualTo(1);

        final var oua = ctl.orgUnitAnalytics(principal(), "OU1", null);
        assertThat(oua.getStatusCode().value()).isEqualTo(200);
        assertThat(oua.getBody().get("height")).isEqualTo(1);
    }

    // ---- 11. Datastore (paginated entries) + UserDataStore ----

    @Test
    @SuppressWarnings("unchecked")
    void appDataStoreSupportsPaginatedEntriesAndUserDataStoreCrud() {
        final AppDataStoreRepository dsRepo = mock(AppDataStoreRepository.class);
        when(dsRepo.listKeys("capture")).thenReturn(List.of("k1", "k2"));
        when(dsRepo.findValue("capture", "k1")).thenReturn(Optional.of("{\"a\":1}"));
        when(dsRepo.findValue("capture", "k2")).thenReturn(Optional.of("{\"b\":2}"));
        final var dsCtl = new AppDataStoreController(dsRepo);
        final var entriesRes = dsCtl.listKeys(principal(), "capture", ".", 1, 50);
        assertThat(entriesRes.getStatusCode().value()).isEqualTo(200);
        final Map<String, Object> body = (Map<String, Object>) entriesRes.getBody();
        assertThat((List<?>) body.get("entries")).hasSize(2);

        final UserSettingsRepository usRepo = mock(UserSettingsRepository.class);
        final EdgeUserPrincipal op = principal();
        final Map<String, String> store = new LinkedHashMap<>();
        when(usRepo.readAll(op.user().userId())).thenReturn(store);
        final var udsCtl = new UserDataStoreController(usRepo);
        final var created = udsCtl.create(op, "dashboard", "prefs", "{\"compact\":true}");
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        verify(usRepo).upsert(op.user().userId(), "uds:dashboard:prefs", "{\"compact\":true}");
    }

    // ---- 12. Users, Collaboration, Scheduler, Maintenance Expressions, Locales ----

    @Test
    void usersCollaborationAndOpsControllersWorkCleanly() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final UserSettingsRepository userSettings = mock(UserSettingsRepository.class);
        final SystemSettingsRepository sysSettings = mock(SystemSettingsRepository.class);
        when(userSettings.readAll(any())).thenReturn(Map.of());
        when(sysSettings.readAll()).thenReturn(Map.of());

        final EdgeUserPrincipal op = principal(EdgeRole.ADMIN);

        final var usersCtl = new UsersApiController(jdbc, userSettings);
        assertThat(usersCtl.authorities(op).getStatusCode().value()).isEqualTo(200);
        assertThat(usersCtl.createToken(op, Map.of()).getStatusCode().value()).isEqualTo(201);

        final var collabCtl = new CollaborationApiController(jdbc, sysSettings);
        assertThat(collabCtl.createInterpretation(op, "visualization", "VIS1", "Great trend")
                .getStatusCode().value()).isEqualTo(201);
        assertThat(collabCtl.createMessage(op, Map.of("subject", "Hi", "text", "Hello"))
                .getStatusCode().value()).isEqualTo(201);
        assertThat(collabCtl.recordStatistic(op, "VISUALIZATION_VIEW", "VIS1")
                .getStatusCode().value()).isEqualTo(201);

        final var opsCtl = new OpsAndAdminAppsController(jdbc, sysSettings, providerOf(null));
        assertThat(opsCtl.jobTypesExtended(op).getStatusCode().value()).isEqualTo(200);
        assertThat(opsCtl.taskSummary(op, "DATAVALUE_IMPORT", "job1").getStatusCode().value()).isEqualTo(200);
        assertThat(opsCtl.describeExpressionGet(op, "#{DE1}").getBody()).containsEntry("message", "Valid");
        assertThat(opsCtl.describeExpressionGet(op, "#{DE1 + (1").getBody()).containsEntry("status", "ERROR");
        assertThat(opsCtl.localesDb(op).getBody()).hasSize(1);
    }

    // ---- 13. Zero-Stub Edge Data Integrity, MinMax, Sharing, Maintenance & Metadata CRUD ----

    @Test
    @SuppressWarnings("unchecked")
    void zeroStubEdgeDataIntegrityMinMaxSharingMaintenanceAndMetadataCrudWork() throws Exception {
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final AggregateDataValueRepository aggRepo = mock(AggregateDataValueRepository.class);
        final SystemSettingsRepository sysSettings = mock(SystemSettingsRepository.class);
        final EdgeUserPrincipal op = principal(EdgeRole.ADMIN);

        // 1. Real DataIntegrityController checks
        when(mirror.findAllDataElements()).thenReturn(List.of(
                new MirroredDataElement("DE000000001", "Ungrouped DE", "NUMBER", "AGGREGATE",
                        MAPPER.readTree("{\"id\":\"DE000000001\",\"displayName\":\"Ungrouped DE\"}"))));
        when(mirror.findAllDataSets()).thenReturn(List.of(
                new MirroredDataSet("DS000000001", "Orphan DS", "Monthly",
                        MAPPER.readTree("{\"id\":\"DS000000001\",\"displayName\":\"Orphan DS\"}"))));
        when(mirror.findAllOrganisationUnits()).thenReturn(List.of());
        when(mirror.findAllPrograms()).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), eq(String.class), anyString())).thenReturn(List.of());

        final var diCtl = new DataIntegrityController(mirror, jdbc);
        assertThat(diCtl.list(op).getBody()).hasSize(7);
        final var diSummary = diCtl.summary(op, List.of("data_elements_without_groups",
                "data_sets_not_assigned_to_org_units"));
        final Map<String, Object> deCheck = (Map<String, Object>) diSummary.getBody()
                .get("data_elements_without_groups");
        assertThat(deCheck).containsEntry("count", 1);
        final var diRun = diCtl.runDetails(op, null, null);
        assertThat(diRun.getStatusCode().value()).isEqualTo(200);
        assertThat(((Map<?, ?>) diRun.getBody().get("response")).get("checksRun")).isEqualTo(7);

        // 2. Real Statistical MinMax generation, Maintenance, ResourceTables, Sharing CRUD
        final Instant now = Instant.now(FIXED_CLOCK);
        when(aggRepo.findByFilter(any(), any(), anyInt())).thenReturn(List.of(
                new AggregateDataValue(UUID.randomUUID(), "DE000000001", "OU1", "202601",
                        "COC1", "AOC1", "10", null, op.userId(), now, 1, "DS1", null),
                new AggregateDataValue(UUID.randomUUID(), "DE000000001", "OU1", "202602",
                        "COC1", "AOC1", "20", null, op.userId(), now, 1, "DS1", null),
                new AggregateDataValue(UUID.randomUUID(), "DE000000001", "OU1", "202603",
                        "COC1", "AOC1", "30", null, op.userId(), now, 1, "DS1", null)));
        final var dvCtl = new DataValuesController(
                mock(AggregateDataValueService.class), aggRepo, mirror, sysSettings, jdbc);
        final var mmGen = dvCtl.saveMinMax(op, Map.of("organisationUnit", "OU1"));
        assertThat(((Map<?, ?>) mmGen.getBody().get("response")).get("generated")).isEqualTo(1);
        final var edgeOps = new AppShellEmptySurfacesController(jdbc, aggRepo, sysSettings);
        assertThat(edgeOps.runMaintenance(op, Map.of("cacheClear", "true")).getStatusCode().value()).isEqualTo(200);
        assertThat(edgeOps.runResourceTables(op, Map.of()).getStatusCode().value()).isEqualTo(200);
        assertThat(edgeOps.putSharing(op, "visualization", "VIS1", Map.of("publicAccess", "r-------"))
                .getStatusCode().value()).isEqualTo(200);
        verify(sysSettings).upsert(eq("sharing:visualization:VIS1"), anyString(), eq(op.userId()));
        assertThat(edgeOps.transferOwnership(op, "TEI1", null, "PR1", "OU2", null).getStatusCode().value()).isEqualTo(200);

        // 3. Real Maintenance Metadata CRUD (POST/PUT/DELETE) & Real POST /api/metadata Import
        final var listCtl = new MetadataListController(mirror, jdbc, providerOf(null));
        final jakarta.servlet.http.HttpServletRequest postReq = mock(jakarta.servlet.http.HttpServletRequest.class);
        when(postReq.getRequestURI()).thenReturn("/api/indicatorGroups");
        final var createdGrp = listCtl.createCatalogItem(op, postReq, Map.of("name", "Maternal Health"));
        assertThat(createdGrp.getStatusCode().value()).isEqualTo(201);

        final var discCtl = new MetadataDiscoveryController(mirror, jdbc, providerOf(null));
        final var imported = discCtl.importMetadata(op, false, false, Map.of(
                "indicators", List.of(Map.of("id", "IND00000001", "name", "ANC 4th Visit Rate"))));
        final Map<String, Object> impResp = (Map<String, Object>) imported.getBody().get("response");
        assertThat((Map<String, Object>) impResp.get("stats")).containsEntry("created", 1);

        // 4. Real expression identifier resolution in OpsAndAdminAppsController
        when(jdbc.queryForObject(eq("SELECT display_name FROM der.metadata_data_element WHERE dhis2_uid = ?"),
                eq(String.class), eq("DE000000001"))).thenReturn("OPD Visits");
        final var opsCtl = new OpsAndAdminAppsController(jdbc, sysSettings, providerOf(null));
        assertThat(opsCtl.describeExpressionGet(op, "#{DE000000001} + 5").getBody())
                .containsEntry("description", "OPD Visits + 5");
        assertThat((List<?>) opsCtl.cacheStats(op).getBody().get("caches")).hasSize(5);
    }

    @Test
    @SuppressWarnings("unchecked")
    void dashboardAppCreateSaveSearchHydrationAndPluginResolutionWork() throws Exception {
        final EdgeUserPrincipal op = principal();

        // 1. AppsListController exposes short_name + pluginLaunchUrl using browser-visible origin
        final var appsRepo = mock(ug.ac.mak.der.management.applications.InstalledAppRepository.class);
        final String dvManifest = "{\"short_name\":\"data-visualizer\",\"launch_path\":\"index.html\","
                + "\"plugin_launch_path\":\"plugin.html\",\"plugin_type\":\"DASHBOARD\",\"core_app\":true}";
        final var dvApp = ug.ac.mak.der.management.applications.InstalledApp.legacy(
                UUID.randomUUID(), "data-visualizer", "101.6.5", "Data Visualizer",
                dvManifest, "/tmp/dv", op.user().userId(), Instant.now(FIXED_CLOCK), true);
        when(appsRepo.findAll()).thenReturn(List.of(dvApp));
        final jakarta.servlet.http.HttpServletRequest proxyReq =
                mock(jakarta.servlet.http.HttpServletRequest.class);
        when(proxyReq.getScheme()).thenReturn("http");
        when(proxyReq.getServerName()).thenReturn("127.0.0.1");
        when(proxyReq.getServerPort()).thenReturn(8085);
        when(proxyReq.getHeader("Referer")).thenReturn("http://localhost:5174/dhis-web-dashboard/");

        final var appsCtl = new AppsListController(appsRepo, MAPPER);
        final var appsRes = appsCtl.list(op, proxyReq);
        assertThat(appsRes.getStatusCode().value()).isEqualTo(200);
        assertThat(appsRes.getBody()).hasSize(1);
        final Map<String, Object> dvEntry = appsRes.getBody().get(0);
        assertThat(dvEntry).containsEntry("short_name", "data-visualizer");
        assertThat(dvEntry).containsEntry("plugin_type", "DASHBOARD");
        assertThat(dvEntry).containsEntry("pluginLaunchUrl",
                "http://localhost:5174/dhis-web-data-visualizer/plugin.html");

        // 2. AnalyticsArtifactsController: create, rename (PUT), search with enum max, and hydrate items
        final Map<String, String> store = new LinkedHashMap<>();
        store.put("visualizations:VIS_CHART_1",
                "{\"id\":\"VIS_CHART_1\",\"name\":\"ANC Coverage\",\"displayName\":\"ANC Coverage\","
                        + "\"type\":\"BAR\",\"rows\":[{\"dimension\":\"pe\",\"items\":[{\"id\":\"LAST_6_MONTHS\"}]}]}");

        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            final String resource = inv.getArgument(1);
            final String uid = inv.getArgument(2);
            final String payload = inv.getArgument(6);
            store.put(resource + ":" + uid, payload);
            return 1;
        });
        when(jdbc.queryForObject(anyString(), eq(String.class), any(), any())).thenAnswer(inv -> {
            final String sql = inv.getArgument(0);
            if (sql.contains("metadata_catalog_item")) {
                return null;
            }
            final String resource = inv.getArgument(2);
            final String uid = inv.getArgument(3);
            return store.get(resource + ":" + uid);
        });
        when(jdbc.queryForList(anyString(), eq(String.class), anyString())).thenAnswer(inv -> {
            final String sql = inv.getArgument(0);
            if (sql.contains("metadata_catalog_item")) {
                return List.of();
            }
            final String resource = inv.getArgument(2);
            final List<String> rows = new java.util.ArrayList<>();
            for (final Map.Entry<String, String> e : store.entrySet()) {
                if (e.getKey().startsWith(resource + ":")) {
                    rows.add(e.getValue());
                }
            }
            return rows;
        });

        final var ctl = new AnalyticsArtifactsController(jdbc, providerOf(appsRepo));

        // 2a. Search with DHIS2 Dashboard's string enum max=VISUALIZATION + empty max= (no 400!)
        final var searchRes = ctl.searchDashboardItems(
                op, "ANC", null, 11, List.of("VISUALIZATION", ""));
        assertThat(searchRes.getStatusCode().value()).isEqualTo(200);
        final List<Map<String, Object>> foundVis =
                (List<Map<String, Object>>) searchRes.getBody().get("visualizations");
        assertThat(foundVis).hasSize(1);
        assertThat(foundVis.get(0)).containsEntry("id", "VIS_CHART_1")
                .containsEntry("type", "BAR");

        // 2b. Create dashboard with a stub visualization reference (exact Dashboard App POST shape)
        final Map<String, Object> createPayload = new LinkedHashMap<>();
        createPayload.put("name", "Maternal Dashboard");
        createPayload.put("description", "Initial description");
        createPayload.put("dashboardItems", List.of(Map.of(
                "type", "VISUALIZATION",
                "x", 0, "y", 0, "width", 20, "height", 29,
                "visualization", Map.of("id", "VIS_CHART_1"))));
        final var created = ctl.create(op, "dashboards", createPayload);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        final String dashId = (String) ((Map<?, ?>) created.getBody().get("response")).get("uid");
        assertThat(dashId).isNotBlank();

        // 2c. GET dashboard hydrates visualization.type + applies nested ~rename(w/h/starred/name)
        final var fetched = ctl.getByUid(op, "dashboards", dashId,
                "id,displayName,favorite~rename(starred),dashboardItems[id,type,width~rename(w),"
                        + "height~rename(h),visualization[id,displayName~rename(name),type]]");
        assertThat(fetched.getStatusCode().value()).isEqualTo(200);
        final JsonNode dash = fetched.getBody();
        assertThat(dash.path("displayName").asText()).isEqualTo("Maternal Dashboard");
        assertThat(dash.path("starred").asBoolean()).isFalse();
        final JsonNode item0 = dash.path("dashboardItems").get(0);
        assertThat(item0.path("id").asText()).isNotBlank();
        assertThat(item0.path("w").asInt()).isEqualTo(20);
        assertThat(item0.path("h").asInt()).isEqualTo(29);
        assertThat(item0.path("visualization").path("type").asText()).isEqualTo("BAR");
        assertThat(item0.path("visualization").path("name").asText()).isEqualTo("ANC Coverage");

        // 2d. PUT dashboard updates name -> displayName + description -> displayDescription
        final Map<String, Object> updatePayload = new LinkedHashMap<>();
        updatePayload.put("name", "Maternal Dashboard v2");
        updatePayload.put("displayName", "Maternal Dashboard"); // stale displayName from prior GET
        updatePayload.put("description", "Updated description");
        updatePayload.put("dashboardItems", List.of(Map.of(
                "id", item0.path("id").asText(),
                "type", "VISUALIZATION",
                "x", 0, "y", 0, "w", 24, "h", 30,
                "visualization", Map.of("id", "VIS_CHART_1"))));
        final var updated = ctl.replace(op, "dashboards", dashId, updatePayload);
        assertThat(updated.getStatusCode().value()).isEqualTo(200);
        assertThat(((Map<?, ?>) updated.getBody().get("response")).get("uid")).isEqualTo(dashId);

        final var refetched = ctl.getByUid(op, "dashboards", dashId, null);
        assertThat(refetched.getBody().path("displayName").asText()).isEqualTo("Maternal Dashboard v2");
        assertThat(refetched.getBody().path("displayDescription").asText()).isEqualTo("Updated description");

        // 2e. Cascade sharing succeeds with countUpdatedDashboardItems
        final var cascade = ctl.cascadeSharing(op, dashId);
        assertThat(cascade.getStatusCode().value()).isEqualTo(200);
        assertThat(cascade.getBody()).containsEntry("countUpdatedDashboardItems", 1);

        // 3. Single-favorite dataStatistics lookup
        final var sysSettings = mock(SystemSettingsRepository.class);
        when(sysSettings.readAll()).thenReturn(Map.of("stat:VISUALIZATION_VIEW:VIS_CHART_1", "7"));
        final var collabCtl = new CollaborationApiController(jdbc, sysSettings);
        final var favStat = collabCtl.favoriteStatisticByUid(op, "VIS_CHART_1");
        assertThat(favStat.getStatusCode().value()).isEqualTo(200);
        assertThat(favStat.getBody()).containsEntry("id", "VIS_CHART_1").containsEntry("views", 7L);
    }
}
