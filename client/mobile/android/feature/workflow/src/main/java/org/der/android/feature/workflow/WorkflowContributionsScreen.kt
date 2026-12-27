package org.der.android.feature.workflow

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.Contribution
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold
import org.der.android.design.R as DesignR

/**
 * Per-run audit timeline. Lists every contribution submitted against
 * the run newest-first with submitter, device, and timestamp.
 */
@Composable
fun WorkflowContributionsScreen(
    onBack: (() -> Unit)? = null,
    viewModel: WorkflowContributionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    DerSubScreenScaffold(
        title = state.run?.businessKey?.let { "Case $it" } ?: "Run history",
        subtitle = "Contribution audit trail",
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "desc") {
                Text(
                    text = stringResource(DesignR.string.workflow_contributions_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when {
                state.loading -> {
                    item(key = "loading") {
                        DerLoadingState(message = "Loading contribution history…")
                    }
                }
                state.contributions.isEmpty() -> {
                    item(key = "empty") {
                        DerEmptyState(
                            icon = Icons.Outlined.History,
                            title = "No contributions yet",
                            subtitle = stringResource(DesignR.string.workflow_contributions_empty),
                        )
                    }
                }
                else -> {
                    item(key = "header") {
                        DerSectionHeader(
                            title = "Recorded steps",
                            count = state.contributions.size,
                        )
                    }
                    itemsIndexed(
                        items = state.contributions,
                        key = { _, c -> c.contributionId },
                    ) { index, c ->
                        TimelineContributionRow(
                            contribution = c,
                            isLast = index == state.contributions.lastIndex,
                        )
                    }
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun TimelineContributionRow(
    contribution: Contribution,
    isLast: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Timeline rail
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxHeight(),
        ) {
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }

        // Contribution card
        DerCard(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = contribution.submittedAt?.take(19)?.replace('T', ' ') ?: "—",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                    )
                    DerStatus(
                        text = "Step ${contribution.stepId.take(6)}",
                        tone = DerStatusTone.Info,
                    )
                }
                val meta = buildString {
                    contribution.submittedBy?.let { append("User ${it.take(8)}…") }
                    contribution.submittedDeviceId?.let {
                        if (isNotEmpty()) append(" · ")
                        append("Device ${it.take(8)}…")
                    }
                }
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
