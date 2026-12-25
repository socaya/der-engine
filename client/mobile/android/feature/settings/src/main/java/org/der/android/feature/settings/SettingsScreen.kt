package org.der.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.feature.settings.sections.AppearanceSection
import org.der.android.feature.settings.sections.DangerZoneSection
import org.der.android.feature.settings.sections.DiagnosticsSection
import org.der.android.feature.settings.sections.SecuritySection
import org.der.android.feature.settings.sections.ServerUrlSection

data class FeedbackPayload(
    val appVersion: String,
    val deviceId: String,
    val userAgent: String,
    val username: String?,
    val pendingCaptures: Int,
    val serverUrl: String,
)

@Composable
fun SettingsScreen(
    onWiped: () -> Unit = {},
    onFeedback: ((FeedbackPayload) -> Unit)? = null,
    onScanQr: (() -> Unit)? = null,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmWipe by remember { mutableStateOf(false) }

    LaunchedEffect(state.wiped) { if (state.wiped) onWiped() }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall)

            ServerUrlSection(
                draftUrl = state.draftUrl,
                serverUrl = state.serverUrl,
                saving = state.saving,
                saveError = state.saveError,
                onDraft = viewModel::onDraftUrl,
                onSave = viewModel::saveUrl,
                onReset = viewModel::resetUrl,
                onScanQr = onScanQr,
            )

            AppearanceSection(
                themeMode = state.themeMode,
                localeTag = state.localeTag,
                onTheme = viewModel::setTheme,
                onLocale = viewModel::setLocale,
            )

            SecuritySection(
                biometricRequired = state.biometricRequired,
                onBiometricRequired = viewModel::setBiometricRequired,
            )

            DiagnosticsSection(
                appVersion = state.appVersion,
                deviceId = state.deviceId,
                userAgent = state.userAgent,
                username = state.username,
                pendingCaptures = state.pendingCaptures,
                serverUrl = state.serverUrl,
                onFeedback = onFeedback,
            )

            DangerZoneSection(
                wiping = state.wiping,
                onClearClicked = { confirmWipe = true },
            )
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Clear local data?") },
            text = {
                Text(
                    "You have ${state.pendingCaptures} unsent capture(s). They will be " +
                        "deleted. Patient data already synced to DER is unaffected.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmWipe = false
                    viewModel.wipeLocalData()
                }) { Text("Yes, clear everything") }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text("Cancel") }
            },
        )
    }
}
