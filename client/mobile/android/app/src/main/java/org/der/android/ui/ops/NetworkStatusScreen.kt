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

/** Local-network diagnostic. Mirrors the web `NetworkStatus`. */
@Composable
fun NetworkStatusScreen(
    onBack: () -> Unit,
    viewModel: NetworkStatusViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    OpsScaffold(
        title = "Network status",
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
            val s = state.status
            if (s != null) {
                OpsCard("Reachability") {
                    OpsCheckRow("Local access point", s.localApAvailable)
                    OpsCheckRow("Local LAN", s.localLanAvailable)
                    OpsCheckRow("DNS", s.dnsAvailable)
                    OpsCheckRow("Internet", s.internetAvailable)
                    OpsCheckRow("Central DHIS2", s.centralDhis2Available)
                }
                OpsCard("Interface") {
                    OpsKeyValue("State", s.state.orEmpty())
                    OpsKeyValue("Hostname", s.hostname.orEmpty())
                    OpsKeyValue("Gateway", s.gateway.orEmpty())
                    OpsKeyValue("Subnet", s.subnet.orEmpty())
                    OpsKeyValue("Last probe", s.lastProbeAt.orEmpty())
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
        }
    }
}
