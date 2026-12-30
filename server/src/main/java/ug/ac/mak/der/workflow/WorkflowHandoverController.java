package ug.ac.mak.der.workflow;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Policy-driven Client Handover Queue API ({@code /edge-api/v1/handovers}).
 *
 * <p>Powers the DER Client topbar Handover Drawer and {@code /handovers} screen:
 * surfaces incoming handovers addressed to the caller's device/role with one-click
 * deep-links into the real capture app (DHIS2 Capture, Data Entry, eRegisters,
 * MU HIV Tracker, DER Capture), tracks outgoing handovers (LAN + P2P), and
 * exposes supervisor approval/rejection gates before Central DHIS2 sync.</p>
 */
@RestController
@RequestMapping(path = "/edge-api/v1/handovers", produces = MediaType.APPLICATION_JSON_VALUE)
public class WorkflowHandoverController {

    private final WorkflowPolicyRepository policyRepo;
    private final CaptureWorkflowService workflows;
    private final WorkflowInboxStream inboxStream;
    private final WorkflowQueueStream queueStream;
    private final JdbcTemplate jdbc;

    public WorkflowHandoverController(
            final WorkflowPolicyRepository policyRepo,
            final CaptureWorkflowService workflows,
            final WorkflowInboxStream inboxStream,
            final WorkflowQueueStream queueStream,
            final JdbcTemplate jdbc) {
        this.policyRepo = Objects.requireNonNull(policyRepo, "policyRepo");
        this.workflows = Objects.requireNonNull(workflows, "workflows");
        this.inboxStream = inboxStream;
        this.queueStream = queueStream;
        this.jdbc = jdbc;
    }

    @GetMapping("/incoming")
    public ResponseEntity<Map<String, Object>> incoming(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestParam(name = "deviceId", required = false) final UUID explicitDeviceId,
            @RequestParam(name = "domain", required = false) final String domain,
            @RequestParam(name = "limit", defaultValue = "50") final int limit) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final UUID deviceId = resolveDeviceId(request, explicitDeviceId);
        final Set<String> roles = principalRoles(principal);
        final boolean isAdmin = principal.user().roles().contains(EdgeRole.ADMIN);
        final List<WorkflowPolicyRepository.HandoverEntry> rows =
                policyRepo.findIncoming(deviceId, roles, isAdmin, domain, limit);
        final Map<String, Integer> byDomain = new LinkedHashMap<>();
        byDomain.put("AGGREGATE", 0);
        byDomain.put("EVENT", 0);
        byDomain.put("TRACKER", 0);
        for (final WorkflowPolicyRepository.HandoverEntry r : rows) {
            byDomain.merge(WorkflowPolicyRepository.normalizeDomain(r.dataDomain()), 1, Integer::sum);
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("count", rows.size());
        body.put("domain", WorkflowPolicyRepository.parseOptionalDomain(domain));
        body.put("countsByDomain", byDomain);
        body.put("deviceId", deviceId == null ? null : deviceId.toString());
        body.put("items", rows.stream().map(WorkflowHandoverController::toMap).toList());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/tracking")
    public ResponseEntity<Map<String, Object>> tracking(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestParam(name = "deviceId", required = false) final UUID explicitDeviceId,
            @RequestParam(name = "domain", required = false) final String domain,
            @RequestParam(name = "limit", defaultValue = "50") final int limit) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final UUID deviceId = resolveDeviceId(request, explicitDeviceId);
        final List<WorkflowPolicyRepository.HandoverEntry> rows =
                policyRepo.findTracking(principal.userId(), deviceId, domain, limit);
        return ResponseEntity.ok(Map.of(
                "count", rows.size(),
                "items", rows.stream().map(WorkflowHandoverController::toMap).toList()));
    }

