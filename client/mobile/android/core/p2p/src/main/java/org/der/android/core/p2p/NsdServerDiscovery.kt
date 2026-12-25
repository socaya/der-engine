package org.der.android.core.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * mDNS discovery of **DER servers** on the local LAN. Complements
 * [NsdPeerDiscovery] (which looks for peer devices).
 *
 * The DER edge Spring service advertises four records via JmDNS
 * (`server/.../MdnsResponder.java`):
 *
 *   - `_der._tcp.local.`     service name `der`, **HTTPS** port
 *   - `_derapi._tcp.local.`  service name `der`, **HTTPS** port
 *   - `_derhttp._tcp.local.` service name `der`, **HTTP**  port (added PR-E)
 *   - `_http._tcp.local.`    service name `der`, HTTP port (generic)
 *
 * This class scans **both** `_der._tcp.` and `_derhttp._tcp.` so a
 * single discovered server surfaces both an HTTP and an HTTPS URL
 * variant. The environment picker defaults to the HTTP one in the
 * alpha channel because self-signed certs make HTTPS fail on most
 * handhelds without extra trust config.
 *
 * Peers register under `_der._tcp.` with names prefixed
 * `der-<deviceId-short>`, so the server filter rejects anything
 * starting with `der-`.
 */
@Singleton
class NsdServerDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    data class DiscoveredServer(
        /** mDNS service name (typically the admin's configured
         *  `der.mdns.hostname`, e.g. "der" or "clinic-north"). */
        val name: String,
        /** Resolved numeric IP from the latest mDNS lookup. */
        val host: String,
        /** HTTPS port picked up from `_der._tcp.`, if seen. */
        val httpsPort: Int?,
        /** HTTP port picked up from `_derhttp._tcp.`, if seen. */
        val httpPort: Int?,
    ) {
        /** HTTP URL built from the mDNS hostname. Safer than
         *  HTTPS because it bypasses the self-signed-cert wall on
         *  dev edges; preferred as the default in the alpha. */
        fun httpHostUrl(): String? = httpPort?.let {
            "http://${sanitizeNameForUrl(name)}.local:$it"
        }

        /** HTTP URL built from the raw IP. The most reliable
         *  option on handhelds whose DNS resolver can't reach
         *  `.local` names (default Android pre-12). */
        fun httpIpUrl(): String? = httpPort?.let { "http://$host:$it" }

        /** HTTPS URL built from the mDNS hostname. Only works when
         *  the operator has installed the edge's TLS cert on the
         *  handheld AND `.local` resolution is available. */
        fun httpsHostUrl(): String? = httpsPort?.let {
            "https://${sanitizeNameForUrl(name)}.local:$it"
        }

        /** HTTPS URL built from the raw IP. Same cert caveat. */
        fun httpsIpUrl(): String? = httpsPort?.let { "https://$host:$it" }

        /** Primary URL for the "Use this server" button. Prefers
         *  HTTP-over-hostname; falls back to HTTP-over-IP if the
         *  hostname was dirty / absent, then HTTPS in the same
         *  order. Guaranteed non-null when at least one port is
         *  known. */
        fun primaryUrl(): String? =
            httpHostUrl() ?: httpIpUrl() ?: httpsHostUrl() ?: httpsIpUrl()

        companion object {
            /**
             * Strip URL-hostile characters that JmDNS can leak into
             * a service name after a probe collision (e.g.
             * `"der (2)"` -> `"der-2"`). A handheld building
             * `https://der (2).local:8443` would blow up at URL
             * parse time.
             *
             * Not a general-purpose sanitizer; just enough to keep
             * the URL legal.
             */
            fun sanitizeNameForUrl(raw: String): String {
                val stripped = raw
                    .replace(Regex("\\s*\\(([0-9]+)\\)"), "-$1")  // " (2)" -> "-2"
                    .replace(' ', '-')
                    .replace(Regex("[^A-Za-z0-9\\-_.]"), "")
                return stripped.ifBlank { "der" }
            }
        }
    }

    private val _servers = MutableStateFlow<Map<String, DiscoveredServer>>(emptyMap())
    val servers: Flow<Set<DiscoveredServer>> =
        _servers.asStateFlow().map { it.values.toSet() }

    private val manager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }
    private val discoveryListeners = mutableMapOf<String, NsdManager.DiscoveryListener>()
    private var running = false

    fun start() {
        if (running) return
        val m = manager ?: run {
            Timber.w("NsdManager unavailable; server discovery disabled")
            return
        }
        running = true
        // Scan both DER service types in parallel so handhelds with
        // only HTTP reachability still populate the picker, and
        // handhelds that trust the TLS cert still see the HTTPS
        // option.
        discover(m, SERVICE_TYPE_HTTPS, isHttpsRecord = true)
        discover(m, SERVICE_TYPE_HTTP, isHttpsRecord = false)
    }

    fun stop() {
        if (!running) return
        running = false
        discoveryListeners.forEach { (_, listener) ->
            runCatching { manager?.stopServiceDiscovery(listener) }
        }
        discoveryListeners.clear()
        _servers.value = emptyMap()
    }

    private fun discover(m: NsdManager, serviceType: String, isHttpsRecord: Boolean) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) { }
            override fun onServiceFound(info: NsdServiceInfo) {
                // Peer-filter still applies: anyone registering
                // `der-*` on `_der._tcp.` is a handheld, not a
                // server. Only relevant for the HTTPS listener;
                // `_derhttp._tcp.` has no peer collisions by design.
                if (isHttpsRecord && info.serviceName.startsWith(PEER_NAME_PREFIX)) {
                    return
                }
                @Suppress("DEPRECATION")
                m.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        mergeDiscovery(
                            name = resolved.serviceName,
                            host = host,
                            port = resolved.port,
                            isHttpsRecord = isHttpsRecord,
                        )
                    }
                    override fun onResolveFailed(
                        info: NsdServiceInfo, errorCode: Int,
                    ) {
                        Timber.w("server resolve failed code=%d name=%s type=%s",
                            errorCode, info.serviceName, serviceType)
                    }
                })
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _servers.value = _servers.value - keyFor(info.serviceName, info.host?.hostAddress ?: "")
            }
            override fun onDiscoveryStopped(serviceType: String) { }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Timber.w("server discovery start failed code=%d type=%s",
                    errorCode, serviceType)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { }
        }
        discoveryListeners[serviceType] = listener
        runCatching {
            m.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { Timber.w(it, "server discoverServices threw type=%s", serviceType) }
    }

    /** Merge the `_der._tcp.` (HTTPS) and `_derhttp._tcp.` (HTTP)
     *  resolutions for the same host into one [DiscoveredServer]
     *  record. The picker surfaces both URL variants. */
    private fun mergeDiscovery(
        name: String, host: String, port: Int, isHttpsRecord: Boolean,
    ) {
        val key = keyFor(name, host)
        val existing = _servers.value[key]
        val updated = (existing ?: DiscoveredServer(name, host, httpsPort = null, httpPort = null)).run {
            if (isHttpsRecord) copy(httpsPort = port) else copy(httpPort = port)
        }
        _servers.value = _servers.value + (key to updated)
    }

    private fun keyFor(name: String, host: String): String = "$name@$host"

    companion object {
        /** Peer advertisements use this prefix; server discovery
         *  rejects anything matching it so a handheld peer doesn't
         *  land in the server picker. Must match the format in
         *  [NsdPeerDiscovery.register]. */
        const val PEER_NAME_PREFIX = "der-"

        /** DER HTTPS service type. Matches [NsdPeerDiscovery.SERVICE_TYPE]
         *  so both share the mDNS cache; peer filter disambiguates. */
        const val SERVICE_TYPE_HTTPS = "_der._tcp."

        /** DER HTTP service type; added PR-E so handhelds that
         *  can't do TLS still have a discovery path. */
        const val SERVICE_TYPE_HTTP = "_derhttp._tcp."
    }
}
