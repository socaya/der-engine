package org.der.android.feature.dataentry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.OperatorOrgUnit
import org.der.android.design.DerOrgUnitField
import org.der.android.design.DerOrgUnitOption
import org.der.android.design.DerPeriodPicker

/**
 * Aggregate data-entry form. Renders by DHIS2 section when the
 * dataset ships `sections`; falls back to a flat list otherwise.
 * The section -> data-element -> cell tree is pure; see
 * `AggregateFormRenderers.kt` for the row renderers.
 */
@Composable
fun AggregateFormScreen(
    onSaved: () -> Unit,
    viewModel: AggregateFormViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.savedId) {
        if (state.savedId != null) onSaved()
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = state.dataSet?.displayName ?: "Loading...",
                style = MaterialTheme.typography.headlineSmall,
            )
            state.dataSet?.periodType?.let {
                Text(
                    text = "Period type: $it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.loading) {
                CircularProgressIndicator()
                return@Column
            }
            state.error?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OrgUnitField(
                selectedId = state.orgUnit,
                available = state.availableOrgUnits,
                onSelect = viewModel::onOrgUnit,
            )
            DerPeriodPicker(
                periodType = state.dataSet?.periodType,
                value = state.period,
                onChange = viewModel::onPeriod,
                modifier = Modifier.fillMaxWidth(),
            )

            state.dataSet?.let { ds ->
                if (ds.sections.isEmpty()) {
                    FlatSection(
                        dataSet = ds,
                        values = state.values,
                        optionSets = state.optionSets,
                        onValue = viewModel::onValue,
                    )
                } else {
                    ds.sections.forEach { section ->
                        SectionBlock(
                            section = section,
                            dataSet = ds,
                            values = state.values,
                            optionSets = state.optionSets,
                            onValue = viewModel::onValue,
                        )
                    }
                }
            }

            state.highErrors.forEach { v ->
                Text(
                    text = "Blocking: ${v.message}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            state.mediumOrLow.forEach { v ->
                Text(
                    text = "Warning: ${v.message}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (state.mediumOrLow.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = state.overrideWarnings,
                        onCheckedChange = { viewModel.toggleOverride() },
                    )
                    Text(
                        text = "I acknowledge the warning(s) and want to save anyway.",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Button(
                enabled = state.canSubmit,
                onClick = viewModel::submit,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.submitting) "Saving..." else "Save")
            }
            Text(
                text = "Saved values queue locally first and sync to DER in the background when online.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OrgUnitField(
    selectedId: String,
    available: List<OperatorOrgUnit>,
    onSelect: (String) -> Unit,
) {
    DerOrgUnitField(
        selectedId = selectedId,
        available = available.map { DerOrgUnitOption(it.id, it.displayName) },
        onSelect = onSelect,
    )
}
