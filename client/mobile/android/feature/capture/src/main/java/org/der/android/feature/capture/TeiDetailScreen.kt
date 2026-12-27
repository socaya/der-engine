package org.der.android.feature.capture

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.Enrollment
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerKeyValueRow
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

/**
 * TEI detail screen — patient identity header, structured attribute
 * table, enrolment timeline cards, and Add-stage-event FAB.
 */
@Composable
fun TeiDetailScreen(
    onAddStageEvent: () -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: TeiDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    DerSubScreenScaffold(
        title = state.program?.displayName ?: "Patient record",
        subtitle = "Tracked entity",
        onBack = onBack,
        floatingActionButton = {
            if (!state.loading) {
                ExtendedFloatingActionButton(
                    onClick = onAddStageEvent,
                    icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                    text = { Text("Add stage event") },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.loading) {
                DerLoadingState(message = "Loading patient details…")
                return@Column
            }

            state.error?.let { err ->
                DerBanner(message = err, tone = DerStatusTone.Danger)
            }

            // Patient identity card
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val headline = state.attributePairs.firstOrNull { it.second.isNotBlank() }?.second
                            ?: "Patient"
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "ID: ${viewModel.teiUid}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.tei?.orgUnit?.takeIf { it.isNotBlank() }?.let { ou ->
                            Text(
                                text = "Org unit: $ou",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            DerSectionHeader(
                title = "Attributes",
                count = state.attributePairs.size,
            )
            if (state.attributePairs.isEmpty()) {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No attributes recorded on this patient.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.attributePairs.forEachIndexed { idx, (label, value) ->
                            DerKeyValueRow(key = label, value = value)
                            if (idx < state.attributePairs.lastIndex) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
            }

            DerSectionHeader(
                title = "Enrolments",
                count = state.enrollments.size,
            )
            if (state.enrollments.isEmpty()) {
                DerEmptyState(
                    icon = Icons.AutoMirrored.Outlined.EventNote,
                    title = "No enrolments yet",
                    subtitle = "Tap Add stage event below to capture clinical data for this patient.",
                )
            } else {
                state.enrollments.forEach { enrolment ->
                    EnrolmentBlock(enrolment)
                }
            }

            // Clearance so FAB never overlaps the last enrolment card.
            Spacer(Modifier.height(76.dp))
        }
    }
}

@Composable
private fun EnrolmentBlock(enrolment: Enrollment) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Programme " + (enrolment.programUid ?: "—"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                DerStatus(
                    text = (enrolment.status ?: "—").lowercase()
                        .replaceFirstChar { it.uppercase() },
                    tone = when (enrolment.status?.uppercase()) {
                        "ACTIVE" -> DerStatusTone.Info
                        "COMPLETED" -> DerStatusTone.Success
                        else -> DerStatusTone.Muted
                    },
                    showDot = true,
                )
            }
            Text(
                text = "Enrolled ${enrolment.enrollmentDate ?: "—"} · OU ${enrolment.orgUnitUid ?: "—"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            if (enrolment.events.isEmpty()) {
                Text(
                    text = "No stage events recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = "Stage events (${enrolment.events.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                enrolment.events.forEach { ev ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = ev.occurredAt?.take(10) ?: ev.event,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        DerStatus(
                            text = (ev.status ?: "—").lowercase().replaceFirstChar { it.uppercase() },
                            tone = when (ev.status?.uppercase()) {
                                "COMPLETED" -> DerStatusTone.Success
                                "ACTIVE" -> DerStatusTone.Info
                                "SCHEDULE" -> DerStatusTone.Warning
                                else -> DerStatusTone.Muted
                            },
                        )
                    }
                }
            }
        }
    }
}
