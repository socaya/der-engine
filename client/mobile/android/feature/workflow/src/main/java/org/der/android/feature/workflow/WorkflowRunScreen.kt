package org.der.android.feature.workflow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerStickyActionBar
import org.der.android.design.DerSubScreenScaffold

/**
 * Contribute to one workflow step and broadcast a DPP/1 advance frame
 * to the next service point over WebRTC when a peer is connected.
 */
@Composable
fun WorkflowRunScreen(
    onDone: () -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: WorkflowRunViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.completed) { if (state.completed) onDone() }

    DerSubScreenScaffold(
        title = state.run?.businessKey?.let { "Case $it" } ?: "Workflow step",
        subtitle = "Service-point contribution",
        onBack = onBack,
        bottomBar = {
            if (!state.loading) {
                DerStickyActionBar(
                    primaryLabel = if (state.submitting) "Advancing…" else "Advance step",
                    enabled = state.canSubmit,
                    busy = state.submitting,
                    onPrimary = viewModel::contribute,
                    helperText = "Posts to the DER edge and hands off the baton via DPP/1 peer mesh.",
                    modifier = Modifier.navigationBarsPadding(),
                )
            }
        },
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
            if (state.loading) {
                DerLoadingState(message = "Loading workflow run…")
                return@Column
            }

            state.run?.let { run ->
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Run status",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "Case ${run.businessKey}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        DerStatus(
                            text = run.state,
                            tone = DerStatusTone.Info,
                            showDot = true,
                        )
                    }
                }
            }

            state.error?.let {
                DerBanner(message = it, tone = DerStatusTone.Danger)
            }

            DerSectionHeader(title = "Contribution payload")
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = state.payload,
                        onValueChange = viewModel::onPayload,
                        label = { Text("Step payload (JSON)") },
                        placeholder = { Text("{ \"triage\": \"urgent\" }") },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp),
                    )
                    OutlinedTextField(
                        value = state.nextOwnerDeviceId,
                        onValueChange = viewModel::onNextOwner,
                        label = { Text("Next owner device (UUID, optional)") },
                        supportingText = {
                            Text("Leave blank to let the edge route to the next configured service point.")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            DerBanner(
                title = "Automatic peer handoff",
                message = "Advancing this step posts the contribution to the DER edge and broadcasts a DPP/1 workflow-advance frame over the clinic LAN mesh.",
                tone = DerStatusTone.Info,
            )

            Spacer(Modifier.height(12.dp))
        }
    }
}
