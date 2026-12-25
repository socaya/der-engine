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

/** Local storage inspector. Mirrors the web `DerStorage` -- but
 *  Android has no OPFS/OS-vault concept; what we show is the
 *  capture-journal state + the app's data/cache footprint. */
@Composable
fun DerStorageScreen(
    onBack: () -> Unit,
    viewModel: DerStorageViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    OpsScaffold(
        title = "DER Storage",
        onBack = onBack,
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()) {
            OpsCard("Capture journal") {
                OpsKeyValue("Pending", state.pendingCount.toString())
                OpsKeyValue("Submitted", state.sentCount.toString())
                OpsKeyValue("Failed", state.failedCount.toString())
            }
            OpsCard("App footprint on disk") {
                OpsKeyValue("Data", DerStorageViewModel.formatBytes(state.dataBytes))
                OpsKeyValue("Cache", DerStorageViewModel.formatBytes(state.cacheBytes))
                Text(
                    text = "Data is the journal + DataStore + Hilt state; " +
                        "cache is HTTP response cache + ephemera. Both are " +
                        "wiped by 'Clear local data' in Settings.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OpsCard("Bound server + identity") {
                OpsKeyValue("Server URL", state.serverUrl)
                OpsKeyValue("Device ID", state.deviceId)
            }
        }
    }
}
