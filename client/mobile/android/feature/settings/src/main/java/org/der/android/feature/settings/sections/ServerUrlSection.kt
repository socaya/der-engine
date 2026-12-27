package org.der.android.feature.settings.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                enabled = !saving && draftUrl != serverUrl,
                onClick = onSave,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            ) { Text(if (saving) "Saving…" else "Save") }
            OutlinedButton(
                onClick = onReset,
                enabled = !saving,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            ) { Text("Reset default") }
        }
        onScanQr?.let { scan ->
            OutlinedButton(
                onClick = scan,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Scan server QR")
            }
        }
    }
}
