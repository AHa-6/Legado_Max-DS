package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.ui.theme.AppDimens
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
    val progress = calculateCichenProgress(totalReadTime)
    val title = stringResource(cichenTierTitleRes(progress.currentTier.minimumLevel))
    val caption = stringResource(cichenTierCaptionRes(progress.currentTier.minimumLevel))
    val nextTierHint = progress.nextTier?.let { tier ->
        stringResource(
            R.string.rr_feedback_next_title,
            tier.minimumLevel - progress.level,
            stringResource(cichenTierTitleRes(tier.minimumLevel)),
        )
    } ?: stringResource(R.string.rr_feedback_max_title)
    val nextLevelHint = stringResource(
        R.string.rr_cichen_next_level_hint,
        progress.nextLevel,
        formatCichenHeroDuration(context, progress.millisToNextLevel, roundUpMinutes = true),
    )

    Surface(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = cichenAchievementHeroShape(),
        color = cichenAchievementCardColor(),
        border = cichenAchievementCardBorder(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(CichenAchievementDimens.heroPanelPadding),
            verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.heroSectionGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.heroTitleGap),
                verticalAlignment = Alignment.Top,
            ) {
                CichenHeroHeading(
                    modifier = Modifier.weight(1f),
                    title = title,
                    caption = caption,
                )
                CichenLevelBadge(level = progress.level)
            }
            Column(verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.heroTitleGap)) {
                LinearProgressIndicator(
                    progress = { progress.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CichenAchievementDimens.heroProgressHeight)
                        .clip(cichenAchievementHeroProgressShape()),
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

@Composable
private fun CichenHeroHeading(
    modifier: Modifier = Modifier,
    title: String,
    caption: String,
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
        border = BorderStroke(AppDimens.dividerThickness, cichenAchievementBadgeBorder()),
    ) {
        Column(
            modifier = Modifier
                .padding(CichenAchievementDimens.heroBadgePadding)
                .sizeIn(minWidth = CichenAchievementDimens.heroBadgeSize, minHeight = CichenAchievementDimens.heroBadgeSize),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                imageVector = Icons.Default.EmojiEvents,
                contentDescription = null,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                modifier = Modifier.size(CichenAchievementDimens.heroBadgeIconSize),
            )
            Text(
                text = stringResource(R.string.rr_ach_level_value, level),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

