package org.der.android.ui.peers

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
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.EnrolmentStatus
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerMetricTile
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold
import org.der.android.design.DerTheme

@Composable
fun PeersScreen(
    onBack: (() -> Unit)? = null,
    viewModel: PeersViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val activeSessions = remember(state.peers) { state.peers.count { it.sessionActive } }
    val lanVisible = remember(state.peers) { state.peers.count { it.lanVisible } }

    DerSubScreenScaffold(
        title = "Peers",
        subtitle = "Clinic LAN peer-to-peer mesh",
        onBack = onBack,
        actions = {
            IconButton(onClick = viewModel::refresh, enabled = !state.refreshing) {
                if (state.refreshing) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh peers")
                }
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
            item(key = "summary") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DerMetricTile(
                        label = "Sessions",
                        value = activeSessions.toString(),
                        icon = Icons.Outlined.Hub,
                        tone = if (activeSessions > 0) DerStatusTone.Success else DerStatusTone.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    DerMetricTile(
                        label = "On LAN",
                        value = lanVisible.toString(),
                        icon = Icons.Outlined.Wifi,
                        tone = if (lanVisible > 0) DerStatusTone.Info else DerStatusTone.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    DerMetricTile(
                        label = "Enrolled",
                        value = state.peers.size.toString(),
                        icon = Icons.Outlined.Devices,
                        tone = DerStatusTone.Muted,
                        modifier = Modifier.weight(1f),
                    )
                }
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

            if (state.peers.isEmpty() && !state.refreshing) {
                item(key = "empty") {
                    DerEmptyState(
                        icon = Icons.Outlined.Hub,
                        title = "No peer devices yet",
                        subtitle = "Other handhelds enrolled and approved on this DER edge appear here for direct workflow handoffs.",
                        actionLabel = "Refresh",
                        onAction = viewModel::refresh,
                    )
                }
            } else {
                item(key = "header") {
                    DerSectionHeader(title = "Facility peers", count = state.peers.size)
                }
                items(items = state.peers, key = { it.deviceId }) { peer ->
                    PeerRow(peer)
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun PeerRow(peer: PeersViewModel.PeerRow) {
    val palette = DerTheme.colors
    val iconBg = when {
        peer.sessionActive -> palette.successSoft
        peer.lanVisible -> palette.infoSoft
        else -> palette.neutralSoft
    }
    val iconFg = when {
        peer.sessionActive -> palette.success
        peer.lanVisible -> palette.info
        else -> palette.neutral
    }

    DerCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(iconBg, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Devices,
                    contentDescription = null,
                    tint = iconFg,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = peer.displayName ?: shortId(peer.deviceId),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = peer.deviceId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DerStatus(
                        text = statusLabel(peer.status),
                        tone = when (peer.status) {
                            EnrolmentStatus.APPROVED -> DerStatusTone.Success
                            EnrolmentStatus.PENDING -> DerStatusTone.Warning
                            EnrolmentStatus.BLOCKED -> DerStatusTone.Danger
                            else -> DerStatusTone.Muted
                        },
                        showDot = true,
                    )
                    when {
                        peer.sessionActive -> DerStatus(text = "WebRTC session", tone = DerStatusTone.Success)
                        peer.lanVisible -> DerStatus(text = "LAN visible", tone = DerStatusTone.Info)
                        peer.registered -> DerStatus(text = "Registered", tone = DerStatusTone.Muted)
                    }
                }
            }
        }
    }
}

private fun statusLabel(status: EnrolmentStatus): String = when (status) {
    EnrolmentStatus.APPROVED -> "Approved"
    EnrolmentStatus.PENDING -> "Pending"
    EnrolmentStatus.BLOCKED -> "Blocked"
    EnrolmentStatus.UNENROLLED -> "Unenrolled"
    EnrolmentStatus.UNKNOWN -> "Unknown"
}

private fun shortId(id: String): String =
    if (id.length <= 12) id else "${id.take(8)}…"
