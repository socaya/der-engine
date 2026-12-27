package org.der.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

@Composable
fun ChangePasswordScreen(
    onBack: () -> Unit,
    onDone: () -> Unit,
    viewModel: ChangePasswordViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done) onDone() }

    val focusManager = LocalFocusManager.current
    var showOld by remember { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    val mismatch = state.confirm.isNotEmpty() && state.confirm != state.newPassword

    DerSubScreenScaffold(
        title = "Change password",
        onBack = onBack,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Choose a password at least ${ChangePasswordViewModel.MIN_LENGTH} characters long.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PasswordField(
                        value = state.oldPassword,
                        onValueChange = viewModel::onOld,
                        label = "Current password",
                        revealed = showOld,
                        onToggleReveal = { showOld = !showOld },
                        enabled = !state.submitting,
                        imeAction = ImeAction.Next,
                        onAction = { focusManager.moveFocus(FocusDirection.Down) },
                    )
                    PasswordField(
                        value = state.newPassword,
                        onValueChange = viewModel::onNew,
                        label = "New password",
                        revealed = showNew,
                        onToggleReveal = { showNew = !showNew },
                        enabled = !state.submitting,
                        imeAction = ImeAction.Next,
                        onAction = { focusManager.moveFocus(FocusDirection.Down) },
                        supportingText = if (state.newPassword.isNotEmpty() &&
                            state.newPassword.length < ChangePasswordViewModel.MIN_LENGTH
                        ) {
                            "At least ${ChangePasswordViewModel.MIN_LENGTH} characters required"
                        } else null,
                    )
                    PasswordField(
                        value = state.confirm,
                        onValueChange = viewModel::onConfirm,
                        label = "Confirm new password",
                        revealed = showConfirm,
                        onToggleReveal = { showConfirm = !showConfirm },
                        enabled = !state.submitting,
                        isError = mismatch,
                        supportingText = if (mismatch) "Passwords do not match" else null,
                        imeAction = ImeAction.Done,
                        onAction = {
                            focusManager.clearFocus()
                            if (state.canSubmit) viewModel.submit()
                        },
                    )
                    state.error?.let { err ->
                        DerBanner(message = err, tone = DerStatusTone.Danger)
                    }
                    Spacer(Modifier.height(2.dp))
                    Button(
                        enabled = state.canSubmit,
                        onClick = viewModel::submit,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        if (state.submitting) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("Update password", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    enabled: Boolean,
    imeAction: ImeAction,
    onAction: () -> Unit,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onNext = { onAction() },
            onDone = { onAction() },
        ),
        trailingIcon = {
            IconButton(onClick = onToggleReveal) {
                Icon(
                    imageVector = if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = if (revealed) "Hide password" else "Show password",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
