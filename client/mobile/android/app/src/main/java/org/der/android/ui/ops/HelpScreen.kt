package org.der.android.ui.ops

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Offline-first in-app help. Static topic cards so the operator has
 * guidance even when the DER edge is unreachable. Mirrors the web
 * `Help` screen's topic rail -- compressed to a scrolling list for
 * small screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Help") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(TOPICS) { HelpCard(it) }
        }
    }
}

@Composable
private fun HelpCard(topic: HelpTopic) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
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
            "This Android client is a thin UI on top of a DER server. It " +
                "never talks to DHIS2 directly -- every request goes through " +
                "the bound DER edge.",
        ),
    ),
    HelpTopic(
        title = "Signing in",
        body = listOf(
            "First launch: pick your DER server on the Environment screen " +
                "(mDNS discovers servers on the LAN automatically). The " +
                "default 'Use HTTP' button is the easiest -- it bypasses " +
                "TLS trust issues on dev edges.",
            "Admin approval: the first time a device signs in, the DER " +
                "admin has to approve it from the Devices screen. You'll " +
                "see 'Waiting for admin approval' on the handheld.",
            "Lockout: after five wrong PIN attempts the handheld locks " +
                "for ten minutes. An admin can clear the lockout from the " +
                "Devices screen (Reset device unlock).",
        ),
    ),
    HelpTopic(
        title = "Capturing data",
        body = listOf(
            "Data entry = DHIS2 aggregate datasets. Pick a dataset + org " +
                "unit + period, fill rows, Save. Validation warnings show " +
                "inline; you can override non-blocking ones.",
            "Capture = tracker + events. The Capture tile opens the " +
                "program picker; from there either enrol a new tracker " +
                "entity or add an event instance.",
            "Everything captured sits in the local journal until the DER " +
                "edge acknowledges it. The Sync tab shows what's queued " +
                "and what the server has.",
        ),
    ),
    HelpTopic(
        title = "Peer-to-peer",
        body = listOf(
            "The Peers screen lists every device enrolled with this DER " +
                "edge. Three chips: Session (active WebRTC channel), LAN " +
                "(visible on mDNS), Server (server-registered).",
            "Workflow handoffs flow automatically: when step 2's owner " +
                "device is online, step 1's contribution arrives there " +
                "without an operator Push button.",
        ),
    ),
    HelpTopic(
        title = "Troubleshooting",
        body = listOf(
            "'Can't reach DER edge' -> check Wi-Fi + make sure the DER " +
                "server is up. Diagnostics -> Network status probes the " +
                "connection end-to-end.",
            "Stuck at 'Waiting for admin approval' -> ask your admin to " +
                "open the DER Devices screen and approve this handheld.",
            "If the local state is wedged, Settings -> Clear local data " +
                "wipes everything and runs the gate from scratch.",
        ),
    ),
    HelpTopic(
        title = "What belongs to the admin?",
        body = listOf(
            "Devices approval + revocation, user management, workflow " +
                "catalogue, program catalogue, DHIS2 connection settings, " +
                "data imports/exports. All through the DER admin UI at " +
                "the DER server's /admin/ path.",
        ),
    ),
)
