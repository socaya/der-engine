package org.der.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.der.android.core.auth.BootstrapStateProvider
import javax.inject.Inject

/**
 * Thin ViewModel over [BootstrapStateProvider]. The gate decision
 * -- environment -> enrolment -> session -> unlock -- lives in the
 * singleton provider so the runtime wiring ([RuntimeBootstrap])
 * sees the same signal the UI does.
 */
@HiltViewModel
class SessionGateViewModel @Inject constructor(
    private val bootstrap: BootstrapStateProvider,
) : ViewModel() {

    val stage: StateFlow<BootstrapStateProvider.Stage> = bootstrap.stage

    fun markUnlocked() = bootstrap.markUnlocked()

    fun recheckEnrolment() = bootstrap.recheckEnrolment()

    fun signOut() {
        viewModelScope.launch { bootstrap.signOut() }
    }

    fun rebindEnvironment() {
        viewModelScope.launch { bootstrap.rebindEnvironment() }
    }
}
