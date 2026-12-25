package org.der.android.ui.peers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.der.android.core.auth.EnrolmentRepository
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.domain.EnrolmentStatus
import org.der.android.core.p2p.PeerMesh
import javax.inject.Inject

/**
 * Peers list, merged from three sources so the operator sees the
 * full picture instead of just "who's on mDNS right now":
 *
 *   1. **Server-registered devices** -- `/edge-api/v1/devices`.
 *      Every handheld + browser that has enrolled against this DER
 *      edge. Shows the admin-side APPROVED/PENDING/REVOKED status.
 *   2. **LAN-visible peers** -- Android handhelds advertising via
 *      `_der._tcp.` mDNS. Browsers can't advertise, so they only
 *      appear via source (1).
 *   3. **Active WebRTC sessions** -- peers with an open DPP/1 data
 *      channel through the mesh.
 *
 * The screen renders each row with chips showing which of the
 * three signals apply. Rows are keyed by deviceId; the user's own
 * device is filtered out.
 */
@HiltViewModel
class PeersViewModel @Inject constructor(
    private val mesh: PeerMesh,
    private val enrolment: EnrolmentRepository,
    private val identity: DeviceIdentity,
) : ViewModel() {

    data class PeerRow(
        val deviceId: String,
        val displayName: String?,
        val status: EnrolmentStatus,
        /** Visible on the LAN via mDNS. */
        val lanVisible: Boolean,
        /** Active DPP/1 session via the mesh. */
        val sessionActive: Boolean,
        /** Registered on the server (shown even if offline). */
        val registered: Boolean,
    )

    data class UiState(
        val peers: List<PeerRow> = emptyList(),
        val refreshing: Boolean = false,
        val error: String? = null,
    )

    private val serverDevices = MutableStateFlow<List<org.der.android.core.domain.EdgeDevice>>(emptyList())
    private val _ui = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _ui

    private val mergedPeers: StateFlow<List<PeerRow>> =
        combine(mesh.peers, serverDevices) { meshPeers, devices ->
            val selfId = identity.deviceId().toString()
            val byId = mutableMapOf<String, PeerRow>()
            // Start with server-registered devices (every APPROVED
            // / PENDING device the edge has heard from, including
            // web browsers that can't do mDNS).
            for (d in devices) {
                if (d.deviceId == selfId) continue
                byId[d.deviceId] = PeerRow(
                    deviceId = d.deviceId,
                    displayName = d.displayName?.takeIf { it.isNotBlank() },
                    status = d.status,
                    lanVisible = false,
                    sessionActive = false,
                    registered = true,
                )
            }
            // Fold in mesh observations -- LAN visibility + active
            // session chips. Adds entries for mDNS-discovered peers
            // that haven't shown up in the server catalogue yet.
            for (p in meshPeers) {
                val key = p.deviceId
                if (key == selfId) continue
                val existing = byId[key]
                byId[key] = (existing ?: PeerRow(
                    deviceId = key,
                    displayName = p.displayName,
                    status = EnrolmentStatus.UNKNOWN,
                    lanVisible = false,
                    sessionActive = false,
                    registered = false,
                )).copy(
                    displayName = existing?.displayName ?: p.displayName,
                    lanVisible = true,
                    sessionActive = p.reachable,
                )
            }
            byId.values.sortedWith(
                compareByDescending<PeerRow> { it.sessionActive }
                    .thenByDescending { it.lanVisible }
                    .thenBy { it.displayName ?: it.deviceId },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch { mesh.start() }
        viewModelScope.launch {
            mergedPeers.collect { rows ->
                _ui.value = _ui.value.copy(peers = rows)
            }
        }
        refresh()
    }

    fun refresh() {
        _ui.value = _ui.value.copy(refreshing = true, error = null)
        viewModelScope.launch {
            runCatching { enrolment.listDevices() }
                .onSuccess {
                    serverDevices.value = it
                    _ui.value = _ui.value.copy(refreshing = false)
                }
                .onFailure { ex ->
                    _ui.value = _ui.value.copy(
                        refreshing = false,
                        error = ex.message ?: "Can't load registered devices.",
                    )
                }
        }
    }
}
