package org.der.android.feature.dataentry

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
import org.der.android.core.data.journal.CaptureJournalDao
import org.der.android.core.data.journal.CaptureJournalEntity
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.DataSetSummary
import org.der.android.core.domain.HandoverItem
import org.der.android.core.domain.HandoverSnapshot
import org.der.android.core.sync.AggregateRepository
import org.der.android.core.sync.HandoverRepository
import javax.inject.Inject

/**
 * Dataset picker for DER Data Entry. Lists the facility's aggregate
 * datasets alongside AGGREGATE-scoped incoming handovers and local
 * offline queue count — matching the web client's AggregateDatasetPicker.
 */
@HiltViewModel
class DataEntryViewModel @Inject constructor(
    private val repository: AggregateRepository,
    private val handoverRepository: HandoverRepository,
    journalDao: CaptureJournalDao,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val dataSets: List<DataSetSummary> = emptyList(),
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val handovers: StateFlow<HandoverSnapshot> = handoverRepository.snapshot

    val aggregateQueueCount: StateFlow<Int> = journalDao.observeRecent()
        .map { rows ->
            rows.count { row ->
                row.status != CaptureJournalEntity.STATUS_SENT &&
                    (row.dataSet != null || row.resource.contains("dataValueSet", ignoreCase = true))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init { refresh() }

    fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            launch { handoverRepository.refresh() }
            runCatching { repository.listDataSets() }
                .onSuccess { list ->
                    _state.update { it.copy(loading = false, dataSets = list) }
                }
                .onFailure { t ->
                    _state.update {
                        it.copy(loading = false, error = t.message ?: "Load failed")
                    }
                }
        }
    }

    fun markHandoverOpened(item: HandoverItem) {
        viewModelScope.launch { handoverRepository.markOpened(item.handoverId) }
    }

    fun aggregateHandovers(snapshot: HandoverSnapshot): List<HandoverItem> =
        snapshot.incomingFor(setOf(DataDomain.AGGREGATE))
}
