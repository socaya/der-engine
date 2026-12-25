package org.der.android.feature.settings.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.der.android.feature.settings.components.SectionCard

@Composable
fun ServerUrlSection(
    draftUrl: String,
    serverUrl: String,
    saving: Boolean,
    saveError: String?,
    onDraft: (String) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onScanQr: (() -> Unit)?,
) {
    SectionCard(title = "Server URL") {
        OutlinedTextField(
            value = draftUrl,
            onValueChange = onDraft,
            label = { Text("DER server") },
            singleLine = true,
            isError = saveError != null,
            supportingText = {
                saveError?.let { Text(it) } ?: Text("Current: $serverUrl")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                enabled = !saving && draftUrl != serverUrl,
                onClick = onSave,
            ) { Text(if (saving) "Saving..." else "Save") }
            OutlinedButton(onClick = onReset, enabled = !saving) {
                Text("Reset to default")
            }
        }
        onScanQr?.let { scan ->
            OutlinedButton(onClick = scan, modifier = Modifier.fillMaxWidth()) {
                Text("Scan server QR")
            }
        }
    }
}
