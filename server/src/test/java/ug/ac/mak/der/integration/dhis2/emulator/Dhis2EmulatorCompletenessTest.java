package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService;
import ug.ac.mak.der.data.event.Event;
import ug.ac.mak.der.data.event.EventRepository;
import ug.ac.mak.der.data.tracker.EnrollmentRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository;
import ug.ac.mak.der.data.tracker.TrackerEventRepository;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataElement;
import ug.ac.mak.der.metadata.MirroredDataSet;
import ug.ac.mak.der.metadata.MirroredOrganisationUnit;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeSession;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflow.SystemWorkflowService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * End-to-end contract verification for Gaps G1–G15 across DHIS2 2.41–2.44:
 * Tracker ChangeLogs, TEA requiredValues, OrgUnitTreeHelper DESCENDANTS expansion,
 * DataValueSets multi-OU/dryRun/CODE scheme, DataSet metadata/form/approvals,
 * Maps organisationUnitProfile &amp; google tokens, expressionDimensionItems &amp; routes,
 * analytics/rawData &amp; measureCriteria, Users CRUD &amp; userLookup/{uid},
 * Metadata ~size &amp; /gist, DataStore custom-translations &amp; metaData, and real DataStatistics.
 */
class Dhis2EmulatorCompletenessTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-30T08:00:00Z"), ZoneOffset.UTC);

    private static EdgeUserPrincipal admin() {
        final Instant now = Instant.now(CLOCK);
        final EdgeUser u = new EdgeUser(
                UUID.randomUUID(), "admin", "Facility Admin",
                EdgeUser.Origin.DHIS2, "ADMIN_UID_01", false,
                java.util.EnumSet.of(EdgeRole.ADMIN), now, now);
        final EdgeSession s = new EdgeSession(
                UUID.randomUUID(), u.userId(), "h", now, now,
                now.plusSeconds(3600), null, null, null);
        return new EdgeUserPrincipal(u, s);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(final T instance) {
        final ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        return p;
    }

    @Test
    @SuppressWarnings("unchecked")
    void phase1TrackerChangeLogsRequiredValuesAndSubtreeExpansionWork() {
        final EdgeUserPrincipal op = admin();
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);

        // G1: TrackerChangeLogsController (2.43–2.44)
        final var changeLogsCtl = new TrackerChangeLogsController(jdbc);
        assertThat(changeLogsCtl.trackedEntityChangeLogs(op, "TEI_1", null, 1, 50, null, null)
                .getStatusCode().value()).isEqualTo(200);
        assertThat(changeLogsCtl.eventChangeLogs(op, "EVT_1", 1, 50, null, null)
                .getBody()).containsKeys("pager", "changeLogs");
        assertThat(changeLogsCtl.enrollmentChangeLogs(op, "ENR_1", 1, 50, null)
                .getBody()).containsKeys("pager", "changeLogs");
        assertThat(changeLogsCtl.dataValueChangeLogs(op, "DE1", "202601", "OU1", null, null, null, 1, 50, null)
                .getBody()).containsKeys("pager", "changeLogs");

        // G2: TEA requiredValues
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("TEA_1")))
                .thenReturn("{\"id\":\"TEA_1\",\"pattern\":\"ORG_UNIT_CODE(...) + '-' + RANDOM(####)\"}");
        final var lookupCtl = new TrackerEntityLookupController(
                mock(TrackedEntityRepository.class),
                mock(EnrollmentRepository.class),
                mock(TrackerEventRepository.class),
                mock(EventRepository.class),
                providerOf(null),
                jdbc);
        final var reqRes = lookupCtl.requiredValues(op, "TEA_1");
        assertThat(reqRes.getStatusCode().value()).isEqualTo(200);
        assertThat((List<String>) reqRes.getBody().get("REQUIRED")).containsExactly("ORG_UNIT_CODE");

        // G3: OrgUnitTreeHelper DESCENDANTS expansion + EventsReadController orgUnitMode
        when(jdbc.queryForObject(
                eq("SELECT path FROM der.metadata_organisation_unit WHERE dhis2_uid = ?"),
                eq(String.class), eq("DIST_1"))).thenReturn("/ROOT/DIST_1");
        when(jdbc.queryForList(
                eq("SELECT dhis2_uid FROM der.metadata_organisation_unit WHERE path = ? OR path LIKE ?"),
                eq(String.class), eq("/ROOT/DIST_1"), eq("/ROOT/DIST_1/%")))
                .thenReturn(List.of("DIST_1", "FAC_1", "FAC_2"));

        final List<String> expanded = OrgUnitTreeHelper.expand(jdbc, List.of("DIST_1"), "DESCENDANTS", null);
        assertThat(expanded).containsExactly("DIST_1", "FAC_1", "FAC_2");

        final EventRepository evRepo = mock(EventRepository.class);
        final Event ev = new Event(UUID.randomUUID(), null, "PR_1", "PS_1", "FAC_1",
                Instant.now(CLOCK), Event.Status.COMPLETED, "HllvX50cXC0",
                op.userId(), 1, Map.of("DE1", "5"), null);
        when(evRepo.findByProgramAndOrgUnit(eq("PR_1"), eq("FAC_1"), anyInt())).thenReturn(List.of(ev));
        when(evRepo.findByProgramAndOrgUnit(eq("PR_1"), eq("DIST_1"), anyInt())).thenReturn(List.of());
        when(evRepo.findByProgramAndOrgUnit(eq("PR_1"), eq("FAC_2"), anyInt())).thenReturn(List.of());

        final var evReadCtl = new EventsReadController(evRepo, providerOf(null),
                providerOf(jdbc), providerOf(null));
        final var evRes = evReadCtl.trackerList(op, "PR_1", null, null, null, null,
                "DIST_1", null, null, "DESCENDANTS", null, null, null, null,
                "occurredAt:desc", 1, 50);
        assertThat(evRes.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) evRes.getBody().get("events")).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void phase2DataValueSetsDryRunDataSetFormsAndApprovalsWork() throws Exception {
        final EdgeUserPrincipal op = admin();
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final AggregateDataValueService aggSvc = mock(AggregateDataValueService.class);
        final AggregateDataValueRepository aggRepo = mock(AggregateDataValueRepository.class);
        final SystemWorkflowService sysWf = mock(SystemWorkflowService.class);

        // G5: POST /api/dataValueSets?dryRun=true validates without calling service.submit
        final var dvsCtl = new DataValueSetsController(aggSvc, aggRepo, sysWf, CLOCK, jdbc);
        final var req = new DataValueSetsController.DataValueSetsRequest(
                "DS_1", "OU_1", "202612", null, null,
                List.of(new DataValueSetsController.DataValueRow("DE_1", null, null, null, null, "42", null)));
        final var dryRes = dvsCtl.post(req, true, "CREATE_AND_UPDATE", "UID", "UID",
                op, mock(HttpServletRequest.class));
        assertThat(dryRes.getStatusCode().value()).isEqualTo(200);
        assertThat(dryRes.getBody()).containsEntry("dryRun", true);
        assertThat((Map<String, Object>) dryRes.getBody().get("importCount"))
                .containsEntry("imported", 1);
        verify(aggSvc, never()).submit(any(), any(), any(), any(), any(), any());

        // G6 & G8: DataSetFormController (/metadata, /form, /dataValueSet, /dataApprovalLevels)
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        when(mirror.findAllDataSets()).thenReturn(List.of(
                new MirroredDataSet("DS_1", "OPD Monthly", "Monthly",
                        MAPPER.readTree("{\"id\":\"DS_1\",\"displayName\":\"OPD Monthly\","
                                + "\"dataSetElements\":[{\"dataElement\":{\"id\":\"DE_1\"}}]}"))));
        when(mirror.findAllDataElements()).thenReturn(List.of(
                new MirroredDataElement("DE_1", "OPD Visits", "INTEGER", "AGGREGATE",
                        MAPPER.readTree("{\"id\":\"DE_1\",\"displayName\":\"OPD Visits\",\"valueType\":\"INTEGER\"}"))));
        when(aggRepo.findByFilter("OU_1", "202612", 1000)).thenReturn(List.of(
                new AggregateDataValue(UUID.randomUUID(), "DE_1", "OU_1", "202612",
                        "HllvX50cXC0", "HllvX50cXC0", "99", null, op.userId(),
                        Instant.now(CLOCK), 1, "DS_1", null)));
        when(jdbc.queryForList(anyString(), eq(String.class), eq("dataApprovalLevels")))
                .thenReturn(List.of("{\"id\":\"LVL_1\",\"displayName\":\"Facility\",\"level\":1}"));

        final var dsFormCtl = new DataSetFormController(mirror, aggRepo, jdbc);
        final var metaRes = dsFormCtl.dataSetMetadata(op, "DS_1");
        assertThat(metaRes.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) metaRes.getBody().get("dataElements")).hasSize(1);

        final var formRes = dsFormCtl.dataSetForm(op, "DS_1", "OU_1", "202612");
        assertThat(formRes.getStatusCode().value()).isEqualTo(200);
        assertThat(formRes.getBody()).containsEntry("label", "OPD Monthly");

        final var approvals = dsFormCtl.listApprovalLevels(op, null, null, null, false, 1, 50);
        assertThat(approvals.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) approvals.getBody().get("dataApprovalLevels")).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void phase3MapsProfileExpressionDimensionsRoutesAndAnalyticsRawDataWork() throws Exception {
        final EdgeUserPrincipal op = admin();
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final SystemSettingsRepository settings = mock(SystemSettingsRepository.class);

        // G9: MapsSupportController
        when(settings.read("ouProfile:config")).thenReturn("{\"attributes\":[],\"dataItems\":[\"DE_1\"],\"groupSets\":[]}");
        when(settings.read("googleMapsApiKey")).thenReturn("AIza-test-key");
        when(jdbc.queryForObject(
                eq("SELECT payload::text FROM der.metadata_organisation_unit WHERE dhis2_uid = ?"),
                eq(String.class), eq("OU_1")))
                .thenReturn("{\"id\":\"OU_1\",\"displayName\":\"Mulago Clinic\",\"level\":4}");

        final var mapsCtl = new MapsSupportController(jdbc, settings);
        assertThat(mapsCtl.getProfile(op).getStatusCode().value()).isEqualTo(200);
        assertThat(mapsCtl.profileData(op, "OU_1", "202612").getBody()).containsKey("info");
        assertThat(mapsCtl.googleToken(op).getBody()).containsEntry("key", "AIza-test-key");

        // G10 & G14: expressionDimensionItems + routes CRUD & /routes/{uid}/run
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("routes"), eq("RT_1")))
                .thenReturn("{\"id\":\"RT_1\",\"code\":\"sync-hook\",\"disabled\":false}");
        final var artCtl = new AnalyticsArtifactsController(jdbc, providerOf(null));
        final var createdEdi = artCtl.create(op, "expressionDimensionItems",
                new LinkedHashMap<>(Map.of("name", "Custom Ratio", "expression", "#{DE_1}/100")));
        assertThat(createdEdi.getStatusCode().value()).isEqualTo(201);
        final var routeRun = artCtl.runRouteGet(op, "RT_1");
        assertThat(routeRun.getStatusCode().value()).isEqualTo(200);
        assertThat(routeRun.getBody()).containsEntry("routeId", "RT_1");

        // G11: /api/analytics/rawData
        final var analyticsCtl = new AnalyticsQueryController(jdbc, providerOf(null));
        final var rawRes = analyticsCtl.analyticsRawData(
                op, List.of("dx:DE_1", "pe:202612", "ou:OU_1"), null, null, null);
        assertThat(rawRes.getStatusCode().value()).isEqualTo(200);
        assertThat(rawRes.getBody()).containsKeys("headers", "metaData", "rows", "width", "height");
    }

    @Test
    @SuppressWarnings("unchecked")
    void phase4UsersCrudSizeOperatorGistCustomTranslationsAndDataStatisticsWork() throws Exception {
        final EdgeUserPrincipal op = admin();
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final SystemSettingsRepository settings = mock(SystemSettingsRepository.class);

        // G12: Users CRUD
        final var usersCtl = new UsersApiController(jdbc, mock(UserSettingsRepository.class));
        final var createdUser = usersCtl.createUser(op, Map.of(
                "username", "nurse1", "firstName", "Jane", "surname", "Doe"));
        assertThat(createdUser.getStatusCode().value()).isEqualTo(201);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);
        assertThat(usersCtl.updateUser(op, "nurse1", Map.of("firstName", "Jane", "surname", "Smith"))
                .getStatusCode().value()).isEqualTo(200);

        // G13: MetadataFilterEngine ~size + /gist
        final JsonNode ouNode = MAPPER.readTree(
                "{\"id\":\"OU_1\",\"displayName\":\"Kampala\",\"children\":[{\"id\":\"C1\"},{\"id\":\"C2\"}]}");
        final JsonNode sized = MetadataFilterEngine.postProcessSingle(ouNode, "id,displayName,children~size");
        assertThat(sized.path("children").asInt()).isEqualTo(2);

        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        when(mirror.findAllOrganisationUnits()).thenReturn(List.of(
                new MirroredOrganisationUnit("OU_1", "Kampala", "/OU_1", 2, null, ouNode)));
        final var listCtl = new MetadataListController(mirror, jdbc, providerOf(null));
        final HttpServletRequest gistReq = mock(HttpServletRequest.class);
        when(gistReq.getRequestURI()).thenReturn("/api/organisationUnits/gist");
        final var gistRes = listCtl.resourceGist(op, gistReq, "id,displayName,children~size",
                null, null, null, true, false, 1, 50);
        assertThat(gistRes.getStatusCode().value()).isEqualTo(200);
        final List<JsonNode> gistOus = (List<JsonNode>) ((Map<?, ?>) gistRes.getBody()).get("organisationUnits");
        assertThat(gistOus).hasSize(1);
        assertThat(gistOus.get(0).path("children").asInt()).isEqualTo(2);

        // G14: custom-translations clean response
        final AppDataStoreRepository dsRepo = mock(AppDataStoreRepository.class);
        when(dsRepo.listKeys("custom-translations")).thenReturn(List.of());
        when(dsRepo.findValue("custom-translations", "controller")).thenReturn(Optional.empty());
        final var dsCtl = new AppDataStoreController(dsRepo);
        assertThat(dsCtl.listKeys(op, "custom-translations").getStatusCode().value()).isEqualTo(200);
        assertThat(dsCtl.read(op, "custom-translations", "controller").getStatusCode().value()).isEqualTo(200);

        // G15: Real DataStatistics aggregation + SchemaDefinitions registrations
        when(settings.readAll()).thenReturn(Map.of("stat:DASHBOARD_VIEW:D1", "4", "stat:VISUALIZATION_VIEW:V1", "9"));
        final var collabCtl = new CollaborationApiController(jdbc, settings);
        final var statsRes = collabCtl.dataStatistics(op);
        assertThat(statsRes.getStatusCode().value()).isEqualTo(200);
        assertThat(statsRes.getBody()).hasSize(1);
        assertThat(statsRes.getBody().get(0))
                .containsEntry("dashboardViews", 4L)
                .containsEntry("visualizationViews", 9L)
                .containsEntry("totalViews", 13L);

        assertThat(SchemaDefinitions.bySingular("dataApprovalLevel")).isPresent();
        assertThat(SchemaDefinitions.bySingular("expressionDimensionItem")).isPresent();
        assertThat(SchemaDefinitions.bySingular("route")).isPresent();
    }
}
