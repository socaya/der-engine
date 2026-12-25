package org.der.android.ui.peers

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.EnrolmentStatus

@Composable
fun PeersScreen(viewModel: PeersViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Peers",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Every device enrolled with this DER edge. Chips show " +
                            "LAN visibility and active peer-to-peer sessions.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                IconButton(onClick = viewModel::refresh, enabled = !state.refreshing) {
                    if (state.refreshing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.padding(4.dp),
                        )
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
            }
            state.error?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.peers.isEmpty() && !state.refreshing) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Text(
                        text = "No other devices registered with this edge yet. " +
                            "Devices appear here once they sign in and the admin " +
                            "approves them.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(items = state.peers, key = { it.deviceId }) { PeerRow(it) }
                }
            }
        }
    }
}

@Composable
private fun PeerRow(peer: PeersViewModel.PeerRow) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = peer.displayName ?: shortId(peer.deviceId),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = peer.deviceId,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusChip(label = statusLabel(peer.status), status = peer.status)
                if (peer.sessionActive) {
                    Chip("Session", tone = ChipTone.Success)
                } else if (peer.lanVisible) {
                    Chip("LAN", tone = ChipTone.Info)
                } else if (peer.registered) {
                    Chip("Server", tone = ChipTone.Neutral)
                }
            }
        }
    }
}

private enum class ChipTone { Success, Info, Neutral, Warning, Danger }

@Composable
private fun Chip(label: String, tone: ChipTone) {
    val color = when (tone) {
        ChipTone.Success -> MaterialTheme.colorScheme.primaryContainer
        ChipTone.Info -> MaterialTheme.colorScheme.secondaryContainer
        ChipTone.Neutral -> MaterialTheme.colorScheme.surfaceVariant
        ChipTone.Warning -> MaterialTheme.colorScheme.tertiaryContainer
        ChipTone.Danger -> MaterialTheme.colorScheme.errorContainer
    }
    val onColor = when (tone) {
        ChipTone.Success -> MaterialTheme.colorScheme.onPrimaryContainer
        ChipTone.Info -> MaterialTheme.colorScheme.onSecondaryContainer
        ChipTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
        ChipTone.Warning -> MaterialTheme.colorScheme.onTertiaryContainer
        ChipTone.Danger -> MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color,
        contentColor = onColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun StatusChip(label: String, status: EnrolmentStatus) {
    val tone = when (status) {
        EnrolmentStatus.APPROVED -> ChipTone.Success
        EnrolmentStatus.PENDING -> ChipTone.Warning
        EnrolmentStatus.BLOCKED -> ChipTone.Danger
        EnrolmentStatus.UNENROLLED, EnrolmentStatus.UNKNOWN -> ChipTone.Neutral
    }
    Chip(label, tone)
}

private fun statusLabel(status: EnrolmentStatus): String = when (status) {
    EnrolmentStatus.APPROVED -> "Approved"
    EnrolmentStatus.PENDING -> "Pending"
    EnrolmentStatus.BLOCKED -> "Blocked"
    EnrolmentStatus.UNENROLLED -> "Unenrolled"
    EnrolmentStatus.UNKNOWN -> "Unknown"
}

private fun shortId(id: String): String =
    if (id.length <= 12) id else "${id.take(8)}..."
