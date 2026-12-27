package org.der.android.ui.deviceauth

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerClickableCard
import org.der.android.design.DerPinDots
import org.der.android.design.DerPinPad
import org.der.android.design.DerStatusTone

/**
 * Mandatory post-enrolment unlock-method setup: biometric or 6-digit PIN.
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

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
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
    Box(
        modifier = Modifier
            .size(60.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Shield,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(30.dp),
        )
    }
    Text(
        text = "Secure this device",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )
    Text(
        text = "Choose how to unlock DER on this handheld. This protects local clinical captures separately from your server sign-in.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(4.dp))
    if (biometricAvailable) {
        PickerOptionCard(
            icon = Icons.Outlined.Fingerprint,
            title = "Use biometric",
            subtitle = "Fingerprint or face unlock supported by this handheld.",
            enabled = !saving,
            onClick = onChooseBiometric,
        )
    } else if (biometricReason != null) {
        DerBanner(message = biometricReason, tone = DerStatusTone.Info)
    }
    PickerOptionCard(
        icon = Icons.Outlined.Pin,
        title = "Use a 6-digit PIN",
        subtitle = "Set a private PIN. Five incorrect attempts lock the app for ten minutes.",
        enabled = !saving,
        onClick = onChoosePin,
    )
    if (saving) {
        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun PickerOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    DerClickableCard(
        onClick = onClick,
        enabled = enabled,
        cornerRadius = 14.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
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
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    val isConfirm = state.step == DeviceAuthSetupViewModel.UiState.Step.ConfirmPin
    val header = if (isConfirm) "Confirm your PIN" else "Choose a 6-digit PIN"
    val subheader = if (isConfirm) {
        "Re-enter the same 6 digits to verify."
    } else {
        "Pick a PIN known only to you."
    }
    val entered = if (isConfirm) state.pinConfirm else state.pin

    Text(
        text = header,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )
    Text(
        text = subheader,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    DerPinDots(
        length = DeviceAuthSetupViewModel.PIN_LENGTH,
        filled = entered.length,
        isError = state.error != null,
        modifier = Modifier.padding(vertical = 8.dp),
    )
    state.error?.let {
        DerBanner(message = it, tone = DerStatusTone.Danger)
    }
    DerPinPad(
        onDigit = onDigit,
        onBackspace = onBackspace,
        enabled = !state.saving,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(
            onClick = onBack,
            enabled = !state.saving,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.weight(1f).height(48.dp),
        ) {
            Text("Back")
        }
        Button(
            onClick = onSubmit,
            enabled = entered.length == DeviceAuthSetupViewModel.PIN_LENGTH && !state.saving,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.weight(1f).height(48.dp),
        ) {
            Text(
                if (isConfirm) "Save PIN" else "Continue",
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private fun biometricReasonFor(capability: Int): String? = when (capability) {
    BiometricManager.BIOMETRIC_SUCCESS -> null
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
        "No fingerprints or face registered on this device yet. " +
        "Enrol one in Android Settings first, or set a 6-digit PIN."
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
    BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
        "This device does not have a biometric sensor — set a 6-digit PIN."
    else -> "Biometric unavailable (code $capability). Set a 6-digit PIN."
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
