package org.der.android.ui.ops

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.der.android.design.DerEmptyState

/**
 * Scheduled events surface awaiting the program-stage scheduling feed.
 */
@Composable
fun ScheduledEventsScreen(onBack: () -> Unit) {
    OpsScaffold(
        title = "Scheduled events",
        onBack = onBack,
        refreshing = false,
        onRefresh = {},
        showRefresh = false,
    ) {
        DerEmptyState(
            icon = Icons.Outlined.CalendarMonth,
            title = "No scheduled events yet",
            subtitle = "Upcoming DHIS2 program-stage visits will appear here once scheduled-event sync is enabled. In the meantime, open Capture to manage tracker visits directly.",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
