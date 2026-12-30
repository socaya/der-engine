package org.der.android.feature.dataentry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.DataSetSummary
import org.der.android.design.DerBanner
import org.der.android.design.DerClickableCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerHandoverSection
import org.der.android.design.DerHandoverUiItem
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSearchField
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

/**
 * DER Data Entry landing — searchable list of aggregate datasets
 * bound to this facility. Tapping one opens the form via [onOpen].
 */
@Composable
fun DataEntryScreen(
    onOpen: (dataSetId: String) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: DataEntryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handovers by viewModel.handovers.collectAsStateWithLifecycle()
    val queueCount by viewModel.aggregateQueueCount.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }

    val aggregateHandovers = remember(handovers) { viewModel.aggregateHandovers(handovers) }
    val handoverUiItems = remember(aggregateHandovers) {
        aggregateHandovers.map { item ->
            val transition = listOfNotNull(
                item.fromStepName?.takeIf { it.isNotBlank() },
                item.toStepName?.takeIf { it.isNotBlank() },
            ).joinToString(" → ")
            DerHandoverUiItem(
                id = item.handoverId,
                title = "${item.workflowName} · ${item.businessKey}",
                subtitle = transition.ifBlank { item.toRole ?: "Aggregate handover" },
                domainLabel = item.dataDomain.label,
                transport = item.transport,
                note = item.note,
            )
        }
    }

    val filtered = remember(state.dataSets, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) state.dataSets
        else state.dataSets.filter { ds ->
            ds.displayName.lowercase().contains(q) ||
                (ds.periodType?.lowercase()?.contains(q) == true)
        }
    }

    DerSubScreenScaffold(
        title = "Data entry",
        subtitle = "Aggregate datasets",
        onBack = onBack,
        actions = {
            IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh datasets")
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "aggregate_handovers") {
                DerHandoverSection(
                    title = "Aggregate queue & handovers",
                    items = handoverUiItems,
                    online = handovers.online,
                    connectedPeers = handovers.connectedPeers,
                    loading = handovers.loading,
                    offlineQueueCount = queueCount,
                    onOpenItem = { ui ->
                        val item = aggregateHandovers.firstOrNull { it.handoverId == ui.id }
                        if (item != null) {
                            viewModel.markHandoverOpened(item)
                            val targetDs = item.entityUid?.takeIf { it.isNotBlank() }
                                ?: state.dataSets.firstOrNull()?.id
                            if (targetDs != null) onOpen(targetDs)
                        }
                    },
                    onRefresh = viewModel::refresh,
                    emptyMessage = "No pending aggregate handovers.",
                )
            }

            if (state.dataSets.isNotEmpty()) {
                item(key = "search") {
                    DerSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search datasets…",
                    )
                }
            }

            when {
                state.loading && state.dataSets.isEmpty() -> {
                    item(key = "loading") {
                        DerLoadingState(message = "Loading aggregate datasets…")
                    }
                }
                state.error != null -> {
                    item(key = "error") {
                        DerBanner(
                            message = state.error ?: "Failed to load datasets.",
                            tone = DerStatusTone.Danger,
                            actionLabel = "Retry",
                            onAction = viewModel::refresh,
                        )
                    }
                }
                state.dataSets.isEmpty() -> {
                    item(key = "empty") {
                        DerEmptyState(
                            icon = Icons.AutoMirrored.Outlined.Assignment,
                            title = "No datasets available",
                            subtitle = "No aggregate datasets are visible for this facility. Ask an administrator to verify DHIS2 metadata sync.",
                            actionLabel = "Refresh",
                            onAction = viewModel::refresh,
                        )
                    }
                }
                filtered.isEmpty() -> {
                    item(key = "no_matches") {
                        DerEmptyState(
                            icon = Icons.AutoMirrored.Outlined.Assignment,
                            title = "No matching datasets",
                            subtitle = "No datasets matched \"$query\".",
                            actionLabel = "Clear search",
                            onAction = { query = "" },
                        )
                    }
                }
                else -> {
                    item(key = "header") {
                        DerSectionHeader(
                            title = "Available datasets",
                            count = filtered.size,
                        )
                    }
                    items(items = filtered, key = { it.id }) { ds ->
                        DataSetRow(ds = ds, onClick = { onOpen(ds.id) })
                    }
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun DataSetRow(ds: DataSetSummary, onClick: () -> Unit) {
    DerClickableCard(
        onClick = onClick,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(0.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Assignment,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = ds.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ds.periodType?.takeIf { it.isNotBlank() }?.let {
                        DerStatus(text = it, tone = DerStatusTone.Info)
                    }
                    ds.formType?.takeIf { it.isNotBlank() }?.let {
                        DerStatus(text = it.lowercase().replaceFirstChar { c -> c.uppercase() }, tone = DerStatusTone.Muted)
                    }
                }
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
