package org.der.android.core.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * mDNS discovery of **DER servers** on the local LAN. Complements
 * [NsdPeerDiscovery] (which looks for peer devices).
 *
 * The DER edge Spring service advertises three records via JmDNS
 * (server/.../MdnsResponder.java):
 *   - `_der._tcp.local.`     service name `der`, HTTPS port
 *   - `_derapi._tcp.local.`  service name `der`, HTTPS port
 *   - `_http._tcp.local.`    service name `der`, HTTP port
 *
 * Peers register under the same `_der._tcp.` type but with names
 * prefixed `der-<deviceId-short>`, so the server is distinguished
 * from a peer by exact service-name match.
 *
 * The flow emits every server resolved on the local LAN so the
 * environment picker can show a short list to the operator.
 */
@Singleton
class NsdServerDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    data class DiscoveredServer(
        val name: String,
        val host: String,
        val port: Int,
    ) {
        /** Best-guess URL. Both `_der._tcp.` and `_derapi._tcp.`
         *  publish the HTTPS port, so we assume HTTPS unless the
         *  port matches a well-known HTTP fallback. */
        fun toUrl(): String {
            val scheme = if (port in HTTP_PORTS) "http" else "https"
            return "$scheme://$host:$port"
        }
    }

    private val _servers = MutableStateFlow<Set<DiscoveredServer>>(emptySet())
    val servers: Flow<Set<DiscoveredServer>> = _servers.asStateFlow()

    private val manager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var running = false

    fun start() {
        if (running) return
        val m = manager ?: run {
            Timber.w("NsdManager unavailable; server discovery disabled")
            return
        }
        running = true
        discover(m)
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { discoveryListener?.let { manager?.stopServiceDiscovery(it) } }
        discoveryListener = null
        _servers.value = emptySet()
    }

    private fun discover(m: NsdManager) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) { }
            override fun onServiceFound(info: NsdServiceInfo) {
                // Filter: the server's service name is exactly "der".
                // Peers register as "der-<shortId>" and are handled
                // by NsdPeerDiscovery.
                if (info.serviceName != SERVER_NAME) return
                @Suppress("DEPRECATION")
                m.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        val server = DiscoveredServer(
                            name = resolved.serviceName,
                            host = host,
                            port = resolved.port,
                        )
                        _servers.update { it + server }
                    }
                    override fun onResolveFailed(
                        info: NsdServiceInfo, errorCode: Int,
                    ) {
                        Timber.w("server resolve failed code=%d name=%s",
                            errorCode, info.serviceName)
                    }
                })
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _servers.update { current ->
                    current.filterNot { it.name == info.serviceName }.toSet()
                }
            }
            override fun onDiscoveryStopped(serviceType: String) { }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Timber.w("server discovery start failed code=%d", errorCode)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { }
        }
        discoveryListener = listener
        runCatching {
            m.discoverServices(NsdPeerDiscovery.SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { Timber.w(it, "server discoverServices threw") }
    }

    private fun MutableStateFlow<Set<DiscoveredServer>>.update(
        block: (Set<DiscoveredServer>) -> Set<DiscoveredServer>,
    ) {
        value = block(value)
    }

    companion object {
        /** JmDNS registers the server under this exact name. */
        const val SERVER_NAME = "der"

        /** Ports we treat as HTTP rather than HTTPS when building
         *  a URL from a discovered advertisement. */
        private val HTTP_PORTS = setOf(8085, 80, 8080)
    }
}
