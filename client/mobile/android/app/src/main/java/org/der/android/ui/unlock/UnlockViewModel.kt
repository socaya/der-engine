package org.der.android.ui.unlock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.auth.BootstrapStateProvider
import org.der.android.core.auth.DeviceAuthRepository
import javax.inject.Inject

/**
 * Drives the unlock screen's state. Owns the PIN entry buffer,
 * tracks "N attempts remaining" / lockout banner, and advances the
 * bootstrap gate ([BootstrapStateProvider.markUnlocked]) on a
 * successful biometric OR PIN attempt.
 */
@HiltViewModel
class UnlockViewModel @Inject constructor(
    private val deviceAuth: DeviceAuthRepository,
    private val bootstrap: BootstrapStateProvider,
) : ViewModel() {

    data class UiState(
        val pin: String = "",
        val attemptsRemaining: Int? = null,
        val lockedRemainingMs: Long = 0L,
        val error: String? = null,
        val unlocked: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        // Seed the state from the persisted lockout so a cold-start
        // after a lockout triggers shows the countdown immediately.
        viewModelScope.launch {
            val cfg = deviceAuth.current()
            _state.value = UiState(
                lockedRemainingMs = cfg.lockoutRemainingMs(),
            )
            tickLockoutCountdown()
        }
    }

    fun onPinDigit(digit: Char) {
        if (digit !in '0'..'9') return
        _state.update {
            if (it.pin.length >= PIN_LENGTH) it
            else it.copy(pin = it.pin + digit, error = null)
        }
    }

    fun onPinBackspace() {
        _state.update { it.copy(pin = it.pin.dropLast(1)) }
    }

    fun onPinSubmit() {
        val pin = _state.value.pin
        if (pin.length != PIN_LENGTH) return
        viewModelScope.launch {
            when (val result = deviceAuth.verifyPin(pin)) {
                DeviceAuthRepository.AttemptResult.Success -> {
                    bootstrap.markUnlocked()
                    _state.update {
                        it.copy(pin = "", error = null, unlocked = true)
                    }
                }
                is DeviceAuthRepository.AttemptResult.Wrong -> {
                    val suffix = if (result.attemptsRemaining == 1) "" else "s"
                    _state.update {
                        it.copy(
                            pin = "",
                            attemptsRemaining = result.attemptsRemaining,
                            error = "Wrong PIN. ${result.attemptsRemaining} " +
                                "attempt$suffix remaining.",
                        )
                    }
                }
                is DeviceAuthRepository.AttemptResult.LockedOut -> {
                    _state.update {
                        it.copy(
                            pin = "",
                            attemptsRemaining = null,
                            lockedRemainingMs = result.remainingMs,
                            error = null,
                        )
                    }
                    tickLockoutCountdown()
                }
                DeviceAuthRepository.AttemptResult.NotConfigured -> {
                    _state.update {
                        it.copy(error = "PIN not configured on this device.")
                    }
                }
            }
        }
    }

    fun onBiometricSuccess() {
        viewModelScope.launch {
            deviceAuth.onBiometricSuccess()
            bootstrap.markUnlocked()
            _state.update { it.copy(unlocked = true, error = null) }
        }
    }

    /** Re-reads the lockout from the repo every second so the UI's
     *  "Wait N minutes" copy counts down in real time. Stops once
     *  the lockout elapses. */
    private fun tickLockoutCountdown() {
        viewModelScope.launch {
            while (_state.value.lockedRemainingMs > 0L && !_state.value.unlocked) {
                delay(1_000L)
                val remaining = deviceAuth.current().lockoutRemainingMs()
                _state.update { it.copy(lockedRemainingMs = remaining) }
            }
        }
    }

    companion object {
        const val PIN_LENGTH = 6
    }
}
