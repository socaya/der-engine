package org.der.android.feature.capture

import androidx.lifecycle.SavedStateHandle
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
import org.der.android.core.auth.OperatorScopeRepository
import org.der.android.core.data.journal.CaptureJournalDao
import org.der.android.core.data.journal.CaptureJournalEntity
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.HandoverItem
import org.der.android.core.domain.HandoverSnapshot
import org.der.android.core.domain.OperatorOrgUnit
import org.der.android.core.domain.Program
import org.der.android.core.domain.ProgramSummary
import org.der.android.core.domain.TrackedEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.der.android.core.rules.RuleEngine
import org.der.android.core.rules.RuleEvaluation
import org.der.android.core.sync.CaptureRepository
import org.der.android.core.sync.FormDraftRepository
import org.der.android.core.sync.HandoverRepository
import org.der.android.core.sync.RulesRepository
import javax.inject.Inject

/**
 * Program picker — matches client/src/screens/ProgramPicker.tsx. One
 * list, both tracker + event programs; the screen branches to either
 * TrackerSearch or EventNew based on the program type.
 */
@HiltViewModel
class ProgramPickerViewModel @Inject constructor(
    private val repository: CaptureRepository,
    private val handoverRepository: HandoverRepository,
    journalDao: CaptureJournalDao,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val programs: List<ProgramSummary> = emptyList(),
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val handovers: StateFlow<HandoverSnapshot> = handoverRepository.snapshot

    val captureQueueCount: StateFlow<Int> = journalDao.observeRecent()
        .map { rows ->
            rows.count { row ->
                row.status != CaptureJournalEntity.STATUS_SENT &&
                    row.dataSet == null &&
                    !row.resource.contains("dataValueSet", ignoreCase = true)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init { refresh() }

    fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            launch { handoverRepository.refresh() }
            runCatching { repository.listPrograms() }
                .onSuccess { list ->
                    _state.update { it.copy(loading = false, programs = list) }
                }
                .onFailure { t ->
                    _state.update { it.copy(loading = false, error = t.message ?: "Load failed") }
                }
        }
    }

    fun markHandoverOpened(item: HandoverItem) {
        viewModelScope.launch { handoverRepository.markOpened(item.handoverId) }
    }

    fun handoversFor(snapshot: HandoverSnapshot, domains: Set<DataDomain>): List<HandoverItem> =
        snapshot.incomingFor(domains)
}

/**
 * Tracker search — matches client/src/screens/TrackerSearch.tsx.
 * Phase 5 is read-only: list TEIs for a program + OU. Enrol + stage
 * new land with the rule engine phase.
 */
@HiltViewModel
class TrackerSearchViewModel @Inject constructor(
    private val repository: CaptureRepository,
    private val operatorScope: OperatorScopeRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val programId: String =
        checkNotNull(savedState.get<String>(KEY_PROGRAM_ID)) { "programId arg missing" }

    data class UiState(
        val loading: Boolean = false,
        val program: Program? = null,
        val orgUnit: String = "",
        val availableOrgUnits: List<OperatorOrgUnit> = emptyList(),
        val entities: List<TrackedEntity> = emptyList(),
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState(loading = true))
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val scope = operatorScope.current()
            val captureOus = scope?.capture.orEmpty()
            val primary = captureOus.firstOrNull()?.id.orEmpty()
            runCatching { repository.getProgram(programId) }
                .onSuccess { p ->
                    _state.update {
                        it.copy(
                            loading = false,
                            program = p,
                            availableOrgUnits = captureOus,
                            orgUnit = if (it.orgUnit.isBlank()) primary else it.orgUnit,
                        )
                    }
                }
                .onFailure { t -> _state.update { it.copy(loading = false, error = t.message) } }
        }
    }

    fun onOrgUnit(v: String) = _state.update { it.copy(orgUnit = v) }

    fun search() {
        val ou = _state.value.orgUnit.trim()
        if (ou.isEmpty()) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { repository.searchTrackedEntities(programId, ou) }
                .onSuccess { list ->
                    _state.update { it.copy(loading = false, entities = list) }
                }
                .onFailure { t ->
                    _state.update { it.copy(loading = false, error = t.message ?: "Search failed") }
                }
        }
    }

    companion object { const val KEY_PROGRAM_ID = "programId" }
}

