package org.der.android.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.data.network.ActivityEntryDto
import org.der.android.core.data.network.DerApi
import org.der.android.core.domain.CapturePending
import org.der.android.core.sync.AggregateDrainScheduler
import org.der.android.core.sync.AggregateRepository
import timber.log.Timber
import javax.inject.Inject

/**
 * Three-tab visibility surface over the local capture journal +
 * the DER server's audit feed. Mirrors the web client's
 * OfflineQueue + SubmittedReview + RecentWork screens in one
 * screen with tabs.
 */
@HiltViewModel
class SyncViewModel @Inject constructor(
    private val repository: AggregateRepository,
    private val drain: AggregateDrainScheduler,
    private val api: DerApi,
) : ViewModel() {

    /** Full recent local-journal stream (PENDING + SENT + FAILED).
     *  The tabs filter this client-side; keeping one subscription
     *  avoids multiple DAO flows. */
    private val allLocal: StateFlow<List<CapturePending>> =
        repository.observePending()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pending: StateFlow<List<CapturePending>> = allLocal
        .map { rows -> rows.filter { statusOf(it) == "PENDING" || statusOf(it) == "FAILED" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val submitted: StateFlow<List<CapturePending>> = allLocal
        .map { rows -> rows.filter { statusOf(it) == "SENT" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    data class ActivityState(
        val entries: List<ActivityEntryDto> = emptyList(),
        val loading: Boolean = true,
        val error: String? = null,
    )

    private val _activity = MutableStateFlow(ActivityState())
    val activity: StateFlow<ActivityState> = _activity.asStateFlow()

    init {
        refreshActivity()
    }

    fun drainNow() {
        drain.scheduleDrain()
    }

    fun retry(id: Long) {
        viewModelScope.launch { repository.retry(id) }
    }

    fun discard(id: Long) {
        viewModelScope.launch { repository.discard(id) }
    }

    fun refreshActivity() {
        _activity.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { api.getRecentActivity(limit = 50) }
                .onSuccess { resp ->
                    val body = resp.body()
                    if (resp.isSuccessful && body != null) {
                        _activity.update {
                            it.copy(entries = body.entries, loading = false, error = null)
                        }
                    } else {
                        _activity.update {
                            it.copy(loading = false, error = "HTTP ${resp.code()}")
                        }
                    }
                }
                .onFailure { ex ->
                    Timber.w(ex, "getRecentActivity failed")
                    _activity.update {
                        it.copy(loading = false, error = ex.message ?: "Can't reach the DER edge")
                    }
                }
        }
    }

    /** Capture-journal rows store their status as a trailing
     *  " · PENDING" / " · SENT" / " · FAILED" suffix in [summary].
     *  Extracting it here keeps the UI layer status-agnostic. */
    private fun statusOf(row: CapturePending): String =
        row.summary.substringAfterLast(" · ", missingDelimiterValue = "PENDING")
}
