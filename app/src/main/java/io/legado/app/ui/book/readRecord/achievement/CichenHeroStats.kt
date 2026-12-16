package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R

@Composable
internal fun CichenHeroStats(
    modifier: Modifier = Modifier,
    totalReadTime: Long,
    bookCount: Int,
    currentStreak: Int,
) {
    val context = LocalContext.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cichenAchievementInsetShape(),
        color = cichenAchievementInsetColor(),
    ) {
        Row(
            modifier = Modifier.padding(vertical = CichenAchievementDimens.heroInsetVerticalPadding),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CichenHeroStat(
                label = stringResource(R.string.rr_cichen_hero_stat_total),
                value = formatCichenHeroDuration(context, totalReadTime),
                modifier = Modifier.weight(1f),
            )
            CichenHeroStat(
                label = stringResource(R.string.rr_cichen_hero_stat_books),
                value = stringResource(R.string.rr_feedback_hero_books, bookCount.coerceAtLeast(0)),
                modifier = Modifier.weight(1f),
            )
            CichenHeroStat(
                label = stringResource(R.string.rr_cichen_hero_stat_streak),
                value = stringResource(R.string.rr_feedback_hero_days, currentStreak.coerceAtLeast(0)),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CichenHeroStat(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
) {
    Column(
        modifier = modifier.padding(horizontal = CichenAchievementDimens.heroStatHorizontalPadding)
            .semantics(mergeDescendants = true) {},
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
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
