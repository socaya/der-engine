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
import org.der.android.core.auth.SessionRepository
import org.der.android.core.data.network.ServerUrlRepository
import org.der.android.core.domain.Session
import javax.inject.Inject

/**
 * Backing state for [DerShell] -- exposes the bound server's host
 * + the current session so every post-gate screen renders the same
 * "DER: der.local - ${user}" top bar without each caller having to
 * wire those two repositories separately.
 */
@HiltViewModel
class DerShellViewModel @Inject constructor(
    private val bootstrap: BootstrapStateProvider,
    serverUrl: ServerUrlRepository,
    session: SessionRepository,
) : ViewModel() {

    data class State(
        val serverHost: String = "",
        val session: Session? = null,
    )

    val state: StateFlow<State> = combine(
        serverUrl.url,
        session.session,
    ) { url, sess ->
        State(serverHost = extractHost(url), session = sess)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, State())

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