    @GetMapping("/approvals")
    public ResponseEntity<Map<String, Object>> approvals(
            final Authentication auth,
            @RequestParam(name = "limit", defaultValue = "50") final int limit) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final boolean canApprove = principal.user().roles().contains(EdgeRole.ADMIN)
                || principal.user().roles().contains(EdgeRole.REVIEWER);
        if (!canApprove) {
            return ResponseEntity.ok(Map.of("canApprove", false, "count", 0, "items", List.of()));
        }
        final List<Map<String, Object>> items = policyRepo.findPendingApprovals(limit);
        return ResponseEntity.ok(Map.of(
                "canApprove", true,
                "count", items.size(),
                "items", items));
    }

    @PostMapping("/{handoverId}/open")
    public ResponseEntity<Map<String, Object>> markOpened(
            final Authentication auth,
            @PathVariable("handoverId") final UUID handoverId) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int updated = policyRepo.markHandoverStatus(handoverId, "OPENED", null);
        if (updated == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("handoverId", handoverId.toString(), "status", "OPENED"));
    }

    public record ManualHandoverRequest(
            UUID workflowId,
            UUID runId,
            UUID stepId,
            String businessKey,
            String subjectLabel,
            String dataDomain,
            String targetAppKey,
            String deepLinkUrl,
            UUID toDeviceId,
            String toRole,
            String transport,
            String note) { }

    /** Explicit manual handover or P2P-received handover registration. */
    @PostMapping(path = { "/manual", "/p2p-receive" }, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createManualOrP2p(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestBody final ManualHandoverRequest body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (body == null || body.workflowId() == null || body.businessKey() == null
                || body.businessKey().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "HANDOVER_INVALID",
                    "message", "workflowId and businessKey are required"));
        }
        final CaptureWorkflow wf = workflows.get(body.workflowId()).orElse(null);
        if (wf == null) {
            return ResponseEntity.notFound().build();
        }
        final CaptureWorkflowRun run = body.runId() != null
                ? new CaptureWorkflowRun(body.runId(), wf.workflowId(), wf.version(),
                        body.businessKey(), null, CaptureWorkflowRun.State.OPEN,
                        Instant.now(), Instant.now(), principal.userId())
                : workflows.startRun(wf.workflowId(), body.businessKey(), principal.userId());
        final CaptureWorkflowStep step = body.stepId() != null
                ? wf.steps().stream().filter(s -> s.stepId().equals(body.stepId())).findFirst()
                        .orElse(wf.steps().isEmpty() ? null : wf.steps().get(0))
                : (wf.steps().isEmpty() ? null : wf.steps().get(0));
        if (step == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "NO_STEPS", "message", "workflow has no steps"));
        }
        final String transport = normalizeTransport(body.transport(), request.getRequestURI());
        final String targetApp = body.targetAppKey() != null && !body.targetAppKey().isBlank()
                ? body.targetAppKey().trim()
                : ImplicitWorkflowAdvancer.resolveTargetAppKey(
                        wf, policyRepo.findPolicy(wf.workflowId(), wf.requiresApproval()));
        final String deepLink = body.deepLinkUrl() != null && !body.deepLinkUrl().isBlank()
                ? body.deepLinkUrl().trim()
                : "/apps/" + targetApp;
        final Instant now = Instant.now();
        final UUID id = UUID.randomUUID();
        final String domain = body.dataDomain() != null && !body.dataDomain().isBlank()
                ? WorkflowPolicyRepository.normalizeDomain(body.dataDomain())
                : (wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_SET
                        || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_SET_SECTION
                        || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_ELEMENT
                        ? "AGGREGATE" : "TRACKER");
        policyRepo.upsertHandover(new WorkflowPolicyRepository.HandoverEntry(
                id, wf.workflowId(), run.runId(), step.stepId(), step.ordinal(),
                step.displayName(), wf.displayName(), body.businessKey(),
                body.subjectLabel() != null && !body.subjectLabel().isBlank()
                        ? body.subjectLabel().trim() : body.businessKey(),
                domain, targetApp, deepLink,
                principal.userId(), resolveDeviceId(request, null),
                body.toDeviceId() != null ? body.toDeviceId() : step.ownerDeviceId(),
                body.toRole() != null && !body.toRole().isBlank()
                        ? body.toRole().trim().toUpperCase(Locale.ROOT)
                        : step.ownerRole().name(),
                transport,
                "P2P".equals(transport) ? "DELIVERED" : "PENDING",
                body.note(), now, now));
        notifyStreams("handover." + transport.toLowerCase(Locale.ROOT));
        return ResponseEntity.status(201).body(Map.of(
                "handoverId", id.toString(),
                "runId", run.runId().toString(),
                "transport", transport,
                "status", "P2P".equals(transport) ? "DELIVERED" : "PENDING"));
    }

    @PostMapping("/runs/{runId}/approve")
    public ResponseEntity<Map<String, Object>> approveRun(
            final Authentication auth,
            @PathVariable("runId") final UUID runId) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)
                && !principal.user().roles().contains(EdgeRole.REVIEWER)) {
            return ResponseEntity.status(403).body(Map.of(
                    "code", "FORBIDDEN", "message", "Reviewer or Admin role required to approve"));
        }
        final int updated = jdbc.update(
                "UPDATE der.capture_workflow_run SET state = 'COMPLETED', updated_at = now() "
                        + "WHERE run_id = ?", runId);
        if (updated == 0) {
            return ResponseEntity.notFound().build();
        }
        final int released = policyRepo.releaseHeldJournalEntries(runId);
        notifyStreams("workflow.run.approved");
        return ResponseEntity.ok(Map.of(
                "runId", runId.toString(),
                "state", "COMPLETED",
                "releasedJournalEntries", released));
    }

    @PostMapping("/runs/{runId}/reject")
    public ResponseEntity<Map<String, Object>> rejectRun(
            final Authentication auth,
            @PathVariable("runId") final UUID runId,
            @RequestBody(required = false) final Map<String, String> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!principal.user().roles().contains(EdgeRole.ADMIN)
                && !principal.user().roles().contains(EdgeRole.REVIEWER)) {
            return ResponseEntity.status(403).body(Map.of(
                    "code", "FORBIDDEN", "message", "Reviewer or Admin role required to reject"));
        }
        final String reason = body == null ? null : body.get("reason");
        final int updated = jdbc.update(
                "UPDATE der.capture_workflow_run SET state = 'OPEN', updated_at = now() "
                        + "WHERE run_id = ?", runId);
        if (updated == 0) {
            return ResponseEntity.notFound().build();
        }
        jdbc.update(
                "UPDATE der.workflow_handover SET status = 'PENDING', note = COALESCE(?, note), "
                        + "updated_at = now() WHERE run_id = ?",
                reason != null ? reason : "Returned for correction", runId);
        notifyStreams("workflow.run.rejected");
        return ResponseEntity.ok(Map.of(
                "runId", runId.toString(),
                "state", "OPEN",
                "reason", reason == null ? "" : reason));
    }

    private void notifyStreams(final String cause) {
        if (inboxStream != null) {
            inboxStream.notifyUpdate(cause);
        }
        if (queueStream != null) {
            queueStream.notifyChange(cause);
        }
    }

    private static UUID resolveDeviceId(final HttpServletRequest request, final UUID explicit) {
        if (explicit != null) {
            return explicit;
        }
        final Object attr = request.getAttribute(SessionDeviceBindingFilter.RESOLVED_DEVICE_ATTR);
        if (attr instanceof UUID u) {
            return u;
        }
        final String raw = request.getHeader(SessionDeviceBindingFilter.DEVICE_HEADER);
        if (raw != null && !raw.isBlank()) {
            try {
                return UUID.fromString(raw.trim());
            } catch (final IllegalArgumentException ignored) { }
        }
        return null;
    }

    private static Set<String> principalRoles(final EdgeUserPrincipal principal) {
        return principal.user().roles().stream()
                .map(r -> switch (r) {
                    case ADMIN -> "ADMIN";
                    case REVIEWER -> "REVIEWER";
                    default -> "OPERATOR";
                })
                .collect(Collectors.toSet());
    }

    private static String normalizeTransport(final String raw, final String uri) {
        if (raw != null && !raw.isBlank()) {
            final String u = raw.trim().toUpperCase(Locale.ROOT);
            if ("LAN".equals(u) || "P2P".equals(u) || "OFFLINE_QUEUE".equals(u)) {
                return u;
            }
        }
        return uri != null && uri.endsWith("/p2p-receive") ? "P2P" : "LAN";
    }

    private static Map<String, Object> toMap(final WorkflowPolicyRepository.HandoverEntry e) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("handoverId", e.handoverId().toString());
        m.put("workflowId", e.workflowId().toString());
        m.put("runId", e.runId().toString());
        m.put("stepId", e.stepId().toString());
        m.put("stepOrdinal", e.stepOrdinal());
        m.put("stepName", e.stepName());
        m.put("workflowName", e.workflowName());
        m.put("businessKey", e.businessKey());
        m.put("subjectLabel", e.subjectLabel());
        m.put("dataDomain", WorkflowPolicyRepository.normalizeDomain(e.dataDomain()));
        m.put("targetAppKey", e.targetAppKey());
        m.put("deepLinkUrl", e.deepLinkUrl());
        m.put("fromUserId", e.fromUserId() == null ? null : e.fromUserId().toString());
        m.put("fromDeviceId", e.fromDeviceId() == null ? null : e.fromDeviceId().toString());
        m.put("toDeviceId", e.toDeviceId() == null ? null : e.toDeviceId().toString());
        m.put("toRole", e.toRole());
        m.put("transport", e.transport());
        m.put("status", e.status());
        m.put("note", e.note());
        m.put("createdAt", e.createdAt() == null ? null : e.createdAt().toString());
        m.put("updatedAt", e.updatedAt() == null ? null : e.updatedAt().toString());
        return m;
    }
}
