package org.der.android.feature.settings.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.der.android.feature.settings.components.SectionCard

@Composable
fun SecuritySection(
    biometricRequired: Boolean,
    onBiometricRequired: (Boolean) -> Unit,
) {
    SectionCard(title = "Security") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Require biometric unlock",
                    style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "Prompt for fingerprint or device PIN each time the app opens with a cached session.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = biometricRequired,
                onCheckedChange = onBiometricRequired,
            )
        }
    }
}
