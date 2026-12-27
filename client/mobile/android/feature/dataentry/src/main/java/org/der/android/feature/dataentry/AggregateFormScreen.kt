package org.der.android.feature.dataentry

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.OperatorOrgUnit
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerLoadingState
import org.der.android.design.DerOrgUnitField
import org.der.android.design.DerOrgUnitOption
import org.der.android.design.DerPeriodPicker
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatusTone
import org.der.android.design.DerStickyActionBar
import org.der.android.design.DerSubScreenScaffold

/**
 * Aggregate data-entry form. Renders by DHIS2 section when the
 * dataset ships `sections`; falls back to a flat list otherwise.
 */
@Composable
fun AggregateFormScreen(
    onSaved: () -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: AggregateFormViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.savedId) {
        if (state.savedId != null) onSaved()
    }

    DerSubScreenScaffold(
        title = state.dataSet?.displayName ?: "Dataset form",
        subtitle = state.dataSet?.periodType?.let { "$it reporting" },
        onBack = onBack,
        bottomBar = {
            if (!state.loading && state.dataSet != null) {
                DerStickyActionBar(
                    primaryLabel = if (state.submitting) "Saving…" else "Save dataset",
                    enabled = state.canSubmit,
                    busy = state.submitting,
                    onPrimary = viewModel::submit,
                    helperText = "Queues locally and syncs to DER when online.",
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
                DerLoadingState(message = "Loading form metadata…")
                return@Column
            }

            state.error?.let { err ->
                DerBanner(message = err, tone = DerStatusTone.Danger)
            }

            // Reporting context card (OU + Period)
            DerSectionHeader(title = "Reporting context")
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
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
                }
            }

            state.dataSet?.let { ds ->
                if (ds.sections.isEmpty()) {
                    DerSectionHeader(
                        title = "Data elements",
                        count = ds.dataElements.size,
                    )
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

            if (state.highErrors.isNotEmpty() || state.mediumOrLow.isNotEmpty()) {
                DerSectionHeader(title = "Validation checks")
            }

            state.highErrors.forEach { v ->
                DerBanner(
                    title = "Blocking validation error",
                    message = v.message,
                    tone = DerStatusTone.Danger,
                )
            }
            state.mediumOrLow.forEach { v ->
                DerBanner(
                    title = "Validation warning",
                    message = v.message,
                    tone = DerStatusTone.Warning,
                )
            }
            if (state.mediumOrLow.isNotEmpty()) {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.toggleOverride() }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            checked = state.overrideWarnings,
                            onCheckedChange = { viewModel.toggleOverride() },
                        )
                        Text(
                            text = "I acknowledge the warning(s) and want to save anyway.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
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
