package org.der.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Help
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import org.der.android.ui.shell.DerShellViewModel

/** Self-service identity + links to related settings surfaces. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountPreferencesScreen(
    onBack: () -> Unit,
    onChangePassword: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenNetworkStatus: () -> Unit,
    onOpenDhis2Status: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenScheduledEvents: () -> Unit,
    onOpenSessionDetails: () -> Unit,
    onOpenHelp: () -> Unit,
    shellViewModel: DerShellViewModel = hiltViewModel(),
) {
    val shell by shellViewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text("Account") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IdentityCard(
                displayName = shell.session?.displayName ?: shell.session?.username ?: "operator",
                username = shell.session?.username.orEmpty(),
                roles = shell.session?.roles.orEmpty(),
                serverHost = shell.serverHost,
            )
            Text(
                text = "Preferences",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.AccountCircle,
                title = "Change password",
                subtitle = "Rotate your DER sign-in password.",
                onClick = onChangePassword,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Palette,
                title = "Appearance & language",
                subtitle = "Theme (light/dark) and locale.",
                onClick = onOpenAppearance,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Fingerprint,
                title = "Device security",
                subtitle = "Biometric unlock preference.",
                onClick = onOpenSecurity,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Info,
                title = "About DER",
                subtitle = "Version and build info.",
                onClick = onOpenAbout,
            )
            Text(
                text = "Diagnostics",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Hub,
                title = "Network status",
                subtitle = "Local LAN, DNS, internet reachability.",
                onClick = onOpenNetworkStatus,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.CloudDone,
                title = "DHIS2 status",
                subtitle = "Central DHIS2 reachability + version.",
                onClick = onOpenDhis2Status,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Storage,
                title = "DER Storage",
                subtitle = "Local capture journal + disk footprint.",
                onClick = onOpenStorage,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Schedule,
                title = "Session details",
                subtitle = "Current + other active sign-ins.",
                onClick = onOpenSessionDetails,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.CalendarMonth,
                title = "Scheduled events",
                subtitle = "Upcoming DHIS2 event-stage visits.",
                onClick = onOpenScheduledEvents,
            )
            SettingsLinkRow(
                icon = Icons.Outlined.Help,
                title = "Help",
                subtitle = "In-app guide to DER on this handheld.",
                onClick = onOpenHelp,
            )
        }
    }
}

@Composable
private fun IdentityCard(
    displayName: String,
    username: String,
    roles: List<String>,
    serverHost: String,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp),
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AccountCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (username.isNotBlank() && username != displayName) {
                    Text(
                        text = "@$username",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val roleLabel = roles
                    .map { it.removePrefix("ROLE_").lowercase().replaceFirstChar { c -> c.uppercase() } }
                    .joinToString(" · ")
                    .ifBlank { "operator" }
                Text(
                    text = "$roleLabel · $serverHost",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsLinkRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
