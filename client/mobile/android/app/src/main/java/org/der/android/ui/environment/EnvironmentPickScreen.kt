package org.der.android.ui.environment

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.p2p.NsdServerDiscovery

/**
 * First-run screen. Shown whenever [BootstrapStateProvider.Stage.NeedEnvironment]
 * fires -- cold start on a fresh install, or after the operator
 * tapped "Change environment" from Settings.
 */
@Composable
fun EnvironmentPickScreen(
    onScanQr: () -> Unit,
    onBound: () -> Unit,
    viewModel: EnvironmentPickViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.bound) {
        if (state.bound) onBound()
    }
    Scaffold { padding ->
        Surface(
            modifier = Modifier.fillMaxSize().padding(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            Content(
                state = state,
                onUrlInput = viewModel::onUrlInput,
                onUseHttpIp = viewModel::useDiscoveredHttpIp,
                onUseHttpHost = viewModel::useDiscoveredHttpHost,
                onUseHttps = viewModel::useDiscoveredHttps,
                onSubmit = viewModel::submit,
                onScanQr = onScanQr,
            )
        }
    }
}

@Composable
private fun Content(
    state: EnvironmentPickViewModel.UiState,
    onUrlInput: (String) -> Unit,
    onUseHttpIp: (NsdServerDiscovery.DiscoveredServer) -> Unit,
    onUseHttpHost: (NsdServerDiscovery.DiscoveredServer) -> Unit,
    onUseHttps: (NsdServerDiscovery.DiscoveredServer) -> Unit,
    onSubmit: () -> Unit,
    onScanQr: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                text = "Pick your DER environment",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Choose which DER edge server this device should talk to. "
                     + "You can change this later from Settings.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            Text(
                text = "Discovered on your network",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
        }
        if (state.discovered.isEmpty()) {
            item {
                Text(
                    text = "Scanning the LAN -- nothing yet. Make sure the handheld "
                         + "and the DER server are on the same Wi-Fi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(state.discovered, key = { it.name + "@" + it.host }) { server ->
                DiscoveredServerCard(
                    server = server,
                    onUseHttpIp = { onUseHttpIp(server) },
                    onUseHttpHost = { onUseHttpHost(server) },
                    onUseHttps = { onUseHttps(server) },
                )
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Or enter manually",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
        }

        item {
            OutlinedTextField(
                value = state.urlInput,
                onValueChange = onUrlInput,
                singleLine = true,
                label = { Text("DER server URL") },
                placeholder = { Text("https://der.local:8443") },
                isError = state.error != null,
                supportingText = state.error?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onScanQr,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Scan QR")
                }
                Button(
                    onClick = onSubmit,
                    enabled = !state.saving,
                    modifier = Modifier.weight(1f),
                ) {
                    if (state.saving) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.height(16.dp),
                        )
                    } else {
                        Text("Connect")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredServerCard(
    server: NsdServerDiscovery.DiscoveredServer,
    onUseHttpIp: () -> Unit,
    onUseHttpHost: () -> Unit,
    onUseHttps: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            val primary = server.primaryUrl() ?: "${server.name} (no reachable port)"
            Text(
                text = primary,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "mDNS: ${server.name}  ·  resolves to ${server.host}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.Row(
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                // Primary: HTTP over IP -- works everywhere.
                if (server.httpIpUrl() != null) {
                    TextButton(onClick = onUseHttpIp) {
                        Text("Use HTTP (${server.host})")
                    }
                }
                // Secondary: HTTP over hostname -- needs .local DNS.
                if (server.httpHostUrl() != null) {
                    TextButton(onClick = onUseHttpHost) {
                        Text("Use hostname")
                    }
                }
                // Tertiary: HTTPS -- needs a trusted cert on the device.
                if (server.httpsIpUrl() != null || server.httpsHostUrl() != null) {
                    TextButton(onClick = onUseHttps) {
                        Text("Use HTTPS")
                    }
                }
            }
        }
    }
}
