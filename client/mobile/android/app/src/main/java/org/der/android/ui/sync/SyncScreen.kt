package org.der.android.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.data.network.ActivityEntryDto
import org.der.android.core.domain.CapturePending
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone

/**
 * Three-tab Sync surface.
 *
 *   - **Pending** — captures the local journal still has to send
 *     (PENDING + FAILED). Equivalent to the web's OfflineQueue.
 *   - **Submitted** — captures the server has acknowledged (SENT).
 *     Equivalent to the web's SubmittedReview.
 *   - **Activity** — DER server audit feed. Equivalent to the
 *     web's RecentWork.
 */
@Composable
fun SyncScreen(viewModel: SyncViewModel = hiltViewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text(
                    text = "Sync",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "What's queued locally, what the server has, and what " +
                        "happened recently.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 },
                    text = { Text("Pending") })
                Tab(selected = tab == 1, onClick = { tab = 1 },
                    text = { Text("Submitted") })
                Tab(selected = tab == 2, onClick = { tab = 2 },
                    text = { Text("Activity") })
            }
            Box(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
                when (tab) {
                    0 -> PendingPane(viewModel)
                    1 -> SubmittedPane(viewModel)
                    else -> ActivityPane(viewModel)
                }
            }
        }
    }
}

@Composable
private fun PendingPane(viewModel: SyncViewModel) {
    val rows by viewModel.pending.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = viewModel::drainNow) { Text("Drain now") }
            Text(
                text = "${rows.size} waiting",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (rows.isEmpty()) {
            Text(
                text = "Nothing waiting to sync.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rows, key = { it.id }) { row ->
                    DraftRow(
                        row = row,
                        onRetry = { viewModel.retry(row.id) },
                        onDiscard = { viewModel.discard(row.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SubmittedPane(viewModel: SyncViewModel) {
    val rows by viewModel.submitted.collectAsStateWithLifecycle()
    if (rows.isEmpty()) {
        Text(
            text = "No captures submitted from this device yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(rows, key = { it.id }) { row ->
            DraftRow(
                row = row,
                onRetry = { viewModel.retry(row.id) },
                onDiscard = { viewModel.discard(row.id) },
            )
        }
    }
}

@Composable
private fun ActivityPane(viewModel: SyncViewModel) {
    val state by viewModel.activity.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = viewModel::refreshActivity, enabled = !state.loading) {
                Text(if (state.loading) "Loading..." else "Refresh")
            }
            Text(
                text = "${state.entries.size} entries",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        state.error?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (state.loading && state.entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return
        }
        if (state.entries.isEmpty() && !state.loading) {
            Text(
                text = "No activity recorded yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.entries, key = { it.auditId }) { entry -> ActivityRow(entry) }
        }
    }
}

@Composable
private fun ActivityRow(entry: ActivityEntryDto) {
    val tone = when (entry.outcome?.uppercase()) {
        "SUCCESS" -> DerStatusTone.Success
        "FAILURE", "DENIED" -> DerStatusTone.Danger
        else -> DerStatusTone.Info
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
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
                    modifier = Modifier.weight(1f),
                )
                entry.outcome?.let { DerStatus(text = it, tone = tone) }
            }
            entry.summary?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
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
    val tone = when (status) {
        "SENT" -> DerStatusTone.Success
        "FAILED" -> DerStatusTone.Danger
        "PENDING" -> DerStatusTone.Info
        else -> DerStatusTone.Muted
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = row.summary.substringBefore(" · "),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                DerStatus(text = status, tone = tone)
            }
            Text(
                text = row.summary.removePrefix(row.summary.substringBefore(" · "))
                    .removePrefix(" · ")
                    .removeSuffix(" · $status"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            row.lastError?.let { err ->
                Text(
                    text = "Last error: $err",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                text = "Attempts: ${row.attempts}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (status != "SENT") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRetry) { Text("Retry") }
                    TextButton(onClick = onDiscard) { Text("Discard") }
                }
            } else {
                TextButton(onClick = onDiscard) { Text("Remove from list") }
            }
        }
    }
}
