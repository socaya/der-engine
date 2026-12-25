package org.der.android.ui.ops

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.data.network.DerApi
import org.der.android.core.data.network.Dhis2CompatibilityDto
import org.der.android.core.data.network.Dhis2PingDto
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class Dhis2StatusViewModel @Inject constructor(
    private val api: DerApi,
) : ViewModel() {

    data class UiState(
        val ping: Dhis2PingDto? = null,
        val compat: Dhis2CompatibilityDto? = null,
        val refreshing: Boolean = true,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        _state.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            val pingResult = runCatching { api.getDhis2Ping() }
            val compatResult = runCatching { api.getDhis2Compatibility() }
            val ping = pingResult.getOrNull()?.body()
            val compat = compatResult.getOrNull()?.body()
            val err = listOfNotNull(
                pingResult.exceptionOrNull()?.let { "ping: ${it.message}" },
                compatResult.exceptionOrNull()?.let { "compat: ${it.message}" },
            ).joinToString(" · ").ifBlank { null }
            if (err != null) Timber.w("DHIS2 status fetch had errors: %s", err)
            _state.update {
                it.copy(ping = ping, compat = compat, refreshing = false, error = err)
            }
        }
    }
}
