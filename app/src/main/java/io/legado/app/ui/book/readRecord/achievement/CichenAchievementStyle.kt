package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.readRecord.readRecordCardBorder
import io.legado.app.ui.book.readRecord.readRecordCardContainerColor
import io.legado.app.ui.book.readRecord.readRecordSecondaryTextColor
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageSurfaceVariantColor
import io.legado.app.ui.theme.AppDimens
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Local names are kept until the main integrator folds them into AppDimens. Existing tokens are
 * used where they already express the same concept; the JSON companion documents the remainder.
 */
internal object CichenAchievementDimens {
    val summaryVerticalPadding: Dp = 12.dp
    val summaryContentPadding: Dp = AppDimens.screenPadding
    val summaryCoverWidth: Dp = 48.dp
    val summaryCoverHeight: Dp = 72.dp
    val summaryCoverOffset: Dp = 12.dp
    val summaryStackShadowElevation: Dp = 4.dp
    val heroPanelPadding: Dp = 18.dp
    val heroSectionGap: Dp = 16.dp
    val heroTitleGap: Dp = 6.dp
    val heroBadgePadding: Dp = 12.dp
    val heroBadgeSize: Dp = 46.dp
    val heroBadgeIconSize: Dp = 20.dp
    val heroProgressHeight: Dp = 7.dp
    val heroInsetVerticalPadding: Dp = 12.dp
    val heroStatHorizontalPadding: Dp = 4.dp
    val narrowBreakpoint: Dp = 340.dp
    val minimumTouchTarget: Dp = AppDimens.bookInfoTouchTarget
}

@Composable
internal fun cichenAchievementCardColor() = if (AppConfig.isEInkMode) {
    MaterialTheme.colorScheme.surface
} else {
    readRecordCardContainerColor()
}

@Composable
internal fun cichenAchievementInsetColor(): Color {
    val card = cichenAchievementCardColor()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val isDarkCard = card.luminance() < 0.35f
    return lerp(card, onSurface, if (isDarkCard) 0.16f else 0.055f)
}

@Composable
internal fun cichenAchievementTrackColor(): Color {
    val inset = cichenAchievementInsetColor()
    val onSurface = MaterialTheme.colorScheme.onSurface
    return lerp(inset, onSurface, if (inset.luminance() < 0.35f) 0.22f else 0.1f)
}

@Composable
internal fun cichenAchievementAccentColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.background
    return when {
        AppConfig.isEInkMode -> MaterialTheme.colorScheme.onSurface
        background.luminance() < 0.35f && primary.luminance() < 0.28f ->
            lerp(primary, Color.White, 0.32f)
        background.luminance() >= 0.35f && primary.luminance() > 0.72f ->
            lerp(primary, Color.Black, 0.32f)
        else -> primary
    }
}

@Composable
internal fun cichenAchievementBadgeColor(): Color {
    val accent = cichenAchievementAccentColor()
    val surface = cichenAchievementCardColor()
    val target = if (surface.luminance() < 0.35f || accent.luminance() > 0.62f) {
        Color.White
    } else {
        Color.Black
    }
    return lerp(surface, target, if (AppConfig.isEInkMode) 0.12f else 0.18f)
}

@Composable
internal fun cichenAchievementBadgeBorder(): Color {
    val container = cichenAchievementBadgeColor()
    val onSurface = MaterialTheme.colorScheme.onSurface
    return lerp(container, onSurface, 0.2f).copy(alpha = 0.38f)
}

@Composable
internal fun cichenAchievementPanelShape() = composePanelShape()

@Composable
internal fun cichenAchievementActionShape() = composeActionShape()

@Composable
internal fun cichenAchievementSecondaryTextColor(): Color = readRecordSecondaryTextColor()

@Composable
internal fun cichenAchievementCardBorder() = readRecordCardBorder()

@Composable
internal fun cichenAchievementBookStackColor(): Color = pageSurfaceVariantColor()
