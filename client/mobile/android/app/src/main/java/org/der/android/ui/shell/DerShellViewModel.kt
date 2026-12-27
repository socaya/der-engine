package org.der.android.ui.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.der.android.core.auth.BootstrapStateProvider
import org.der.android.core.auth.OperatorScopeRepository
import org.der.android.core.auth.SessionRepository
import org.der.android.core.data.journal.CaptureJournalDao
import org.der.android.core.data.journal.CaptureJournalEntity
import org.der.android.core.data.network.ServerUrlRepository
import org.der.android.core.domain.Session
import org.der.android.core.sync.EdgeHealthProbe
import javax.inject.Inject

/**
 * Backing state for [DerShell] — exposes the bound server host, bound
 * facility name, authenticated session, live edge reachability, and
 * pending offline capture count so the shell top bar always reflects
 * live operational state.
 */
@HiltViewModel
class DerShellViewModel @Inject constructor(
    private val bootstrap: BootstrapStateProvider,
    private val probe: EdgeHealthProbe,
    serverUrl: ServerUrlRepository,
    session: SessionRepository,
    operatorScope: OperatorScopeRepository,
    journalDao: CaptureJournalDao,
) : ViewModel() {

    data class State(
        val serverHost: String = "",
        val facilityName: String? = null,
        val session: Session? = null,
        val online: Boolean = true,
        val pendingCount: Int = 0,
    )

    val state: StateFlow<State> = combine(
        serverUrl.url,
        session.session,
        operatorScope.scope,
        probe.state,
        journalDao.observeCountByStatus(CaptureJournalEntity.STATUS_PENDING),
    ) { url, sess, scope, health, pending ->
        // Treat the initial not-yet-probed state (lastProbeAt == 0L)
        // optimistically as online so the bar does not flash Offline
        // for 100ms on cold start before the first probe returns.
        val isOnline = if (health.lastProbeAt == 0L) true else health.reachable
        State(
            serverHost = extractHost(url),
            facilityName = scope?.capture?.firstOrNull()?.displayName?.takeIf { it.isNotBlank() },
            session = sess,
            online = isOnline,
            pendingCount = pending,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, State())

    init {
        probe.attach()
    }

    override fun onCleared() {
        probe.detach()
    }

    fun signOut() {
        viewModelScope.launch { bootstrap.signOut() }
    }

    private fun extractHost(raw: String): String {
        val parsed = raw.toHttpUrlOrNull() ?: return raw
        val port = parsed.port
        val isDefault = (parsed.scheme == "https" && port == 443)
            || (parsed.scheme == "http" && port == 80)
        return if (isDefault) parsed.host else "${parsed.host}:$port"
    }
}
