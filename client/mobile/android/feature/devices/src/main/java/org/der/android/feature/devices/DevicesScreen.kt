package org.der.android.feature.devices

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.EdgeDevice
import org.der.android.core.domain.EnrolmentStatus
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

/**
 * Admin-facing device fleet manager with enrolment approval, suspension,
 * and confirmed permanent revocation.
 */
@Composable
fun DevicesScreen(
    onBack: (() -> Unit)? = null,
    viewModel: DevicesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var confirmRevoke by remember { mutableStateOf<EdgeDevice?>(null) }

    LaunchedEffect(state.toast) {
        state.toast?.let {
            snack.showSnackbar(it)
            viewModel.clearToast()
        }
    }

    DerSubScreenScaffold(
        title = "Devices",
        subtitle = "Facility handheld fleet",
        onBack = onBack,
        snackbarHostState = snack,
        actions = {
            IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh devices")
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "filter") {
                DerSegmentedControl(
                    options = listOf(
                        DevicesViewModel.Filter.PENDING to "Pending",
                        DevicesViewModel.Filter.APPROVED to "Approved",
                        DevicesViewModel.Filter.BLOCKED to "Blocked",
                        DevicesViewModel.Filter.ALL to "All",
                    ),
                    selected = state.filter,
                    onSelect = viewModel::onFilter,
                )
            }

            state.error?.let { err ->
                item(key = "error") {
                    DerBanner(
                        message = err,
                        tone = DerStatusTone.Danger,
                        actionLabel = "Retry",
                        onAction = viewModel::refresh,
                    )
                }
            }

            when {
                state.loading && state.devices.isEmpty() -> {
                    item(key = "loading") {
                        DerLoadingState(message = "Loading enrolled devices…")
                    }
                }
                state.visible.isEmpty() -> {
                    item(key = "empty") {
                        DerEmptyState(
                            icon = Icons.Outlined.Devices,
                            title = "No matching devices",
                            subtitle = "No enrolled handhelds match the selected filter.",
                            actionLabel = "Refresh",
                            onAction = viewModel::refresh,
                        )
                    }
                }
                else -> {
                    item(key = "header") {
                        DerSectionHeader(
                            title = "Fleet devices",
                            count = state.visible.size,
                        )
                    }
                    items(items = state.visible, key = { it.deviceId }) { d ->
                        DeviceRow(
                            device = d,
                            busy = state.busy == d.deviceId,
                            onApprove = { viewModel.approve(d) },
                            onSuspend = { viewModel.suspend(d) },
                            onRequestRevoke = { confirmRevoke = d },
                        )
                    }
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }

    confirmRevoke?.let { device ->
        AlertDialog(
            onDismissRequest = { confirmRevoke = null },
            title = { Text("Revoke device permanently?") },
            text = {
                Text(
                    "\"${device.displayName ?: device.deviceId.take(12)}\" will be blocked from signing in or syncing with this DER edge.",
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        viewModel.revoke(device)
                        confirmRevoke = null
                    },
                ) { Text("Revoke") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevoke = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun DeviceRow(
    device: EdgeDevice,
    busy: Boolean,
    onApprove: () -> Unit,
    onSuspend: () -> Unit,
    onRequestRevoke: () -> Unit,
) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = device.displayName ?: "${device.deviceId.take(12)}…",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                DerStatus(
                    text = device.status.name.lowercase().replaceFirstChar { it.uppercase() },
                    tone = when (device.status) {
                        EnrolmentStatus.APPROVED -> DerStatusTone.Success
                        EnrolmentStatus.PENDING -> DerStatusTone.Warning
                        EnrolmentStatus.BLOCKED -> DerStatusTone.Danger
                        else -> DerStatusTone.Muted
                    },
                    showDot = true,
                )
            }
            device.userAgent?.takeIf { it.isNotBlank() }?.let { ua ->
                Text(
                    text = ua,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = buildString {
                device.formFactor?.let { append(it) }
                device.lastSeenAt?.let {
                    if (isNotEmpty()) append(" · ")
                    append("Seen $it")
                }
            }
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (device.status) {
                    EnrolmentStatus.PENDING -> {
                        Button(
                            enabled = !busy,
                            onClick = onApprove,
                            shape = RoundedCornerShape(0.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(if (busy) "Working…" else "Approve") }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = onRequestRevoke,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            shape = RoundedCornerShape(0.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Revoke") }
                    }
                    EnrolmentStatus.APPROVED -> {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = onSuspend,
                            shape = RoundedCornerShape(0.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(if (busy) "Working…" else "Suspend") }
                        TextButton(
                            enabled = !busy,
                            onClick = onRequestRevoke,
                            modifier = Modifier.weight(1f),
                        ) { Text("Revoke", color = MaterialTheme.colorScheme.error) }
                    }
                    EnrolmentStatus.BLOCKED -> {
                        Button(
                            enabled = !busy,
                            onClick = onApprove,
                            shape = RoundedCornerShape(0.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (busy) "Working…" else "Re-approve") }
                    }
                    else -> {}
                }
            }
        }
    }
}
