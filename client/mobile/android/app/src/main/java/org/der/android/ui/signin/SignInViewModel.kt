package org.der.android.ui.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.der.android.core.auth.SessionRepository
import org.der.android.core.data.network.ServerUrlRepository
import org.der.android.core.domain.SignInResult
import javax.inject.Inject

/**
 * UI state machine for the sign-in screen. Delegates credential exchange
 * to [SessionRepository] and surfaces the bound DER server host so the
 * operator always knows which edge they are authenticating against.
 */
@HiltViewModel
class SignInViewModel @Inject constructor(
    private val sessionRepository: SessionRepository,
    serverUrlRepository: ServerUrlRepository,
) : ViewModel() {

    data class UiState(
        val serverHost: String = "",
        val username: String = "",
        val password: String = "",
        val revealed: Boolean = false,
        val submitting: Boolean = false,
        val error: String? = null,
        val signedIn: Boolean = false,
        val deviceNotApproved: Boolean = false,
    ) {
        val canSubmit: Boolean
            get() = !submitting && username.isNotBlank() && password.isNotBlank()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            serverUrlRepository.url.collectLatest { raw ->
                _state.update { it.copy(serverHost = extractHost(raw)) }
            }
        }
    }

    fun onUsername(v: String) = _state.update { it.copy(username = v, error = null) }
    fun onPassword(v: String) = _state.update { it.copy(password = v, error = null) }
    fun toggleReveal() = _state.update { it.copy(revealed = !it.revealed) }

    fun submit() {
        val s = _state.value
        if (!s.canSubmit) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            val result = sessionRepository.signIn(s.username.trim(), s.password)
            _state.update {
                when (result) {
                    is SignInResult.Success ->
                        it.copy(submitting = false, signedIn = true)
                    is SignInResult.DeviceNotApproved ->
                        it.copy(submitting = false, deviceNotApproved = true)
                    SignInResult.InvalidCredentials ->
                        it.copy(submitting = false, error = "Username or password is incorrect.")
                    is SignInResult.ServerUnreachable ->
                        it.copy(
                            submitting = false,
                            error = "Can’t reach this DER edge. Check Wi-Fi and server URL.",
                        )
                    is SignInResult.Unknown ->
                        it.copy(submitting = false, error = "Sign-in failed: ${result.reason}")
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
}
