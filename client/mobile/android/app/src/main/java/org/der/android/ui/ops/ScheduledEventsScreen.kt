package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Scheduled events placeholder. Mirrors the web `ScheduledEvents`
 * screen, which itself ships an empty loader -- scheduled-events
 * population is bound to a program-stage DHIS2 scheduling feed that
 * isn't wired through DER yet. Android version keeps the surface
 * so operators discover where it lives; "coming soon" copy makes
 * the status explicit.
 */
@Composable
fun ScheduledEventsScreen(onBack: () -> Unit) {
    OpsScaffold(
        title = "Scheduled events",
        onBack = onBack,
        refreshing = false,
        onRefresh = {},
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()) {
            OpsCard("No scheduled events") {
                Text(
                    text = "Scheduled event instances come from DHIS2 " +
                        "program-stage assignments (due dates, follow-up " +
                        "visits, etc.). DER's scheduled-events pipeline " +
                        "isn't wired through the Android client yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Until it lands, open the Capture tile and " +
                        "pick the relevant program to see tracked " +
                        "entities + create events manually.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
