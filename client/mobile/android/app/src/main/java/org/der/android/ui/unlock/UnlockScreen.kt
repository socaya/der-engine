package org.der.android.ui.unlock

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import org.der.android.core.auth.DeviceAuthRepository
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerPinDots
import org.der.android.design.DerPinPad
import org.der.android.design.DerStatusTone
import org.der.android.design.DerTheme
import java.util.concurrent.TimeUnit

/**
 * Local device unlock screen gated on [DeviceAuthRepository.Config.factor].
 * Supports biometric-first + 6-digit PIN fallback with lockout countdown.
 */
@Composable
fun UnlockScreen(
    factor: DeviceAuthRepository.Factor,
    onUnlocked: () -> Unit,
    onSignOut: () -> Unit,
    viewModel: UnlockViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.unlocked) { if (state.unlocked) onUnlocked() }

    val activity = LocalContext.current as? FragmentActivity
    val wantsBiometric = factor == DeviceAuthRepository.Factor.BIOMETRIC
        || factor == DeviceAuthRepository.Factor.BIOMETRIC_WITH_PIN_FALLBACK

    LaunchedEffect(wantsBiometric, activity, state.lockedRemainingMs) {
        if (wantsBiometric && activity != null && state.lockedRemainingMs == 0L) {
            launchBiometric(activity) { viewModel.onBiometricSuccess() }
        }
    }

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
                    .widthIn(max = 380.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when {
                    state.lockedRemainingMs > 0L -> LockedPanel(
                        remainingMs = state.lockedRemainingMs,
                        onSignOut = onSignOut,
                    )
                    factor == DeviceAuthRepository.Factor.BIOMETRIC -> BiometricOnlyPanel(
                        status = state.error ?: "Verify your identity to access DER.",
                        onRetry = {
                            activity?.let { launchBiometric(it) { viewModel.onBiometricSuccess() } }
                        },
                        onSignOut = onSignOut,
                    )
                    else -> PinPanel(
                        pin = state.pin,
                        error = state.error,
                        attemptsRemaining = state.attemptsRemaining,
                        canFallbackBiometric = wantsBiometric && activity != null,
                        onDigit = viewModel::onPinDigit,
                        onBackspace = viewModel::onPinBackspace,
                        onSubmit = viewModel::onPinSubmit,
                        onUseBiometric = {
                            activity?.let { launchBiometric(it) { viewModel.onBiometricSuccess() } }
                        },
                        onSignOut = onSignOut,
                    )
                }
            }
        }
    }
}

@Composable
private fun LockedPanel(remainingMs: Long, onSignOut: () -> Unit) {
    val minutes = TimeUnit.MILLISECONDS.toMinutes(remainingMs) + 1
    val unit = if (minutes == 1L) "minute" else "minutes"
    val palette = DerTheme.colors

    DerCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(palette.dangerSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = palette.danger,
                    modifier = Modifier.size(30.dp),
                )
            }
            Text(
                text = "Too many wrong attempts",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "DER is locked on this device for about $minutes $unit. " +
                    "Wait and try again, or ask your DER administrator to " +
                    "clear the lock from the server.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp),
            ) {
                Text("Sign out instead")
            }
        }
    }
}

@Composable
private fun BiometricOnlyPanel(
    status: String,
    onRetry: () -> Unit,
    onSignOut: () -> Unit,
) {
    DerCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Fingerprint,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(32.dp),
                )
            }
            Text(
                text = "Unlock DER",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text("Unlock with biometric", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp),
            ) {
                Text("Sign out instead")
            }
        }
    }
}

@Composable
private fun PinPanel(
    pin: String,
    error: String?,
    attemptsRemaining: Int?,
    canFallbackBiometric: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onUseBiometric: () -> Unit,
    onSignOut: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Pin,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(28.dp),
        )
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "Enter your PIN",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = if (attemptsRemaining != null) {
                "$attemptsRemaining attempt${if (attemptsRemaining == 1) "" else "s"} remaining"
            } else {
                "Enter your 6-digit device PIN to unlock DER."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    DerPinDots(
        length = 6,
        filled = pin.length,
        isError = error != null,
        modifier = Modifier.padding(vertical = 6.dp),
    )

    if (error != null) {
        DerBanner(message = error, tone = DerStatusTone.Danger)
    }

    DerPinPad(
        onDigit = onDigit,
        onBackspace = onBackspace,
        modifier = Modifier.padding(vertical = 6.dp),
    )

    Button(
        onClick = onSubmit,
        enabled = pin.length == 6,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) {
        Text("Unlock", fontWeight = FontWeight.SemiBold)
    }

    if (canFallbackBiometric) {
        TextButton(onClick = onUseBiometric, modifier = Modifier.fillMaxWidth()) {
            Text("Use biometric instead")
        }
    }
    TextButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
        Text("Sign out instead", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun launchBiometric(activity: FragmentActivity, onSuccess: () -> Unit) {
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                result: BiometricPrompt.AuthenticationResult,
            ) { onSuccess() }
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock DER")
        .setSubtitle("Use your fingerprint or face.")
        .setNegativeButtonText("Use PIN")
        .setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK,
        )
        .build()
    prompt.authenticate(info)
}
