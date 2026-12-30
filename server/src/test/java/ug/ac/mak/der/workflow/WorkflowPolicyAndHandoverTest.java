package ug.ac.mak.der.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.SecurityAuditRepository;

/**
 * End-to-end verification of the Policy-Driven DER Workflow model:
 * session-bound device enforcement on unified /api/tracker, implicit
 * advancement & handover creation without custom headers, and supervisor
 * approval gating before Central DHIS2 upload.
 */
class WorkflowPolicyAndHandoverTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-30T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void implicitAdvancerAdvancesTrackerVisitAndCreatesHandoverForNextStage() throws Exception {
        final CaptureWorkflowService workflows = mock(CaptureWorkflowService.class);
        final CaptureWorkflowContributionRepository contribs = mock(CaptureWorkflowContributionRepository.class);
        final WorkflowPolicyRepository policyRepo = mock(WorkflowPolicyRepository.class);
        final WorkflowQueueStream queueStream = mock(WorkflowQueueStream.class);
        final WorkflowInboxStream inboxStream = mock(WorkflowInboxStream.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);

        final UUID wfId = UUID.randomUUID();
        final UUID runId = UUID.randomUUID();
        final UUID step1Id = UUID.randomUUID();
        final UUID step2Id = UUID.randomUUID();
        final UUID triageDev = UUID.randomUUID();
        final UUID labDev = UUID.randomUUID();
        final UUID actor = UUID.randomUUID();

        final CaptureWorkflowStep step1 = new CaptureWorkflowStep(
                step1Id, wfId, 0, "Triage", CaptureWorkflowStep.OwnerRole.OPERATOR,
                triageDev, CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                CaptureWorkflowStep.SectionKind.PROGRAM_STAGE, "STG_TRIAGE1");
        final CaptureWorkflowStep step2 = new CaptureWorkflowStep(
                step2Id, wfId, 1, "Lab Investigation", CaptureWorkflowStep.OwnerRole.OPERATOR,
                labDev, CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                CaptureWorkflowStep.SectionKind.PROGRAM_STAGE, "STG_LAB0001");
        final CaptureWorkflow wf = new CaptureWorkflow(
                wfId, "OPD Clinical Flow", CaptureWorkflow.BindingKind.PROGRAM, "PROG_OPD001",
                true, 1, FIXED.instant(), FIXED.instant(), actor,
                List.of(step1, step2),
                List.of(new CaptureWorkflowDependency(step2Id, step1Id,
                        CaptureWorkflowDependency.Kind.COMPLETES_BEFORE)),
                false, null);

        when(workflows.resolveForProgramStage("STG_TRIAGE1")).thenReturn(Optional.empty());
        when(workflows.resolveForProgram("PROG_OPD001")).thenReturn(Optional.of(wf));
        when(workflows.startRun(wfId, "ENRL_000001", actor)).thenReturn(
                new CaptureWorkflowRun(runId, wfId, 1, "ENRL_000001", null,
                        CaptureWorkflowRun.State.OPEN, FIXED.instant(), FIXED.instant(), actor));
        when(contribs.findByRun(runId)).thenReturn(List.of());
        when(policyRepo.findPolicy(wfId, false)).thenReturn(
                new WorkflowPolicyRepository.WorkflowPolicy(
                        wfId, WorkflowPolicyRepository.EnforcementMode.ADVISORY,
                        WorkflowPolicyRepository.SyncPolicy.IMMEDIATE, "capture", false));

        final JsonNode trackerPayload = MAPPER.readTree("""
                {
                  "trackedEntities": [{
                    "trackedEntity": "TEI_PAT0001",
                    "orgUnit": "OU_FAC_0001",
                    "enrollments": [{
                      "enrollment": "ENRL_000001",
                      "program": "PROG_OPD001",
                      "events": [{
                        "event": "EV_TRIAGE_1",
                        "programStage": "STG_TRIAGE1",
                        "orgUnit": "OU_FAC_0001"
                      }]
                    }]
                  }]
                }
                """);

        final ImplicitWorkflowAdvancer advancer = new ImplicitWorkflowAdvancer(
                workflows, contribs, policyRepo, queueStream, inboxStream, jdbc, FIXED);
        final ImplicitWorkflowAdvancer.AdvanceOutcome out = advancer.onCommittedWrite(
                "/api/tracker", trackerPayload, actor, triageDev);

