package org.der.android.feature.approvals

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
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.MoveToInbox
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import org.der.android.core.domain.PendingApproval
import org.der.android.core.domain.ReferralEntry
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

private enum class ApprovalTab { APPROVALS, REFERRALS }

@Composable
fun ApprovalsScreen(
    onBack: (() -> Unit)? = null,
    viewModel: ApprovalsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(ApprovalTab.APPROVALS) }
    var rejectFor by remember { mutableStateOf<String?>(null) }
    var rejectReason by remember { mutableStateOf("") }

    LaunchedEffect(state.toast) {
        state.toast?.let {
            snack.showSnackbar(it)
            viewModel.clearToast()
        }
    }

    DerSubScreenScaffold(
        title = "Approvals",
        subtitle = "Supervisor decisions & referrals",
        onBack = onBack,
        snackbarHostState = snack,
        actions = {
            IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh queue")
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
            item(key = "tabs") {
                DerSegmentedControl(
                    options = listOf(
                        ApprovalTab.APPROVALS to "Approvals (${state.approvals.size})",
                        ApprovalTab.REFERRALS to "Referrals (${state.referrals.size})",
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                )
            }

            if (state.loading && state.approvals.isEmpty() && state.referrals.isEmpty()) {
                item(key = "loading") {
                    DerLoadingState(message = "Loading supervisor queue…")
                }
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

            if (!state.loading || state.approvals.isNotEmpty() || state.referrals.isNotEmpty()) {
                when (tab) {
                    ApprovalTab.APPROVALS -> {
                        if (state.approvals.isEmpty()) {
                            item(key = "empty_approvals") {
                                DerEmptyState(
                                    icon = Icons.Outlined.Checklist,
                                    title = "No pending approvals",
                                    subtitle = "All submitted operations have been reviewed.",
                                    actionLabel = "Refresh",
                                    onAction = viewModel::refresh,
                                )
                            }
                        } else {
                            item(key = "header_approvals") {
                                DerSectionHeader(
                                    title = "Awaiting decision",
                                    count = state.approvals.size,
                                )
                            }
                            items(state.approvals, key = { it.operationId }) { approval ->
                                ApprovalCard(
                                    approval = approval,
                                    busy = state.busyOp == approval.operationId,
                                    onApprove = { viewModel.approve(approval.operationId) },
                                    onReject = {
                                        rejectFor = approval.operationId
                                        rejectReason = ""
                                    },
                                )
                            }
                        }
                    }

                    ApprovalTab.REFERRALS -> {
                        if (state.referrals.isEmpty()) {
                            item(key = "empty_referrals") {
                                DerEmptyState(
                                    icon = Icons.Outlined.MoveToInbox,
                                    title = "Referral inbox clear",
                                    subtitle = "No incoming referrals are waiting for this facility.",
                                    actionLabel = "Refresh",
                                    onAction = viewModel::refresh,
                                )
                            }
                        } else {
                            item(key = "header_referrals") {
                                DerSectionHeader(
                                    title = "Routed to this facility",
                                    count = state.referrals.size,
                                )
                            }
                            items(state.referrals, key = { it.inboxId }) { entry ->
                                ReferralCard(
                                    entry = entry,
                                    busy = state.busyOp == entry.inboxId,
                                    onAccept = { viewModel.acceptReferral(entry.inboxId) },
                                    onDismiss = { viewModel.dismissReferral(entry.inboxId) },
                                )
                            }
                        }
                    }
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }

    rejectFor?.let { opId ->
        AlertDialog(
            onDismissRequest = { rejectFor = null },
            title = { Text("Reject operation?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Provide a clear reason for rejecting this submission. It will be recorded in the audit log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = rejectReason,
                        onValueChange = { rejectReason = it },
                        label = { Text("Rejection reason") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = rejectReason.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        viewModel.reject(opId, rejectReason.trim())
                        rejectFor = null
                    },
                ) { Text("Reject") }
            },
            dismissButton = {
                TextButton(onClick = { rejectFor = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ApprovalCard(
    approval: PendingApproval,
    busy: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = approval.entityType ?: "Operation",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                DerStatus(text = "Pending", tone = DerStatusTone.Warning, showDot = true)
            }
            approval.entityRef?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "Submitted ${approval.createdAt ?: "—"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onReject,
                    enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Reject") }
                Button(
                    onClick = onApprove,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(if (busy) "Working…" else "Approve") }
            }
        }
    }
}

@Composable
private fun ReferralCard(
    entry: ReferralEntry,
    busy: Boolean,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = entry.kind ?: "Referral",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                DerStatus(text = "Incoming", tone = DerStatusTone.Info, showDot = true)
            }
            entry.sourceRef?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                text = buildString {
                    entry.boundOrgUnit?.let { append("OU $it · ") }
                    append("Arrived ${entry.discoveredAt ?: "—"}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Dismiss") }
                Button(
                    onClick = onAccept,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(if (busy) "Working…" else "Accept") }
            }
        }
    }
}
