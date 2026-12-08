package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.book.readRecord.readRecordSecondaryTextColor
import io.legado.app.ui.theme.AppDimens

@Composable
fun LegacyAchievementHighlights(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val highlights = remember(
        state.dailyReadTimes, state.readTimeRecords, state.latestRecords,
        state.longestStreak, context, configuration
    ) { legacyHighlights(context, state) }
    LegacySectionCard(
        modifier = modifier,
        title = stringResource(R.string.rr_ach_highlights_title),
        subtitle = stringResource(R.string.rr_ach_highlights_subtitle)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
            highlights.forEach { highlight -> LegacyHighlightRow(highlight = highlight) }
        }
    }
}

@Composable
private fun LegacyHighlightRow(
    modifier: Modifier = Modifier,
    highlight: LegacyHighlight
) {
    Row(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(AppDimens.bookInfoSectionSpacing),
            color = legacyTrackColor()
        ) {
            Icon(
                imageVector = highlight.icon,
                contentDescription = null,
                tint = legacyAccentColor(),
                modifier = Modifier.padding(AppDimens.bookInfoSectionSpacing)
                    .size(AppDimens.panelRowIconSize)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = highlight.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = highlight.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = readRecordSecondaryTextColor()
            )
        }
    }
}