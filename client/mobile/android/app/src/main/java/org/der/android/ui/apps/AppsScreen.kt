package org.der.android.ui.apps

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerBanner
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSearchField
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatus
import org.der.android.design.DerStatusTone

/**
 * "Apps" tab — searchable, grouped catalogue separating native DER
 * Android modules from edge-hosted DHIS2 web apps.
 */
@Composable
fun AppsScreen(
    onNavigateNative: (route: String) -> Unit,
    onOpenWebApp: (relativeUrl: String, label: String) -> Unit,
    viewModel: AppsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }

    if (state.loading && state.entries.isEmpty()) {
        DerLoadingState(message = "Loading installed apps…", modifier = Modifier.fillMaxSize())
        return
    }

    val filtered = remember(state.entries, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) state.entries
        else state.entries.filter {
            it.label.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
        }
    }
    val nativeEntries = remember(filtered) {
        filtered.filter { it.kind is AppEntry.Kind.Native }
    }
    val webEntries = remember(filtered) {
        filtered.filter { it.kind is AppEntry.Kind.Web }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Apps",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Native DER tools and DHIS2 apps hosted on this edge.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }, key = "search") {
            DerSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = "Search apps…",
            )
        }

        state.error?.let { err ->
            item(span = { GridItemSpan(maxLineSpan) }, key = "error") {
                DerBanner(message = err, tone = DerStatusTone.Warning)
            }
        }

        if (filtered.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                DerEmptyState(
                    icon = Icons.Outlined.Apps,
                    title = "No matching apps",
                    subtitle = "No installed apps matched \"$query\". Try clearing the filter.",
                    actionLabel = "Clear search",
                    onAction = { query = "" },
                )
            }
        } else {
            if (nativeEntries.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "sec_native") {
                    DerSectionHeader(
                        title = "Built-in DER tools",
                        count = nativeEntries.size,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(nativeEntries, key = { it.key }) { entry ->
                    AppTile(
                        entry = entry,
                        onClick = {
                            val k = entry.kind as AppEntry.Kind.Native
                            onNavigateNative(k.route)
                        },
                    )
                }
            }
            if (webEntries.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "sec_web") {
                    DerSectionHeader(
                        title = "Edge web apps",
                        count = webEntries.size,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(webEntries, key = { it.key }) { entry ->
                    AppTile(
                        entry = entry,
                        onClick = {
                            val k = entry.kind as AppEntry.Kind.Web
                            onOpenWebApp(k.url, entry.label)
                        },
                    )
                }
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }, key = "bottom_pad") {
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AppTile(entry: AppEntry, onClick: () -> Unit) {
    val isWeb = entry.kind is AppEntry.Kind.Web
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(
                            color = if (isWeb) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    when (val k = entry.kind) {
                        is AppEntry.Kind.Native -> Icon(
                            imageVector = k.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(21.dp),
                        )
                        is AppEntry.Kind.Web -> Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (isWeb) {
                    DerStatus(text = "Web", tone = DerStatusTone.Info)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
