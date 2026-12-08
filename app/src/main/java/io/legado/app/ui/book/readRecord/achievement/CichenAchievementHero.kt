package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.R

/**
 * 二级成就页顶部 Hero，沿用参考的称号、奖杯等级徽章、进度条、下一称号提示和三项统计。
 * 它不创建滚动容器，由主 ReadAchievementScreen 放入唯一 LazyColumn。
 */
@Composable
internal fun CichenAchievementHero(
    modifier: Modifier = Modifier,
    totalReadTime: Long,
    bookCount: Int,
    currentStreak: Int,
) {
    val context = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    val progress = calculateCichenProgress(totalReadTime)
    val title = stringResource(cichenTierTitleRes(progress.currentTier.minimumLevel))
    val caption = stringResource(cichenTierCaptionRes(progress.currentTier.minimumLevel))
    val nextTierHint = progress.nextTier?.let { tier ->
        stringResource(
            R.string.rr_cichen_next_tier_hint,
            tier.minimumLevel - progress.level,
            stringResource(cichenTierTitleRes(tier.minimumLevel)),
        )
    } ?: stringResource(
        R.string.rr_cichen_max_tier_hint,
        title,
    )
    val nextLevelHint = stringResource(
        R.string.rr_cichen_next_level_hint,
        progress.nextLevel,
        formatCichenDuration(context, progress.millisToNextLevel, roundUpSeconds = true),
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cichenAchievementPanelShape(),
        color = cichenAchievementCardColor(),
        border = cichenAchievementCardBorder(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CichenAchievementDimens.heroPanelPadding),
        ) {
            val compact = maxWidth < CichenAchievementDimens.narrowBreakpoint || fontScale >= 1.3f
            Column(verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.heroSectionGap)) {
                if (compact) {
                    CichenHeroHeading(progress.level, title, caption)
                    CichenLevelBadge(progress.level)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        CichenHeroHeading(progress.level, title, caption, Modifier.weight(1f))
                        CichenLevelBadge(progress.level)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.heroTitleGap)) {
                    LinearProgressIndicator(
                        progress = { progress.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(CichenAchievementDimens.heroProgressHeight)
                            .clip(cichenAchievementActionShape()),
                        color = cichenAchievementAccentColor(),
                        trackColor = cichenAchievementTrackColor(),
                    )
                    Text(
                        text = nextLevelHint,
                        style = MaterialTheme.typography.labelMedium,
                        color = cichenAchievementSecondaryTextColor(),
                    )
                    Text(
                        text = nextTierHint,
                        style = MaterialTheme.typography.labelMedium,
                        color = cichenAchievementAccentColor(),
                        fontWeight = FontWeight.Medium,
                    )
                }
                CichenHeroStats(
                    totalReadTime = totalReadTime,
                    bookCount = bookCount,
                    currentStreak = currentStreak,
                )
            }
        }
    }
}

@Composable
private fun CichenHeroHeading(
    level: Long,
    title: String,
    caption: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.rr_ach_level_label),
            style = MaterialTheme.typography.labelSmall,
            color = cichenAchievementSecondaryTextColor(),
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(CichenAchievementDimens.heroTitleGap))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = caption,
            style = MaterialTheme.typography.bodyMedium,
            color = cichenAchievementSecondaryTextColor(),
        )
    }
}

@Composable
private fun CichenLevelBadge(level: Long) {
    Surface(
        shape = CircleShape,
        color = cichenAchievementBadgeColor(),
        border = BorderStroke(1.dp, cichenAchievementBadgeBorder()),
    ) {
        Column(
            modifier = Modifier
                .padding(CichenAchievementDimens.heroBadgePadding)
                .size(CichenAchievementDimens.heroBadgeSize),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Default.EmojiEvents,
                contentDescription = null,
                tint = cichenAchievementAccentColor(),
                modifier = Modifier.size(CichenAchievementDimens.heroBadgeIconSize),
            )
            Text(
                text = stringResource(R.string.rr_ach_level_value, level),
                style = MaterialTheme.typography.labelMedium,
                color = cichenAchievementAccentColor(),
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun CichenHeroStats(
    totalReadTime: Long,
    bookCount: Int,
    currentStreak: Int,
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cichenAchievementActionShape(),
        color = cichenAchievementInsetColor(),
    ) {
        Row(
            modifier = Modifier.padding(vertical = CichenAchievementDimens.heroInsetVerticalPadding),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CichenHeroStat(
                label = stringResource(R.string.rr_cichen_hero_stat_total),
                value = formatCichenDuration(context, totalReadTime),
                modifier = Modifier.weight(1f),
            )
            CichenHeroStat(
                label = stringResource(R.string.rr_cichen_hero_stat_books),
                value = stringResource(R.string.rr_cichen_stat_books_value, bookCount.coerceAtLeast(0)),
                modifier = Modifier.weight(1f),
            )
            CichenHeroStat(
                label = stringResource(R.string.rr_cichen_hero_stat_streak),
                value = stringResource(R.string.rr_cichen_stat_days_value, currentStreak.coerceAtLeast(0)),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CichenHeroStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = CichenAchievementDimens.heroStatHorizontalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cichenAchievementSecondaryTextColor(),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = cichenAchievementAccentColor(),
            fontWeight = FontWeight.Bold,
        )
    }
}