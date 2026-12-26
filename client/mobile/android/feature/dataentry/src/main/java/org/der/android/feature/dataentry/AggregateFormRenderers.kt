package org.der.android.feature.dataentry

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.der.android.core.domain.DataElement
import org.der.android.core.domain.DataSet
import org.der.android.core.domain.DataSetSection
import org.der.android.core.domain.GreyedCell
import org.der.android.core.domain.OptionSet
import org.der.android.core.domain.OptionSetOption

/**
 * Aggregate data-entry renderer. Lays out a DHIS2 section as a
 * **section-table** -- the same shape operators see on paper
 * tally sheets and on the web client's `dhis-web-dataentry`.
 *
 * Within a section, data elements that share the same category-
 * option-combo list are grouped into a sub-table:
 *
 * ```
 * ┌─ Data elements ─┬─ <0 ─┬─ 5-9 ─┬─ 10-14 ─┐
 * │ BCG given       │  []  │  []   │   []    │
 * │ Polio given     │  []  │  []   │   []    │
 * └─────────────────┴──────┴───────┴─────────┘
 * ```
 *
 * The DE-label column is sticky; the COC columns scroll
 * horizontally as a unit. For single-COC (default) rows the
 * table collapses to a plain full-width OutlinedTextField --
 * a one-column table is just visual noise.
 */

private val LabelColumnWidth = 160.dp
private val CellColumnWidth = 96.dp

@Composable
fun SectionBlock(
    section: DataSetSection,
    dataSet: DataSet,
    values: Map<String, String>,
    optionSets: Map<String, OptionSet>,
    onValue: (String, String) -> Unit,
) {
    Text(
        text = section.displayName,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 4.dp),
    )
    val byId = dataSet.dataElements.associateBy { it.id }
    val groups = section.dataElementIds
        .mapNotNull { byId[it] }
        .groupBy { it.effectiveCocs.joinToString("|") { c -> c.id } }
    groups.values.forEach { des ->
        val cocs = des.first().effectiveCocs
        val isMultiCell = cocs.size > 1 ||
            (cocs.size == 1 && !cocs.first().isDefault && cocs.first().id.isNotEmpty())
        if (isMultiCell) {
            SectionTable(
                dataElements = des,
                values = values,
                optionSets = optionSets,
                isGreyed = { deId, cocId -> GreyedCell(deId, cocId) in section.greyed },
                onValue = onValue,
            )
        } else {
            // Single-COC rows stack as plain full-width inputs;
            // the DE name lives on the field's own label.
            des.forEach { de ->
                SingleCellRow(
                    de = de,
                    values = values,
                    optionSet = de.optionSetId?.let { optionSets[it] },
                    onValue = onValue,
                )
            }
        }
    }
}

@Composable
fun FlatSection(
    dataSet: DataSet,
    values: Map<String, String>,
    optionSets: Map<String, OptionSet>,
    onValue: (String, String) -> Unit,
) {
    val groups = dataSet.dataElements
        .groupBy { it.effectiveCocs.joinToString("|") { c -> c.id } }
    groups.values.forEach { des ->
        val cocs = des.first().effectiveCocs
        val isMultiCell = cocs.size > 1 ||
            (cocs.size == 1 && !cocs.first().isDefault && cocs.first().id.isNotEmpty())
        if (isMultiCell) {
            SectionTable(
                dataElements = des,
                values = values,
                optionSets = optionSets,
                isGreyed = { _, _ -> false },
                onValue = onValue,
            )
        } else {
            des.forEach { de ->
                SingleCellRow(
                    de = de,
                    values = values,
                    optionSet = de.optionSetId?.let { optionSets[it] },
                    onValue = onValue,
                )
            }
        }
    }
}

/**
 * The DHIS2 section-table primitive. Renders one header row + one
 * row per data element. The left-most "Data elements" column is
 * sticky; the COC columns share a single horizontal scroll state
 * so the header and body stay aligned when the operator scrolls.
 */
