package org.der.android.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.data.network.ChangePasswordRequestDto
import org.der.android.core.data.network.DerApi
import timber.log.Timber
import javax.inject.Inject

/**
 * Backs [ChangePasswordScreen]. Posts to `/api/account/password`
 * (DHIS2-compat) and returns a one-shot `done` flag the screen
 * uses to navigate back on success.
 */
@HiltViewModel
class ChangePasswordViewModel @Inject constructor(
    private val api: DerApi,
) : ViewModel() {

    data class UiState(
        val oldPassword: String = "",
        val newPassword: String = "",
        val confirm: String = "",
        val submitting: Boolean = false,
        val error: String? = null,
        val done: Boolean = false,
    ) {
        val canSubmit: Boolean
            get() = !submitting
                && oldPassword.isNotBlank()
                && newPassword.isNotBlank()
                && newPassword == confirm
                && newPassword.length >= MIN_LENGTH
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun onOld(v: String) = _state.update { it.copy(oldPassword = v, error = null) }
    fun onNew(v: String) = _state.update { it.copy(newPassword = v, error = null) }
    fun onConfirm(v: String) = _state.update { it.copy(confirm = v, error = null) }

    fun submit() {
        val s = _state.value
        if (!s.canSubmit) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            runCatching {
                api.changePassword(
                    ChangePasswordRequestDto(
                        oldPassword = s.oldPassword,
                        newPassword = s.newPassword,
                    ),
                )
            }.onSuccess { resp ->
                when {
                    resp.isSuccessful -> _state.update { it.copy(submitting = false, done = true) }
                    resp.code() == 401 -> _state.update {
                        it.copy(submitting = false, error = "Current password is incorrect.")
                    }
                    resp.code() == 400 -> _state.update {
                        it.copy(submitting = false,
                            error = "New password doesn't meet policy requirements.")
                    }
                    else -> _state.update {
                        it.copy(submitting = false, error = "HTTP ${resp.code()}")
                    }
                }
            }.onFailure { ex ->
                Timber.w(ex, "changePassword threw")
                _state.update {
                    it.copy(submitting = false, error = ex.message ?: "Network error")
                }
            }
        }
    }

    companion object {
        const val MIN_LENGTH = 8
    }
}
