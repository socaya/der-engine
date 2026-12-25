package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** DHIS2 reachability + version-compat. Mirrors the web `Dhis2Status`. */
@Composable
fun Dhis2StatusScreen(
    onBack: () -> Unit,
    viewModel: Dhis2StatusViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    OpsScaffold(
        title = "DHIS2 status",
        onBack = onBack,
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()) {
            state.error?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            state.ping?.let { p ->
                OpsCard("Reachability") {
                    OpsCheckRow("Central DHIS2 reachable", p.reachable)
                    OpsKeyValue("Observed version", p.observedVersion.orEmpty())
                    OpsKeyValue("Latency",
                        p.latencyMs?.let { "$it ms" }.orEmpty())
                    OpsKeyValue("Probed at", p.probedAt.orEmpty())
                    p.message?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            state.compat?.let { c ->
                OpsCard("Compatibility") {
                    OpsKeyValue("Status", c.status.orEmpty())
                    OpsKeyValue("Observed", c.observedVersion.orEmpty())
                    OpsKeyValue("Pinned", c.pinnedVersion.orEmpty())
                    OpsKeyValue("Revision", c.revision.orEmpty())
                    OpsKeyValue("Built", c.buildTime.orEmpty())
                    c.message?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
