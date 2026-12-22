package ug.ac.mak.der.integration.dhis2.emulator;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeSession;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.web.TestSecurityConfig;
import ug.ac.mak.der.workflows.tracker.TrackerRelationship;
import ug.ac.mak.der.workflows.tracker.TrackerRelationshipRepository;

/**
 * Gap-#3 — contract test for {@code GET /api/tracker/relationships}.
 */
@WebMvcTest(TrackerRelationshipsApiController.class)
@ActiveProfiles("test")
@Import(TestSecurityConfig.class)
class TrackerRelationshipsApiControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean TrackerRelationshipRepository repo;

    private RequestPostProcessor as() {
        final Instant now = Instant.now();
        final EdgeUser u = new EdgeUser(UUID.randomUUID(), "op", "Op",
                EdgeUser.Origin.BOOTSTRAP, null, false,
                EnumSet.of(EdgeRole.OPERATOR), now, now);
        final EdgeSession s = new EdgeSession(UUID.randomUUID(), u.userId(), "h",
                now, now, now.plusSeconds(3600), null, null, null);
        return authentication(new EdgeUserPrincipal(u, s));
    }

    private static TrackerRelationship rel(final String uid) {
        final Instant t = Instant.parse("2026-10-22T12:00:00Z");
        return new TrackerRelationship(uid, "RT_PARENT_OF",
                TrackerRelationship.EntityType.TRACKED_ENTITY, "TEI00000001",
                TrackerRelationship.EntityType.TRACKED_ENTITY, "TEI00000002",
                false, UUID.randomUUID(), t, t, null, null, 1,
                TrackerRelationship.SyncStatus.SYNCED,
                TrackerRelationship.RelClass.DHIS2_NATIVE);
    }

    @Test
    void anonymousIs401() throws Exception {
        mockMvc.perform(get("/api/tracker/relationships?trackedEntity=TEI00000001"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingScopeIs400() throws Exception {
        mockMvc.perform(get("/api/tracker/relationships").with(as()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SCOPE_REQUIRED"));
    }

    @Test
    void invalidDirectionIs400() throws Exception {
        mockMvc.perform(get("/api/tracker/relationships?trackedEntity=TEI00000001"
                        + "&direction=diagonal").with(as()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    void returnsDhis2PagerEnvelope() throws Exception {
        when(repo.countBy(any())).thenReturn(1);
        when(repo.findBy(any(), eq(0), eq(50)))
                .thenReturn(List.of(rel("RELA0000001")));

        mockMvc.perform(get("/api/tracker/relationships?trackedEntity=TEI00000001")
                        .with(as()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pager.page").value(1))
                .andExpect(jsonPath("$.pager.total").value(1))
                .andExpect(jsonPath("$.relationships[0].relationship").value("RELA0000001"))
                .andExpect(jsonPath("$.relationships[0].relationshipType").value("RT_PARENT_OF"))
                .andExpect(jsonPath("$.relationships[0].from.trackedEntity").value("TEI00000001"))
                .andExpect(jsonPath("$.relationships[0].to.trackedEntity").value("TEI00000002"));
    }

    @Test
    void filtersPlumbThroughToRepo() throws Exception {
        when(repo.countBy(any())).thenReturn(0);
        when(repo.findBy(any(), anyInt(), anyInt())).thenReturn(List.of());

        mockMvc.perform(get("/api/tracker/relationships"
                        + "?trackedEntity=TEI00000001"
                        + "&relationshipType=RT_PARENT_OF"
                        + "&direction=from"
                        + "&includeDeleted=true"
                        + "&page=3&pageSize=25"
                        + "&order=updatedAt:asc").with(as()))
                .andExpect(status().isOk());

        final ArgumentCaptor<TrackerRelationshipRepository.Filter> cap =
                ArgumentCaptor.forClass(TrackerRelationshipRepository.Filter.class);
        org.mockito.Mockito.verify(repo).findBy(cap.capture(), eq(50), eq(25));
        final TrackerRelationshipRepository.Filter f = cap.getValue();
        org.assertj.core.api.Assertions.assertThat(f.trackedEntity()).isEqualTo("TEI00000001");
        org.assertj.core.api.Assertions.assertThat(f.relationshipType()).isEqualTo("RT_PARENT_OF");
        org.assertj.core.api.Assertions.assertThat(f.direction()).isEqualTo("from");
        org.assertj.core.api.Assertions.assertThat(f.includeDeleted()).isTrue();
        org.assertj.core.api.Assertions.assertThat(f.order()).isEqualTo("updatedAt:asc");
    }
}
