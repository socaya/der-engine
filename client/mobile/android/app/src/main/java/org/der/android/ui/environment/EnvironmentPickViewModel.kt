package org.der.android.ui.environment

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.data.network.ServerUrlRepository
import org.der.android.core.p2p.NsdServerDiscovery
import javax.inject.Inject

/**
 * Backs the first-run environment picker. Three ways a CHW binds
 * the handheld to a DER server, in priority order:
 *   1. Tap one of the DER servers auto-discovered on the local LAN
 *      (mDNS `_der._tcp.`, service name `der`).
 *   2. Scan the QR that the DER admin UI exposes under
 *      `/admin/devices/enrol-qr`.
 *   3. Type the URL manually (fallback for networks where mDNS
 *      traffic is firewalled, or when operator has only a printed
 *      URL).
 */
@HiltViewModel
class EnvironmentPickViewModel @Inject constructor(
    private val serverUrl: ServerUrlRepository,
    private val discovery: NsdServerDiscovery,
) : ViewModel() {

    data class UiState(
        val urlInput: String = "",
        val discovered: List<NsdServerDiscovery.DiscoveredServer> = emptyList(),
        val saving: Boolean = false,
        val bound: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        discovery.start()
        viewModelScope.launch {
            discovery.servers.collect { set ->
                _state.update { it.copy(discovered = set.sortedBy { s -> s.host }) }
            }
        }
    }

    fun onUrlInput(value: String) {
        _state.update { it.copy(urlInput = value, error = null) }
    }

    /** Fill the input with an HTTP-over-IP URL -- the "just works"
     *  default. Works on every Android regardless of mDNS support
     *  or TLS trust. */
    fun useDiscoveredHttpIp(server: NsdServerDiscovery.DiscoveredServer) {
        server.httpIpUrl()?.let { url ->
            _state.update { it.copy(urlInput = url, error = null) }
        }
    }

    /** Fill the input with HTTP-over-hostname. Needs `.local` DNS
     *  resolution on the handheld (Android 12+ + NSD integration). */
    fun useDiscoveredHttpHost(server: NsdServerDiscovery.DiscoveredServer) {
        server.httpHostUrl()?.let { url ->
            _state.update { it.copy(urlInput = url, error = null) }
        }
    }

    /** Fill the input with the HTTPS variant. Needs the operator
     *  to have installed the edge's TLS cert on the handheld. */
    fun useDiscoveredHttps(server: NsdServerDiscovery.DiscoveredServer) {
        val url = server.httpsIpUrl() ?: server.httpsHostUrl()
        url?.let { _state.update { it.copy(urlInput = url, error = null) } }
    }

    fun submit() {
        val raw = _state.value.urlInput.trim()
        if (raw.isEmpty()) {
            _state.update { it.copy(error = "Enter a DER server URL or pick one from the list.") }
            return
        }
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            when (val result = serverUrl.set(raw)) {
                is ServerUrlRepository.SetResult.Ok ->
                    _state.update { it.copy(saving = false, bound = true, urlInput = result.url) }
                is ServerUrlRepository.SetResult.Invalid ->
                    _state.update { it.copy(saving = false, error = result.reason) }
            }
        }
    }

    override fun onCleared() {
        discovery.stop()
        super.onCleared()
    }
}
