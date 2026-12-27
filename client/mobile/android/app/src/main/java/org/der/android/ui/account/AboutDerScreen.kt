package org.der.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerBrandMark
import org.der.android.design.DerCard
import org.der.android.design.DerKeyValueRow
import org.der.android.design.DerLoadingState
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

@Composable
fun AboutDerScreen(
    onBack: () -> Unit,
    viewModel: AboutDerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    DerSubScreenScaffold(
        title = "About DER",
        onBack = onBack,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DerCard(cornerRadius = 14.dp, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    DerBrandMark(size = 46.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "DER Android Client",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "DHIS2 Edge Runtime · v${state.appVersion} (${state.buildType})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            InfoCard("Bound DER edge") {
                when {
                    state.loading -> DerLoadingState(message = "Checking edge metadata…")
                    state.serverError != null -> DerBanner(
                        message = state.serverError!!,
                        tone = DerStatusTone.Danger,
                    )
                    else -> {
                        DerKeyValueRow("Server URL", state.serverUrl, monospace = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DerKeyValueRow("Server version", state.serverVersion, monospace = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DerKeyValueRow("Commit", state.serverCommit, monospace = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DerKeyValueRow("DHIS2 reference", state.dhis2Version, monospace = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DerKeyValueRow("Server built", state.serverBuildTime, monospace = true)
                    }
                }
            }

            InfoCard("This device") {
                DerKeyValueRow("Device ID", state.deviceId, monospace = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DerKeyValueRow("User agent", state.userAgent, monospace = true)
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            content()
        }
    }
}
