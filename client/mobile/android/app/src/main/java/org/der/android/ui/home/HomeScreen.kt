package org.der.android.ui.home

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.Session
import org.der.android.design.DerBanner
import org.der.android.design.DerMetricTile
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerTheme
import org.der.android.ui.shell.BottomNavSpec
import org.der.android.ui.shell.DerAppShell
import org.der.android.ui.shell.DerShell
import org.der.android.ui.shell.LauncherTile
import org.der.android.ui.shell.LauncherTiles

@Composable
fun HomeScreen(
    onNavigate: (route: String) -> Unit,
    onSignedOut: () -> Unit = {},
    bottomNav: BottomNavSpec? = null,
    onOpenAccount: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val expiry by viewModel.expiry.collectAsStateWithLifecycle()
    val renewing by viewModel.renewing.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    HomeContent(
        session = session,
        summary = summary,
        tiles = LauncherTiles.forSession(session),
        expiry = expiry,
        renewing = renewing,
        onKeepSignedIn = viewModel::keepSignedIn,
        onTile = onNavigate,
        onSignOut = { viewModel.signOut(onSignedOut) },
        shell = { body ->
            DerAppShell(
                onStatusClick = { onNavigate("sync") },
                onSignOut = { viewModel.signOut(onSignedOut) },
                onOpenAccount = onOpenAccount,
                onOpenAbout = onOpenAbout,
                bottomNav = bottomNav,
                content = body,
            )
        },
    )
}

