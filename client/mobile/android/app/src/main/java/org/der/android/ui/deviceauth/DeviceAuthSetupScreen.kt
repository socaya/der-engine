package org.der.android.ui.deviceauth

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Mandatory post-enrolment screen: the operator picks biometric or
 * PIN before the sign-in screen is shown. The choice is persisted
 * in `DeviceAuthRepository` and the bootstrap gate advances
 * automatically once [DeviceAuthSetupViewModel.state.done] flips
 * to `true`.
 *
 * Two user flows:
 *   1. Tap "Use biometric" -> triggers a one-shot biometric
 *      prompt as a liveness test, then (optionally) prompts for
 *      a fallback PIN.
 *   2. Tap "Use PIN" -> two 6-digit entries (enter + confirm) ->
 *      done.
 *
 * If the device has no biometric capability the "Use biometric"
 * row is not offered and the operator must use PIN.
 */
@Composable
fun DeviceAuthSetupScreen(
    onDone: () -> Unit,
    viewModel: DeviceAuthSetupViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done) onDone() }
    val context = LocalContext.current
    val activity = context as? FragmentActivity

    val biometricCapability = remember(activity) {
        activity?.let {
            BiometricManager.from(it)
                .canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
        } ?: BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
    }
    val biometricAvailable = biometricCapability == BiometricManager.BIOMETRIC_SUCCESS

    Scaffold { padding ->
        Surface(
            modifier = Modifier.fillMaxSize().padding(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (state.step) {
                    DeviceAuthSetupViewModel.UiState.Step.Picker ->
                        PickerStep(
                            biometricAvailable = biometricAvailable,
                            biometricReason = biometricReasonFor(biometricCapability),
                            saving = state.saving,
                            onChooseBiometric = {
                                activity?.let {
                                    runBiometricCheck(
                                        activity = it,
                                        onSuccess = { viewModel.chooseBiometricOnly() },
                                    )
                                }
                            },
                            onChoosePin = { viewModel.startPinEntry() },
                        )
                    DeviceAuthSetupViewModel.UiState.Step.EnterPin,
                    DeviceAuthSetupViewModel.UiState.Step.ConfirmPin ->
                        PinEntryStep(
                            state = state,
                            onDigit = viewModel::onPinDigit,
                            onBackspace = viewModel::onPinBackspace,
                            onSubmit = viewModel::submitPinStep,
                            onBack = viewModel::backToPicker,
                        )
                }
            }
        }
    }
}

@Composable
private fun PickerStep(
    biometricAvailable: Boolean,
    biometricReason: String?,
    saving: Boolean,
    onChooseBiometric: () -> Unit,
    onChoosePin: () -> Unit,
) {
    Text(
        text = "Secure this device",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
    )
    Text(
        text = "Pick how you want to unlock DER on this handheld. "
             + "This only protects the data stored locally -- the DER "
             + "server authentication is separate.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (biometricAvailable) {
        PickerRow(
            icon = { Icon(Icons.Outlined.Fingerprint, contentDescription = null) },
            title = "Use biometric",
            subtitle = "Fingerprint or face, whichever this phone supports.",
            enabled = !saving,
            onClick = onChooseBiometric,
        )
    } else if (biometricReason != null) {
        Text(
            text = biometricReason,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    PickerRow(
        icon = { Icon(Icons.Outlined.Pin, contentDescription = null) },
        title = "Use a 6-digit PIN",
        subtitle = "Set a PIN known only to you. Five wrong attempts " +
            "lock the app for ten minutes.",
        enabled = !saving,
        onClick = onChoosePin,
    )
    if (saving) {
        Spacer(Modifier.height(8.dp))
        CircularProgressIndicator()
    }
}

@Composable
private fun PickerRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        shadowElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) { icon() }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PinEntryStep(
    state: DeviceAuthSetupViewModel.UiState,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    val header = when (state.step) {
        DeviceAuthSetupViewModel.UiState.Step.EnterPin -> "Choose a 6-digit PIN"
        DeviceAuthSetupViewModel.UiState.Step.ConfirmPin -> "Confirm your PIN"
        else -> ""
    }
    val entered = when (state.step) {
        DeviceAuthSetupViewModel.UiState.Step.EnterPin -> state.pin
        DeviceAuthSetupViewModel.UiState.Step.ConfirmPin -> state.pinConfirm
        else -> ""
    }
    Text(header, style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold)
    PinDots(length = DeviceAuthSetupViewModel.PIN_LENGTH, filled = entered.length)
    state.error?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error)
    }
    Spacer(Modifier.height(8.dp))
    PinKeypad(
        onDigit = onDigit,
        onBackspace = onBackspace,
        enabled = !state.saving,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onBack, enabled = !state.saving,
            modifier = Modifier.weight(1f)) {
            Text("Back")
        }
        Button(
            onClick = onSubmit,
            enabled = entered.length == DeviceAuthSetupViewModel.PIN_LENGTH && !state.saving,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                if (state.step == DeviceAuthSetupViewModel.UiState.Step.ConfirmPin) "Save"
                else "Next",
            )
        }
    }
}

@Composable
private fun PinDots(length: Int, filled: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(length) { idx ->
            Surface(
                shape = CircleShape,
                color = if (idx < filled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(16.dp),
            ) {}
        }
    }
}

@Composable
private fun PinKeypad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    enabled: Boolean,
) {
    // Second of each pair is a unique key the LazyGrid uses to
    // identify the slot. Last row is blank + 0 + backspace.
    val keys = listOf(
        '1' to 1, '2' to 2, '3' to 3,
        '4' to 4, '5' to 5, '6' to 6,
        '7' to 7, '8' to 8, '9' to 9,
        ' ' to 10, '0' to 0, 'B' to 11,
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(items = keys, key = { it.second }) { (key, _) ->
            when (key) {
                ' ' -> Spacer(Modifier.size(56.dp))
                'B' -> KeypadButton(
                    enabled = enabled,
                    onClick = onBackspace,
                    content = {
                        Icon(Icons.Outlined.Backspace, contentDescription = "Backspace")
                    },
                )
                else -> KeypadButton(
                    enabled = enabled,
                    onClick = { onDigit(key) },
                    content = {
                        Text(
                            key.toString(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Medium,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun KeypadButton(
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(56.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

private fun biometricReasonFor(capability: Int): String? = when (capability) {
    BiometricManager.BIOMETRIC_SUCCESS -> null
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
        "No fingerprints or face registered on this device yet. " +
        "Enrol one in the Android system settings first, or use a PIN."
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
    BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
        "This device has no biometric sensor -- use a PIN."
    else -> "Biometric unavailable (code $capability). Use a PIN."
}

private fun runBiometricCheck(activity: FragmentActivity, onSuccess: () -> Unit) {
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                result: BiometricPrompt.AuthenticationResult,
            ) {
                onSuccess()
            }
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Confirm biometric")
        .setSubtitle("One-time check so DER knows you can unlock later.")
        .setNegativeButtonText("Cancel")
        .setAllowedAuthenticators(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
        .build()
    prompt.authenticate(info)
}
