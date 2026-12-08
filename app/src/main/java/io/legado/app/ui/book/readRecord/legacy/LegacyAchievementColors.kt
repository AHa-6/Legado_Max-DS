package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.readRecord.readRecordCardBorder
import io.legado.app.ui.book.readRecord.readRecordCardContainerColor
import io.legado.app.ui.theme.AppDimens

@Composable
internal fun legacyContainerColor(): Color = if (AppConfig.isEInkMode) {
    MaterialTheme.colorScheme.surface
} else {
    readRecordCardContainerColor()
}

@Composable
internal fun legacyAccentColor(): Color {
    if (AppConfig.isEInkMode) return MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.35f
    return when {
        dark && primary.luminance() < 0.28f -> lerp(primary, Color.White, 0.32f)
        !dark && primary.luminance() > 0.72f -> lerp(primary, Color.Black, 0.32f)
        else -> primary
    }
}

@Composable
internal fun legacyTrackColor(): Color {
    val surface = legacyContainerColor()
    return lerp(surface, MaterialTheme.colorScheme.onSurface, if (AppConfig.isEInkMode) 0.2f else 0.12f)
}

@Composable
internal fun legacyCardBorder(): BorderStroke? = if (AppConfig.isEInkMode) {
    BorderStroke(AppDimens.dividerThickness, MaterialTheme.colorScheme.onSurface)
} else {
    readRecordCardBorder()
}

/** Duration uses the original global 120-minute floor, also visible in grayscale. */
@Composable
internal fun legacyHeatColor(minutes: Int, maxMinutes: Int, selected: Boolean): Color {
    if (selected) return legacyAccentColor()
    val surface = legacyContainerColor()
    val ink = MaterialTheme.colorScheme.onSurface
    val intensity = (minutes.toFloat() / maxMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)
    return lerp(surface, ink, if (minutes > 0) 0.18f + intensity * 0.6f else 0.06f)
}

@Composable
internal fun legacyHeatTextColor(minutes: Int, maxMinutes: Int, selected: Boolean): Color {
    val background = legacyHeatColor(minutes, maxMinutes, selected)
    val onSurface = MaterialTheme.colorScheme.onSurface
    return if ((background.luminance() > 0.5f) == (onSurface.luminance() > 0.5f)) {
        MaterialTheme.colorScheme.surface
    } else {
        onSurface
    }
}
