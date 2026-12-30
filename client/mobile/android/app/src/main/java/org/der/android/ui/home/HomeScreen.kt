package org.der.android.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.HandoverItem
import org.der.android.core.domain.HandoverSnapshot
import org.der.android.core.domain.Session
import org.der.android.design.DerBanner
import org.der.android.design.DerDomainTab
import org.der.android.design.DerHandoverSection
import org.der.android.design.DerHandoverUiItem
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
    val handovers by viewModel.handovers.collectAsStateWithLifecycle()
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
        handovers = handovers,
        tiles = LauncherTiles.forSession(session),
        expiry = expiry,
        renewing = renewing,
        onKeepSignedIn = viewModel::keepSignedIn,
        onTile = onNavigate,
        onRefreshHandovers = viewModel::refreshHandovers,
        onOpenHandover = { item ->
            viewModel.markHandoverOpened(item)
            onNavigate(viewModel.resolveRouteForHandover(item))
        },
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
    handovers: HandoverSnapshot = HandoverSnapshot(),
    tiles: List<LauncherTile>,
    expiry: HomeViewModel.ExpiryState = HomeViewModel.ExpiryState.None,
    renewing: Boolean = false,
    onKeepSignedIn: () -> Unit = {},
    onTile: (String) -> Unit,
    onRefreshHandovers: () -> Unit = {},
    onOpenHandover: (HandoverItem) -> Unit = {},
    onSignOut: () -> Unit,
    shell: @Composable (content: @Composable (PaddingValues) -> Unit) -> Unit = { body ->
        DerAppShell(onSignOut = onSignOut, content = body)
    },
) {
    val queuedTotal = summary.pendingCount + summary.failedCount
    var selectedDomain by remember { mutableStateOf("ALL") }
    val filteredHandovers = remember(handovers.incoming, selectedDomain) {
        when (selectedDomain) {
            "AGGREGATE" -> handovers.incomingFor(setOf(DataDomain.AGGREGATE))
            "EVENT" -> handovers.incomingFor(setOf(DataDomain.EVENT))
            "TRACKER" -> handovers.incomingFor(setOf(DataDomain.TRACKER))
            else -> handovers.incoming
        }
    }
    val handoverUiItems = remember(filteredHandovers) {
        filteredHandovers.map { item ->
            val transition = listOfNotNull(
                item.fromStepName?.takeIf { it.isNotBlank() },
                item.toStepName?.takeIf { it.isNotBlank() },
            ).joinToString(" → ")
            DerHandoverUiItem(
                id = item.handoverId,
                title = "${item.workflowName} · ${item.businessKey}",
                subtitle = transition.ifBlank { item.toRole ?: "Incoming handover" },
                domainLabel = item.dataDomain.label,
                transport = item.transport,
                note = item.note,
            )
        }
    }
    val domainTabs = remember(handovers.countsByDomain, handovers.incoming.size) {
        listOf(
            DerDomainTab("ALL", "All", handovers.incoming.size),
            DerDomainTab("AGGREGATE", "Aggregate", handovers.countsByDomain[DataDomain.AGGREGATE] ?: 0),
            DerDomainTab("EVENT", "Events", handovers.countsByDomain[DataDomain.EVENT] ?: 0),
            DerDomainTab("TRACKER", "Tracker", handovers.countsByDomain[DataDomain.TRACKER] ?: 0),
        )
    }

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

            item(span = { GridItemSpan(maxLineSpan) }, key = "home_handovers") {
                DerHandoverSection(
                    title = "Queue & handovers",
                    items = handoverUiItems,
                    online = handovers.online && summary.edgeOnline,
                    connectedPeers = maxOf(handovers.connectedPeers, summary.peerCount),
                    loading = handovers.loading,
                    offlineQueueCount = queuedTotal,
                    domainTabs = domainTabs,
                    selectedDomainKey = selectedDomain,
                    onSelectDomain = { selectedDomain = it },
                    onOpenItem = { ui ->
                        filteredHandovers.firstOrNull { it.handoverId == ui.id }?.let(onOpenHandover)
                    },
                    onRefresh = onRefreshHandovers,
                    onViewAll = { onTile("workflow") },
                    emptyMessage = "No pending handovers in this queue.",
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
                    tile.id == "workflow" && handovers.totalIncoming > 0 ->
                        "${handovers.totalIncoming} pending" to DerStatusTone.Info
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
    val subtitle = listOfNotNull(role, facilityName?.takeIf { it.isNotBlank() })
        .joinToString(" · ")

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Welcome, $name",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(0.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 112.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(
                    imageVector = tile.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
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
