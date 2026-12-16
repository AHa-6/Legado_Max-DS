package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.book.readRecord.legacy.legacyHighlights

/** Reuses the unchanged highlight data mapping; rows follow the pinned reference composition. */
@Composable
internal fun CichenHighlightsCard(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState,
) {
    val accent = cichenAchievementSecondaryAccentColor()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val highlights = remember(
        state.dailyReadTimes, state.readTimeRecords, state.latestRecords,
        state.longestStreak, context, configuration,
    ) { legacyHighlights(context, state) }
    CichenSectionCard(
        modifier = modifier,
        title = stringResource(R.string.rr_ach_highlights_title),
        subtitle = stringResource(R.string.rr_ach_highlights_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.sectionRowGap)) {
            highlights.forEach { highlight ->
                Row(
                    modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = cichenAchievementHighlightShape(), color = cichenAchievementBadgeColor(accent = accent)) {
                        Image(
                            imageVector = highlight.icon,
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(accent),
                            modifier = Modifier.padding(CichenAchievementDimens.rowIconPadding)
                                .size(CichenAchievementDimens.heroBadgeIconSize),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(highlight.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Text(highlight.subtitle, style = MaterialTheme.typography.bodySmall, color = cichenAchievementSecondaryTextColor())
                    }
                }
            }
        }
    }
}
