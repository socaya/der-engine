package org.der.android.feature.settings.sections

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.der.android.feature.settings.components.SectionCard

@Composable
fun DangerZoneSection(
    wiping: Boolean,
    onClearClicked: () -> Unit,
) {
    SectionCard(
        title = "Danger zone",
        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
        titleColor = MaterialTheme.colorScheme.error,
    ) {
        Text(
            text = "Clearing local data signs out this user, drops every pending capture queued on this device, and requires a fresh device enrolment.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onClearClicked,
            enabled = !wiping,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (wiping) "Clearing…" else "Clear local data",
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
