package org.der.android.feature.workflow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.HandoverItem
import org.der.android.core.domain.HandoverSnapshot
import org.der.android.core.domain.WorkflowQueueRow
import org.der.android.core.domain.WorkflowRun
import org.der.android.core.domain.WorkflowSummary
import org.der.android.core.sync.HandoverRepository
import org.der.android.core.sync.IncomingFrameConsumer
import org.der.android.core.sync.WorkflowRepository
import javax.inject.Inject

/**
 * Handover & workflow queue — backs the dedicated Handovers tab with
 * domain filtering (All | Aggregate | Events | Tracker), LAN + P2P
 * incoming/tracking/approvals views, and legacy step queue support.
 */
@HiltViewModel
class WorkflowQueueViewModel @Inject constructor(
    private val repository: WorkflowRepository,
    private val handoverRepository: HandoverRepository,
    private val frames: IncomingFrameConsumer,
) : ViewModel() {

    val handovers: StateFlow<HandoverSnapshot> = handoverRepository.snapshot

    data class UiState(
        val loading: Boolean = true,
        val rows: List<WorkflowQueueRow> = emptyList(),
        val error: String? = null,
        val allDevices: Boolean = false,
        val peerHandoff: String? = null,
        val actionNotice: String? = null,
        val catalogue: List<WorkflowSummary> = emptyList(),
        val createDialogOpen: Boolean = false,
        val creating: Boolean = false,
        val createError: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refresh()
        // Mesh nudge → refresh the queue + flash a message so the
        // operator sees the baton has landed.
        frames.nudges
            .filter { it.resource == "workflow" && it.action == "run-advance" }
            .onEach { n ->
                _state.update {
                    it.copy(peerHandoff = "New step arrived from ${n.fromDevice.take(8)}…")
                }
                refresh()
            }
            .launchIn(viewModelScope)
    }

    fun clearPeerHandoff() = _state.update { it.copy(peerHandoff = null) }
    fun clearActionNotice() = _state.update { it.copy(actionNotice = null) }

    fun markHandoverOpened(item: HandoverItem) {
        viewModelScope.launch { handoverRepository.markOpened(item.handoverId) }
    }

    fun approveRun(runId: String) {
        viewModelScope.launch {
            handoverRepository.approveRun(runId)
                .onSuccess { _state.update { it.copy(actionNotice = "Run approved for central sync.") } }
                .onFailure { t -> _state.update { it.copy(error = t.message ?: "Approve failed") } }
        }
    }

    fun rejectRun(runId: String) {
        viewModelScope.launch {
            handoverRepository.rejectRun(runId, reason = "Returned for correction")
                .onSuccess { _state.update { it.copy(actionNotice = "Run returned to operator.") } }
                .onFailure { t -> _state.update { it.copy(error = t.message ?: "Reject failed") } }
        }
    }

    fun resolveRouteForHandover(item: HandoverItem): String {
        val uid = item.entityUid?.takeIf { it.isNotBlank() }
        return when (item.dataDomain) {
            DataDomain.AGGREGATE -> if (uid != null) "data-entry/$uid" else "data-entry"
            DataDomain.EVENT -> "capture"
            DataDomain.TRACKER -> "capture"
        }
    }

    fun openCreateDialog() {
        _state.update { it.copy(createDialogOpen = true, createError = null) }
        if (_state.value.catalogue.isEmpty()) {
            viewModelScope.launch {
                val list = runCatching { repository.catalogue() }.getOrDefault(emptyList())
                _state.update { it.copy(catalogue = list) }
            }
        }
    }

    fun closeCreateDialog() = _state.update {
        it.copy(createDialogOpen = false, creating = false, createError = null)
    }

    fun createRun(workflowId: String, businessKey: String) {
        if (businessKey.isBlank()) {
            _state.update { it.copy(createError = "Business key is required.") }
            return
        }
        _state.update { it.copy(creating = true, createError = null) }
        viewModelScope.launch {
            val result = repository.openRun(workflowId, businessKey.trim())
            if (result.run != null) {
                _state.update {
                    it.copy(creating = false, createDialogOpen = false, createError = null)
                }
                refresh()
            } else {
                _state.update {
                    it.copy(creating = false, createError = result.error ?: "Failed to open run")
                }
            }
        }
    }

    fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            launch { handoverRepository.refresh() }
            runCatching { repository.queue(allDevices = _state.value.allDevices) }
                .onSuccess { rows -> _state.update { it.copy(loading = false, rows = rows) } }
                .onFailure { t ->
                    _state.update { it.copy(loading = false, error = t.message ?: "Load failed") }
                }
        }
    }

    fun toggleAllDevices() {
        _state.update { it.copy(allDevices = !it.allDevices) }
        refresh()
    }
}

/**
 * Run detail + step contribution. Phase 6 keeps the payload a free-
 * form string — Phase 7 structures it against the server's step
 * schema and adds validation. The screen accepts a payload, posts
 * via the repository (which HTTP-calls the edge + broadcasts a
 * DPP/1 workflow-advance frame), and routes back on success.
 */
@HiltViewModel
class WorkflowRunViewModel @Inject constructor(
    private val repository: WorkflowRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val runId: String =
        checkNotNull(savedState.get<String>(KEY_RUN_ID)) { "runId arg missing" }
    private val stepId: String =
        checkNotNull(savedState.get<String>(KEY_STEP_ID)) { "stepId arg missing" }

    data class UiState(
        val loading: Boolean = true,
        val run: WorkflowRun? = null,
        val payload: String = "",
        val nextOwnerDeviceId: String = "",
        val submitting: Boolean = false,
        val error: String? = null,
        val completed: Boolean = false,
    ) {
        val canSubmit: Boolean
            get() = !submitting && run != null && payload.isNotBlank()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { repository.getRun(runId) }
                .onSuccess { r -> _state.update { it.copy(loading = false, run = r) } }
                .onFailure { t -> _state.update { it.copy(loading = false, error = t.message) } }
        }
    }

    fun onPayload(v: String) = _state.update { it.copy(payload = v, error = null) }
    fun onNextOwner(v: String) = _state.update { it.copy(nextOwnerDeviceId = v) }

    fun contribute() {
        val s = _state.value
        if (!s.canSubmit) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            val result = repository.contribute(
                runId = runId,
                stepId = stepId,
                payloadJson = s.payload.trim(),
                nextOwnerDeviceId = s.nextOwnerDeviceId.trim().takeIf { it.isNotBlank() },
            )
            _state.update {
                if (result.success) {
                    it.copy(submitting = false, completed = result.completed)
                } else {
                    it.copy(
                        submitting = false,
                        error = result.errorMessage ?: "HTTP ${result.httpCode}",
                    )
                }
            }
        }
    }

    companion object {
        const val KEY_RUN_ID = "runId"
        const val KEY_STEP_ID = "stepId"
    }
}
