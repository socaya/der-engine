package org.der.android.feature.settings.sections

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.der.android.design.DerSegmentedControl
import org.der.android.design.R
import org.der.android.feature.settings.components.LanguageDropdown
import org.der.android.feature.settings.components.SectionCard

@Composable
fun AppearanceSection(
    themeMode: String,
    localeTag: String,
    onTheme: (String) -> Unit,
    onLocale: (String) -> Unit,
) {
    SectionCard(title = stringResource(R.string.settings_appearance)) {
        Text(
            text = stringResource(R.string.settings_theme),
            style = MaterialTheme.typography.labelLarge,
        )
        DerSegmentedControl(
            options = listOf(
                "SYSTEM" to stringResource(R.string.settings_theme_system),
                "LIGHT" to stringResource(R.string.settings_theme_light),
                "DARK" to stringResource(R.string.settings_theme_dark),
            ),
            selected = themeMode,
            onSelect = onTheme,
        )
        Text(
            text = stringResource(R.string.settings_language),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 4.dp),
        )
        LanguageDropdown(
            current = localeTag,
            onSelect = onLocale,
            label = stringResource(R.string.settings_language),
            systemLabel = stringResource(R.string.settings_language_system),
        )
    }
}
