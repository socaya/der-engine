package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Current session info + list of all server-recognised active sessions
 *  (from `/api/account/listSessions`). Mirrors the web `SessionDetails`. */
@Composable
fun SessionDetailsScreen(
    onBack: () -> Unit,
    viewModel: SessionDetailsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    OpsScaffold(
        title = "Session",
        onBack = onBack,
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()) {
            state.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            state.current?.let { sess ->
                OpsCard("Signed in as") {
                    OpsKeyValue("Display name", sess.displayName.orEmpty())
                    OpsKeyValue("Username", sess.username)
                    OpsKeyValue("Roles", sess.roles.joinToString(", "))
                    OpsKeyValue("Session expires", sess.expiresAt)
                }
            }
            OpsCard("Active sessions on this edge") {
                if (state.others.isEmpty() && !state.refreshing) {
                    Text(
                        text = "The server reports no active sessions.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.others, key = { it.id }) { s ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                OpsKeyValue("Session", s.id.take(8) + "...")
                                s.ip?.takeIf { it.isNotBlank() }
                                    ?.let { OpsKeyValue("IP", it) }
                                s.userAgent?.takeIf { it.isNotBlank() }
                                    ?.let { OpsKeyValue("Agent", it) }
                                s.lastAccessed?.takeIf { it.isNotBlank() }
                                    ?.let { OpsKeyValue("Last used", it) }
                                s.expires?.takeIf { it.isNotBlank() }
                                    ?.let { OpsKeyValue("Expires", it) }
                            }
                        }
                    }
                }
            }
        }
    }
}
