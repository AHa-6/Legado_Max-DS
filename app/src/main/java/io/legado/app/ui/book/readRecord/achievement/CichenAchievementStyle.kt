package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.readRecord.readRecordCardBorder
import io.legado.app.ui.book.readRecord.readRecordCardContainerColor
import io.legado.app.ui.book.readRecord.readRecordSecondaryTextColor
import io.legado.app.ui.book.readRecord.readRecordSummaryCardContainerColor
import io.legado.app.ui.theme.pageSurfaceVariantColor
import io.legado.app.ui.theme.AppDimens
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pinned-reference geometry stays feature-local within this task's exclusive write scope.
 * Existing AppDimens tokens are reused where equal; see the handoff for shared-token follow-up.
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
    val heroTitleGap: Dp = 8.dp
    val heroBadgePadding: Dp = 12.dp
    val heroBadgeSize: Dp = 46.dp
    val heroBadgeIconSize: Dp = 20.dp
    val heroProgressHeight: Dp = 7.dp
    val heroPanelCornerRadius: Dp = 20.dp
    val panelCornerRadius: Dp = 14.dp
    val insetCornerRadius: Dp = 12.dp
    val actionCornerRadius: Dp = 12.dp
    val metricIconCornerRadius: Dp = 9.dp
    val highlightCornerRadius: Dp = 10.dp
    val heroProgressCornerRadius: Dp = 7.dp
    val milestoneProgressCornerRadius: Dp = 5.dp
    val heroInsetVerticalPadding: Dp = 12.dp
    val heroStatHorizontalPadding: Dp = 4.dp
    val toolbarMinHeight: Dp = AppDimens.bookInfoTopBarHeight
    val calendarCellGap: Dp = AppDimens.bookInfoSmallSpacing
    val calendarMinWidth: Dp = AppDimens.bookInfoTouchTarget * 7 + AppDimens.bookInfoSmallSpacing * 6
    val noElevation: Dp = 0.dp
    val summaryTitleGap: Dp = AppDimens.bookInfoSectionSpacing
    val summaryDurationGap: Dp = AppDimens.bookInfoSmallSpacing
    val sectionGap: Dp = 14.dp
    val sectionPadding: Dp = 14.dp
    val sectionRowGap: Dp = 10.dp
    val metricGap: Dp = AppDimens.cardSpacing
    val metricIconGap: Dp = 9.dp
    val metricIconPadding: Dp = AppDimens.panelRowIconBoxPadding
    val metricIconSize: Dp = 18.dp
    val rowIconPadding: Dp = 9.dp
    val milestoneProgressHeight: Dp = 5.dp
    val milestoneTextGap: Dp = 5.dp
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
internal fun cichenAchievementSecondaryAccentColor(): Color = if (AppConfig.isEInkMode) {
    MaterialTheme.colorScheme.onSurface
} else {
    MaterialTheme.colorScheme.secondary
}

@Composable
internal fun cichenAchievementBadgeColor(
    accent: Color? = null,
    subdued: Boolean = false,
): Color {
    val badgeAccent = accent ?: MaterialTheme.colorScheme.primary
    val surface = cichenAchievementCardColor()
    val isLightAccent = badgeAccent.luminance() > 0.62f
    val isDarkSurface = surface.luminance() < 0.35f
    val target = when {
        isDarkSurface -> Color.White
        isLightAccent -> Color.Black
        else -> Color.White
    }
    val amount = if (subdued) {
        when {
            isDarkSurface -> 0.10f
            isLightAccent -> 0.12f
            else -> 0.05f
        }
    } else {
        when {
            isDarkSurface -> 0.18f
            isLightAccent -> 0.24f
            else -> 0.09f
        }
    }
    return lerp(surface, target, amount)
}

@Composable
internal fun cichenAchievementBadgeBorder(
    accent: Color? = null,
    subdued: Boolean = false,
): Color {
    val badgeAccent = accent ?: MaterialTheme.colorScheme.primary
    val container = cichenAchievementBadgeColor(badgeAccent, subdued)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val isDarkContainer = container.luminance() < 0.35f
    return lerp(container, onSurface, if (isDarkContainer) 0.2f else 0.14f)
        .copy(alpha = if (subdued) 0.26f else 0.38f)
}

@Composable
internal fun cichenAchievementSummaryShape() = RoundedCornerShape(16.dp)

@Composable
internal fun cichenAchievementSummaryColor(): Color {
    val background = MaterialTheme.colorScheme.background
    return if (background.luminance() < 0.18f) {
        lerp(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceVariant, 0.72f)
    } else {
        readRecordSummaryCardContainerColor()
    }
}

@Composable
internal fun cichenAchievementSummaryBorder(): androidx.compose.foundation.BorderStroke? = readRecordCardBorder()

@Composable
internal fun cichenAchievementHeroShape() = RoundedCornerShape(CichenAchievementDimens.heroPanelCornerRadius)

@Composable
internal fun cichenAchievementPanelShape() = RoundedCornerShape(CichenAchievementDimens.panelCornerRadius)

@Composable
internal fun cichenAchievementInsetShape() = RoundedCornerShape(CichenAchievementDimens.insetCornerRadius)

@Composable
internal fun cichenAchievementActionShape() = RoundedCornerShape(CichenAchievementDimens.actionCornerRadius)

@Composable
internal fun cichenAchievementMetricIconShape() = RoundedCornerShape(CichenAchievementDimens.metricIconCornerRadius)

@Composable
internal fun cichenAchievementHighlightShape() = RoundedCornerShape(CichenAchievementDimens.highlightCornerRadius)

@Composable
internal fun cichenAchievementHeroProgressShape() = RoundedCornerShape(CichenAchievementDimens.heroProgressCornerRadius)

@Composable
internal fun cichenAchievementMilestoneProgressShape() = RoundedCornerShape(CichenAchievementDimens.milestoneProgressCornerRadius)

@Composable
internal fun cichenAchievementSecondaryTextColor(): Color = readRecordSecondaryTextColor()

@Composable
internal fun cichenAchievementCardBorder() = if (AppConfig.isEInkMode) {
    androidx.compose.foundation.BorderStroke(AppDimens.dividerThickness, MaterialTheme.colorScheme.onSurface)
} else {
    readRecordCardBorder()
}

@Composable
internal fun cichenAchievementBookStackColor(): Color = pageSurfaceVariantColor()
