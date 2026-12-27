package org.der.android.feature.capture

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.EventRow
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerClickableCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerOrgUnitField
import org.der.android.design.DerOrgUnitOption
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

/**
 * Event list for an event (`WITHOUT_REGISTRATION`) program.
 */
@Composable
fun EventListScreen(
    onNewEvent: () -> Unit,
    onOpenEvent: (eventUid: String) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: EventListViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    DerSubScreenScaffold(
        title = state.program?.displayName ?: "Events",
        subtitle = "Event programme",
        onBack = onBack,
        actions = {
            IconButton(
                onClick = viewModel::refresh,
                enabled = !state.loading && state.orgUnit.isNotBlank(),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh events")
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewEvent,
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("New event") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 16.dp,
                bottom = 92.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "controls") {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DerOrgUnitField(
                            selectedId = state.orgUnit,
                            available = state.availableOrgUnits.map {
                                DerOrgUnitOption(it.id, it.displayName)
                            },
                            onSelect = viewModel::onOrgUnit,
                        )
                        Button(
                            enabled = !state.loading && state.orgUnit.isNotBlank(),
                            onClick = viewModel::refresh,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) {
                            Text(
                                if (state.loading) "Loading…" else "Load events",
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            item(key = "filter") {
                DerSegmentedControl(
                    options = listOf(
                        EventListViewModel.StatusFilter.ALL to "All",
                        EventListViewModel.StatusFilter.ACTIVE to "Active",
                        EventListViewModel.StatusFilter.SCHEDULE to "Scheduled",
                        EventListViewModel.StatusFilter.COMPLETED to "Done",
                    ),
                    selected = state.filter,
                    onSelect = viewModel::onFilter,
                )
            }

            state.error?.let { err ->
                item(key = "error") {
                    DerBanner(
                        message = err,
                        tone = DerStatusTone.Danger,
                        actionLabel = "Retry",
                        onAction = viewModel::refresh,
                    )
                }
            }

            if (state.loading && state.events.isEmpty()) {
                item(key = "loading") {
                    DerLoadingState(message = "Loading facility events…")
                }
            } else if (state.visibleEvents.isNotEmpty()) {
                item(key = "header") {
                    DerSectionHeader(
                        title = "Captured events",
                        count = state.visibleEvents.size,
                    )
                }
                items(items = state.visibleEvents, key = { it.event }) { ev ->
                    EventRowCard(
                        ev = ev,
                        busyCompleting = state.completing == ev.event,
                        onClick = { onOpenEvent(ev.event) },
                        onComplete = { viewModel.complete(ev) },
                    )
                }
            } else if (!state.loading && state.orgUnit.isNotBlank()) {
                item(key = "empty") {
                    DerEmptyState(
                        icon = Icons.AutoMirrored.Outlined.EventNote,
                        title = "No events found",
                        subtitle = "No events match this filter for the selected organisation unit.",
                        actionLabel = "Capture new event",
                        onAction = onNewEvent,
                    )
                }
            }
        }
    }
}

@Composable
private fun EventRowCard(
    ev: EventRow,
    busyCompleting: Boolean,
    onClick: () -> Unit,
    onComplete: () -> Unit,
) {
    val isScheduled = (ev.status ?: "").equals("SCHEDULE", true)
    DerClickableCard(
        onClick = onClick,
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ev.occurredAt?.take(10) ?: "Event",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = ev.event,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ev.status?.let { s ->
                    DerStatus(
                        text = s.lowercase().replaceFirstChar { it.uppercase() },
                        tone = when (s.uppercase()) {
                            "ACTIVE" -> DerStatusTone.Info
                            "COMPLETED" -> DerStatusTone.Success
                            "SCHEDULE" -> DerStatusTone.Warning
                            else -> DerStatusTone.Muted
                        },
                        showDot = true,
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isScheduled) {
                FilledTonalButton(
                    onClick = onComplete,
                    enabled = !busyCompleting,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(if (busyCompleting) "Completing…" else "Mark complete")
                }
            }
        }
    }
}
