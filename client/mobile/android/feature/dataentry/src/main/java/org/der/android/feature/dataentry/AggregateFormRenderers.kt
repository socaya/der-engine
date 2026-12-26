package org.der.android.feature.dataentry

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * Pure rendering helpers for the aggregate data-entry form. Section
 * -> data-element -> category-option-combo -> cell. Each level is a
 * callback-driven composable with no VM coupling -- the hosting
 * screen owns state.
 */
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
    section.dataElementIds.forEach { deId ->
        val de = byId[deId] ?: return@forEach
        DataElementRow(
            de = de,
            values = values,
            optionSet = de.optionSetId?.let { optionSets[it] },
            isGreyed = { cocId -> GreyedCell(deId, cocId) in section.greyed },
            onValue = onValue,
        )
    }
}

@Composable
fun FlatSection(
    dataSet: DataSet,
    values: Map<String, String>,
    optionSets: Map<String, OptionSet>,
    onValue: (String, String) -> Unit,
) {
    dataSet.dataElements.forEach { de ->
        DataElementRow(
            de = de,
            values = values,
            optionSet = de.optionSetId?.let { optionSets[it] },
            isGreyed = { false },
            onValue = onValue,
        )
    }
}

@Composable
private fun DataElementRow(
    de: DataElement,
    values: Map<String, String>,
    optionSet: OptionSet?,
    isGreyed: (cocId: String) -> Boolean,
    onValue: (String, String) -> Unit,
) {
    val cocs = de.effectiveCocs
    val isMultiCell = cocs.size > 1 ||
        (cocs.size == 1 && !cocs.first().isDefault && cocs.first().id.isNotEmpty())

    // Only render the standalone DE header when the row has more
    // than one cell -- single-cell DEs already carry the name on
    // the field's OutlinedTextField label (see DataCell below), so
    // showing it twice is visual noise.
    if (isMultiCell) {
        Text(
            text = de.displayName,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
    cocs.forEach { coc ->
        val key = if (isMultiCell && coc.id.isNotEmpty()) "${de.id}|${coc.id}" else de.id
        val greyed = coc.id.isNotEmpty() && isGreyed(coc.id)
        DataCell(
            label = if (isMultiCell) coc.displayName else de.displayName,
            value = values[key].orEmpty(),
            optionSet = optionSet,
            valueType = de.valueType,
            enabled = !greyed,
            onChange = { onValue(key, it) },
        )
    }
}

@Composable
private fun DataCell(
    label: String,
    value: String,
    optionSet: OptionSet?,
    valueType: String?,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    if (optionSet != null) {
        OptionSetDropdown(
            label = label,
            value = value,
            options = optionSet.options,
            enabled = enabled,
            onSelect = onChange,
        )
    } else {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(
                keyboardType = when (valueType) {
                    "NUMBER", "INTEGER", "INTEGER_POSITIVE",
                    "INTEGER_ZERO_OR_POSITIVE", "PERCENTAGE" -> KeyboardType.Number
                    else -> KeyboardType.Text
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OptionSetDropdown(
    label: String,
    value: String,
    options: List<OptionSetOption>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val display = options.firstOrNull { it.code == value }?.displayName ?: value
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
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
