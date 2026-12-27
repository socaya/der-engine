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
import org.der.android.design.DerLoadingState
import org.der.android.design.DerOrgUnitField
import org.der.android.design.DerOrgUnitOption
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatusTone
import org.der.android.design.DerStickyActionBar
import org.der.android.design.DerSubScreenScaffold

/**
 * Enrol a new tracked entity into the chosen tracker programme with
 * live client-side program rule effects (hide / mandatory / assign /
 * warn / error).
 */
@Composable
fun TrackerEnrolScreen(
    onEnrolled: () -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: TrackerEnrolViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.success) { if (state.success != null) onEnrolled() }

    DerSubScreenScaffold(
        title = state.program?.displayName?.let { "Enrol · $it" } ?: "Enrol patient",
        subtitle = "Register patient & open enrolment",
        onBack = onBack,
        bottomBar = {
            if (!state.loading) {
                DerStickyActionBar(
                    primaryLabel = if (state.submitting) "Enrolling…" else "Enrol patient",
                    enabled = state.canSubmit,
                    busy = state.submitting,
                    onPrimary = viewModel::enrol,
                    helperText = "Lands on the DER edge immediately; follow-up events capture via Capture or Workflow.",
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
                DerLoadingState(message = "Loading enrolment attributes…")
                return@Column
            }

            state.evaluation.displayTexts.forEach { txt ->
                DerBanner(message = txt.content, tone = DerStatusTone.Info)
            }

            DerSectionHeader(title = "Facility")
            DerOrgUnitField(
                selectedId = state.orgUnit,
                available = state.availableOrgUnits.map {
                    DerOrgUnitOption(it.id, it.displayName)
                },
                onSelect = viewModel::onOrgUnit,
            )

            DerSectionHeader(
                title = "Patient attributes",
                count = state.visibleAttributes.size,
            )
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    state.visibleAttributes.forEach { attr ->
                        val isMandatory = attr.id in state.evaluation.mandatoryFields
                        val assigned = attr.id in state.evaluation.assignments
                        val isMissing = attr.id in state.missingMandatory
                        OutlinedTextField(
                            value = state.attributes[attr.id].orEmpty(),
                            onValueChange = { v -> viewModel.onAttribute(attr.id, v) },
                            label = {
                                Text(if (isMandatory) "${attr.displayName} *" else attr.displayName)
                            },
                            singleLine = true,
                            readOnly = assigned,
                            isError = isMissing && state.attributes.isNotEmpty(),
                            supportingText = when {
                                assigned -> ({ Text("Assigned automatically by a program rule.") })
                                isMandatory -> ({ Text("Required") })
                                else -> null
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = when (attr.valueType) {
                                    "NUMBER", "INTEGER", "INTEGER_POSITIVE",
                                    "INTEGER_ZERO_OR_POSITIVE", "PERCENTAGE" -> KeyboardType.Number
                                    "PHONE_NUMBER" -> KeyboardType.Phone
                                    "EMAIL" -> KeyboardType.Email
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
                    message = "${state.missingMandatory.size} required attribute(s) still need a value before enrolling.",
                    tone = DerStatusTone.Warning,
                )
            }
            state.error?.let { err ->
                DerBanner(message = err, tone = DerStatusTone.Danger)
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}