/**
 * Event capture for WITHOUT_REGISTRATION programs — matches
 * client/src/screens/EventNew.tsx. One page: pick stage, enter
 * orgUnit + date + dataElement values, enqueue.
 */
@HiltViewModel
class EventNewViewModel @Inject constructor(
    private val repository: CaptureRepository,
    private val rulesRepository: RulesRepository,
    private val drafts: FormDraftRepository,
    private val operatorScope: OperatorScopeRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val programId: String =
        checkNotNull(savedState.get<String>(KEY_PROGRAM_ID)) { "programId arg missing" }

    /** Set when the screen was reached in edit mode. The ID in the
     *  journal entry will be this one so the server upserts in
     *  place rather than creating a new row. */
    private val eventUidArg: String? =
        savedState.get<String?>(KEY_EVENT_UID)?.takeIf { it.isNotBlank() }
    private var existingEnrollmentUid: String? = null
    val isEditing: Boolean get() = eventUidArg != null

    private val draftKey: String = "event:$programId:${eventUidArg ?: "new"}"
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    data class UiState(
        val loading: Boolean = true,
        val program: Program? = null,
        val stageId: String? = null,
        val orgUnit: String = "",
        val availableOrgUnits: List<OperatorOrgUnit> = emptyList(),
        val occurredDate: String = "",
        val values: Map<String, String> = emptyMap(),
        val submitting: Boolean = false,
        val error: String? = null,
        val savedId: Long? = null,
        val evaluation: RuleEvaluation = RuleEvaluation(emptyList()),
    ) {
        val currentStage get() = program?.stages?.firstOrNull { it.id == stageId }
            ?: program?.stages?.firstOrNull()

        /** Elements the operator should see: stage data elements
         *  minus anything the rule engine has hidden. */
        val visibleDataElements get() =
            currentStage?.dataElements.orEmpty().filter { it.id !in evaluation.hiddenFields }

        val filledMandatory: Set<String>
            get() = evaluation.mandatoryFields.filter {
                !values[it].isNullOrBlank()
            }.toSet()

        val missingMandatory: Set<String>
            get() = evaluation.mandatoryFields - filledMandatory

        val canSubmit: Boolean
            get() = !submitting && program != null && currentStage != null
                && orgUnit.isNotBlank() && occurredDate.isNotBlank()
                && values.values.any { it.isNotBlank() }
                && !evaluation.hasBlockingErrors
                && missingMandatory.isEmpty()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var engine: RuleEngine? = null

    init {
        viewModelScope.launch {
            val program = runCatching { repository.getProgram(programId) }
                .getOrElse { t ->
                    _state.update { it.copy(loading = false, error = t.message) }
                    return@launch
                }
            val built = runCatching { rulesRepository.programEngine(programId) }.getOrNull()
            engine = built

            // Pre-fill from the existing event when the screen was
            // opened in edit mode. If there's a local draft keyed
            // to this form we let it win over the server-side
            // values (the operator has newer in-progress work).
            val existing = eventUidArg?.let {
                runCatching { repository.getEvent(it) }.getOrNull()
            }
            existingEnrollmentUid = existing?.enrollmentUid
            val initialStageId = existing?.programStageUid
                ?: program?.stages?.firstOrNull()?.id
            val initialValues = existing?.dataValues ?: emptyMap()

            val draft = runCatching { drafts.load(draftKey) }.getOrNull()?.let { body ->
                runCatching { json.decodeFromString(DraftSnapshot.serializer(), body) }
                    .getOrNull()
            }
            // Operator scope — seed orgUnit when neither the draft
            // nor the server event carry one. Drafts/edits win, so
            // an operator who manually picked a different OU before
            // the app restarted keeps that choice.
            val scope = operatorScope.current()
            val captureOus = scope?.capture.orEmpty()
            val primaryOu = captureOus.firstOrNull()?.id.orEmpty()
            val seededOrgUnit = draft?.orgUnit?.takeIf { it.isNotBlank() }
                ?: existing?.orgUnitUid.orEmpty().takeIf { it.isNotBlank() }
                ?: primaryOu

            _state.update {
                it.copy(
                    loading = false,
                    program = program,
                    stageId = draft?.stageId ?: initialStageId,
                    orgUnit = seededOrgUnit,
                    availableOrgUnits = captureOus,
                    occurredDate = draft?.occurredDate
                        ?: existing?.occurredDate?.take(10).orEmpty(),
                    values = draft?.values ?: initialValues,
                )
            }
            reevaluate()
        }
    }

    fun onOrgUnit(v: String) {
        _state.update { it.copy(orgUnit = v) }
        persistDraft()
    }
    fun onOccurredDate(v: String) {
        _state.update { it.copy(occurredDate = v) }
        persistDraft()
    }
    fun onStage(id: String) {
        _state.update { it.copy(stageId = id) }
        reevaluate()
        persistDraft()
    }
    fun onValue(dataElement: String, v: String) {
        _state.update { it.copy(values = it.values + (dataElement to v)) }
        reevaluate()
        persistDraft()
    }

    private fun reevaluate() {
        val ev = engine ?: return
        val stageId = _state.value.stageId
        val values = _state.value.values
        val evaluation = ev.evaluate(stageId, values)
        // Apply ASSIGN results so they feed back into the next pass.
        val assigned = evaluation.assignments
            .filterValues { it != null }
            .mapValues { it.value.orEmpty() }
        val newValues = if (assigned.isEmpty()) values else values + assigned
        _state.update { it.copy(values = newValues, evaluation = evaluation) }
    }

    private fun persistDraft() {
        val s = _state.value
        if (s.program == null) return
        viewModelScope.launch {
            val snapshot = DraftSnapshot(
                stageId = s.stageId,
                orgUnit = s.orgUnit,
                occurredDate = s.occurredDate,
                values = s.values,
            )
            drafts.save(draftKey, json.encodeToString(DraftSnapshot.serializer(), snapshot))
        }
    }

    fun submit() {
        val s = _state.value
        val stage = s.currentStage ?: return
        val program = s.program ?: return
        if (!s.canSubmit) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val uid = eventUidArg
                if (uid != null) {
                    repository.enqueueEventUpdate(
                        eventUid = uid,
                        programUid = program.id,
                        programStageUid = stage.id,
                        orgUnitUid = s.orgUnit.trim(),
                        occurredDate = s.occurredDate.trim(),
                        status = "ACTIVE",
                        values = s.values,
                        enrollmentUid = existingEnrollmentUid,
                    )
                } else {
                    repository.enqueueEvent(
                        programUid = program.id,
                        programStageUid = stage.id,
                        orgUnitUid = s.orgUnit.trim(),
                        occurredDate = s.occurredDate.trim(),
                        values = s.values,
                    )
                }
            }.onSuccess { id ->
                runCatching { drafts.clear(draftKey) }
                _state.update { it.copy(submitting = false, savedId = id) }
            }
             .onFailure { t ->
                 _state.update { it.copy(submitting = false, error = t.message ?: "Save failed") }
             }
        }
    }

    companion object {
        const val KEY_PROGRAM_ID = "programId"
        const val KEY_EVENT_UID = "eventUid"
    }
}

@Serializable
private data class DraftSnapshot(
    val stageId: String? = null,
    val orgUnit: String = "",
    val occurredDate: String = "",
    val values: Map<String, String> = emptyMap(),
)
