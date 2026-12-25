package org.der.android.ui.unlock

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backspace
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.auth.DeviceAuthRepository
import java.util.concurrent.TimeUnit

/**
 * Unlock prompt gated on [DeviceAuthRepository.Config.factor].
 * Supports biometric-first + PIN fallback; renders the lockout
 * countdown when the five-wrong-attempt threshold has tripped.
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

    // Fire a single biometric prompt the first time this composable
    // enters composition. The operator can retry via "Use biometric".
    LaunchedEffect(wantsBiometric, activity, state.lockedRemainingMs) {
        if (wantsBiometric && activity != null && state.lockedRemainingMs == 0L) {
            launchBiometric(activity) { viewModel.onBiometricSuccess() }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when {
                    state.lockedRemainingMs > 0L -> LockedPanel(
                        remainingMs = state.lockedRemainingMs,
                        onSignOut = onSignOut,
                    )
                    factor == DeviceAuthRepository.Factor.BIOMETRIC -> BiometricOnlyPanel(
                        status = state.error ?: "Tap to unlock",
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
    Icon(
        Icons.Outlined.Lock,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.height(56.dp),
    )
    Text("Too many wrong attempts",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold)
    Text(
        text = "DER is locked on this device for about $minutes minute" +
            if (minutes > 1) "s. " else ". " +
            "Wait and try again, or ask your DER administrator to " +
            "clear the lock from the server.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
        Text("Sign out instead")
    }
}

@Composable
private fun BiometricOnlyPanel(
    status: String,
    onRetry: () -> Unit,
    onSignOut: () -> Unit,
) {
    Icon(
        Icons.Outlined.Fingerprint,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.height(56.dp),
    )
    Text("Unlock DER", style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold)
    Text(status, style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text("Try again")
    }
    OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
        Text("Sign out instead")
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
    Icon(
        Icons.Outlined.Pin,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.height(56.dp),
    )
    Text("Enter your PIN", style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold)
    PinDots(length = 6, filled = pin.length)
    if (error != null) {
        Text(error, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error)
    } else if (attemptsRemaining != null) {
        Text("$attemptsRemaining attempt${if (attemptsRemaining == 1) "" else "s"} remaining",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(4.dp))
    PinKeypad(onDigit = onDigit, onBackspace = onBackspace)
    Button(
        onClick = onSubmit,
        enabled = pin.length == 6,
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) { Text("Unlock") }
    if (canFallbackBiometric) {
        TextButton(onClick = onUseBiometric, modifier = Modifier.fillMaxWidth()) {
            Text("Use biometric instead")
        }
    }
    OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
        Text("Sign out instead")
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
) {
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
                'B' -> KeypadButton(onClick = onBackspace) {
                    Icon(Icons.Outlined.Backspace, contentDescription = "Backspace")
                }
                else -> KeypadButton(onClick = { onDigit(key) }) {
                    Text(
                        key.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun KeypadButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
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
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK,
        )
        .build()
    prompt.authenticate(info)
}
