package org.der.android.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.Session
import org.der.android.design.DerBrandMark
import org.der.android.design.DerTheme

/** Bottom-nav primary destinations. Rendered by DerShell when
 *  [bottomNav] is non-null — gate / sub-screens that shouldn't
 *  show the bar pass null. */
enum class BottomTab { HOME, APPS, WORKFLOW, SETTINGS }

data class BottomNavSpec(
    val selected: BottomTab,
    val onSelect: (BottomTab) -> Unit,
)

/**
 * Pure top-bar + bottom-nav shell (no Hilt). Caller provides every datum.
 * Prefer [DerAppShell] in runtime code — this entry point exists so
 * @Preview contexts and tests can render the shell deterministically.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DerShell(
    serverHost: String,
    session: Session?,
    facilityName: String? = null,
    online: Boolean = true,
    pendingCount: Int = 0,
    onLauncherClick: () -> Unit = {},
    onStatusClick: (() -> Unit)? = null,
    onSignOut: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    bottomNav: BottomNavSpec? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    var userMenu by remember { mutableStateOf(false) }
    val subtitle = facilityName ?: serverHost.takeIf { it.isNotBlank() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DerBrandMark(size = 32.dp)
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = "DER",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        LiveStatusPill(
                            online = online,
                            pendingCount = pendingCount,
                            onClick = onStatusClick,
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(modifier = Modifier.padding(end = 8.dp)) {
                            UserAvatarButton(
                                session = session,
                                onClick = { userMenu = true },
                            )
                            DropdownMenu(
                                expanded = userMenu,
                                onDismissRequest = { userMenu = false },
                            ) {
                                session?.let { s ->
                                    Column(
                                        modifier = Modifier.padding(
                                            horizontal = 16.dp,
                                            vertical = 10.dp,
                                        ),
                                    ) {
                                        Text(
                                            text = s.displayName?.takeIf { it.isNotBlank() }
                                                ?: s.username,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        val roleText = s.roles.firstOrNull()
                                            ?.removePrefix("ROLE_")
                                            ?.lowercase()
                                            ?.replaceFirstChar { it.uppercase() }
                                        Text(
                                            text = listOfNotNull(roleText, serverHost.takeIf { it.isNotBlank() })
                                                .joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    HorizontalDivider()
                                }
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(Icons.Outlined.AccountCircle, contentDescription = null)
                                    },
                                    text = { Text("Account & Diagnostics") },
                                    onClick = {
                                        userMenu = false
                                        onOpenAccount()
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Info, contentDescription = null)
                                    },
                                    text = { Text("About DER") },
                                    onClick = {
                                        userMenu = false
                                        onOpenAbout()
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.Logout,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = "Sign out",
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    },
                                    onClick = {
                                        userMenu = false
                                        onSignOut()
                                    },
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        },
        bottomBar = {
            bottomNav?.let { spec ->
                Column {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        val itemColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        NavigationBarItem(
                            selected = spec.selected == BottomTab.HOME,
                            onClick = { spec.onSelect(BottomTab.HOME) },
                            icon = {
                                Icon(
                                    if (spec.selected == BottomTab.HOME) Icons.Filled.Home
                                    else Icons.Outlined.Home,
                                    contentDescription = "Home",
                                )
                            },
                            label = { Text("Home") },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = spec.selected == BottomTab.APPS,
                            onClick = { spec.onSelect(BottomTab.APPS) },
                            icon = {
                                Icon(
                                    if (spec.selected == BottomTab.APPS) Icons.Filled.Apps
                                    else Icons.Outlined.Apps,
                                    contentDescription = "Apps",
                                )
                            },
                            label = { Text("Apps") },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = spec.selected == BottomTab.WORKFLOW,
                            onClick = { spec.onSelect(BottomTab.WORKFLOW) },
                            icon = {
                                Icon(
                                    if (spec.selected == BottomTab.WORKFLOW) Icons.Filled.Route
                                    else Icons.Outlined.Route,
                                    contentDescription = "Handovers",
                                )
                            },
                            label = { Text("Handovers") },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = spec.selected == BottomTab.SETTINGS,
                            onClick = { spec.onSelect(BottomTab.SETTINGS) },
                            icon = {
                                Icon(
                                    if (spec.selected == BottomTab.SETTINGS) Icons.Filled.Settings
                                    else Icons.Outlined.Settings,
                                    contentDescription = "Settings",
                                )
                            },
                            label = { Text("Settings") },
                            colors = itemColors,
                        )
                    }
                }
            }
        },
        content = content,
    )
}

/**
 * Hilt-resolved variant. Pulls the live server host, bound facility,
 * session, edge reachability, and pending queue count from [DerShellViewModel].
 */
@Composable
fun DerAppShell(
    online: Boolean? = null,
    onLauncherClick: () -> Unit = {},
    onStatusClick: (() -> Unit)? = null,
    onSignOut: (() -> Unit)? = null,
    onOpenAccount: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    bottomNav: BottomNavSpec? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val vm: DerShellViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    DerShell(
        serverHost = state.serverHost,
        facilityName = state.facilityName,
        session = state.session,
        online = online ?: state.online,
        pendingCount = state.pendingCount,
        onLauncherClick = onLauncherClick,
        onStatusClick = onStatusClick,
        onSignOut = onSignOut ?: { vm.signOut() },
        onOpenAccount = onOpenAccount,
        onOpenAbout = onOpenAbout,
        bottomNav = bottomNav,
        content = content,
    )
}

@Composable
private fun LiveStatusPill(
    online: Boolean,
    pendingCount: Int,
    onClick: (() -> Unit)?,
) {
    val palette = DerTheme.colors
    val (bg, fg, dot) = when {
        !online -> Triple(palette.dangerSoft, palette.dangerInk, palette.danger)
        pendingCount > 0 -> Triple(palette.warningSoft, palette.warningInk, palette.warning)
        else -> Triple(palette.successSoft, palette.successInk, palette.success)
    }
    val label = when {
        !online && pendingCount > 0 -> "Offline · $pendingCount"
        !online -> "Offline"
        pendingCount > 0 -> "$pendingCount queued"
        else -> "Online"
    }
    Surface(
        shape = RoundedCornerShape(0.dp),
        color = bg,
        border = BorderStroke(1.dp, dot.copy(alpha = 0.25f)),
        modifier = Modifier
            .clip(RoundedCornerShape(0.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (pendingCount > 0 && online) {
                Icon(
                    imageVector = Icons.Outlined.Sync,
                    contentDescription = null,
                    tint = dot,
                    modifier = Modifier.size(13.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(dot, CircleShape),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun UserAvatarButton(
    session: Session?,
    onClick: () -> Unit,
) {
    val source = session?.displayName?.takeIf { it.isNotBlank() }
        ?: session?.username?.takeIf { it.isNotBlank() }
        ?: "U"
    val initials = source
        .split(' ', '.', '_', '-')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "U" }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = Modifier.size(34.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = initials,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}
