package org.der.android.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Period-type-aware DHIS2 picker. Produces the canonical period
 * identifier the DER edge expects (YYYY, YYYYQn, YYYYMM, YYYYWnn,
 * YYYYMMDD). Uses full-width Material 3 [ExposedDropdownMenuBox]
 * controls and a native [DerDatePickerField] for daily periods.
 */
@Composable
fun DerPeriodPicker(
    periodType: String?,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalised = periodType?.uppercase().orEmpty()
    when {
        normalised.startsWith("MONTHLY") -> MonthlyPicker(value, onChange, modifier)
        normalised == "QUARTERLY" -> QuarterlyPicker(value, onChange, modifier)
        normalised == "YEARLY" -> YearlyPicker(value, onChange, modifier)
        normalised == "WEEKLY" -> WeeklyPicker(value, onChange, modifier)
        normalised == "DAILY" -> DailyPicker(value, onChange, modifier)
        else -> FallbackPicker(periodType, value, onChange, modifier)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DerExposedDropdown(
    label: String,
    displayValue: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = displayValue,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (code, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        onSelect(code)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun MonthlyPicker(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val (year, month) = parseMonthly(value)
    val years = yearsAround(year).map { it.toString() to it.toString() }
    val months = (1..12).map { m ->
        val code = "%02d".format(m)
        val name = Month.of(m).getDisplayName(TextStyle.SHORT, Locale.getDefault())
        code to "$code · $name"
    }
    val selectedMonthLabel = months.firstOrNull { it.first == "%02d".format(month) }?.second
        ?: "%02d".format(month)
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DerExposedDropdown(
            label = "Year",
            displayValue = year.toString(),
            options = years,
            onSelect = { onChange(toMonthly(it.toInt(), month)) },
            modifier = Modifier.weight(0.9f),
        )
        DerExposedDropdown(
            label = "Month",
            displayValue = selectedMonthLabel,
            options = months,
            onSelect = { onChange(toMonthly(year, it.toInt())) },
            modifier = Modifier.weight(1.1f),
        )
    }
}

@Composable
private fun QuarterlyPicker(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val (year, quarter) = parseQuarterly(value)
    val years = yearsAround(year).map { it.toString() to it.toString() }
    val quarters = listOf(
        "Q1" to "Q1 · Jan–Mar",
        "Q2" to "Q2 · Apr–Jun",
        "Q3" to "Q3 · Jul–Sep",
        "Q4" to "Q4 · Oct–Dec",
    )
    val selectedLabel = quarters.firstOrNull { it.first == "Q$quarter" }?.second ?: "Q$quarter"
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DerExposedDropdown(
            label = "Year",
            displayValue = year.toString(),
            options = years,
            onSelect = { onChange("${it}Q$quarter") },
            modifier = Modifier.weight(0.9f),
        )
        DerExposedDropdown(
            label = "Quarter",
            displayValue = selectedLabel,
            options = quarters,
            onSelect = { onChange("${year}${it}") },
            modifier = Modifier.weight(1.1f),
        )
    }
}

@Composable
private fun YearlyPicker(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val year = parseYear(value)
    val years = yearsAround(year).map { it.toString() to it.toString() }
    DerExposedDropdown(
        label = "Year",
        displayValue = year.toString(),
        options = years,
        onSelect = { onChange(it) },
        modifier = modifier,
    )
}

@Composable
private fun WeeklyPicker(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val (year, week) = parseWeekly(value)
    val years = yearsAround(year).map { it.toString() to it.toString() }
    val weeks = (1..53).map { w ->
        val code = "W%02d".format(w)
        code to "Week %02d".format(w)
    }
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DerExposedDropdown(
            label = "Year",
            displayValue = year.toString(),
            options = years,
            onSelect = { onChange("${it}W%02d".format(week)) },
            modifier = Modifier.weight(0.9f),
        )
        DerExposedDropdown(
            label = "Week",
            displayValue = "Week %02d".format(week),
            options = weeks,
            onSelect = { onChange("${year}${it}") },
            modifier = Modifier.weight(1.1f),
        )
    }
}

@Composable
private fun DailyPicker(value: String, onChange: (String) -> Unit, modifier: Modifier) {
    DerDatePickerField(
        value = value,
        onValueChange = onChange,
        label = "Reporting date",
        compactFormat = true,
        modifier = modifier,
    )
}

@Composable
private fun FallbackPicker(
    periodType: String?,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("Period" + (periodType?.let { " ($it)" } ?: "")) },
        supportingText = { Text("Enter the DHIS2 period identifier.") },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}

// ── parsing + formatting helpers ────────────────────────────────────

private val MonthlyRe = Regex("""^(\d{4})(\d{2})$""")
private val QuarterlyRe = Regex("""^(\d{4})Q(\d)$""")
private val WeeklyRe = Regex("""^(\d{4})W(\d{1,2})$""")
private val YearlyRe = Regex("""^(\d{4})$""")

private fun yearsAround(anchor: Int): List<Int> =
    (anchor - 5..anchor + 1).reversed().toList()

private fun parseMonthly(v: String): Pair<Int, Int> {
    val m = MonthlyRe.find(v)
    val year = m?.groupValues?.get(1)?.toIntOrNull() ?: LocalDate.now().year
    val month = m?.groupValues?.get(2)?.toIntOrNull()?.coerceIn(1, 12) ?: LocalDate.now().monthValue
    return year to month
}

private fun toMonthly(year: Int, month: Int): String = "%04d%02d".format(year, month)

private fun parseQuarterly(v: String): Pair<Int, Int> {
    val m = QuarterlyRe.find(v)
    val year = m?.groupValues?.get(1)?.toIntOrNull() ?: LocalDate.now().year
    val quarter = m?.groupValues?.get(2)?.toIntOrNull()?.coerceIn(1, 4) ?: 1
    return year to quarter
}

private fun parseYear(v: String): Int =
    YearlyRe.find(v)?.groupValues?.get(1)?.toIntOrNull() ?: LocalDate.now().year

private fun parseWeekly(v: String): Pair<Int, Int> {
    val m = WeeklyRe.find(v)
    val year = m?.groupValues?.get(1)?.toIntOrNull() ?: LocalDate.now().year
    val week = m?.groupValues?.get(2)?.toIntOrNull()?.coerceIn(1, 53)
        ?: LocalDate.now().get(WeekFields.of(Locale.getDefault()).weekOfWeekBasedYear())
    return year to week
}
