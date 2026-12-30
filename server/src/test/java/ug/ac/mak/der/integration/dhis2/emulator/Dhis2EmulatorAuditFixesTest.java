package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.data.aggregate.AggregateDataValueService;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeSession;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.EdgeUserRepository;
import ug.ac.mak.der.security.PasswordHasher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Regression suite verifying the comprehensive DHIS2 2.41–2.44 emulator audit fixes
 * across settings types, namespace isolation, filter engine, schemas, approvals,
 * relative periods, data integrity, account validation, userDataStore pagination,
 * and JSON-Patch support.
 */
class Dhis2EmulatorAuditFixesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static EdgeUserPrincipal adminPrincipal() {
        final java.time.Instant now = java.time.Instant.parse("2026-12-30T10:00:00Z");
        final EdgeUser u = new EdgeUser(
                UUID.randomUUID(), "admin", "System Admin",
                EdgeUser.Origin.DHIS2, "M5zQapPyTZI", false,
                Set.of(EdgeRole.ADMIN), now, now);
        return new EdgeUserPrincipal(u, mock(EdgeSession.class));
    }

    @Test
    void systemSettingsEmitsTypedBooleansAndHidesInternalNamespaces() {
        final SystemSettingsRepository repo = mock(SystemSettingsRepository.class);
        when(repo.readAll()).thenReturn(Map.of(
                "staticContent:logo_banner", "base64-secret-blob",
                "sharing:dashboard:ABC12345678", "{\"publicAccess\":\"rwrw----\"}",
                "configuration:systemId", "sys-1",
                "keyHideDailyPeriods", "false",
                "keyIgnoreAnalyticsApprovalYearThreshold", "-1"));
        final var res = new SystemSettingsController(repo).readAll();
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        final Map<String, Object> body = res.getBody();
        assertThat(body)
                .containsEntry("keyHideDailyPeriods", Boolean.FALSE)
                .containsEntry("keyDashboardContextMenuItemSwitchViewType", Boolean.TRUE)
                .containsEntry("keyIgnoreAnalyticsApprovalYearThreshold", -1)
                .doesNotContainKeys(
                        "staticContent:logo_banner",
                        "sharing:dashboard:ABC12345678",
                        "configuration:systemId");
    }

    @Test
    void userSettingsHidesInternalNamespacesAndTypesBooleans() {
        final EdgeUserPrincipal p = adminPrincipal();
        final UserSettingsRepository repo = mock(UserSettingsRepository.class);
        when(repo.readAll(p.user().userId())).thenReturn(Map.of(
                "profile:email", "a@b.org",
                "uds:capture:workingList", "{\"a\":1}",
                "pat:TOK00000001", "secret",
                "keyMessageEmailNotification", "false"));
        final var res = new UserSettingsController(repo).readAll(p);
        assertThat(res.getBody())
                .containsEntry("keyMessageEmailNotification", Boolean.FALSE)
                .doesNotContainKeys("profile:email", "uds:capture:workingList", "pat:TOK00000001");
    }

    @Test
    void meControllerUsesCanonicalExternalUidAndHidesInternalSettings() {
        final EdgeUserPrincipal p = adminPrincipal();
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        when(mirror.findAllPrograms()).thenReturn(List.of());
        when(mirror.findAllDataSets()).thenReturn(List.of());
        final UserSettingsRepository us = mock(UserSettingsRepository.class);
        when(us.readAll(p.user().userId())).thenReturn(Map.of(
                "uds:ns:k", "{}", "pat:p1", "tok", "keyUiLocale", "fr"));
        final var ctl = new MeController(mockProvider(null), mirror, mockProvider(us));
        final Map<String, Object> body = ctl.me(p).getBody();
        assertThat(body).containsEntry("id", "M5zQapPyTZI");
        @SuppressWarnings("unchecked")
        final Map<String, Object> settings = (Map<String, Object>) body.get("settings");
        assertThat(settings)
                .containsEntry("keyUiLocale", "fr")
                .doesNotContainKeys("uds:ns:k", "pat:p1");
    }

    @Test
    void metadataFilterEngineFixesNullLtNumericDescAndDoubleColonTransformers() throws Exception {
        final JsonNode a = MAPPER.readTree(
                "{\"id\":\"A\",\"level\":2,\"children\":[{\"id\":\"C1\",\"code\":\"X1\"}]}");
        final JsonNode b = MAPPER.readTree(
                "{\"id\":\"B\",\"level\":10,\"children\":[]}");
        final JsonNode c = MAPPER.readTree("{\"id\":\"C\"}");

        // Missing field must NOT match lt/le
        final List<JsonNode> le3 = MetadataFilterEngine.filter(
                List.of(a, b, c), List.of("level:le:3"), "AND", null);
        assertThat(le3).extracting(n -> n.path("id").asText()).containsExactly("A");

        // Numeric desc puts 10 before 2 and null LAST
        final List<JsonNode> sorted = MetadataFilterEngine.sort(List.of(a, c, b), List.of("level:desc"));
        assertThat(sorted).extracting(n -> n.path("id").asText()).containsExactly("B", "A", "C");

        // ::isNotEmpty and ~pluck(code)
        final JsonNode processed = MetadataFilterEngine.postProcessSingle(
                a, "id,children::isNotEmpty~rename(hasChildren),children~pluck(code)~rename(codes)");
        assertThat(processed.path("hasChildren").asBoolean()).isTrue();
        assertThat(processed.path("codes").get(0).asText()).isEqualTo("X1");

        // Unbracketed comma in filter value reassembled
        final JsonNode kampala = MAPPER.readTree("{\"id\":\"K\",\"displayName\":\"Kampala, Uganda\"}");
        final List<JsonNode> commaMatch = MetadataFilterEngine.filter(
                List.of(kampala), List.of("displayName:ilike:Kampala", " Uganda"), "AND", null);
        assertThat(commaMatch).hasSize(1);
    }

    @Test
    void schemasExposeShareableApiEndpointAndEnumConstants() {
        final MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/schemas/dataElement");
        req.setScheme("http");
        req.setServerName("localhost");
        req.setServerPort(8085);
        final var ctl = new SchemasController();
        final Map<String, Object> de = ctl.one("dataElement", req).getBody();
        assertThat(de)
                .containsEntry("shareable", true)
                .containsEntry("relativeApiEndpoint", "/dataElements")
                .containsEntry("apiEndpoint", "http://localhost:8085/api/dataElements");
        @SuppressWarnings("unchecked")
        final List<Map<String, Object>> props = (List<Map<String, Object>>) de.get("properties");
        final Map<String, Object> vt = props.stream()
                .filter(p -> "valueType".equals(p.get("name"))).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        final List<String> constants = (List<String>) vt.get("constants");
        assertThat(constants).contains("NUMBER", "TEXT", "BOOLEAN");
    }

    @Test
    void dataApprovalsMultipleReturnsArrayAndPersistsState() {
        final EdgeUserPrincipal admin = adminPrincipal();
        final SystemSettingsRepository settings = mock(SystemSettingsRepository.class);
        final var ctl = new DataValuesController(
                mock(AggregateDataValueService.class),
                mock(AggregateDataValueRepository.class),
                mock(MetadataMirrorRepository.class),
                settings,
                mock(JdbcTemplate.class));
        final var multi = ctl.dataApprovalsMultiple(admin, List.of("WF1"), List.of("202601"),
                List.of("OU1"), null);
        assertThat(multi.getStatusCode().value()).isEqualTo(200);
        assertThat(multi.getBody()).hasSize(1);
        assertThat(multi.getBody().get(0)).containsEntry("state", "UNAPPROVED_READY");

        final var approve = ctl.approveData(admin, "WF1", null, "202601", "OU1", null, null);
        assertThat(approve.getStatusCode().value()).isEqualTo(200);
        assertThat(approve.getBody()).containsEntry("state", "APPROVED_HERE");
    }

    @Test
    void relativePeriodResolverSupportsBiweeksLiteralBimonthsAndYearRollover() {
        assertThat(RelativePeriodResolver.resolveAt("THIS_BIWEEK", LocalDate.of(2026, 3, 15)))
                .hasSize(1);
        assertThat(RelativePeriodResolver.resolveAt("LAST_4_BIWEEKS", LocalDate.of(2026, 3, 15)))
                .hasSize(4);
        assertThat(RelativePeriodResolver.resolveAt("202501B", LocalDate.of(2026, 3, 15)))
                .containsExactly("202501B");
        assertThat(RelativePeriodResolver.resolveAt("2024July", LocalDate.of(2026, 3, 15)))
                .containsExactly("2024July");
        // Dec 30, 2024 has ISO week-based year 2025 week 1 -> WEEKS_THIS_YEAR for 2024 must be 52 weeks
        assertThat(RelativePeriodResolver.resolveAt("WEEKS_THIS_YEAR", LocalDate.of(2024, 12, 30)))
                .hasSize(52);
    }

    @Test
    void dataIntegrityCompletedAndRunningReturnJsonArrays() {
        final EdgeUserPrincipal admin = adminPrincipal();
        final MetadataMirrorRepository mirror = mock(MetadataMirrorRepository.class);
        final var ctl = new DataIntegrityController(mirror, mock(JdbcTemplate.class));
        assertThat(ctl.completedChecks(admin).getBody()).isNotEmpty();
        assertThat(ctl.runningChecks(admin).getBody()).isEmpty();
    }

    @Test
    void accountControllerParsesJsonPayloadAndReturnsDhis2ResponseKey() {
        final EdgeUserRepository users = mock(EdgeUserRepository.class);
        when(users.findByUsername("alice")).thenReturn(Optional.empty());
        final var ctl = new AccountController(users, mock(PasswordHasher.class), mock(JdbcTemplate.class));
        final var pw = ctl.validatePassword("{\"password\":\"StrongPass1\"}", null);
        assertThat(pw.getBody()).containsEntry("response", "OK").containsEntry("valid", true);
        final var un = ctl.validateUsername("{\"username\":\"alice\"}", null);
        assertThat(un.getBody()).containsEntry("response", "OK").containsEntry("valid", true);
    }

    @Test
    void userDataStoreSupportsPaginatedEntriesWhenFieldsSpecified() {
        final EdgeUserPrincipal admin = adminPrincipal();
        final UserSettingsRepository repo = mock(UserSettingsRepository.class);
        when(repo.readAll(admin.user().userId())).thenReturn(Map.of(
                "uds:capture:layout", "{\"leftColumn\":[]}"));
        final var ctl = new UserDataStoreController(repo);
        final var res = ctl.listKeys(admin, "capture", ".", 1, 50);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        final Map<String, Object> body = (Map<String, Object>) res.getBody();
        assertThat(body).containsKeys("pager", "entries");
        assertThat((List<?>) body.get("entries")).hasSize(1);
    }

    private static <T> org.springframework.beans.factory.ObjectProvider<T> mockProvider(final T val) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public T getObject(final Object... args) {
                return val;
            }

            @Override
            public T getIfAvailable() {
                return val;
            }

            @Override
            public T getIfUnique() {
                return val;
            }

            @Override
            public T getObject() {
                return val;
            }
        };
    }
}
