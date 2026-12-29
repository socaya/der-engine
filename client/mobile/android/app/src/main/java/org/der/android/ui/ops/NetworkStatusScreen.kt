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

private enum class NetworkTab { REACHABILITY, INTERFACE }

@Composable
fun NetworkStatusScreen(
    onBack: () -> Unit,
    viewModel: NetworkStatusViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(NetworkTab.REACHABILITY) }

    OpsScaffold(
        title = "Network status",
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

            val s = state.status
            if (s != null) {
                DerSegmentedControl(
                    options = listOf(
                        NetworkTab.REACHABILITY to "Reachability",
                        NetworkTab.INTERFACE to "Interface",
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.fillMaxWidth(),
                )

                when (tab) {
                    NetworkTab.REACHABILITY -> {
                        OpsCard("Reachability") {
                            OpsCheckRow("Local access point", s.localApAvailable)
                            OpsCheckRow("Local LAN", s.localLanAvailable)
                            OpsCheckRow("DNS", s.dnsAvailable)
                            OpsCheckRow("Internet", s.internetAvailable)
                            OpsCheckRow("Central DHIS2", s.centralDhis2Available)
                        }
                        if (s.warnings.isNotEmpty()) {
                            OpsCard("Warnings") {
                                s.warnings.forEach {
                                    Text(
                                        text = "• $it",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                    NetworkTab.INTERFACE -> OpsCard("Interface") {
                        OpsKeyValue("State", s.state.orEmpty())
                        OpsKeyValue("Hostname", s.hostname.orEmpty())
                        OpsKeyValue("Gateway", s.gateway.orEmpty())
                        OpsKeyValue("Subnet", s.subnet.orEmpty())
                        OpsKeyValue("Last probe", s.lastProbeAt.orEmpty())
                    }
                }
            }
        }
    }
}
