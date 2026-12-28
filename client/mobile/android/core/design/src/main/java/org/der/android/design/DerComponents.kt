package org.der.android.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * DER status token — theme-aware soft background + tinted ink,
 * mirroring `.ea-status` across Light & Dark themes.
 */
enum class DerStatusTone { Success, Info, Warning, Danger, Muted }

@Composable
fun DerStatus(
    text: String,
    tone: DerStatusTone = DerStatusTone.Info,
    modifier: Modifier = Modifier,
    showDot: Boolean = false,
) {
    val palette = DerTheme.colors
    val (bg, fg, dot) = when (tone) {
        DerStatusTone.Success -> Triple(palette.successSoft, palette.successInk, palette.success)
        DerStatusTone.Info -> Triple(palette.infoSoft, palette.infoInk, palette.info)
        DerStatusTone.Warning -> Triple(palette.warningSoft, palette.warningInk, palette.warning)
        DerStatusTone.Danger -> Triple(palette.dangerSoft, palette.dangerInk, palette.danger)
        DerStatusTone.Muted -> Triple(palette.neutralSoft, palette.neutralInk, palette.neutral)
    }
    Row(
        modifier = modifier
            .background(color = bg, shape = RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color = dot, shape = CircleShape),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * DER segmented control — theme-aware equal-weight choices on one row.
 * Selected segment elevates onto a crisp bordered pill; unselected items
 * stay quiet on the muted track. Single-line labels truncate cleanly on
 * narrow viewports instead of wrapping unevenly.
 */
@Composable
fun <T> DerSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val selectedBg = MaterialTheme.colorScheme.surface
    val selectedFg = MaterialTheme.colorScheme.primary
    val unselectedFg = MaterialTheme.colorScheme.onSurfaceVariant
    val borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(color = trackColor, shape = RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) selectedBg else Color.Transparent,
                border = if (isSelected) BorderStroke(1.dp, borderColor) else null,
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(value) },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 6.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) selectedFg else unselectedFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Institutional DER flat card — clean white/dark surface, 1dp quiet
 * hairline border, 12dp radius. Keeps every screen balanced and cohesive.
 */
@Composable
fun DerCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.widthIn(min = 0.dp),
    ) {
        content()
    }
}

/**
 * Clickable variant of [DerCard] with Material ripple and enabled state.
 */
@Composable
fun DerClickableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = 12.dp,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(cornerRadius),
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.72f),
        border = BorderStroke(
            1.dp,
            if (enabled) borderColor else borderColor.copy(alpha = 0.35f),
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content,
        )
    }
}

/**
 * Official DER brand icon rendered consistently on the TopBar, Sign-In
 * hero, Environment setup, Splash, and About screens.
 */
@Composable
fun DerBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    inverted: Boolean = false,
) {
    val useWhite = inverted || DerTheme.colors.isDark
    val bg = when {
        inverted -> Color.White.copy(alpha = 0.14f)
        DerTheme.colors.isDark -> Color.White.copy(alpha = 0.08f)
        else -> DerColors.Surface
    }
    val border = when {
        inverted -> BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
        DerTheme.colors.isDark -> BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
    Surface(
        shape = RoundedCornerShape(size * 0.26f),
        color = bg,
        border = border,
        modifier = modifier.size(size),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(size * 0.12f),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(
                    if (useWhite) R.drawable.ic_der_logo_white else R.drawable.ic_der_logo,
                ),
                contentDescription = "DER logo",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
