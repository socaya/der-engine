package org.der.android.ui.shell

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.Session

/**
 * Pure top-bar shell (no Hilt). Caller provides every datum. Prefer
 * [DerAppShell] in app code -- this entry point exists so @Preview
 * contexts and tests can render the bar without a NavBackStackEntry.
 */
/** Bottom-nav primary destinations. Rendered by DerShell when
 *  [bottomNav] is non-null -- gate / sub-screens that shouldn't
 *  show the bar pass null. */
enum class BottomTab { HOME, APPS, WORKFLOW, SETTINGS }

data class BottomNavSpec(
    val selected: BottomTab,
    val onSelect: (BottomTab) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DerShell(
    serverHost: String,
    session: Session?,
    online: Boolean = true,
    onLauncherClick: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    bottomNav: BottomNavSpec? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    var userMenu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "DER",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (serverHost.isNotBlank()) {
                            Spacer(Modifier.width(12.dp))
                            ServerHostChip(host = serverHost)
                        }
                        session?.let {
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = it.displayName ?: it.username,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    Icon(
                        imageVector = if (online) Icons.Outlined.CloudDone
                                       else Icons.Outlined.CloudOff,
                        contentDescription = if (online) "Online" else "Offline",
                        tint = if (online) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp).size(22.dp),
                    )
                    IconButton(onClick = onLauncherClick) {
                        Icon(
                            imageVector = Icons.Outlined.Apps,
                            contentDescription = "Open launcher",
                        )
                    }
                    IconButton(onClick = { userMenu = true }) {
                        Icon(
                            imageVector = Icons.Outlined.AccountCircle,
                            contentDescription = "Account menu",
                        )
                    }
                    DropdownMenu(
                        expanded = userMenu,
                        onDismissRequest = { userMenu = false },
                    ) {
                        session?.let {
                            DropdownMenuItem(
                                text = { Text(it.displayName ?: it.username) },
                                onClick = { userMenu = false },
                                enabled = false,
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Account") },
                            onClick = {
                                userMenu = false
                                onOpenAccount()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("About DER") },
                            onClick = {
                                userMenu = false
                                onOpenAbout()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Sign out") },
                            onClick = {
                                userMenu = false
                                onSignOut()
                            },
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        bottomBar = {
            bottomNav?.let { spec ->
                NavigationBar {
                    NavigationBarItem(
                        selected = spec.selected == BottomTab.HOME,
                        onClick = { spec.onSelect(BottomTab.HOME) },
                        icon = { Icon(Icons.Outlined.Home, contentDescription = "Home") },
                        label = { Text("Home") },
                    )
                    NavigationBarItem(
                        selected = spec.selected == BottomTab.APPS,
                        onClick = { spec.onSelect(BottomTab.APPS) },
                        icon = { Icon(Icons.Outlined.Apps, contentDescription = "Apps") },
                        label = { Text("Apps") },
                    )
                    NavigationBarItem(
                        selected = spec.selected == BottomTab.WORKFLOW,
                        onClick = { spec.onSelect(BottomTab.WORKFLOW) },
                        icon = { Icon(Icons.Outlined.Route, contentDescription = "Workflow") },
                        label = { Text("Workflow") },
                    )
                    NavigationBarItem(
                        selected = spec.selected == BottomTab.SETTINGS,
                        onClick = { spec.onSelect(BottomTab.SETTINGS) },
                        icon = { Icon(Icons.Outlined.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") },
                    )
                }
            }
        },
        content = content,
    )
}

/**
 * Hilt-resolved variant. Pulls the current server host + session
 * from [DerShellViewModel] so callers don't have to wire two
 * repositories separately. If [onSignOut] is null the shell wires
 * the sign-out menu item to the bootstrap gate's own signOut.
 */
@Composable
fun DerAppShell(
    online: Boolean = true,
    onLauncherClick: () -> Unit = {},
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
        session = state.session,
        online = online,
        onLauncherClick = onLauncherClick,
        onSignOut = onSignOut ?: { vm.signOut() },
        onOpenAccount = onOpenAccount,
        onOpenAbout = onOpenAbout,
        bottomNav = bottomNav,
        content = content,
    )
}

@Composable
private fun ServerHostChip(host: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = host,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
