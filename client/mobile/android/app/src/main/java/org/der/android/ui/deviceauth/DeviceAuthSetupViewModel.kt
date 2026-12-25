package org.der.android.ui.deviceauth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.auth.DeviceAuthRepository
import javax.inject.Inject

/**
 * Backs [DeviceAuthSetupScreen]. Guides the operator through
 * picking one of biometric / PIN / biometric-with-PIN-fallback,
 * stores the choice in [DeviceAuthRepository], and signals the
 * bootstrap gate to advance.
 */
@HiltViewModel
class DeviceAuthSetupViewModel @Inject constructor(
    private val deviceAuth: DeviceAuthRepository,
) : ViewModel() {

    data class UiState(
        val pin: String = "",
        val pinConfirm: String = "",
        val step: Step = Step.Picker,
        val error: String? = null,
        val saving: Boolean = false,
        val done: Boolean = false,
    ) {
        enum class Step { Picker, EnterPin, ConfirmPin }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun chooseBiometricOnly() {
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            deviceAuth.enableBiometricOnly()
            _state.update { it.copy(saving = false, done = true) }
        }
    }

    fun startPinEntry(fallbackForBiometric: Boolean = false) {
        pendingFallback = fallbackForBiometric
        _state.update {
            it.copy(step = UiState.Step.EnterPin, pin = "", pinConfirm = "", error = null)
        }
    }

    fun onPinDigit(digit: Char) {
        if (digit !in '0'..'9') return
        _state.update { current ->
            when (current.step) {
                UiState.Step.EnterPin -> {
                    if (current.pin.length >= PIN_LENGTH) current
                    else current.copy(pin = current.pin + digit, error = null)
                }
                UiState.Step.ConfirmPin -> {
                    if (current.pinConfirm.length >= PIN_LENGTH) current
                    else current.copy(pinConfirm = current.pinConfirm + digit, error = null)
                }
                UiState.Step.Picker -> current
            }
        }
    }

    fun onPinBackspace() {
        _state.update { current ->
            when (current.step) {
                UiState.Step.EnterPin -> current.copy(pin = current.pin.dropLast(1))
                UiState.Step.ConfirmPin ->
                    current.copy(pinConfirm = current.pinConfirm.dropLast(1))
                UiState.Step.Picker -> current
            }
        }
    }

    fun submitPinStep() {
        val current = _state.value
        when (current.step) {
            UiState.Step.EnterPin -> {
                if (current.pin.length != PIN_LENGTH) {
                    _state.update { it.copy(error = "PIN must be $PIN_LENGTH digits") }
                    return
                }
                _state.update { it.copy(step = UiState.Step.ConfirmPin, error = null) }
            }
            UiState.Step.ConfirmPin -> {
                if (current.pinConfirm != current.pin) {
                    _state.update {
                        it.copy(
                            pinConfirm = "",
                            error = "The two PINs do not match. Try again.",
                        )
                    }
                    return
                }
                persistPin(current.pin)
            }
            UiState.Step.Picker -> Unit
        }
    }

    private fun persistPin(pin: String) {
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            runCatching {
                deviceAuth.enablePin(pin, fallbackForBiometric = pendingFallback)
            }.onSuccess {
                _state.update { it.copy(saving = false, done = true) }
            }.onFailure { ex ->
                _state.update {
                    it.copy(
                        saving = false,
                        error = ex.message ?: "Could not save PIN",
                    )
                }
            }
        }
    }

    fun backToPicker() {
        pendingFallback = false
        _state.update {
            UiState(step = UiState.Step.Picker)
        }
    }

    private var pendingFallback: Boolean = false

    companion object {
        const val PIN_LENGTH = 6
    }
}
