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
import java.time.LocalDate;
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
import ug.ac.mak.der.workflows.tracker.Enrollment;
import ug.ac.mak.der.workflows.tracker.EnrollmentRepository;

/**
 * Gap-#2 — contract test for {@code GET /api/tracker/enrollments}.
 *
 * <p>Verifies DHIS2 2.44 pager envelope shape, filter plumbing
 * through to the repository, programStatus whitelist, and pager
 * arithmetic (pageCount derived from total / pageSize).
 */
@WebMvcTest(TrackerEnrollmentsApiController.class)
@ActiveProfiles("test")
@Import(TestSecurityConfig.class)
class TrackerEnrollmentsApiControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean EnrollmentRepository repo;

    private RequestPostProcessor as() {
        final Instant now = Instant.now();
        final EdgeUser u = new EdgeUser(UUID.randomUUID(), "op", "Op",
                EdgeUser.Origin.BOOTSTRAP, null, false,
                EnumSet.of(EdgeRole.OPERATOR), now, now);
        final EdgeSession s = new EdgeSession(UUID.randomUUID(), u.userId(), "h",
                now, now, now.plusSeconds(3600), null, null, null);
        return authentication(new EdgeUserPrincipal(u, s));
    }

    private static Enrollment e(final String uid, final String program) {
        final Instant t = Instant.parse("2026-10-22T12:00:00Z");
        return new Enrollment(uid, "TEI00000001", program, "OU000000001",
                Enrollment.Status.ACTIVE,
                LocalDate.parse("2026-10-20"), null,
                null, UUID.randomUUID(), t, t, 1, null);
    }

    @Test
    void anonymousIs401() throws Exception {
        mockMvc.perform(get("/api/tracker/enrollments"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void returnsDhis2PagerEnvelope() throws Exception {
        when(repo.countBy(any())).thenReturn(7);
        when(repo.findBy(any(), eq(0), eq(50)))
                .thenReturn(List.of(e("ENRL0000001", "P1"), e("ENRL0000002", "P1")));

        mockMvc.perform(get("/api/tracker/enrollments").with(as()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pager.page").value(1))
                .andExpect(jsonPath("$.pager.pageSize").value(50))
                .andExpect(jsonPath("$.pager.pageCount").value(1))
                .andExpect(jsonPath("$.pager.total").value(7))
                .andExpect(jsonPath("$.enrollments[0].enrollment").value("ENRL0000001"))
                .andExpect(jsonPath("$.enrollments[0].program").value("P1"))
                .andExpect(jsonPath("$.enrollments[0].status").value("ACTIVE"));
    }

    @Test
    void pagerArithmeticRoundsUp() throws Exception {
        when(repo.countBy(any())).thenReturn(101);
        when(repo.findBy(any(), eq(0), eq(50))).thenReturn(List.of());
        mockMvc.perform(get("/api/tracker/enrollments?pageSize=50").with(as()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pager.pageCount").value(3));
    }

    @Test
    void filtersPlumbThroughToRepo() throws Exception {
        when(repo.countBy(any())).thenReturn(0);
        when(repo.findBy(any(), anyInt(), anyInt())).thenReturn(List.of());

        mockMvc.perform(get("/api/tracker/enrollments?program=P1"
                        + "&programStatus=COMPLETED"
                        + "&trackedEntity=TEI00000001"
                        + "&orgUnit=OU-X"
                        + "&enrollmentDateAfter=2026-01-01"
                        + "&enrollmentDateBefore=2026-12-31"
                        + "&order=enrollmentDate:asc"
                        + "&page=2&pageSize=20").with(as()))
                .andExpect(status().isOk());

        final ArgumentCaptor<EnrollmentRepository.Filter> cap =
                ArgumentCaptor.forClass(EnrollmentRepository.Filter.class);
        org.mockito.Mockito.verify(repo).findBy(cap.capture(), eq(20), eq(20));
        final EnrollmentRepository.Filter f = cap.getValue();
        org.assertj.core.api.Assertions.assertThat(f.program()).isEqualTo("P1");
        org.assertj.core.api.Assertions.assertThat(f.programStatus()).isEqualTo("COMPLETED");
        org.assertj.core.api.Assertions.assertThat(f.trackedEntity()).isEqualTo("TEI00000001");
        org.assertj.core.api.Assertions.assertThat(f.orgUnit()).isEqualTo("OU-X");
        org.assertj.core.api.Assertions.assertThat(f.enrollmentDateFrom())
                .isEqualTo(LocalDate.parse("2026-01-01"));
        org.assertj.core.api.Assertions.assertThat(f.enrollmentDateTo())
                .isEqualTo(LocalDate.parse("2026-12-31"));
        org.assertj.core.api.Assertions.assertThat(f.order()).isEqualTo("enrollmentDate:asc");
    }

    @Test
    void rejectsUnknownProgramStatus() throws Exception {
        mockMvc.perform(get("/api/tracker/enrollments?programStatus=WOBBLE").with(as()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }

    @Test
    void unparseableDateIsSilentlyDropped() throws Exception {
        when(repo.countBy(any())).thenReturn(0);
        when(repo.findBy(any(), anyInt(), anyInt())).thenReturn(List.of());
        mockMvc.perform(get("/api/tracker/enrollments?enrollmentDateAfter=not-a-date")
                        .with(as()))
                .andExpect(status().isOk());
        final ArgumentCaptor<EnrollmentRepository.Filter> cap =
                ArgumentCaptor.forClass(EnrollmentRepository.Filter.class);
        org.mockito.Mockito.verify(repo).findBy(cap.capture(), anyInt(), anyInt());
        org.assertj.core.api.Assertions.assertThat(cap.getValue().enrollmentDateFrom()).isNull();
    }
}
