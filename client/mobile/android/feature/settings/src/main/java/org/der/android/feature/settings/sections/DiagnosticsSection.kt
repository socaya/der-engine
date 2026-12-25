package org.der.android.feature.settings.sections

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.der.android.feature.settings.FeedbackPayload
import org.der.android.feature.settings.components.KeyValue
import org.der.android.feature.settings.components.SectionCard

@Composable
fun DiagnosticsSection(
    appVersion: String,
    deviceId: String,
    userAgent: String,
    username: String?,
    pendingCaptures: Int,
    serverUrl: String,
    onFeedback: ((FeedbackPayload) -> Unit)?,
) {
    SectionCard(title = "Diagnostics") {
        KeyValue("App version", appVersion)
        KeyValue("Device ID", deviceId)
        KeyValue("User agent", userAgent)
        KeyValue("Signed in as", username ?: "—")
        KeyValue("Pending captures", pendingCaptures.toString())
        onFeedback?.let { send ->
            OutlinedButton(
                onClick = {
                    send(
                        FeedbackPayload(
                            appVersion = appVersion,
                            deviceId = deviceId,
                            userAgent = userAgent,
                            username = username,
                            pendingCaptures = pendingCaptures,
                            serverUrl = serverUrl,
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Send feedback to support") }
        }
    }
}
