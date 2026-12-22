package ug.ac.mak.der.web;

import static org.mockito.ArgumentMatchers.anyInt;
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
import ug.ac.mak.der.data.tracker.referral.ReferralInboxEntry;
import ug.ac.mak.der.data.tracker.referral.ReferralInboxRepository;

@WebMvcTest(ReferralInboxController.class)
@ActiveProfiles("test")
@Import({ TestSecurityConfig.class, ReferralInboxControllerTest.Beans.class })
class ReferralInboxControllerTest {

    private final Instant NOW = Instant.parse("2026-10-23T00:00:00Z");

    @Autowired MockMvc mockMvc;
    @MockBean ReferralInboxRepository repo;
    @MockBean ug.ac.mak.der.data.tracker.referral.ReferralIngestService ingest;

    @org.springframework.boot.test.context.TestConfiguration
    static class Beans {
        @org.springframework.context.annotation.Bean
        java.time.Clock clock() {
            return java.time.Clock.fixed(Instant.parse("2026-10-23T00:00:00Z"),
                    java.time.ZoneOffset.UTC);
        }
    }

    private RequestPostProcessor as(final EdgeRole role) {
        final Instant now = Instant.now();
        final EdgeUser u = new EdgeUser(UUID.randomUUID(), "a", "A",
                EdgeUser.Origin.BOOTSTRAP, null, false, EnumSet.of(role), now, now);
        final EdgeSession s = new EdgeSession(UUID.randomUUID(), u.userId(), "h", now, now,
                now.plusSeconds(3600), null, null, null);
        return authentication(new EdgeUserPrincipal(u, s));
    }

    @Test
    void listPending() throws Exception {
        when(repo.findPending(anyInt())).thenReturn(List.of(new ReferralInboxEntry(
                UUID.randomUUID(), ReferralInboxEntry.Kind.AGGREGATE_DATA_VALUE,
                "ref-1", "ou-dest", "{}", NOW,
                ReferralInboxEntry.Status.PENDING, null, null, null)));
        mockMvc.perform(get("/edge-api/v1/referral/inbox").with(as(EdgeRole.OPERATOR)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].kind").value("AGGREGATE_DATA_VALUE"))
                .andExpect(jsonPath("$.entries[0].sourceRef").value("ref-1"));
    }

    @Test
    void listEmpty() throws Exception {
        when(repo.findPending(anyInt())).thenReturn(List.of());
        mockMvc.perform(get("/edge-api/v1/referral/inbox").with(as(EdgeRole.OPERATOR)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries").isArray())
                .andExpect(jsonPath("$.entries").isEmpty());
    }

    @Test
    void customLimitPassedThrough() throws Exception {
        when(repo.findPending(5)).thenReturn(List.of());
        mockMvc.perform(get("/edge-api/v1/referral/inbox?limit=5").with(as(EdgeRole.OPERATOR)))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(repo).findPending(5);
    }

    /** §2.3.112 R-AH — V045 made ingest mandatory on accept: a false
     *  return from the service surfaces 502 INGEST_REJECTED and the
     *  inbox entry is left PENDING for retry. Previously this test
     *  asserted 200 + ingested==false, which hasn't been reachable
     *  since the V045 rework (the test was stale and red on main).
     *  Rewritten to pin the current contract. */
    @Test
    void acceptSurfaces502WhenIngestRejects() throws Exception {
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(java.util.Optional.of(new ReferralInboxEntry(
                id, ReferralInboxEntry.Kind.AGGREGATE_DATA_VALUE, "r", "ou", "{}",
                NOW, ReferralInboxEntry.Status.PENDING, null, null, null)));
        // Default mock behaviour: ingest.ingest(...) returns false.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/edge-api/v1/referral/inbox/" + id + "/accept")
                        .with(as(EdgeRole.ADMIN)))
                .andExpect(status().is(502))
                .andExpect(jsonPath("$.code").value("INGEST_REJECTED"));
        // Inbox entry must NOT be marked resolved on a 502.
        org.mockito.Mockito.verify(repo, org.mockito.Mockito.never())
                .markResolved(org.mockito.ArgumentMatchers.any(UUID.class),
                               org.mockito.ArgumentMatchers.any(),
                               org.mockito.ArgumentMatchers.any(UUID.class),
                               org.mockito.ArgumentMatchers.any(Instant.class));
    }

    @Test
    void acceptCallsIngestServiceAndReturnsIngestedFlag() throws Exception {
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(java.util.Optional.of(new ReferralInboxEntry(
                id, ReferralInboxEntry.Kind.AGGREGATE_DATA_VALUE, "r", "ou", "{}",
                NOW, ReferralInboxEntry.Status.PENDING, null, null, null)));
        when(ingest.ingest(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(UUID.class),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        when(repo.markResolved(org.mockito.ArgumentMatchers.eq(id),
                org.mockito.ArgumentMatchers.eq(ReferralInboxEntry.Status.ACCEPTED),
                org.mockito.ArgumentMatchers.any(UUID.class),
                org.mockito.ArgumentMatchers.any(Instant.class))).thenReturn(1);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/edge-api/v1/referral/inbox/" + id + "/accept")
                        .with(as(EdgeRole.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ingested").value(true));
        org.mockito.Mockito.verify(ingest).ingest(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(UUID.class),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void acceptNotFoundWhenRowAlreadyResolved() throws Exception {
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(java.util.Optional.of(new ReferralInboxEntry(
                id, ReferralInboxEntry.Kind.AGGREGATE_DATA_VALUE, "r", "ou", "{}",
                NOW, ReferralInboxEntry.Status.ACCEPTED, UUID.randomUUID(), NOW, null)));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/edge-api/v1/referral/inbox/" + id + "/accept")
                        .with(as(EdgeRole.ADMIN)))
                .andExpect(status().isNotFound());
    }

    @Test
    void dismissMarksDismissed() throws Exception {
        final UUID id = UUID.randomUUID();
        when(repo.markResolved(org.mockito.ArgumentMatchers.eq(id),
                org.mockito.ArgumentMatchers.eq(ReferralInboxEntry.Status.DISMISSED),
                org.mockito.ArgumentMatchers.any(UUID.class),
                org.mockito.ArgumentMatchers.any(Instant.class))).thenReturn(1);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/edge-api/v1/referral/inbox/" + id + "/dismiss")
                        .with(as(EdgeRole.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISMISSED"));
    }

    @Test
    void acceptNotFoundWhenRowMissing() throws Exception {
        when(repo.findById(org.mockito.ArgumentMatchers.any(UUID.class)))
                .thenReturn(java.util.Optional.empty());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/edge-api/v1/referral/inbox/" + UUID.randomUUID() + "/accept")
                        .with(as(EdgeRole.ADMIN)))
                .andExpect(status().isNotFound());
    }
}
