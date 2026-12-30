package org.der.android.feature.capture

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
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.PersonSearch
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
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.ProgramSummary
import org.der.android.core.domain.ProgramType
import org.der.android.design.DerBanner
import org.der.android.design.DerClickableCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerHandoverSection
import org.der.android.design.DerHandoverUiItem
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSearchField
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold
import org.der.android.design.DerTheme

private enum class ProgramFilter { ALL, TRACKER, EVENT }

/**
 * DER Capture landing — searchable, filterable list of tracker and
 * event programs available for this facility.
 */
@Composable
fun CaptureScreen(
    onOpen: (programId: String, type: ProgramType) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: ProgramPickerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handovers by viewModel.handovers.collectAsStateWithLifecycle()
    val queueCount by viewModel.captureQueueCount.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ProgramFilter.ALL) }

    val activeDomains = remember(filter) {
        when (filter) {
            ProgramFilter.ALL -> setOf(DataDomain.EVENT, DataDomain.TRACKER)
            ProgramFilter.TRACKER -> setOf(DataDomain.TRACKER)
            ProgramFilter.EVENT -> setOf(DataDomain.EVENT)
        }
    }
    val captureHandovers = remember(handovers, activeDomains) {
        viewModel.handoversFor(handovers, activeDomains)
    }
    val handoverUiItems = remember(captureHandovers) {
        captureHandovers.map { item ->
            val transition = listOfNotNull(
                item.fromStepName?.takeIf { it.isNotBlank() },
                item.toStepName?.takeIf { it.isNotBlank() },
            ).joinToString(" → ")
            DerHandoverUiItem(
                id = item.handoverId,
                title = "${item.workflowName} · ${item.businessKey}",
                subtitle = transition.ifBlank { item.toRole ?: "Program handover" },
                domainLabel = item.dataDomain.label,
                transport = item.transport,
                note = item.note,
            )
        }
    }

    val filtered = remember(state.programs, query, filter) {
        val q = query.trim().lowercase()
        state.programs.filter { p ->
            val matchesFilter = when (filter) {
                ProgramFilter.ALL -> true
                ProgramFilter.TRACKER -> p.type == ProgramType.WITH_REGISTRATION
                ProgramFilter.EVENT -> p.type == ProgramType.WITHOUT_REGISTRATION
            }
            val matchesQuery = q.isEmpty() || p.displayName.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }

    DerSubScreenScaffold(
        title = "Capture",
        subtitle = "Tracker & event programs",
        onBack = onBack,
        actions = {
            IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh programs")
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
            item(key = "capture_handovers") {
                val sectionTitle = when (filter) {
                    ProgramFilter.ALL -> "Events & tracker handovers"
                    ProgramFilter.TRACKER -> "Tracker handovers"
                    ProgramFilter.EVENT -> "Events handovers"
                }
                DerHandoverSection(
                    title = sectionTitle,
                    items = handoverUiItems,
                    online = handovers.online,
                    connectedPeers = handovers.connectedPeers,
                    loading = handovers.loading,
                    offlineQueueCount = queueCount,
                    onOpenItem = { ui ->
                        val item = captureHandovers.firstOrNull { it.handoverId == ui.id }
                        if (item != null) {
                            viewModel.markHandoverOpened(item)
                            val desiredType = if (item.dataDomain == DataDomain.EVENT) {
                                ProgramType.WITHOUT_REGISTRATION
                            } else {
                                ProgramType.WITH_REGISTRATION
                            }
                            val matchedProgram = state.programs.firstOrNull { p ->
                                p.id == item.entityUid || p.type == desiredType
                            } ?: state.programs.firstOrNull()
                            if (matchedProgram != null) {
                                onOpen(matchedProgram.id, matchedProgram.type)
                            }
                        }
                    },
                    onRefresh = viewModel::refresh,
                    emptyMessage = "No pending event or tracker handovers.",
                )
            }

            if (state.programs.isNotEmpty()) {
                item(key = "search") {
                    DerSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search programs…",
                    )
                }
                item(key = "filter") {
                    DerSegmentedControl(
                        options = listOf(
                            ProgramFilter.ALL to "All",
                            ProgramFilter.TRACKER to "Tracker",
                            ProgramFilter.EVENT to "Event",
                        ),
                        selected = filter,
                        onSelect = { filter = it },
                    )
                }
            }

            when {
                state.loading && state.programs.isEmpty() -> {
                    item(key = "loading") {
                        DerLoadingState(message = "Loading programs…")
                    }
                }
                state.error != null -> {
                    item(key = "error") {
                        DerBanner(
                            message = state.error ?: "Failed to load programs.",
                            tone = DerStatusTone.Danger,
                            actionLabel = "Retry",
                            onAction = viewModel::refresh,
                        )
                    }
                }
                state.programs.isEmpty() -> {
                    item(key = "empty") {
                        DerEmptyState(
                            icon = Icons.Outlined.Edit,
                            title = "No programs available",
                            subtitle = "No tracker or event programs are visible for this facility. Ask an administrator to verify DHIS2 metadata sync.",
                            actionLabel = "Refresh",
                            onAction = viewModel::refresh,
                        )
                    }
                }
                filtered.isEmpty() -> {
                    item(key = "no_matches") {
                        DerEmptyState(
                            icon = Icons.Outlined.Edit,
                            title = "No matching programs",
                            subtitle = "Try adjusting your filter or search terms.",
                            actionLabel = "Reset filters",
                            onAction = {
                                query = ""
                                filter = ProgramFilter.ALL
                            },
                        )
                    }
                }
                else -> {
                    item(key = "header") {
                        DerSectionHeader(
                            title = "Available programs",
                            count = filtered.size,
                        )
                    }
                    items(items = filtered, key = { it.id }) { p ->
                        ProgramRow(p = p, onClick = { onOpen(p.id, p.type) })
                    }
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ProgramRow(p: ProgramSummary, onClick: () -> Unit) {
    val isTracker = p.type == ProgramType.WITH_REGISTRATION
    val palette = DerTheme.colors
    val iconBg = if (isTracker) palette.infoSoft else MaterialTheme.colorScheme.secondaryContainer
    val iconFg = if (isTracker) palette.info else MaterialTheme.colorScheme.onSecondaryContainer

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
                    .background(iconBg, RoundedCornerShape(0.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isTracker) Icons.Outlined.PersonSearch else Icons.AutoMirrored.Outlined.EventNote,
                    contentDescription = null,
                    tint = iconFg,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = p.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                DerStatus(
                    text = if (isTracker) "Tracker" else "Event",
                    tone = if (isTracker) DerStatusTone.Info else DerStatusTone.Success,
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
