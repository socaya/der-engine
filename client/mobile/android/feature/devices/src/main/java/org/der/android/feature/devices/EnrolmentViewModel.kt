package org.der.android.feature.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.der.android.core.auth.EnrolmentRepository
import org.der.android.core.auth.SessionRepository
import org.der.android.core.data.network.ServerUrlRepository
import org.der.android.core.domain.DeviceEnrolment
import org.der.android.core.domain.EnrolmentStatus
import javax.inject.Inject

/**
 * Drives the "Waiting for admin approval" screen. The screen is
 * reached after sign-in when the server reports the device is not
 * approved; it polls the device row every few seconds and transitions
 * to Home once the admin approves (or back to SignIn if the device
 * is blocked or the operator chooses to sign out).
 *
 * Also exposes the resolved **server host** + **signed-in username**
 * so the pending-approval card can render "Connected" + "Authenticated"
 * chips -- it's useful for the operator to see at a glance that the
 * network + auth bits are fine and the only thing missing is the
 * admin pressing Approve.
 */
@HiltViewModel
class EnrolmentViewModel @Inject constructor(
    private val enrolmentRepository: EnrolmentRepository,
    private val sessionRepository: SessionRepository,
    private val serverUrl: ServerUrlRepository,
) : ViewModel() {

    data class UiState(
        val enrolment: DeviceEnrolment? = null,
        val checking: Boolean = true,
        /** Hostname (+ port, if non-default) of the DER server this
         *  handheld is currently bound to. Rendered in the
         *  "Connected" chip on the pending-approval card. */
        val serverHost: String = "",
        /** Display name or username of the signed-in operator.
         *  Rendered in the "Signed in" chip. */
        val username: String = "",
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        startPolling()
        observeShellState()
    }

    fun refresh() {
        _state.update { it.copy(checking = true) }
        viewModelScope.launch {
            val now = enrolmentRepository.refreshStatus()
            _state.update { it.copy(enrolment = now, checking = false) }
        }
    }

    fun signOut(onSignedOut: () -> Unit) {
        viewModelScope.launch {
            sessionRepository.signOut()
            onSignedOut()
        }
    }

    private fun startPolling() {
        viewModelScope.launch {
            val terminal = enrolmentRepository.awaitApproval()
            _state.update { it.copy(enrolment = terminal, checking = false) }
        }
    }

    private fun observeShellState() {
        viewModelScope.launch {
            serverUrl.url.collect { raw ->
                _state.update { it.copy(serverHost = extractHost(raw)) }
            }
        }
        viewModelScope.launch {
            sessionRepository.session.collect { sess ->
                _state.update {
                    it.copy(username = sess?.displayName ?: sess?.username.orEmpty())
                }
            }
        }
    }

    private fun extractHost(raw: String): String {
        val parsed = raw.toHttpUrlOrNull() ?: return raw
        val port = parsed.port
        val isDefault = (parsed.scheme == "https" && port == 443)
            || (parsed.scheme == "http" && port == 80)
        return if (isDefault) parsed.host else "${parsed.host}:$port"
    }

    val isApproved: Boolean get() =
        _state.value.enrolment?.status == EnrolmentStatus.APPROVED
}
