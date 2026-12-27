package org.der.android.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Material 3 DatePicker field. Tapping anywhere on the field or its
 * calendar icon opens a native [DatePickerDialog].
 *
 * Accepts and emits ISO `YYYY-MM-DD` dates by default, or compact
 * DHIS2 `YYYYMMDD` when [compactFormat] is true.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DerDatePickerField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    compactFormat: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }

    val parsedDate: LocalDate? = remember(value) {
        if (value.isBlank()) null
        else runCatching {
            if (value.length == 8 && value.all { it.isDigit() }) {
                LocalDate.parse(value, DateTimeFormatter.ofPattern("yyyyMMdd"))
            } else {
                LocalDate.parse(value.take(10), DateTimeFormatter.ISO_LOCAL_DATE)
            }
        }.getOrNull()
    }

    val displayText = parsedDate?.format(DateTimeFormatter.ISO_LOCAL_DATE) ?: value

    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = displayText,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            placeholder = { Text("YYYY-MM-DD") },
            trailingIcon = {
                IconButton(onClick = { open = true }) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = "Choose date",
                    )
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // Transparent click overlay ensures tapping anywhere on the
        // read-only field opens the Material DatePickerDialog.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { open = true },
        )
    }

    if (open) {
        val initialMillis = (parsedDate ?: LocalDate.now())
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val millis = pickerState.selectedDateMillis
                        if (millis != null) {
                            val selected = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            val formatted = if (compactFormat) {
                                selected.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
                            } else {
                                selected.format(DateTimeFormatter.ISO_LOCAL_DATE)
                            }
                            onValueChange(formatted)
                        }
                        open = false
                    },
                ) { Text("Select") }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}
