package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.der.android.design.DerCard
import org.der.android.design.DerSubScreenScaffold

/**
 * Offline-first in-app help guide rendered with institutional DER cards.
 */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    DerSubScreenScaffold(
        title = "Help",
        subtitle = "Offline handheld guide",
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(TOPICS, key = { it.title }) { HelpCard(it) }
            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun HelpCard(topic: HelpTopic) {
    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = topic.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            topic.body.forEach { para ->
                Text(
                    text = para,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class HelpTopic(val title: String, val body: List<String>)

private val TOPICS: List<HelpTopic> = listOf(
    HelpTopic(
        title = "What is DER?",
        body = listOf(
            "DER (DHIS2 Edge Runtime) is an offline-first edge server that " +
                "runs in a clinic. It caches DHIS2 metadata, accepts captures " +
                "locally, and syncs upstream when the network returns.",
            "This Android client is a native companion to your DER edge. It " +
                "never talks to DHIS2 directly — every request goes through " +
                "the bound DER edge.",
        ),
    ),
    HelpTopic(
        title = "Signing in",
        body = listOf(
            "First launch: pick your DER server on the Environment screen " +
                "(mDNS discovers servers on the clinic Wi-Fi automatically), " +
                "or scan the server setup QR code.",
            "Admin approval: the first time a device signs in, an admin " +
                "approves it from the Devices screen. You will see 'Waiting " +
                "for admin approval' until approved.",
            "Lockout: after five wrong PIN attempts the handheld locks " +
                "for ten minutes. An admin can clear the lockout from the " +
                "Devices screen.",
        ),
    ),
    HelpTopic(
        title = "Capturing data",
        body = listOf(
            "Data entry covers DHIS2 aggregate datasets. Pick a dataset, " +
                "confirm org unit and period, enter values, and save.",
            "Capture covers tracker and event programs. Open Capture to " +
                "search or enrol tracked entities, or record visit events.",
            "All captures queue in the local journal until the DER edge " +
                "acknowledges them. Use Sync to inspect queued records.",
        ),
    ),
    HelpTopic(
        title = "Peer-to-peer workflows",
        body = listOf(
            "Peers lists devices enrolled with this DER edge, along with " +
                "active WebRTC sessions and clinic LAN visibility.",
            "Workflow handoffs flow automatically: when the next service " +
                "point device is online, the baton advances without manual pushes.",
        ),
    ),
    HelpTopic(
        title = "Troubleshooting",
        body = listOf(
            "'Can’t reach DER edge' → verify clinic Wi-Fi and inspect " +
                "Account → Network status.",
            "Stuck on 'Waiting for admin approval' → ask a facility admin " +
                "to approve this handheld in Admin → Devices.",
            "To reset local state cleanly, open Settings → Clear local data.",
        ),
    ),
)
