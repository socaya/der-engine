package org.der.android.feature.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.DeviceEnrolment
import org.der.android.core.domain.EnrolmentStatus
import org.der.android.design.DerCard
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone
import org.der.android.design.DerTheme

/**
 * "Waiting for admin approval" screen shown after sign-in when the
 * device is PENDING or BLOCKED. Polls the device row via
 * [EnrolmentViewModel] and advances to [onApproved] once APPROVED.
 */
@Composable
fun EnrolmentScreen(
    onApproved: () -> Unit,
    onSignedOut: () -> Unit,
    viewModel: EnrolmentViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.enrolment?.status) {
        if (state.enrolment?.status == EnrolmentStatus.APPROVED) onApproved()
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
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ConnectionStatusStrip(
                    serverHost = state.serverHost,
                    username = state.username,
                )
                EnrolmentCard(
                    enrolment = state.enrolment,
                    checking = state.checking,
                    onRefresh = viewModel::refresh,
                    onSignOut = { viewModel.signOut(onSignedOut) },
                )
            }
        }
    }
}

@Composable
private fun ConnectionStatusStrip(serverHost: String, username: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusPill(
            icon = Icons.Outlined.CloudDone,
            label = if (serverHost.isBlank()) "Connected" else serverHost,
            modifier = Modifier.weight(1f),
        )
        StatusPill(
            icon = Icons.Outlined.AccountCircle,
            label = if (username.isBlank()) "Signed in" else username,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatusPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    val palette = DerTheme.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.successSoft,
        contentColor = palette.successInk,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.success,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EnrolmentCard(
    enrolment: DeviceEnrolment?,
    checking: Boolean,
    onRefresh: () -> Unit,
    onSignOut: () -> Unit,
) {
    val status = enrolment?.status ?: EnrolmentStatus.UNKNOWN
    val palette = DerTheme.colors
    val (bg, fg, tone) = when (status) {
        EnrolmentStatus.APPROVED -> Triple(palette.successSoft, palette.success, DerStatusTone.Success)
        EnrolmentStatus.BLOCKED -> Triple(palette.dangerSoft, palette.danger, DerStatusTone.Danger)
        EnrolmentStatus.PENDING -> Triple(palette.warningSoft, palette.warning, DerStatusTone.Warning)
        else -> Triple(palette.infoSoft, palette.info, DerStatusTone.Info)
    }

    DerCard(
        cornerRadius = 16.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(bg, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = iconFor(status),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(32.dp),
                )
            }
            DerStatus(
                text = status.name.lowercase().replaceFirstChar { it.uppercase() },
                tone = tone,
                showDot = true,
            )
            Text(
                text = titleFor(status),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = bodyFor(status),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            enrolment?.deviceId?.let { id ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "Device ID: ${id.take(12)}…",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onRefresh,
                enabled = !checking,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Checking…")
                } else {
                    Text("Check approval status", fontWeight = FontWeight.SemiBold)
                }
            }
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Text("Switch server or sign out")
            }
        }
    }
}

private fun iconFor(status: EnrolmentStatus) = when (status) {
    EnrolmentStatus.APPROVED -> Icons.Outlined.CheckCircle
    EnrolmentStatus.BLOCKED -> Icons.Outlined.ErrorOutline
    else -> Icons.Outlined.HourglassEmpty
}

private fun titleFor(status: EnrolmentStatus): String = when (status) {
    EnrolmentStatus.PENDING -> "Waiting for admin approval"
    EnrolmentStatus.APPROVED -> "Device approved"
    EnrolmentStatus.BLOCKED -> "Device blocked"
    EnrolmentStatus.UNENROLLED -> "Device not enrolled"
    EnrolmentStatus.UNKNOWN -> "Checking device status"
}

private fun bodyFor(status: EnrolmentStatus): String = when (status) {
    EnrolmentStatus.PENDING ->
        "An administrator must approve this handheld before it can sync data. " +
            "Ask them to open Admin → Devices → Enrolment."
    EnrolmentStatus.APPROVED ->
        "This device is ready to use. Loading your workspace…"
    EnrolmentStatus.BLOCKED ->
        "An administrator suspended or revoked this device. Sign out and " +
            "contact your facility admin to re-enrol."
    EnrolmentStatus.UNENROLLED ->
        "This device hasn't been enrolled yet. Sign in again to submit an enrolment request."
    EnrolmentStatus.UNKNOWN ->
        "Cannot reach the DER edge right now. Check Wi-Fi and try again."
}

@Preview(showBackground = true)
@Composable
private fun PendingPreview() {
    DerTheme {
        EnrolmentCard(
            enrolment = DeviceEnrolment(
                deviceId = "11111111-2222-3333-4444-555555555555",
                status = EnrolmentStatus.PENDING,
            ),
            checking = false,
            onRefresh = {},
            onSignOut = {},
        )
    }
}
