package org.der.android.ui.ops

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.auth.SessionRepository
import org.der.android.core.data.network.ActiveSessionDto
import org.der.android.core.data.network.DerApi
import org.der.android.core.domain.Session
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class SessionDetailsViewModel @Inject constructor(
    private val api: DerApi,
    private val sessionRepository: SessionRepository,
) : ViewModel() {

    data class UiState(
        val current: Session? = null,
        val others: List<ActiveSessionDto> = emptyList(),
        val refreshing: Boolean = true,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            sessionRepository.session.collect { sess ->
                _state.update { it.copy(current = sess) }
            }
        }
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            runCatching { api.listSessions() }
                .onSuccess { resp ->
                    val body = resp.body()
                    if (resp.isSuccessful && body != null) {
                        _state.update { it.copy(others = body, refreshing = false) }
                    } else {
                        _state.update {
                            it.copy(refreshing = false, error = "HTTP ${resp.code()}")
                        }
                    }
                }
                .onFailure { ex ->
                    Timber.w(ex, "listSessions failed")
                    _state.update {
                        it.copy(refreshing = false,
                            error = ex.message ?: "Can't load active sessions")
                    }
                }
        }
    }
}