        assertThat(out.workflowId()).isEqualTo(wfId);
        assertThat(out.runId()).isEqualTo(runId);
        assertThat(out.stepsRecorded()).isEqualTo(1);
        assertThat(out.handoversCreated()).isEqualTo(1);
        assertThat(out.runCompleted()).isFalse();

        final org.mockito.ArgumentCaptor<WorkflowPolicyRepository.HandoverEntry> cap =
                org.mockito.ArgumentCaptor.forClass(WorkflowPolicyRepository.HandoverEntry.class);
        verify(policyRepo).upsertHandover(cap.capture());
        final WorkflowPolicyRepository.HandoverEntry h = cap.getValue();
        assertThat(h.toDeviceId()).isEqualTo(labDev);
        assertThat(h.stepName()).isEqualTo("Lab Investigation");
        assertThat(h.dataDomain()).isEqualTo("TRACKER");
        assertThat(h.deepLinkUrl()).contains("/apps/capture?host=dhis2")
                .contains("enrollmentId=ENRL_000001")
                .contains("stageId=STG_LAB0001");
        verify(queueStream).notifyChange("workflow.handover.ready");
        verify(inboxStream).notifyUpdate("workflow.handover.ready");
    }

    @Test
    void interceptorGuardsUnifiedTrackerUsingSessionDeviceAndHonorsOpenPolicy() throws Exception {
        final CaptureWorkflowService workflows = mock(CaptureWorkflowService.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final WorkflowPolicyRepository policyRepo = mock(WorkflowPolicyRepository.class);

        final UUID wfId = UUID.randomUUID();
        final UUID stepId = UUID.randomUUID();
        final UUID allowedDev = UUID.randomUUID();
        final UUID otherDev = UUID.randomUUID();
        final CaptureWorkflow wf = new CaptureWorkflow(
                wfId, "HIV Flow", CaptureWorkflow.BindingKind.PROGRAM, "PROG_HIV001",
                true, 1, FIXED.instant(), FIXED.instant(), UUID.randomUUID(),
                List.of(new CaptureWorkflowStep(stepId, wfId, 0, "Intake",
                        CaptureWorkflowStep.OwnerRole.OPERATOR, allowedDev,
                        CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                        CaptureWorkflowStep.SectionKind.PROGRAM_STAGE, "STG_INT0001")),
                List.of(), false, null);

        when(workflows.resolveForProgramStage("STG_INT0001")).thenReturn(Optional.empty());
        when(workflows.resolveForProgram("PROG_HIV001")).thenReturn(Optional.of(wf));
        when(policyRepo.findPolicy(wfId, false)).thenReturn(
                new WorkflowPolicyRepository.WorkflowPolicy(
                        wfId, WorkflowPolicyRepository.EnforcementMode.STRICT,
                        WorkflowPolicyRepository.SyncPolicy.IMMEDIATE, null, false));

        final DeviceOwnerEnforcementInterceptor interceptor =
                new DeviceOwnerEnforcementInterceptor(workflows, audit, MAPPER, FIXED);
        interceptor.setPolicyRepo(policyRepo);

        final byte[] body = """
                {"events":[{"program":"PROG_HIV001","programStage":"STG_INT0001"}]}
                """.getBytes();

        // 1. Wrong session-resolved device is rejected with 403
        final MockHttpServletRequest deniedReq = new MockHttpServletRequest("POST", "/api/tracker");
        deniedReq.setContent(body);
        deniedReq.setAttribute(SessionDeviceBindingFilter.RESOLVED_DEVICE_ATTR, otherDev);
        final MockHttpServletResponse deniedResp = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(deniedReq, deniedResp, new Object())).isFalse();
        assertThat(deniedResp.getStatus()).isEqualTo(403);

        // 2. Matching session-resolved device is allowed
        final MockHttpServletRequest okReq = new MockHttpServletRequest("POST", "/api/tracker");
        okReq.setContent(body);
        okReq.setAttribute(SessionDeviceBindingFilter.RESOLVED_DEVICE_ATTR, allowedDev);
        final MockHttpServletResponse okResp = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(okReq, okResp, new Object())).isTrue();

        // 3. OPEN enforcement mode admits any device (handover-only policy)
        when(policyRepo.findPolicy(wfId, false)).thenReturn(
                new WorkflowPolicyRepository.WorkflowPolicy(
                        wfId, WorkflowPolicyRepository.EnforcementMode.OPEN,
                        WorkflowPolicyRepository.SyncPolicy.IMMEDIATE, null, false));
        final MockHttpServletRequest openReq = new MockHttpServletRequest("POST", "/api/tracker");
        openReq.setContent(body);
        openReq.setAttribute(SessionDeviceBindingFilter.RESOLVED_DEVICE_ATTR, otherDev);
        assertThat(interceptor.preHandle(openReq, new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void handoverControllerEnforcesSupervisorRoleOnApprovalAndReleasesJournal() {
        final WorkflowPolicyRepository policyRepo = mock(WorkflowPolicyRepository.class);
        final CaptureWorkflowService workflows = mock(CaptureWorkflowService.class);
        final WorkflowInboxStream inbox = mock(WorkflowInboxStream.class);
        final WorkflowQueueStream queue = mock(WorkflowQueueStream.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final WorkflowHandoverController ctrl = new WorkflowHandoverController(
                policyRepo, workflows, inbox, queue, jdbc);

        final UUID runId = UUID.randomUUID();
        final EdgeUserPrincipal operator = mockPrincipal(Set.of(EdgeRole.OPERATOR));
        final ResponseEntity<?> forbidden = ctrl.approveRun(operator, runId);
        assertThat(forbidden.getStatusCode().value()).isEqualTo(403);

        final EdgeUserPrincipal supervisor = mockPrincipal(Set.of(EdgeRole.REVIEWER));
        when(jdbc.update(any(String.class), eq(runId))).thenReturn(1);
        when(policyRepo.releaseHeldJournalEntries(runId)).thenReturn(3);
        final ResponseEntity<?> approved = ctrl.approveRun(supervisor, runId);
        assertThat(approved.getStatusCode().value()).isEqualTo(200);
        verify(policyRepo).releaseHeldJournalEntries(runId);
    }

    @Test
    void handoverControllerReturnsDomainCountsAndFiltersByDomain() {
        final WorkflowPolicyRepository policyRepo = mock(WorkflowPolicyRepository.class);
        final CaptureWorkflowService workflows = mock(CaptureWorkflowService.class);
        final WorkflowInboxStream inbox = mock(WorkflowInboxStream.class);
        final WorkflowQueueStream queue = mock(WorkflowQueueStream.class);
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final WorkflowHandoverController ctrl = new WorkflowHandoverController(
                policyRepo, workflows, inbox, queue, jdbc);

        final UUID devId = UUID.randomUUID();
        final EdgeUserPrincipal operator = mockPrincipal(Set.of(EdgeRole.OPERATOR));
        final WorkflowPolicyRepository.HandoverEntry agg = new WorkflowPolicyRepository.HandoverEntry(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                0, "District Entry", "Monthly HMIS", "HMIS-202612", "HMIS-202612",
                "AGGREGATE", "data-entry", "/apps/data-entry?dataSetId=DS1",
                UUID.randomUUID(), null, devId, "OPERATOR", "LAN", "PENDING",
                null, FIXED.instant(), FIXED.instant());
        final WorkflowPolicyRepository.HandoverEntry evt = new WorkflowPolicyRepository.HandoverEntry(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "Lab Result", "Malaria Rapid Test", "EVT-101", "EVT-101",
                "EVENT", "capture", "/apps/capture?host=dhis2&programId=PR1",
                UUID.randomUUID(), null, devId, "OPERATOR", "P2P", "DELIVERED",
                null, FIXED.instant(), FIXED.instant());

        when(policyRepo.findIncoming(eq(devId), any(), eq(false), eq(null), eq(50)))
                .thenReturn(List.of(agg, evt));

        final MockHttpServletRequest req = new MockHttpServletRequest("GET", "/edge-api/v1/handovers/incoming");
        req.setAttribute(SessionDeviceBindingFilter.RESOLVED_DEVICE_ATTR, devId);
        final ResponseEntity<java.util.Map<String, Object>> resp = ctrl.incoming(operator, req, null, null, 50);

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().get("count")).isEqualTo(2);
        @SuppressWarnings("unchecked")
        final java.util.Map<String, Integer> counts =
                (java.util.Map<String, Integer>) resp.getBody().get("countsByDomain");
        assertThat(counts).containsEntry("AGGREGATE", 1).containsEntry("EVENT", 1).containsEntry("TRACKER", 0);
    }

    private static EdgeUserPrincipal mockPrincipal(final Set<EdgeRole> roles) {
        final EdgeUserPrincipal p = mock(EdgeUserPrincipal.class);
        final EdgeUser u = mock(EdgeUser.class);
        when(u.roles()).thenReturn(roles);
        when(p.user()).thenReturn(u);
        when(p.userId()).thenReturn(UUID.randomUUID());
        return p;
    }
}