@Composable
private fun HomeContent(
    session: Session?,
    summary: HomeViewModel.OperationalSummary = HomeViewModel.OperationalSummary(),
    tiles: List<LauncherTile>,
    expiry: HomeViewModel.ExpiryState = HomeViewModel.ExpiryState.None,
    renewing: Boolean = false,
    onKeepSignedIn: () -> Unit = {},
    onTile: (String) -> Unit,
    onSignOut: () -> Unit,
    shell: @Composable (content: @Composable (PaddingValues) -> Unit) -> Unit = { body ->
        DerAppShell(onSignOut = onSignOut, content = body)
    },
) {
    val queuedTotal = summary.pendingCount + summary.failedCount

    shell { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (expiry is HomeViewModel.ExpiryState.ExpiringSoon ||
                expiry is HomeViewModel.ExpiryState.Expired
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "expiry_banner") {
                    SessionExpiryBanner(
                        state = expiry,
                        renewing = renewing,
                        onKeepSignedIn = onKeepSignedIn,
                    )
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "welcome") {
                WelcomeHeader(
                    session = session,
                    facilityName = summary.facilityName,
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "status_strip") {
                OperationalStatusStrip(
                    summary = summary,
                    onOpenDashboard = { onTile("dashboard") },
                    onOpenSync = { onTile("sync") },
                    onOpenPeers = { onTile("peers") },
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "section_workspaces") {
                DerSectionHeader(
                    title = "Workspaces",
                    count = tiles.size,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            items(items = tiles, key = { it.id }) { tile ->
                val badge = when {
                    tile.id == "sync" && summary.failedCount > 0 ->
                        "${summary.failedCount} failed" to DerStatusTone.Danger
                    tile.id == "sync" && queuedTotal > 0 ->
                        "$queuedTotal queued" to DerStatusTone.Warning
                    tile.id == "peers" && summary.peerCount > 0 ->
                        "${summary.peerCount} active" to DerStatusTone.Success
                    else -> null
                }
                WorkspaceTileCard(
                    tile = tile,
                    badge = badge,
                    onClick = { onTile(tile.route) },
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "bottom_spacer") {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun WelcomeHeader(
    session: Session?,
    facilityName: String?,
) {
    val name = session?.displayName
        ?.takeIf { it.isNotBlank() }
        ?: session?.username?.takeIf { it.isNotBlank() }
        ?: "Operator"
    val role = session?.roles?.firstOrNull()?.removePrefix("ROLE_")?.lowercase()
        ?.replaceFirstChar { it.uppercase() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Welcome, $name",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (role != null) {
                DerStatus(text = role, tone = DerStatusTone.Info)
            }
            if (!facilityName.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Apartment,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = facilityName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OperationalStatusStrip(
    summary: HomeViewModel.OperationalSummary,
    onOpenDashboard: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenPeers: () -> Unit,
) {
    val queued = summary.pendingCount + summary.failedCount
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DerMetricTile(
            label = "Edge",
            value = if (summary.edgeOnline) "Online" else "Offline",
            icon = if (summary.edgeOnline) Icons.Outlined.CloudDone else Icons.Outlined.CloudOff,
            tone = if (summary.edgeOnline) DerStatusTone.Success else DerStatusTone.Danger,
            onClick = onOpenDashboard,
            modifier = Modifier.weight(1f),
        )
        DerMetricTile(
            label = "Queue",
            value = if (queued == 0) "Synced" else queued.toString(),
            icon = Icons.Outlined.Sync,
            tone = when {
                summary.failedCount > 0 -> DerStatusTone.Danger
                queued > 0 -> DerStatusTone.Warning
                else -> DerStatusTone.Success
            },
            onClick = onOpenSync,
            modifier = Modifier.weight(1f),
        )
        DerMetricTile(
            label = "Peers",
            value = summary.peerCount.toString(),
            icon = Icons.Outlined.Hub,
            tone = if (summary.peerCount > 0) DerStatusTone.Info else DerStatusTone.Muted,
            onClick = onOpenPeers,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SessionExpiryBanner(
    state: HomeViewModel.ExpiryState,
    renewing: Boolean,
    onKeepSignedIn: () -> Unit,
) {
    val expired = state is HomeViewModel.ExpiryState.Expired
    val minsLeft = (state as? HomeViewModel.ExpiryState.ExpiringSoon)?.minutesLeft ?: 0
    val message = when {
        expired -> stringResource(org.der.android.design.R.string.session_expired)
        minsLeft == 1 -> stringResource(org.der.android.design.R.string.session_expiring_soon_one)
        else -> stringResource(org.der.android.design.R.string.session_expiring_soon, minsLeft)
    }
    DerBanner(
        message = message,
        tone = if (expired) DerStatusTone.Danger else DerStatusTone.Warning,
        actionLabel = if (!expired) {
            if (renewing) stringResource(org.der.android.design.R.string.session_renewing)
            else stringResource(org.der.android.design.R.string.session_keep_signed_in)
        } else null,
        onAction = if (!expired && !renewing) onKeepSignedIn else null,
    )
}

@Composable
private fun WorkspaceTileCard(
    tile: LauncherTile,
    badge: Pair<String, DerStatusTone>?,
    onClick: () -> Unit,
) {
    val (iconBg, iconFg) = tileIconPalette(tile.id)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 126.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(iconBg, RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = tile.icon,
                        contentDescription = null,
                        tint = iconFg,
                        modifier = Modifier.size(22.dp),
                    )
                }
                if (badge != null) {
                    DerStatus(text = badge.first, tone = badge.second)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tile.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tile.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun tileIconPalette(tileId: String): Pair<Color, Color> {
    val palette = DerTheme.colors
    return when (tileId) {
        "data-entry" -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        "capture" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        "workflow" -> palette.infoSoft to palette.info
        "dashboard" -> palette.infoSoft to palette.info
        "approvals" -> palette.warningSoft to palette.warning
        "peers" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        "sync" -> palette.successSoft to palette.success
        "devices" -> palette.neutralSoft to palette.neutral
        else -> palette.neutralSoft to palette.neutral
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeChwPreview() {
    DerTheme {
        val session = Session(
            userId = "u1", username = "chw.jane",
            displayName = "Jane C.",
            roles = listOf("ROLE_CHW"),
            expiresAt = "2026-11-23T00:00:00Z",
        )
        HomeContent(
            session = session,
            summary = HomeViewModel.OperationalSummary(
                facilityName = "Mulago Clinic",
                edgeOnline = true,
                pendingCount = 2,
                peerCount = 3,
            ),
            tiles = LauncherTiles.forSession(session),
            onTile = {},
            onSignOut = {},
            shell = { body ->
                DerShell(
                    serverHost = "der.local",
                    facilityName = "Mulago Clinic",
                    session = session,
                    pendingCount = 2,
                    onSignOut = {},
                    content = body,
                )
            },
        )
    }
}
