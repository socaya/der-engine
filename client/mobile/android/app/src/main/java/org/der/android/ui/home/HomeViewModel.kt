package org.der.android.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.der.android.core.auth.OperatorScopeRepository
import org.der.android.core.auth.SessionRepository
import org.der.android.core.data.journal.CaptureJournalDao
import org.der.android.core.data.journal.CaptureJournalEntity
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.HandoverItem
import org.der.android.core.domain.HandoverSnapshot
import org.der.android.core.domain.Session
import org.der.android.core.p2p.PeerMesh
import org.der.android.core.sync.EdgeHealthProbe
import org.der.android.core.sync.HandoverRepository
import javax.inject.Inject

/**
 * Backs the Home workspace hub. Combines the authenticated session,
 * expiry countdown, bound facility scope, live edge reachability,
 * local sync queue count, and connected P2P peers into clean reactive
 * streams so Home renders real situational awareness at a glance.
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val sessionRepository: SessionRepository,
    operatorScope: OperatorScopeRepository,
    journalDao: CaptureJournalDao,
    peerMesh: PeerMesh,
    private val healthProbe: EdgeHealthProbe,
    private val handoverRepository: HandoverRepository,
) : ViewModel() {

    val handovers: StateFlow<HandoverSnapshot> = handoverRepository.snapshot

    data class OperationalSummary(
        val facilityName: String? = null,
        val edgeOnline: Boolean = true,
        val pendingCount: Int = 0,
        val failedCount: Int = 0,
        val peerCount: Int = 0,
    )

    val session: StateFlow<Session?> = sessionRepository.session
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val summary: StateFlow<OperationalSummary> = combine(
        operatorScope.scope,
        healthProbe.state,
        journalDao.observeCountByStatus(CaptureJournalEntity.STATUS_PENDING),
        journalDao.observeCountByStatus(CaptureJournalEntity.STATUS_FAILED),
        peerMesh.peers,
    ) { scope, health, pending, failed, peers ->
        val online = if (health.lastProbeAt == 0L) true else health.reachable
        OperationalSummary(
            facilityName = scope?.capture?.firstOrNull()?.displayName?.takeIf { it.isNotBlank() },
            edgeOnline = online,
            pendingCount = pending,
            failedCount = failed,
            peerCount = peers.size,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OperationalSummary())

    private val tick = MutableStateFlow(0L)

    init {
        healthProbe.attach()
        viewModelScope.launch { handoverRepository.refresh() }
        viewModelScope.launch {
            while (true) {
                delay(30_000)
                tick.value = tick.value + 1
            }
        }
    }

    override fun onCleared() {
        healthProbe.detach()
    }

    val expiry: StateFlow<ExpiryState> = combine(session, tick) { s, _ ->
        if (s == null) ExpiryState.None
        else {
            val mins = s.minutesUntilExpiry()
            when {
                mins <= 0 -> ExpiryState.Expired
                mins <= WARN_THRESHOLD_MIN -> ExpiryState.ExpiringSoon(mins.toInt())
                else -> ExpiryState.Ok
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExpiryState.None)

    private val _renewing = MutableStateFlow(false)
    val renewing: StateFlow<Boolean> = _renewing.asStateFlow()

    fun onResume() {
        viewModelScope.launch {
            sessionRepository.refresh()
            handoverRepository.refresh()
        }
    }

    fun refreshHandovers() {
        viewModelScope.launch { handoverRepository.refresh() }
    }

    fun markHandoverOpened(item: HandoverItem) {
        viewModelScope.launch { handoverRepository.markOpened(item.handoverId) }
    }

    fun resolveRouteForHandover(item: HandoverItem): String {
        val uid = item.entityUid?.takeIf { it.isNotBlank() }
        return when (item.dataDomain) {
            DataDomain.AGGREGATE -> if (uid != null) "data-entry/$uid" else "data-entry"
            DataDomain.EVENT -> "capture"
            DataDomain.TRACKER -> "capture"
        }
    }

    fun keepSignedIn() {
        if (_renewing.value) return
        _renewing.value = true
        viewModelScope.launch {
            sessionRepository.refresh()
            _renewing.value = false
        }
    }

    fun signOut(onComplete: () -> Unit) {
        viewModelScope.launch {
            sessionRepository.signOut()
            onComplete()
        }
    }

    sealed interface ExpiryState {
        data object None : ExpiryState
        data object Ok : ExpiryState
        data class ExpiringSoon(val minutesLeft: Int) : ExpiryState
        data object Expired : ExpiryState
    }

    companion object { const val WARN_THRESHOLD_MIN = 10L }
}
