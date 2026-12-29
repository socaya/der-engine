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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.der.android.core.domain.DataElement
import org.der.android.core.domain.DataSet
import org.der.android.core.domain.DataSetSection
import org.der.android.core.domain.GreyedCell
import org.der.android.core.domain.OptionSet
import org.der.android.core.domain.OptionSetOption
import org.der.android.design.DerCard
import org.der.android.design.DerSectionHeader
import org.der.android.design.DerTheme

private val LabelColumnWidth = 152.dp
private val CellColumnWidth = 104.dp

@Composable
fun SectionBlock(
    section: DataSetSection,
    dataSet: DataSet,
    values: Map<String, String>,
    optionSets: Map<String, OptionSet>,
    onValue: (String, String) -> Unit,
) {
    DerSectionHeader(
        title = section.displayName,
        count = section.dataElementIds.size,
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
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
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
            DerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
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
    }
}

/**
 * DHIS2 section-table primitive: sticky left label column paired with
 * horizontally scrollable category-option-combo columns, crisp tinted
 * header, alternating row striping, and hairline dividers.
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
    val headerBg = DerTheme.colors.surfaceRaised

    DerCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeaderCell(text = "Data element", width = LabelColumnWidth)
                Row(modifier = Modifier.horizontalScroll(scrollState)) {
                    cocs.forEach { coc ->
                        HeaderCell(text = coc.displayName, width = CellColumnWidth)
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            // Body rows
            dataElements.forEachIndexed { idx, de ->
                val optionSet = de.optionSetId?.let { optionSets[it] }
                val rowBg = if (idx % 2 == 1) headerBg.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.surface
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowBg)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                if (idx < dataElements.lastIndex) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: Dp) {
    Box(
        modifier = Modifier
            .width(width)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DeLabelCell(label: String) {
    Box(
        modifier = Modifier
            .width(LabelColumnWidth)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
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
            Surface(
                shape = RoundedCornerShape(0.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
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

@OptIn(ExperimentalMaterial3Api::class)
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
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            enabled = enabled,
            label = label?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt.displayName) },
                    onClick = {
                        onSelect(opt.code)
                        expanded = false
                    },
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
