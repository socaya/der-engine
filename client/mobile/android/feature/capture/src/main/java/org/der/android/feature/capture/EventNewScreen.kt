package org.der.android.feature.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerDatePickerField
import org.der.android.design.DerLoadingState
import org.der.android.design.DerOrgUnitField
import org.der.android.design.DerOrgUnitOption
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatusTone
import org.der.android.design.DerStickyActionBar
import org.der.android.design.DerSubScreenScaffold

@Composable
fun EventNewScreen(
    onSaved: () -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: EventNewViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.savedId) { if (state.savedId != null) onSaved() }

    val screenTitle = state.program?.displayName ?: "Event capture"
    val screenSubtitle = if (viewModel.isEditing) "Edit clinical event" else "New clinical event"

    DerSubScreenScaffold(
        title = screenTitle,
        subtitle = screenSubtitle,
        onBack = onBack,
        bottomBar = {
            if (!state.loading && state.program != null) {
                DerStickyActionBar(
                    primaryLabel = if (state.submitting) "Saving…"
                    else if (viewModel.isEditing) "Update event" else "Save event",
                    enabled = state.canSubmit,
                    busy = state.submitting,
                    onPrimary = viewModel::submit,
                    helperText = "Events queue locally and sync to DER in the background when online.",
                    modifier = Modifier.navigationBarsPadding(),
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.loading) {
                DerLoadingState(message = "Loading event form…")
                return@Column
            }

            state.error?.let {
                DerBanner(message = it, tone = DerStatusTone.Danger)
            }

            DerSectionHeader(title = "Visit details")
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    state.program?.stages?.takeIf { it.size > 1 }?.let { stages ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Program stage",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            DerSegmentedControl(
                                options = stages.map { it.id to it.displayName },
                                selected = state.stageId ?: stages.first().id,
                                onSelect = viewModel::onStage,
                            )
                        }
                    }

                    DerOrgUnitField(
                        selectedId = state.orgUnit,
                        available = state.availableOrgUnits.map {
                            DerOrgUnitOption(it.id, it.displayName)
                        },
                        onSelect = viewModel::onOrgUnit,
                    )

                    DerDatePickerField(
                        value = state.occurredDate,
                        onValueChange = viewModel::onOccurredDate,
                        label = "Event date",
                    )
                }
            }

            state.evaluation.displayTexts.forEach { txt ->
                DerBanner(message = txt.content, tone = DerStatusTone.Info)
            }

            DerSectionHeader(
                title = state.currentStage?.displayName ?: "Clinical fields",
                count = state.visibleDataElements.size,
            )
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    state.visibleDataElements.forEach { de ->
                        val isMandatory = de.id in state.evaluation.mandatoryFields
                        val assignedByRule = de.id in state.evaluation.assignments
                        OutlinedTextField(
                            value = state.values[de.id].orEmpty(),
                            onValueChange = { v -> viewModel.onValue(de.id, v) },
                            label = {
                                Text(if (isMandatory) "${de.displayName} *" else de.displayName)
                            },
                            singleLine = true,
                            readOnly = assignedByRule,
                            supportingText = when {
                                assignedByRule -> ({ Text("Set automatically by a program rule.") })
                                isMandatory -> ({ Text("Required") })
                                else -> null
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = when (de.valueType) {
                                    "NUMBER", "INTEGER", "INTEGER_POSITIVE",
                                    "INTEGER_ZERO_OR_POSITIVE", "PERCENTAGE" -> KeyboardType.Number
                                    else -> KeyboardType.Text
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            state.evaluation.warnings
                .filter { !it.onComplete }
                .forEach { w ->
                    DerBanner(title = "Rule warning", message = w.message, tone = DerStatusTone.Warning)
                }
            state.evaluation.errors.forEach { err ->
                DerBanner(title = "Rule error", message = err.message, tone = DerStatusTone.Danger)
            }
            if (state.missingMandatory.isNotEmpty()) {
                DerBanner(
                    message = "${state.missingMandatory.size} required field(s) still missing.",
                    tone = DerStatusTone.Warning,
                )
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}
