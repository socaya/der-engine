package org.der.android.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.CapturePending
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerMetricTile
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

/**
 * DER Dashboard — balanced 2x2 KPI grid, manual sync action bar,
 * 7-day capture activity histogram, and recent work feed.
 */
@Composable
fun DashboardScreen(
    onBack: (() -> Unit)? = null,
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val weekTotal = state.activity.sumOf { it.sentCount }

    DerSubScreenScaffold(
        title = "Dashboard",
        subtitle = "Facility edge & capture telemetry",
        onBack = onBack,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!state.edgeReachable && !state.edgeLastError.isNullOrBlank()) {
                DerBanner(
                    title = "Edge unreachable",
                    message = state.edgeLastError!!,
                    tone = DerStatusTone.Danger,
                )
            }

            // Balanced 2x2 KPI grid
            DerSectionHeader(title = "Live status")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DerMetricTile(
                    label = "Edge",
                    value = if (state.edgeReachable) "Reachable" else "Offline",
                    subtitle = "Probes every 10s",
                    icon = if (state.edgeReachable) Icons.Outlined.CloudDone else Icons.Outlined.CloudOff,
                    tone = if (state.edgeReachable) DerStatusTone.Success else DerStatusTone.Danger,
                    modifier = Modifier.weight(1f),
                )
                DerMetricTile(
                    label = "Sync queue",
                    value = if (state.pending == 0) "All sent" else "${state.pending} waiting",
                    subtitle = if (state.pending == 0) "Journal clear" else "Drains online",
                    icon = Icons.Outlined.Sync,
                    tone = when {
                        state.pending == 0 -> DerStatusTone.Success
                        state.pending < 10 -> DerStatusTone.Warning
                        else -> DerStatusTone.Danger
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DerMetricTile(
                    label = "Peer mesh",
                    value = if (state.peers == 0) "0 peers" else "${state.peers} active",
                    subtitle = "DPP/1 over LAN",
                    icon = Icons.Outlined.Hub,
                    tone = if (state.peers > 0) DerStatusTone.Info else DerStatusTone.Muted,
                    modifier = Modifier.weight(1f),
                )
                DerMetricTile(
                    label = "Last 7 days",
                    value = "$weekTotal sent",
                    subtitle = "Synced captures",
                    icon = Icons.Outlined.BarChart,
                    tone = if (weekTotal > 0) DerStatusTone.Success else DerStatusTone.Muted,
                    modifier = Modifier.weight(1f),
                )
            }

            // Drain action card
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Background sync",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Captures drain automatically when online, or trigger an immediate flush now.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = viewModel::drainNow,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Drain now")
                    }
                }
            }

            DerSectionHeader(
                title = "Captures this week",
                trailing = {
                    DerStatus(
                        text = "$weekTotal total",
                        tone = if (weekTotal > 0) DerStatusTone.Info else DerStatusTone.Muted,
                    )
                },
            )
            ActivityChart(state.activity)

            DerSectionHeader(
                title = "Recent work",
                count = state.recent.size.takeIf { it > 0 },
            )
            if (state.recent.isEmpty()) {
                DerEmptyState(
                    icon = Icons.Outlined.History,
                    title = "No recent captures",
                    subtitle = "Captures saved on this device will appear here along with their sync status.",
                )
            } else {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        state.recent.forEachIndexed { idx, entry ->
                            RecentRow(entry)
                            if (idx < state.recent.lastIndex) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RecentRow(entry: CapturePending) {
    val status = entry.summary.substringAfterLast(" · ", "")
    val title = entry.summary.substringBefore(" · ")
    val meta = entry.summary
        .removePrefix(title)
        .removePrefix(" · ")
        .removeSuffix(" · $status")
    val tone = when (status.uppercase()) {
        "SENT" -> DerStatusTone.Success
        "FAILED" -> DerStatusTone.Danger
        "PENDING" -> DerStatusTone.Warning
        else -> DerStatusTone.Muted
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (status.isNotBlank()) {
                DerStatus(text = status, tone = tone)
            }
        }
        val subtitleText = buildString {
            if (meta.isNotBlank()) append("$meta · ")
            append("Attempts: ${entry.attempts}")
        }
        Text(
            text = subtitleText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        entry.lastError?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ActivityChart(days: List<DashboardViewModel.Day>) {
    val total = days.sumOf { it.sentCount }
    DerCard(modifier = Modifier.fillMaxWidth()) {
        if (days.isEmpty() || total == 0) {
            Text(
                text = "No captures sent in the last 7 days.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            return@DerCard
        }
        val max = days.maxOf { it.sentCount }.coerceAtLeast(1)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                days.forEach { d ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Text(
                            text = if (d.sentCount == 0) "" else d.sentCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.size(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(
                                    (84f * (d.sentCount / max.toFloat())).dp
                                        .coerceAtLeast(6.dp),
                                )
                                .background(
                                    color = if (d.sentCount == 0) {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
                                ),
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                days.forEach { d ->
                    Text(
                        text = d.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
