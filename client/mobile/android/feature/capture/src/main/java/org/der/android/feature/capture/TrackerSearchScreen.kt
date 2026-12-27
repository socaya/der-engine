package org.der.android.feature.capture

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.core.domain.TrackedEntity
import org.der.android.design.DerBanner
import org.der.android.design.DerCard
import org.der.android.design.DerClickableCard
import org.der.android.design.DerEmptyState
import org.der.android.design.DerLoadingState
import org.der.android.design.DerOrgUnitField
import org.der.android.design.DerOrgUnitOption
import org.der.android.design.DerSearchField
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerStatusTone
import org.der.android.design.DerSubScreenScaffold

@Composable
fun TrackerSearchScreen(
    onEnrolNewPatient: () -> Unit,
    onOpenTei: (teiUid: String) -> Unit,
    onScanBarcode: () -> Unit = {},
    scanResult: String? = null,
    onConsumeScanResult: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    viewModel: TrackerSearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var filterQuery by remember { mutableStateOf("") }

    // Apply scanned patient barcode to the patient search filter and
    // trigger a search against the bound facility OU if not yet loaded.
    LaunchedEffect(scanResult) {
        if (!scanResult.isNullOrBlank()) {
            filterQuery = scanResult.trim()
            if (state.entities.isEmpty() && state.orgUnit.isNotBlank()) {
                viewModel.search()
            }
            onConsumeScanResult()
        }
    }

    val visibleEntities = remember(state.entities, filterQuery) {
        val q = filterQuery.trim().lowercase()
        if (q.isEmpty()) state.entities
        else state.entities.filter {
            it.label.lowercase().contains(q) || it.id.lowercase().contains(q)
        }
    }

    DerSubScreenScaffold(
        title = state.program?.displayName ?: "Tracker search",
        subtitle = "Find or enrol patients",
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "controls") {
                DerCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DerOrgUnitField(
                            selectedId = state.orgUnit,
                            available = state.availableOrgUnits.map {
                                DerOrgUnitOption(it.id, it.displayName)
                            },
                            onSelect = viewModel::onOrgUnit,
                        )
                        DerSearchField(
                            query = filterQuery,
                            onQueryChange = { filterQuery = it },
                            placeholder = "Filter by name, ID, or scanned barcode…",
                        )
                        Button(
                            onClick = viewModel::search,
                            enabled = !state.loading && state.orgUnit.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                        ) {
                            if (state.loading) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Searching…")
                            } else {
                                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Search facility patients", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onScanBarcode,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(44.dp),
                            ) {
                                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Scan ID", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onEnrolNewPatient,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(44.dp),
                            ) {
                                Icon(Icons.Outlined.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Enrol new", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            state.error?.let { err ->
                item(key = "error") {
                    DerBanner(
                        message = err,
                        tone = DerStatusTone.Danger,
                        actionLabel = "Retry",
                        onAction = viewModel::search,
                    )
                }
            }

            if (state.loading && state.entities.isEmpty()) {
                item(key = "loading") {
                    DerLoadingState(message = "Loading tracked entities…")
                }
            } else if (visibleEntities.isNotEmpty()) {
                item(key = "results_header") {
                    DerSectionHeader(
                        title = "Enrolled patients",
                        count = visibleEntities.size,
                    )
                }
                items(items = visibleEntities, key = { it.id }) { tei ->
                    TrackedEntityRow(tei = tei, onClick = { onOpenTei(tei.id) })
                }
            } else if (!state.loading) {
                item(key = "empty") {
                    DerEmptyState(
                        icon = Icons.Outlined.PersonSearch,
                        title = if (filterQuery.isNotBlank()) "No matching patients" else "Search or enrol a patient",
                        subtitle = if (filterQuery.isNotBlank()) {
                            "No loaded patients matched \"$filterQuery\"."
                        } else {
                            "Tap Search to load patients registered at this facility, or enrol a new patient."
                        },
                        actionLabel = if (filterQuery.isNotBlank()) "Clear filter" else "Enrol new patient",
                        onAction = if (filterQuery.isNotBlank()) {
                            { filterQuery = "" }
                        } else {
                            onEnrolNewPatient
                        },
                    )
                }
            }

            item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun TrackedEntityRow(tei: TrackedEntity, onClick: () -> Unit) {
    val initials = tei.label
        .split(' ', '-', '_')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "P" }

    DerClickableCard(
        onClick = onClick,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = tei.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tei.id,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
