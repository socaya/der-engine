package org.der.android.ui.signin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.BuildConfig
import org.der.android.design.DerBanner
import org.der.android.design.DerBrandMark
import org.der.android.design.DerCard
import org.der.android.design.DerStatusTone
import org.der.android.design.DerTheme

@Composable
fun SignInScreen(
    onSignedIn: () -> Unit,
    onDeviceNotApproved: () -> Unit,
    onChangeServer: (() -> Unit)? = null,
    viewModel: SignInViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.signedIn, state.deviceNotApproved) {
        when {
            state.signedIn -> onSignedIn()
            state.deviceNotApproved -> onDeviceNotApproved()
        }
    }
    if (BuildConfig.DEBUG) {
        LaunchedEffect(Unit) {
            if (state.username.isBlank() && state.password.isBlank()) {
                viewModel.onUsername(DEV_USERNAME)
                viewModel.onPassword(DEV_PASSWORD)
            }
        }
    }
    SignInContent(
        state = state,
        showDevCard = BuildConfig.DEBUG,
        onUsername = viewModel::onUsername,
        onPassword = viewModel::onPassword,
        onToggleReveal = viewModel::toggleReveal,
        onSubmit = viewModel::submit,
        onChangeServer = onChangeServer,
    )
}

@Composable
private fun SignInContent(
    state: SignInViewModel.UiState,
    showDevCard: Boolean,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onToggleReveal: () -> Unit,
    onSubmit: () -> Unit,
    onChangeServer: (() -> Unit)? = null,
) {
    val chrome = DerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Branded Nordic-navy hero header matching the DER web sign-in.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(chrome.chromeAlt, chrome.chromeBg),
                    ),
                )
                .statusBarsPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DerBrandMark(size = 52.dp, inverted = true)
                Text(
                    text = "DER Edge Runtime",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = chrome.chromeFg,
                )
                Text(
                    text = "Offline-first clinical capture & workflow client",
                    style = MaterialTheme.typography.bodySmall,
                    color = chrome.chromeMuted,
                )
                if (state.serverHost.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Surface(
                        shape = RoundedCornerShape(0.dp),
                        color = Color.White.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Dns,
                                contentDescription = null,
                                tint = chrome.chromeFg,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = state.serverHost,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = chrome.chromeFg,
                            )
                        }
                    }
                }
            }
        }

        // Main card container
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SignInCard(
                state = state,
                onUsername = onUsername,
                onPassword = onPassword,
                onToggleReveal = onToggleReveal,
                onSubmit = onSubmit,
                onChangeServer = onChangeServer,
            )

            if (showDevCard) {
                DevCredentialsCard(
                    onAutofill = {
                        onUsername(DEV_USERNAME)
                        onPassword(DEV_PASSWORD)
                    },
                )
            }
        }
    }
}

@Composable
private fun SignInCard(
    state: SignInViewModel.UiState,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onToggleReveal: () -> Unit,
    onSubmit: () -> Unit,
    onChangeServer: (() -> Unit)?,
) {
    val focusManager = LocalFocusManager.current
    DerCard(
        cornerRadius = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Sign in",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Use your DER facility credentials to continue.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = state.username,
                onValueChange = onUsername,
                label = { Text("Username") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                singleLine = true,
                enabled = !state.submitting,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { focusManager.moveFocus(FocusDirection.Down) },
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = state.password,
                onValueChange = onPassword,
                label = { Text("Password") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                singleLine = true,
                enabled = !state.submitting,
                visualTransformation = if (state.revealed) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        if (state.canSubmit) onSubmit()
                    },
                ),
                trailingIcon = {
                    IconButton(onClick = onToggleReveal) {
                        Icon(
                            imageVector = if (state.revealed) {
                                Icons.Outlined.VisibilityOff
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = if (state.revealed) "Hide password" else "Show password",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            state.error?.let { err ->
                DerBanner(
                    message = err,
                    tone = DerStatusTone.Danger,
                )
            }

            Spacer(Modifier.height(2.dp))

            Button(
                enabled = state.canSubmit,
                onClick = onSubmit,
                shape = RoundedCornerShape(0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                if (state.submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Signing in…", fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Sign in", fontWeight = FontWeight.SemiBold)
                }
            }

            if (onChangeServer != null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        enabled = !state.submitting,
                        onClick = onChangeServer,
                    ) {
                        Text("Switch DER server")
                    }
                }
            }
        }
    }
}

/**
 * Debug-only test credentials helper mirroring admin-ui `SignIn.tsx`.
 * Stripped automatically from release builds via [BuildConfig.DEBUG].
 */
@Composable
private fun DevCredentialsCard(onAutofill: () -> Unit) {
    DerCard(
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Debug build · test credentials",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(onClick = onAutofill) {
                    Text("Autofill")
                }
            }
            Text(
                text = "Username: $DEV_USERNAME",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Rotate before any shared or production use. See docs/evaluation/TEST_CREDENTIALS.md.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val DEV_USERNAME = "der-admin"
private const val DEV_PASSWORD = "OY2/uIass26KcwqwMIc+UjqlBDNDU4ER"

@Preview(showBackground = true)
@Composable
private fun SignInPreview() {
    DerTheme {
        SignInContent(
            state = SignInViewModel.UiState(
                serverHost = "der.clinic.local:8085",
                username = "chw.jane",
                password = "secret",
            ),
            showDevCard = true,
            onUsername = {},
            onPassword = {},
            onToggleReveal = {},
            onSubmit = {},
            onChangeServer = {},
        )
    }
}
