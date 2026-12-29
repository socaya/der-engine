package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import org.der.android.design.DerSegmentedControl

private enum class Dhis2Tab { REACHABILITY, COMPATIBILITY }

@Composable
fun Dhis2StatusScreen(
    onBack: () -> Unit,
    viewModel: Dhis2StatusViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(Dhis2Tab.REACHABILITY) }

    OpsScaffold(
        title = "DHIS2 status",
        onBack = onBack,
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            state.error?.let { err ->
                Text(
                    err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            DerSegmentedControl(
                options = listOf(
                    Dhis2Tab.REACHABILITY to "Reachability",
                    Dhis2Tab.COMPATIBILITY to "Compatibility",
                ),
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth(),
            )

            when (tab) {
                Dhis2Tab.REACHABILITY -> state.ping?.let { p ->
                    OpsCard("Reachability") {
                        OpsCheckRow("Central DHIS2 reachable", p.reachable)
                        OpsKeyValue("Observed version", p.observedVersion.orEmpty())
                        OpsKeyValue("Latency", p.latencyMs?.let { "$it ms" }.orEmpty())
                        OpsKeyValue("Probed at", p.probedAt.orEmpty())
                        p.message?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Dhis2Tab.COMPATIBILITY -> state.compat?.let { c ->
                    OpsCard("Compatibility") {
                        OpsKeyValue("Status", c.status.orEmpty())
                        OpsKeyValue("Observed", c.observedVersion.orEmpty())
                        OpsKeyValue("Pinned", c.pinnedVersion.orEmpty())
                        OpsKeyValue("Revision", c.revision.orEmpty())
                        OpsKeyValue("Built", c.buildTime.orEmpty())
                        c.message?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
