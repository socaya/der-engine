package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatusTone

private enum class SessionTab { CURRENT, ACTIVE }

@Composable
fun SessionDetailsScreen(
    onBack: () -> Unit,
    viewModel: SessionDetailsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(SessionTab.CURRENT) }

    OpsScaffold(
        title = "Session details",
        onBack = onBack,
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            state.error?.let {
                DerBanner(message = it, tone = DerStatusTone.Danger)
            }

            DerSegmentedControl(
                options = listOf(
                    SessionTab.CURRENT to "Current",
                    SessionTab.ACTIVE to "Active (${state.others.size})",
                ),
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth(),
            )

            when (tab) {
                SessionTab.CURRENT -> state.current?.let { sess ->
                    OpsCard("Signed in as") {
                        OpsKeyValue("Display name", sess.displayName.orEmpty())
                        OpsKeyValue("Username", sess.username)
                        OpsKeyValue("Roles", sess.roles.joinToString(", "))
                        OpsKeyValue("Session expires", sess.expiresAt)
                    }
                }
                SessionTab.ACTIVE -> OpsCard("Active sessions") {
                    if (state.others.isEmpty() && !state.refreshing) {
                        Text(
                            text = "No active sessions.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            state.others.forEachIndexed { idx, s ->
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    OpsKeyValue("Session", s.id.take(8) + "…")
                                    s.ip?.takeIf { it.isNotBlank() }
                                        ?.let { OpsKeyValue("IP", it) }
                                    s.userAgent?.takeIf { it.isNotBlank() }
                                        ?.let { OpsKeyValue("Agent", it) }
                                    s.lastAccessed?.takeIf { it.isNotBlank() }
                                        ?.let { OpsKeyValue("Last used", it) }
                                    s.expires?.takeIf { it.isNotBlank() }
                                        ?.let { OpsKeyValue("Expires", it) }
                                }
                                if (idx < state.others.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
