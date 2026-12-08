package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
fun LegacyAchievementMilestones(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val milestones = remember(
        state.totalReadTime, state.latestRecords.size, state.activeDays,
        state.longestStreak, context, configuration
    ) { legacyMilestones(context, state) }
    LegacySectionCard(
        modifier = modifier,
        title = stringResource(R.string.rr_ach_milestones_title),
        subtitle = stringResource(R.string.rr_ach_milestones_subtitle)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
            milestones.forEach { milestone -> LegacyMilestoneRow(milestone = milestone) }
        }
    }
}

@Composable
private fun LegacyMilestoneRow(
    modifier: Modifier = Modifier,
    milestone: LegacyMilestone
) {
    val accent = legacyAccentColor()
    val textColor = if (milestone.unlocked) accent else readRecordSecondaryTextColor()
    Row(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = CircleShape, color = legacyTrackColor()) {
            Icon(
                imageVector = milestone.icon,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.padding(AppDimens.bookInfoSectionSpacing)
                    .size(AppDimens.panelRowIconSize)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)
        ) {
            Text(
                text = milestone.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (milestone.unlocked) stringResource(R.string.rr_ach_unlocked) else {
                    stringResource(R.string.rr_ach_progress_value, milestone.current, milestone.target)
                },
                style = MaterialTheme.typography.labelSmall,
                color = textColor
            )
            LinearProgressIndicator(
                progress = { milestone.progress },
                modifier = Modifier.fillMaxWidth().height(AppDimens.shelfProgressThickness),
                color = textColor,
                trackColor = legacyTrackColor()
            )
        }
    }
}