package org.der.android.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.automirrored.outlined.Help
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerCard
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold
import org.der.android.ui.shell.DerShellViewModel

/** Self-service identity + scrollable grouped links to preferences & diagnostics. */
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

    DerSubScreenScaffold(
        title = "Account & Diagnostics",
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
            IdentityCard(
                displayName = shell.session?.displayName ?: shell.session?.username ?: "Operator",
                username = shell.session?.username.orEmpty(),
                roles = shell.session?.roles.orEmpty(),
                serverHost = shell.serverHost,
            )

            DerSectionHeader(title = "Preferences")
            GroupedLinksCard(
                items = listOf(
                    LinkItem(
                        icon = Icons.Outlined.Key,
                        title = "Change password",
                        subtitle = "Rotate your DER sign-in password",
                        onClick = onChangePassword,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.Palette,
                        title = "Appearance & language",
                        subtitle = "Theme (system, light, dark) and locale",
                        onClick = onOpenAppearance,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.Fingerprint,
                        title = "Device security",
                        subtitle = "Biometric unlock preference",
                        onClick = onOpenSecurity,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.Info,
                        title = "About DER",
                        subtitle = "App, server, and device build info",
                        onClick = onOpenAbout,
                    ),
                ),
            )

            DerSectionHeader(title = "Edge diagnostics & support")
            GroupedLinksCard(
                items = listOf(
                    LinkItem(
                        icon = Icons.Outlined.Hub,
                        title = "Network status",
                        subtitle = "Local LAN, DNS, and internet reachability",
                        onClick = onOpenNetworkStatus,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.CloudDone,
                        title = "DHIS2 status",
                        subtitle = "Central DHIS2 reachability and version",
                        onClick = onOpenDhis2Status,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.Storage,
                        title = "DER Storage",
                        subtitle = "Local capture journal and disk usage",
                        onClick = onOpenStorage,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.Schedule,
                        title = "Session details",
                        subtitle = "Current and active sign-ins",
                        onClick = onOpenSessionDetails,
                    ),
                    LinkItem(
                        icon = Icons.Outlined.CalendarMonth,
                        title = "Scheduled events",
                        subtitle = "Upcoming DHIS2 event-stage visits",
                        onClick = onOpenScheduledEvents,
                    ),
                    LinkItem(
                        icon = Icons.AutoMirrored.Outlined.Help,
                        title = "Help",
                        subtitle = "Offline guide to DER on this handheld",
                        onClick = onOpenHelp,
                    ),
                ),
            )

            Spacer(Modifier.height(12.dp))
        }
    }
}

private data class LinkItem(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

@Composable
private fun GroupedLinksCard(items: List<LinkItem>) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { idx, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = item.onClick)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(9.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (idx < items.lastIndex) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 62.dp),
                    )
                }
            }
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
    val initials = displayName
        .split(' ', '.', '_', '-')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "U" }

    DerCard(cornerRadius = 14.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (username.isNotBlank() && username != displayName) {
                    Text(
                        text = "@$username",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val primaryRole = roles.firstOrNull()
                        ?.removePrefix("ROLE_")
                        ?.lowercase()
                        ?.replaceFirstChar { it.uppercase() }
                        ?: "Operator"
                    DerStatus(text = primaryRole, tone = DerStatusTone.Info)
                    if (serverHost.isNotBlank()) {
                        Text(
                            text = serverHost,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
