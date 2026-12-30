package ug.ac.mak.der.workflow;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.SecurityAuditRepository;

/**
 * ADR-0023. Rejects workflow-bound writes from devices that do not
 * own any step in the applicable workflow. Runs after
 * {@code OrgUnitScopeInterceptor} so the 403 is only emitted when the
 * org-unit check already passed.
 *
 * <p>Fail-open on lookup errors (ADR-0023 D-DOE-4) — "capture is
 * always available" from ADR-0004 trumps strict enforcement.</p>
 */
@Component
@ConditionalOnBean(CaptureWorkflowService.class)
public class DeviceOwnerEnforcementInterceptor implements HandlerInterceptor {

    private static final Logger LOG =
            LoggerFactory.getLogger(DeviceOwnerEnforcementInterceptor.class);
    static final String DEVICE_HEADER = "X-DER-Device-Id";

    private final CaptureWorkflowService workflows;
    private final SecurityAuditRepository audit;
    private final ObjectMapper mapper;
    private final Clock clock;
    private WorkflowPolicyRepository policyRepo;

    public DeviceOwnerEnforcementInterceptor(final CaptureWorkflowService workflows,
                                              final SecurityAuditRepository audit,
                                              final ObjectMapper mapper,
                                              final Clock clock) {
        this.workflows = Objects.requireNonNull(workflows, "workflows");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPolicyRepo(final WorkflowPolicyRepository policyRepo) {
        this.policyRepo = policyRepo;
    }

    @Override
    public boolean preHandle(final HttpServletRequest request,
                              final HttpServletResponse response,
                              final Object handler) throws IOException {
        final String method = request.getMethod();
        if (!"POST".equals(method) && !"PUT".equals(method) && !"PATCH".equals(method)) {
            return true;
        }
        if (!shouldGuard(request.getRequestURI())) {
            return true;
        }
        final Optional<CaptureWorkflow> workflow = resolveWorkflow(request);
        if (workflow.isEmpty()) {
            return true;
        }
        final CaptureWorkflow w = workflow.get();
        if (policyRepo != null) {
            final WorkflowPolicyRepository.WorkflowPolicy policy =
                    policyRepo.findPolicy(w.workflowId(), w.requiresApproval());
            if (policy.enforcementMode() == WorkflowPolicyRepository.EnforcementMode.OPEN) {
                return true;
            }
        }
        final boolean anyDeviceOwned = w.steps().stream()
                .anyMatch(s -> s.ownerDeviceId() != null);
        if (!anyDeviceOwned) {
            return true;
        }
        final Object resolvedAttr = request.getAttribute(SessionDeviceBindingFilter.RESOLVED_DEVICE_ATTR);
        final String rawHeader = resolvedAttr instanceof UUID u
                ? u.toString() : request.getHeader(DEVICE_HEADER);
        if (rawHeader == null || rawHeader.isBlank()) {
            return reject(response, w, request, "MISSING_DEVICE_HEADER",
                    "capture-workflow " + w.workflowId()
                            + " requires an X-DER-Device-Id header");
        }
        final UUID device;
        try {
            device = UUID.fromString(rawHeader.trim());
        } catch (IllegalArgumentException ex) {
            return reject(response, w, request, "DEVICE_OWNER_MISMATCH",
                    "X-DER-Device-Id is not a valid UUID");
        }
        final boolean owns = w.steps().stream()
                .map(CaptureWorkflowStep::ownerDeviceId)
                .anyMatch(id -> id != null && id.equals(device));
        if (!owns) {
            return reject(response, w, request, "DEVICE_OWNER_MISMATCH",
                    "device " + device
                            + " does not own any step in workflow " + w.workflowId());
        }
        return true;
    }

    static boolean shouldGuard(final String path) {
        if (path == null) {
            return false;
        }
        return path.equals("/api/dataValueSets")
                || path.equals("/api/tracker")
                || path.equals("/api/events")
                || path.startsWith("/api/events/")
                || path.equals("/api/tracker/events")
                || path.startsWith("/api/tracker/events/")
                || path.equals("/api/tracker/enrollments");
    }

    private Optional<CaptureWorkflow> resolveWorkflow(final HttpServletRequest request) {
        final JsonNode root;
        try {
            root = mapper.readTree(request.getReader());
        } catch (IOException ex) {
            LOG.debug("could not read request body: {}", ex.getMessage());
            return Optional.empty();
        }
        if (root == null || root.isMissingNode()) {
            return Optional.empty();
        }
        try {
            // Program-stage shadows program; program shadows dataSet (D-WIX-3).
            final String programStage = firstText(root, "programStage");
            if (programStage != null) {
                final Optional<CaptureWorkflow> ps = workflows.resolveForProgramStage(programStage);
                if (ps.isPresent()) {
                    return ps;
                }
            }
            final String program = firstText(root, "program");
            if (program != null) {
                final Optional<CaptureWorkflow> p = workflows.resolveForProgram(program);
                if (p.isPresent()) {
                    return p;
                }
            }
            final String dataSet = textOrNull(root, "dataSet");
            if (dataSet != null) {
                return workflows.resolveForDataSet(dataSet);
            }
            return Optional.empty();
        } catch (RuntimeException ex) {
            LOG.warn("workflow lookup failed; failing open (ADR-0023 D-DOE-4): {}",
                    ex.getMessage());
            return Optional.empty();
        }
    }

    /** Finds a field at top-level or inside DHIS2 /api/tracker nested arrays. */
    private static String firstText(final JsonNode root, final String field) {
        final String top = textOrNull(root, field);
        if (top != null) {
            return top;
        }
        for (final String arrKey : java.util.List.of("events", "enrollments", "trackedEntities")) {
            final JsonNode arr = root.get(arrKey);
            if (arr != null && arr.isArray()) {
                for (final JsonNode item : arr) {
                    final String hit = firstText(item, field);
                    if (hit != null) {
                        return hit;
                    }
                }
            }
        }
        return null;
    }

    private static String textOrNull(final JsonNode root, final String field) {
        final JsonNode node = root.get(field);
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private boolean reject(final HttpServletResponse response, final CaptureWorkflow w,
                             final HttpServletRequest request, final String code,
                             final String message) throws IOException {
        try {
            audit.append(new AuditEvent(
                    code,
                    AuditEvent.Outcome.DENIED,
                    null, null,
                    request.getRemoteAddr(),
                    request.getHeader("User-Agent"),
                    Map.of("workflowId", w.workflowId().toString(),
                            "dataSetId", w.boundMetadataId())),
                    Instant.now(clock));
        } catch (RuntimeException ex) {
            LOG.warn("audit append failed for {}: {}", code, ex.getMessage());
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        body.put("workflowId", w.workflowId().toString());
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(mapper.writeValueAsString(body));
        return false;
    }
}