@Composable
private fun SectionTable(
    dataElements: List<DataElement>,
    values: Map<String, String>,
    optionSets: Map<String, OptionSet>,
    isGreyed: (deId: String, cocId: String) -> Boolean,
    onValue: (String, String) -> Unit,
) {
    val cocs = dataElements.first().effectiveCocs
    val scrollState = rememberScrollState()
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            // Header row.
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeaderCell(
                    text = "Data element",
                    width = LabelColumnWidth,
                )
                Row(modifier = Modifier.horizontalScroll(scrollState)) {
                    cocs.forEach { coc ->
                        HeaderCell(
                            text = coc.displayName,
                            width = CellColumnWidth,
                        )
                    }
                }
            }
            // Body rows.
            dataElements.forEach { de ->
                val optionSet = de.optionSetId?.let { optionSets[it] }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DeLabelCell(label = de.displayName)
                    Row(modifier = Modifier.horizontalScroll(scrollState)) {
                        cocs.forEach { coc ->
                            val key = "${de.id}|${coc.id}"
                            val greyed = coc.id.isNotEmpty() && isGreyed(de.id, coc.id)
                            TableCell(
                                value = values[key].orEmpty(),
                                enabled = !greyed,
                                optionSet = optionSet,
                                valueType = de.valueType,
                                onChange = { onValue(key, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .width(width)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DeLabelCell(label: String) {
    Box(
        modifier = Modifier
            .width(LabelColumnWidth)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun TableCell(
    value: String,
    enabled: Boolean,
    optionSet: OptionSet?,
    valueType: String?,
    onChange: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .width(CellColumnWidth)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        if (!enabled) {
            // Greyed cell -- DHIS2 convention is to render a visible
            // placeholder so the operator can tell "disabled" apart
            // from "blank value" at a glance.
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "—",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (optionSet != null) {
            OptionSetDropdown(
                label = null,
                value = value,
                options = optionSet.options,
                enabled = true,
                onSelect = onChange,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardFor(valueType),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SingleCellRow(
    de: DataElement,
    values: Map<String, String>,
    optionSet: OptionSet?,
    onValue: (String, String) -> Unit,
) {
    // Single-COC (default-combo) rows: the DE is one value with no
    // disaggregation, so a single full-width input with the DE name
    // as its label is cleaner + faster to fill than wrapping it in
    // a table.
    val cocs = de.effectiveCocs
    val cocId = cocs.firstOrNull()?.id.orEmpty()
    val key = if (cocId.isNotEmpty()) "${de.id}|$cocId" else de.id
    if (optionSet != null) {
        OptionSetDropdown(
            label = de.displayName,
            value = values[key].orEmpty(),
            options = optionSet.options,
            enabled = true,
            onSelect = { onValue(key, it) },
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        OutlinedTextField(
            value = values[key].orEmpty(),
            onValueChange = { onValue(key, it) },
            label = { Text(de.displayName) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardFor(de.valueType),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OptionSetDropdown(
    label: String?,
    value: String,
    options: List<OptionSetOption>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val display = options.firstOrNull { it.code == value }?.displayName ?: value
    Box(modifier = modifier) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = label?.let { { Text(it) } },
            trailingIcon = {
                IconButton(onClick = { expanded = !expanded }, enabled = enabled) {
                    Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt.displayName) },
                    onClick = { onSelect(opt.code); expanded = false },
                )
            }
        }
    }
}

private fun keyboardFor(valueType: String?): KeyboardType = when (valueType) {
    "NUMBER", "INTEGER", "INTEGER_POSITIVE",
    "INTEGER_ZERO_OR_POSITIVE", "PERCENTAGE" -> KeyboardType.Number
    else -> KeyboardType.Text
}

// Unused parameters silenced -- we read dataSet.dataElements inside
// grouping helpers, keeping the signature so the screen's call sites
// compile without edits.
@Suppress("unused")
private fun silence(x: Any?) = Unit
