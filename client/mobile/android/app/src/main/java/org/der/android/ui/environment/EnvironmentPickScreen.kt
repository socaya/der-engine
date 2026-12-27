package org.der.android.ui.environment

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.p2p.NsdServerDiscovery
import org.der.android.design.DerBanner
import org.der.android.design.DerBrandMark
import org.der.android.design.DerCard
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatusTone
import org.der.android.design.DerTheme

/**
 * First-run onboarding screen shown when no DER server environment
 * is bound yet. Discovers DER edges on the clinic LAN via mDNS and
 * supports QR code scan or manual URL entry.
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
    ) {
        OnboardingHeader()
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

@Composable
private fun OnboardingHeader() {
    val chrome = DerTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(chrome.chromeAlt, chrome.chromeBg),
                ),
            )
            .statusBarsPadding()
            .padding(horizontal = 24.dp, vertical = 24.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DerBrandMark(size = 44.dp, inverted = true)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Connect to DER edge",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = chrome.chromeFg,
                )
                Text(
                    text = "Select a local facility server or scan its setup QR.",
                    style = MaterialTheme.typography.bodySmall,
                    color = chrome.chromeMuted,
                )
            }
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
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            DerSectionHeader(
                title = "Discovered on local network",
                count = state.discovered.size.takeIf { it > 0 },
            )
        }
        if (state.discovered.isEmpty()) {
            item {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    RoundedCornerShape(10.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WifiFind,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Scanning Wi-Fi for DER servers…",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Ensure this device and the DER edge are on the same clinic Wi-Fi.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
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
            Spacer(Modifier.height(4.dp))
            DerSectionHeader(title = "Manual or QR setup")
        }

        item {
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = state.urlInput,
                        onValueChange = onUrlInput,
                        singleLine = true,
                        label = { Text("DER server URL") },
                        placeholder = { Text("https://der.local:8443") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Dns,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        isError = state.error != null,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (!state.saving) onSubmit() },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    state.error?.let { err ->
                        DerBanner(message = err, tone = DerStatusTone.Danger)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onScanQr,
                            enabled = !state.saving,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.QrCodeScanner,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Scan QR")
                        }
                        Button(
                            onClick = onSubmit,
                            enabled = !state.saving && state.urlInput.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            if (state.saving) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text("Connect", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveredServerCard(
    server: NsdServerDiscovery.DiscoveredServer,
    onUseHttpIp: () -> Unit,
    onUseHttpHost: () -> Unit,
    onUseHttps: () -> Unit,
) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val primary = server.primaryUrl() ?: "${server.name} (no reachable port)"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                        imageVector = Icons.Outlined.Dns,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = primary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "mDNS: ${server.name} · ${server.host}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (server.httpIpUrl() != null) {
                    FilledTonalButton(
                        onClick = onUseHttpIp,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Use HTTP (${server.host})")
                    }
                }
                if (server.httpHostUrl() != null) {
                    OutlinedButton(
                        onClick = onUseHttpHost,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Use hostname")
                    }
                }
                if (server.httpsIpUrl() != null || server.httpsHostUrl() != null) {
                    OutlinedButton(
                        onClick = onUseHttps,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Use HTTPS")
                    }
                }
            }
        }
    }
}
