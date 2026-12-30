package ug.ac.mak.der.workflow;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Policy-driven workflow transport filter that provides two foundational guarantees
 * for stock DHIS2 apps (Capture, Data Entry, eRegisters, MU HIV Tracker) without
 * modifying any DHIS2 app:
 *
 * <ol>
 *   <li><b>Session-bound device identity</b>: when the DER Client shell or SDK
 *       sends {@code X-DER-Device-Id}, the device UUID is persisted onto
 *       {@code der.edge_session.device_id}. Subsequent requests from DHIS2 iframe
 *       apps (which omit {@code X-DER-Device-Id}) automatically inherit the
 *       verified session device identity.</li>
 *   <li><b>Repeatable-read JSON body caching</b> on DHIS2 write paths
 *       ({@code /api/tracker}, {@code /api/events}, {@code /api/dataValueSets},
 *       {@code /api/tracker/events}, {@code /api/tracker/enrollments}) so
 *       {@link DeviceOwnerEnforcementInterceptor} and {@link ImplicitWorkflowAdvancer}
 *       can inspect payloads cleanly without exhausting the request stream for
 *       downstream controllers.</li>
 * </ol>
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 50)
public class SessionDeviceBindingFilter extends OncePerRequestFilter {

    public static final String DEVICE_HEADER = "X-DER-Device-Id";
    public static final String RESOLVED_DEVICE_ATTR = "der.resolvedDeviceId";

    private final ObjectProvider<WorkflowPolicyRepository> policyRepoProvider;
    private final ConcurrentHashMap<UUID, UUID> sessionDeviceCache = new ConcurrentHashMap<>();

    public SessionDeviceBindingFilter(
            final ObjectProvider<WorkflowPolicyRepository> policyRepoProvider) {
        this.policyRepoProvider = policyRepoProvider;
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest request,
                                    final HttpServletResponse response,
                                    final FilterChain chain)
            throws ServletException, IOException {
        final UUID resolvedDevice = resolveAndBindDevice(request);
        if (resolvedDevice != null) {
            request.setAttribute(RESOLVED_DEVICE_ATTR, resolvedDevice);
        }

        final boolean needsBodyCache = isWorkflowGuardedWrite(request.getMethod(), request.getRequestURI());
        final boolean needsHeaderInject = resolvedDevice != null
                && (request.getHeader(DEVICE_HEADER) == null || request.getHeader(DEVICE_HEADER).isBlank());

        if (!needsBodyCache && !needsHeaderInject) {
            chain.doFilter(request, response);
            return;
        }
        final byte[] cachedBody = needsBodyCache ? request.getInputStream().readAllBytes() : null;
        chain.doFilter(new EnrichedWorkflowRequest(request, cachedBody, resolvedDevice), response);
    }

    private UUID resolveAndBindDevice(final HttpServletRequest request) {
        final UUID headerDevice = parseUuid(request.getHeader(DEVICE_HEADER));
        final Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        final UUID sessionId = (auth instanceof EdgeUserPrincipal principal
                && principal.session() != null)
                ? principal.session().sessionId() : null;

        if (headerDevice != null) {
            if (sessionId != null) {
                final UUID prev = sessionDeviceCache.put(sessionId, headerDevice);
                if (!headerDevice.equals(prev)) {
                    final WorkflowPolicyRepository repo = policyRepoProvider == null
                            ? null : policyRepoProvider.getIfAvailable();
                    if (repo != null) {
                        repo.bindSessionDevice(sessionId, headerDevice);
                    }
                }
            }
            return headerDevice;
        }
        if (sessionId == null) {
            return null;
        }
        final UUID cached = sessionDeviceCache.get(sessionId);
        if (cached != null) {
            return cached;
        }
        final WorkflowPolicyRepository repo = policyRepoProvider == null
                ? null : policyRepoProvider.getIfAvailable();
        if (repo == null) {
            return null;
        }
        final UUID fromDb = repo.findSessionDevice(sessionId).orElse(null);
        if (fromDb != null) {
            sessionDeviceCache.put(sessionId, fromDb);
        }
        return fromDb;
    }

    static boolean isWorkflowGuardedWrite(final String method, final String uri) {
        if (uri == null || method == null) {
            return false;
        }
        if (!"POST".equalsIgnoreCase(method) && !"PUT".equalsIgnoreCase(method)
                && !"PATCH".equalsIgnoreCase(method)) {
            return false;
        }
        return uri.equals("/api/tracker")
                || uri.equals("/api/events")
                || uri.startsWith("/api/events/")
                || uri.equals("/api/tracker/events")
                || uri.startsWith("/api/tracker/events/")
                || uri.equals("/api/tracker/enrollments")
                || uri.equals("/api/dataValueSets");
    }

    private static UUID parseUuid(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (final IllegalArgumentException ex) {
            return null;
        }
    }

    private static final class EnrichedWorkflowRequest extends HttpServletRequestWrapper {

        private final byte[] body;
        private final String deviceHeader;

        EnrichedWorkflowRequest(final HttpServletRequest req,
                                final byte[] body,
                                final UUID resolvedDevice) {
            super(req);
            this.body = body;
            this.deviceHeader = resolvedDevice == null ? null : resolvedDevice.toString();
        }

        @Override
        public String getHeader(final String name) {
            if (DEVICE_HEADER.equalsIgnoreCase(name)) {
                final String orig = super.getHeader(name);
                return (orig != null && !orig.isBlank()) ? orig : deviceHeader;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(final String name) {
            if (DEVICE_HEADER.equalsIgnoreCase(name) && deviceHeader != null) {
                final String orig = super.getHeader(name);
                if (orig == null || orig.isBlank()) {
                    return Collections.enumeration(java.util.List.of(deviceHeader));
                }
            }
            return super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            if (deviceHeader == null) {
                return super.getHeaderNames();
            }
            final Set<String> names = new LinkedHashSet<>();
            final Enumeration<String> base = super.getHeaderNames();
            while (base != null && base.hasMoreElements()) {
                names.add(base.nextElement());
            }
            names.add(DEVICE_HEADER);
            return Collections.enumeration(names);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (body == null) {
                return super.getInputStream();
            }
            final ByteArrayInputStream bais = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(final ReadListener readListener) { }

                @Override
                public int read() {
                    return bais.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (body == null) {
                return super.getReader();
            }
            return new BufferedReader(new InputStreamReader(
                    new ByteArrayInputStream(body), StandardCharsets.UTF_8));
        }
    }
}
