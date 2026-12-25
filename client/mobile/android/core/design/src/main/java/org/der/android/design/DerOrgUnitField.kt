package org.der.android.design

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Lightweight (id, label) tuple for [DerOrgUnitField]. Keeps the
 *  design module free of a core-domain dependency. */
data class DerOrgUnitOption(val id: String, val label: String)

/**
 * The capture/data-entry/tracker screens' "Organisation unit" row.
 * Resolves to one of three renderings based on how many OUs the
 * signed-in operator can write to:
 *   • `available` empty → free-text UID input (admin override / OU
 *     unbound). Matches the pre-scope UX so admins never lose the
 *     ability to type a UID.
 *   • `available.size == 1` → locked read-only chip showing the
 *     OU's display name. Operator doesn't need to pick; the OU is
 *     bound at sign-in.
 *   • `available.size > 1` → exposed dropdown menu over the scoped
 *     OUs. Selection fires [onSelect] with the chosen OU's id.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DerOrgUnitField(
    selectedId: String,
    available: List<DerOrgUnitOption>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Organisation unit",
) {
    when {
        available.isEmpty() -> OutlinedTextField(
            value = selectedId,
            onValueChange = onSelect,
            label = { Text("$label (UID)") },
            singleLine = true,
            modifier = modifier.fillMaxWidth(),
        )

        available.size == 1 -> {
            val only = available.first()
            // Auto-select so the orgUnit state is never blank when
            // the operator's scope has a single OU. The VM init
            // already seeds the state, but if the operator toggles
            // between scopes (sign-out / sign-in with a different
            // account) the selection stays coherent.
            LaunchedEffect(only.id, selectedId) {
                if (selectedId != only.id) onSelect(only.id)
            }
            LockedOrgUnitRow(label = only.label, modifier = modifier)
        }

        else -> {
            var expanded by remember { mutableStateOf(false) }
            val currentLabel = available.firstOrNull { it.id == selectedId }?.label
                ?: "Choose organisation unit"
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded },
                modifier = modifier.fillMaxWidth(),
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(label) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(),
                )
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    available.forEach { opt ->
                        DropdownMenuItem(
                            text = { Text(opt.label) },
                            onClick = {
                                onSelect(opt.id)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LockedOrgUnitRow(label: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Apartment,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
            androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Organisation unit",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
            Icon(
                imageVector = Icons.Outlined.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
