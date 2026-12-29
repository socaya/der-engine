package ug.ac.mak.der.integration.dhis2;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import ug.ac.mak.der.network.CentralReachabilityGate;

@WebMvcTest(Dhis2CompatibilityController.class)
@AutoConfigureMockMvc(addFilters = false)
class Dhis2CompatibilityControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private Dhis2CompatibilityGuard guard;
    @MockBean
    private Dhis2ReferenceClient dhis2;
    @MockBean
    private CentralReachabilityGate reachability;

    @Test
    void okResponseIncludesObservedAndPinnedVersions() throws Exception {
        when(guard.check()).thenReturn(new Dhis2CompatibilityGuard.Result(
                Dhis2CompatibilityGuard.Status.OK,
                new Dhis2Version("2.44-SNAPSHOT", "abc1234", "2026-08-19T23:39:17.000"),
                "2.44-SNAPSHOT"));

        mockMvc.perform(get("/edge-api/v1/dhis2/compatibility"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.observedVersion").value("2.44-SNAPSHOT"))
                .andExpect(jsonPath("$.pinnedVersion").value("2.44-SNAPSHOT"))
                .andExpect(jsonPath("$.revision").value("abc1234"))
                .andExpect(jsonPath("$.buildTime").value("2026-08-19T23:39:17.000"))
                .andExpect(jsonPath("$.message").doesNotExist());
    }

    @Test
    void notConfiguredResponseOmitsObservedVersion() throws Exception {
        when(guard.check()).thenReturn(new Dhis2CompatibilityGuard.Result(
                Dhis2CompatibilityGuard.Status.NOT_CONFIGURED, null, "2.44-SNAPSHOT"));

        mockMvc.perform(get("/edge-api/v1/dhis2/compatibility"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CONFIGURED"))
                .andExpect(jsonPath("$.observedVersion").doesNotExist())
                .andExpect(jsonPath("$.pinnedVersion").value("2.44-SNAPSHOT"));
    }

    @Test
    void mismatchResponseIs409AndCarriesBothVersions() throws Exception {
        when(guard.check()).thenThrow(
                new Dhis2CompatibilityGuard.Dhis2VersionMismatchException("2.43.1", "2.44-SNAPSHOT"));

        mockMvc.perform(get("/edge-api/v1/dhis2/compatibility"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value("MISMATCH"))
                .andExpect(jsonPath("$.observedVersion").value("2.43.1"))
                .andExpect(jsonPath("$.pinnedVersion").value("2.44-SNAPSHOT"))
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void unreachableResponseIs503() throws Exception {
        when(guard.check()).thenThrow(
                new Dhis2ReferenceClient.Dhis2UnreachableException("central down", null));

        mockMvc.perform(get("/edge-api/v1/dhis2/compatibility"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("UNREACHABLE"));
    }

    @Test
    void badResponseIs502() throws Exception {
        when(guard.check()).thenThrow(
                new Dhis2ReferenceClient.Dhis2ResponseException("malformed", null));

        mockMvc.perform(get("/edge-api/v1/dhis2/compatibility"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value("BAD_RESPONSE"));
    }

    @Test
    void mismatchAllowedResponseIsOkWithMismatchAllowedStatus() throws Exception {
        when(guard.check()).thenReturn(new Dhis2CompatibilityGuard.Result(
                Dhis2CompatibilityGuard.Status.MISMATCH_ALLOWED,
                new Dhis2Version("2.43.1", null, null),
                "2.44-SNAPSHOT"));

        mockMvc.perform(get("/edge-api/v1/dhis2/compatibility"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MISMATCH_ALLOWED"))
                .andExpect(jsonPath("$.observedVersion").value("2.43.1"));
    }

    @Test
    void detailsEndpointReturnsCentralInstanceAndReachability() throws Exception {
        final ObjectMapper mapper = new ObjectMapper();
        when(dhis2.fetchJson("/api/system/info")).thenReturn(mapper.readTree(
                "{\"systemName\":\"Uganda HMIS\",\"systemId\":\"sys-123\","
                + "\"version\":\"2.44-SNAPSHOT\",\"revision\":\"abc1234\","
                + "\"buildTime\":\"2026-08-19T23:39:17.000\",\"calendar\":\"iso8601\","
                + "\"dateFormat\":\"yyyy-MM-dd\",\"serverTimeZoneId\":\"Africa/Kampala\","
                + "\"contextPath\":\"https://hmis.health.go.ug/dhis\","
                + "\"databaseInfo\":{\"name\":\"dhis2\",\"spatialSupport\":true}}"));
        when(guard.check()).thenReturn(new Dhis2CompatibilityGuard.Result(
                Dhis2CompatibilityGuard.Status.OK,
                new Dhis2Version("2.44-SNAPSHOT", "abc1234", "2026-08-19T23:39:17.000"),
                "2.44-SNAPSHOT"));
        when(reachability.current()).thenReturn(new CentralReachabilityGate.Snapshot(
                CentralReachabilityGate.State.REACHABLE, Instant.parse("2026-11-05T10:00:00Z"), 5, 0));
        when(reachability.shouldDrain()).thenReturn(true);

        mockMvc.perform(get("/edge-api/v1/dhis2/details?refresh=true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reachability.reachable").value(true))
                .andExpect(jsonPath("$.reachability.gateState").value("REACHABLE"))
                .andExpect(jsonPath("$.reachability.drainsAllowed").value(true))
                .andExpect(jsonPath("$.instance.systemName").value("Uganda HMIS"))
                .andExpect(jsonPath("$.instance.systemId").value("sys-123"))
                .andExpect(jsonPath("$.instance.calendar").value("iso8601"))
                .andExpect(jsonPath("$.instance.serverTimeZoneId").value("Africa/Kampala"))
                .andExpect(jsonPath("$.instance.databaseName").value("dhis2"))
                .andExpect(jsonPath("$.instance.spatialSupport").value(true))
                .andExpect(jsonPath("$.compatibility.status").value("OK"))
                .andExpect(jsonPath("$.metadata.available").value(false));
    }
}
