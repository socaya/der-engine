package org.der.android.ui.sync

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
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.data.network.ActivityEntryDto
import org.der.android.core.domain.CapturePending
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

private enum class SyncTab { PENDING, SUBMITTED, ACTIVITY }

/**
 * Three-pane Sync surface: Pending (local queue), Submitted (acknowledged),
 * and Activity (server audit feed). Confirms before discarding unsent items.
 */
@Composable
fun SyncScreen(
    onBack: (() -> Unit)? = null,
    viewModel: SyncViewModel = hiltViewModel(),
) {
    var tab by remember { mutableStateOf(SyncTab.PENDING) }
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val submitted by viewModel.submitted.collectAsStateWithLifecycle()
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    var confirmDiscard by remember { mutableStateOf<CapturePending?>(null) }

    DerSubScreenScaffold(
        title = "Sync",
        subtitle = "Local capture journal & activity",
        onBack = onBack,
        actions = {
            if (tab == SyncTab.ACTIVITY) {
                IconButton(onClick = viewModel::refreshActivity, enabled = !activity.loading) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh activity")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            DerSegmentedControl(
                options = listOf(
                    SyncTab.PENDING to "Pending (${pending.size})",
                    SyncTab.SUBMITTED to "Sent (${submitted.size})",
                    SyncTab.ACTIVITY to "Activity",
                ),
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )

            when (tab) {
                SyncTab.PENDING -> PendingPane(
                    rows = pending,
                    onDrainNow = viewModel::drainNow,
                    onRetry = viewModel::retry,
                    onRequestDiscard = { confirmDiscard = it },
                )
                SyncTab.SUBMITTED -> SubmittedPane(
                    rows = submitted,
                    onRemove = viewModel::discard,
                )
                SyncTab.ACTIVITY -> ActivityPane(
                    state = activity,
                    onRefresh = viewModel::refreshActivity,
                )
            }
        }
    }

    confirmDiscard?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmDiscard = null },
            title = { Text("Discard unsent capture?") },
            text = {
                Text(
                    "This removes the queued capture from this device permanently before it reaches the DER edge. This cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        viewModel.discard(row.id)
                        confirmDiscard = null
                    },
                ) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = null }) { Text("Keep") }
            },
        )
    }
}

@Composable
private fun PendingPane(
    rows: List<CapturePending>,
    onDrainNow: () -> Unit,
    onRetry: (Long) -> Unit,
    onRequestDiscard: (CapturePending) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "drain_bar") {
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (rows.isEmpty()) "All caught up" else "${rows.size} capture(s) queued",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Queued records sync automatically when the edge is reachable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.size(10.dp))
                    Button(
                        onClick = onDrainNow,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Drain")
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            item(key = "empty") {
                DerEmptyState(
                    icon = Icons.Outlined.CloudDone,
                    title = "Nothing waiting to sync",
                    subtitle = "Every capture recorded on this handheld has been delivered to the DER edge.",
                )
            }
        } else {
            items(rows, key = { it.id }) { row ->
                DraftRow(
                    row = row,
                    onRetry = { onRetry(row.id) },
                    onDiscard = { onRequestDiscard(row) },
                )
            }
        }

        item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SubmittedPane(
    rows: List<CapturePending>,
    onRemove: (Long) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (rows.isEmpty()) {
            item(key = "empty") {
                DerEmptyState(
                    icon = Icons.Outlined.CloudDone,
                    title = "No submitted captures yet",
                    subtitle = "Acknowledged captures from this handheld will be listed here.",
                )
            }
        } else {
            items(rows, key = { it.id }) { row ->
                DraftRow(
                    row = row,
                    onRetry = {},
                    onDiscard = { onRemove(row.id) },
                )
            }
        }
        item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ActivityPane(
    state: SyncViewModel.ActivityState,
    onRefresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        state.error?.let { err ->
            item(key = "error") {
                DerBanner(
                    message = err,
                    tone = DerStatusTone.Danger,
                    actionLabel = "Retry",
                    onAction = onRefresh,
                )
            }
        }

        when {
            state.loading && state.entries.isEmpty() -> {
                item(key = "loading") {
                    DerLoadingState(message = "Loading server activity…")
                }
            }
            state.entries.isEmpty() -> {
                item(key = "empty") {
                    DerEmptyState(
                        icon = Icons.Outlined.History,
                        title = "No activity recorded",
                        subtitle = "Recent sync and clinical audit events from the edge appear here.",
                        actionLabel = "Refresh",
                        onAction = onRefresh,
                    )
                }
            }
            else -> {
                items(state.entries, key = { it.auditId }) { entry ->
                    ActivityRow(entry)
                }
            }
        }

        item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ActivityRow(entry: ActivityEntryDto) {
    val tone = when (entry.outcome?.uppercase()) {
        "SUCCESS" -> DerStatusTone.Success
        "FAILURE", "DENIED" -> DerStatusTone.Danger
        else -> DerStatusTone.Info
    }
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = entry.eventType,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                entry.outcome?.let { DerStatus(text = it, tone = tone, showDot = true) }
            }
            entry.summary?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            entry.observedAt?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun DraftRow(
    row: CapturePending,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    val status = row.summary.substringAfterLast(" · ")
    val title = row.summary.substringBefore(" · ")
    val meta = row.summary
        .removePrefix(title)
        .removePrefix(" · ")
        .removeSuffix(" · $status")
    val tone = when (status) {
        "SENT" -> DerStatusTone.Success
        "FAILED" -> DerStatusTone.Danger
        "PENDING" -> DerStatusTone.Warning
        else -> DerStatusTone.Muted
    }

    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                DerStatus(text = status, tone = tone, showDot = true)
            }
            val detail = buildString {
                if (meta.isNotBlank()) append("$meta · ")
                append("Attempts: ${row.attempts}")
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            row.lastError?.let { err ->
                DerBanner(message = err, tone = DerStatusTone.Danger)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (status != "SENT") {
                    OutlinedButton(
                        onClick = onRetry,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("Retry") }
                    TextButton(
                        onClick = onDiscard,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Discard", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    TextButton(onClick = onDiscard) {
                        Text("Remove from list", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
