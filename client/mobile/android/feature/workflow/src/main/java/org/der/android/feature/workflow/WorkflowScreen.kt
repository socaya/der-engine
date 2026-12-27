package org.der.android.feature.workflow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.Readiness
import org.der.android.core.domain.WorkflowQueueRow
import org.der.android.core.domain.WorkflowSummary
import org.der.android.design.DerBanner
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerSegmentedControl
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerTheme
import org.der.android.design.R as DesignR

/**
 * DER Workflow landing — the operator's queue of in-flight runs at
 * their service point. Rows gated READY are actionable; BLOCKED and
 * PENDING rows show why they are held.
 */
@Composable
fun WorkflowScreen(
    onOpenStep: (runId: String, stepId: String) -> Unit,
    onOpenHistory: (runId: String) -> Unit,
    viewModel: WorkflowQueueViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val readyCount = remember(state.rows) { state.rows.count { it.readiness == Readiness.READY } }
    val pendingCount = remember(state.rows) { state.rows.count { it.readiness == Readiness.PENDING } }
    val blockedCount = remember(state.rows) { state.rows.count { it.readiness == Readiness.BLOCKED } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 16.dp,
                bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(DesignR.string.workflow_title),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(DesignR.string.workflow_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh queue")
                    }
                }
            }

            item(key = "scope_toggle") {
                DerSegmentedControl(
                    options = listOf(
                        false to stringResource(DesignR.string.workflow_tab_this_device),
                        true to stringResource(DesignR.string.workflow_tab_all_devices),
                    ),
                    selected = state.allDevices,
                    onSelect = { v -> if (v != state.allDevices) viewModel.toggleAllDevices() },
                )
            }

            state.peerHandoff?.let { msg ->
                item(key = "handoff") {
                    DerBanner(
                        title = "Peer handoff received",
                        message = msg,
                        tone = DerStatusTone.Info,
                        actionLabel = stringResource(DesignR.string.workflow_dismiss),
                        onAction = viewModel::clearPeerHandoff,
                    )
                }
            }

            if (state.rows.isNotEmpty()) {
                item(key = "summary_counts") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DerStatus(text = "$readyCount ready", tone = DerStatusTone.Success, showDot = true)
                        DerStatus(text = "$pendingCount pending", tone = DerStatusTone.Warning, showDot = true)
                        if (blockedCount > 0) {
                            DerStatus(text = "$blockedCount blocked", tone = DerStatusTone.Danger, showDot = true)
                        }
                    }
                }
            }

            when {
                state.loading && state.rows.isEmpty() -> {
                    item(key = "loading") {
                        DerLoadingState(message = "Loading service-point queue…")
                    }
                }
                state.error != null -> {
                    item(key = "error") {
                        DerBanner(
                            message = state.error ?: "Failed to load workflow queue.",
                            tone = DerStatusTone.Danger,
                            actionLabel = stringResource(DesignR.string.workflow_retry),
                            onAction = viewModel::refresh,
                        )
                    }
                }
                state.rows.isEmpty() -> {
                    item(key = "empty") {
                        DerEmptyState(
                            icon = Icons.Outlined.Route,
                            title = stringResource(DesignR.string.workflow_queue_clear),
                            subtitle = "No service-point steps are currently queued. Start a new workflow run or switch to All devices.",
                            actionLabel = stringResource(DesignR.string.workflow_start_run),
                            onAction = viewModel::openCreateDialog,
                        )
                    }
                }
                else -> {
                    item(key = "section") {
                        DerSectionHeader(title = "Active steps", count = state.rows.size)
                    }
                    items(items = state.rows, key = { "${it.runId}:${it.stepId}" }) { row ->
                        QueueRowCard(
                            row = row,
                            onClick = {
                                if (row.isActionable) onOpenStep(row.runId, row.stepId)
                            },
                            onOpenHistory = { onOpenHistory(row.runId) },
                        )
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = viewModel::openCreateDialog,
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            text = { Text(stringResource(DesignR.string.workflow_start_run)) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        )

        if (state.createDialogOpen) {
            OpenRunDialog(
                catalogue = state.catalogue,
                creating = state.creating,
                error = state.createError,
                onDismiss = viewModel::closeCreateDialog,
                onCreate = { wfId, bk -> viewModel.createRun(wfId, bk) },
            )
        }
    }
}

@Composable
private fun OpenRunDialog(
    catalogue: List<WorkflowSummary>,
    creating: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onCreate: (workflowId: String, businessKey: String) -> Unit,
) {
    val selectedIdState = remember { mutableStateOf("") }
    val businessKeyState = remember { mutableStateOf("") }
    val selectedId = selectedIdState.value
    val businessKey = businessKeyState.value
    LaunchedEffect(catalogue) {
        if (selectedId.isBlank()) selectedIdState.value =
            catalogue.firstOrNull()?.workflowId.orEmpty()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Start a workflow run",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (catalogue.isEmpty()) {
                    Text(
                        text = "Loading workflows…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "Select workflow",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    catalogue.forEach { wf ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedIdState.value = wf.workflowId }
                                .padding(vertical = 2.dp),
                        ) {
                            RadioButton(
                                selected = selectedId == wf.workflowId,
                                onClick = { selectedIdState.value = wf.workflowId },
                            )
                            Text(
                                text = wf.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = businessKey,
                    onValueChange = { businessKeyState.value = it },
                    label = { Text("Case / visit ID") },
                    placeholder = { Text("e.g. VISIT-2026-041") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    DerBanner(message = it, tone = DerStatusTone.Danger)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !creating && selectedId.isNotBlank() && businessKey.isNotBlank(),
                onClick = { onCreate(selectedId, businessKey.trim()) },
            ) { Text(if (creating) "Starting…" else "Start run") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun QueueRowCard(
    row: WorkflowQueueRow,
    onClick: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val palette = DerTheme.colors
    val accentColor = when (row.readiness) {
        Readiness.READY -> palette.success
        Readiness.BLOCKED -> palette.danger
        Readiness.PENDING -> palette.warning
        Readiness.DONE -> palette.info
        Readiness.UNKNOWN -> palette.neutral
    }

    Surface(
        onClick = onClick,
        enabled = row.isActionable,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accentColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = row.workflowName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ReadinessChip(row.readiness)
                }
                Text(
                    text = "Step ${row.stepOrdinal} · ${row.stepName}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Case ${row.businessKey}" +
                        (row.ownerRole?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (row.validationErrorCount > 0) {
                    DerStatus(
                        text = "${row.validationErrorCount} validation error(s)",
                        tone = DerStatusTone.Danger,
                    )
                }
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        onClick = onOpenHistory,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(DesignR.string.workflow_view_history))
                    }
                    if (row.isActionable) {
                        FilledTonalButton(
                            onClick = onClick,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Open step")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadinessChip(readiness: Readiness) {
    val (labelId, tone) = when (readiness) {
        Readiness.READY -> DesignR.string.readiness_ready to DerStatusTone.Success
        Readiness.BLOCKED -> DesignR.string.readiness_blocked to DerStatusTone.Danger
        Readiness.PENDING -> DesignR.string.readiness_pending to DerStatusTone.Warning
        Readiness.DONE -> DesignR.string.readiness_done to DerStatusTone.Info
        Readiness.UNKNOWN -> DesignR.string.readiness_unknown to DerStatusTone.Muted
    }
    DerStatus(text = stringResource(labelId), tone = tone, showDot = true)
}
