package ug.ac.mak.der.network;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import javax.jmdns.JmDNS;
import javax.jmdns.ServiceInfo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** User-space mDNS responder — advertises the DER edge under four
 *  service types so Bonjour / Avahi / Android NSD clients can find
 *  it on the local LAN:
 *
 *  <ul>
 *   <li>{@code _der._tcp.local.}     (port {@code httpsPort}) — HTTPS admin+capture</li>
 *   <li>{@code _derapi._tcp.local.}  (port {@code httpsPort}) — HTTPS edge-api</li>
 *   <li>{@code _derhttp._tcp.local.} (port {@code httpPort})  — DER-specific HTTP
 *       record. Added PR-E because handheld clients with self-signed-cert-rejection
 *       (Android OkHttp, by default) need a HTTP fallback discovery path
 *       that isn't ambiguous with every other HTTP server on the LAN.</li>
 *   <li>{@code _http._tcp.local.}    (port {@code httpPort})  — generic HTTP
 *       record for Bonjour discovery.</li>
 *  </ul>
 *
 *  <p><b>Single-JmDNS-instance strategy</b>: PR-E switches from
 *  one-JmDNS-per-interface to a single JmDNS pinned to the primary
 *  non-loopback IPv4 interface. The old strategy produced a
 *  {@code "der (2)"} / {@code "der (3)"} naming collision because
 *  each JmDNS instance fought the others for the same
 *  {@code der.local} mDNS hostname — probes from instance #2 saw
 *  the claim from instance #1 and backed off with the suffix. The
 *  suffix leaked out to clients as a service name containing
 *  spaces + parens, which aren't valid URL characters.</p>
 *
 *  <p>Pilot Ubuntu edges use Avahi via the Linux agent instead;
 *  set {@code der.mdns.enabled=false} to disable this bean there
 *  so both responders don't fight.</p>
 */
@Component
@ConditionalOnProperty(prefix = "der.mdns", name = "enabled",
                       havingValue = "true", matchIfMissing = true)
public class MdnsResponder {

    private static final Logger LOG = LoggerFactory.getLogger(MdnsResponder.class);

    @Value("${der.mdns.hostname:der}")
    private String hostname;

    @Value("${der.https.port:8443}")
    private int httpsPort;

    @Value("${server.port:8085}")
    private int httpPort;

    private JmDNS instance;

    @PostConstruct
    public void start() {
        final InetAddress primary = pickPrimary();
        if (primary == null) {
            LOG.warn("mDNS responder found no usable IPv4 interface -- {}.local will not resolve",
                     hostname);
            return;
        }
        try {
            instance = JmDNS.create(primary, hostname);
            registerAll(instance);
            LOG.info("mDNS responder bound on {} as {}.local", primary.getHostAddress(), hostname);
        } catch (final Exception ex) {
            LOG.warn("mDNS bind failed on {}", primary, ex);
        }
    }

    @PreDestroy
    public void stop() {
        if (instance != null) {
            try {
                instance.close();
            } catch (final Exception ignored) {
                // best-effort shutdown
            }
            instance = null;
        }
    }

    private void registerAll(final JmDNS mdns) throws Exception {
        // The service *name* carries the configured hostname so
        // multiple DER edges on the same LAN surface with distinct
        // identities ("clinic-north", "clinic-south", ...). Clients
        // scanning `_der._tcp.` pick the service names up verbatim
        // and render them as the server's label in the environment
        // picker.
        mdns.registerService(ServiceInfo.create(
            "_der._tcp.local.", hostname, httpsPort,
            "DER HTTPS admin + capture"));
        mdns.registerService(ServiceInfo.create(
            "_derapi._tcp.local.", hostname, httpsPort,
            "DER edge-api"));
        mdns.registerService(ServiceInfo.create(
            "_derhttp._tcp.local.", hostname, httpPort,
            "DER HTTP (insecure fallback)"));
        mdns.registerService(ServiceInfo.create(
            "_http._tcp.local.", hostname, httpPort,
            "HTTP redirect to HTTPS"));
    }

    /**
     * Pick the primary non-loopback IPv4 address to bind JmDNS to.
     * Preference order: first non-loopback, non-link-local, non-
     * virtual interface. Falls back to loopback (127.0.0.1) if
     * nothing else is up -- keeps the responder working for
     * localhost-only dev scenarios.
     */
    private static InetAddress pickPrimary() {
        try {
            final Enumeration<NetworkInterface> ifaces =
                NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                final NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isVirtual() || ni.isLoopback()) {
                    continue;
                }
                final Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    final InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address
                            && !a.isLoopbackAddress()
                            && !a.isLinkLocalAddress()) {
                        return a;
                    }
                }
            }
        } catch (final Exception ex) {
            LOG.warn("could not enumerate network interfaces", ex);
        }
        try {
            return InetAddress.getByName("127.0.0.1");
        } catch (final Exception ignored) {
            return null;
        }
    }

}
