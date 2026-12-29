package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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

private enum class StorageTab { JOURNAL, FOOTPRINT }

@Composable
fun DerStorageScreen(
    onBack: () -> Unit,
    viewModel: DerStorageViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(StorageTab.JOURNAL) }

    OpsScaffold(
        title = "DER Storage",
        onBack = onBack,
        refreshing = state.refreshing,
        onRefresh = viewModel::refresh,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            DerSegmentedControl(
                options = listOf(
                    StorageTab.JOURNAL to "Journal",
                    StorageTab.FOOTPRINT to "Disk & identity",
                ),
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth(),
            )

            when (tab) {
                StorageTab.JOURNAL -> OpsCard("Capture journal") {
                    OpsKeyValue("Pending", state.pendingCount.toString())
                    OpsKeyValue("Submitted", state.sentCount.toString())
                    OpsKeyValue("Failed", state.failedCount.toString())
                }
                StorageTab.FOOTPRINT -> OpsCard("Disk & identity") {
                    OpsKeyValue("Data", DerStorageViewModel.formatBytes(state.dataBytes))
                    OpsKeyValue("Cache", DerStorageViewModel.formatBytes(state.cacheBytes))
                    OpsKeyValue("Server URL", state.serverUrl)
                    OpsKeyValue("Device ID", state.deviceId)
                }
            }
        }
    }
}
