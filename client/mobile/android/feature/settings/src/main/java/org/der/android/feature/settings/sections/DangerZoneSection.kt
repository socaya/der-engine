package org.der.android.feature.settings.sections

import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import org.der.android.feature.settings.components.SectionCard

@Composable
fun DangerZoneSection(
    wiping: Boolean,
    onClearClicked: () -> Unit,
) {
    SectionCard(title = "Danger zone") {
        Text(
            text = "Clearing local data signs out this user, drops every pending " +
                "capture queued on this device and forces a fresh enrolment. The " +
                "device identity UUID is regenerated.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onClearClicked,
            enabled = !wiping,
        ) {
            Text(if (wiping) "Clearing..." else "Clear local data")
        }
    }
}
