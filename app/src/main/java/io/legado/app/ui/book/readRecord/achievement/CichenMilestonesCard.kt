package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.book.readRecord.ReadRecordUiState

@Immutable
internal data class CichenMilestone(
    val titleRes: Int,
    val icon: ImageVector,
    val current: Long,
    val target: Long,
) {
    val unlocked: Boolean get() = current >= target
    val progress: Float get() = (current.toDouble() / target).toFloat().coerceIn(0f, 1f)
}

/** The pinned source has fifteen goals, then keeps the last unlocked and next five locked. */
internal fun cichenMilestones(state: ReadRecordUiState): List<CichenMilestone> {
    val hours = state.totalReadTime.coerceAtLeast(0L) / 3_600_000L
    val books = state.latestRecords.size.toLong()
    val days = state.activeDays.toLong()
    val streak = state.longestStreak.toLong()
    val all = listOf(
        CichenMilestone(R.string.rr_ach_milestone_first, Icons.Default.AutoAwesome, hours, 1L),
        CichenMilestone(R.string.rr_ach_milestone_10h, Icons.Default.Schedule, hours, 10L),
        CichenMilestone(R.string.rr_ach_milestone_100h, Icons.Default.MilitaryTech, hours, 100L),
        CichenMilestone(R.string.rr_feedback_milestone_500h, Icons.Default.Schedule, hours, 500L),
        CichenMilestone(R.string.rr_feedback_milestone_1000h, Icons.Default.MilitaryTech, hours, 1000L),
        CichenMilestone(R.string.rr_feedback_milestone_3000h, Icons.Default.Schedule, hours, 3000L),
        CichenMilestone(R.string.rr_feedback_milestone_10000h, Icons.Default.MilitaryTech, hours, 10000L),
        CichenMilestone(R.string.rr_ach_milestone_10books, Icons.Default.MenuBook, books, 10L),
        CichenMilestone(R.string.rr_feedback_milestone_100books, Icons.Default.MenuBook, books, 100L),
        CichenMilestone(R.string.rr_feedback_milestone_1000books, Icons.Default.MenuBook, books, 1000L),
        CichenMilestone(R.string.rr_ach_milestone_30days, Icons.Default.CalendarMonth, days, 30L),
        CichenMilestone(R.string.rr_feedback_milestone_100days, Icons.Default.CalendarMonth, days, 100L),
        CichenMilestone(R.string.rr_ach_milestone_7streak, Icons.Default.LocalFireDepartment, streak, 7L),
        CichenMilestone(R.string.rr_feedback_milestone_30streak, Icons.Default.LocalFireDepartment, streak, 30L),
        CichenMilestone(R.string.rr_feedback_milestone_100streak, Icons.Default.LocalFireDepartment, streak, 100L),
    )
    return (all.filter { it.unlocked }.takeLast(1) + all.filterNot { it.unlocked }.take(5))
        .ifEmpty { all.take(6) }
}

@Composable
internal fun CichenMilestonesCard(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState,
) {
    val milestones = cichenMilestones(state)
    CichenSectionCard(
        modifier = modifier,
        title = stringResource(R.string.rr_ach_milestones_title),
        subtitle = stringResource(R.string.rr_ach_milestones_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.sectionRowGap)) {
            milestones.forEach { milestone -> CichenMilestoneRow(milestone = milestone) }
        }
    }
}

@Composable
private fun CichenMilestoneRow(
    modifier: Modifier = Modifier,
    milestone: CichenMilestone,
) {
    val accent = MaterialTheme.colorScheme.primary
    val tint = if (milestone.unlocked) accent else cichenAchievementSecondaryTextColor()
    Row(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = cichenAchievementBadgeColor(accent = tint, subdued = !milestone.unlocked),
            border = BorderStroke(
                AppDimens.dividerThickness,
                cichenAchievementBadgeBorder(accent = tint, subdued = !milestone.unlocked),
            ),
        ) {
            Image(
                imageVector = milestone.icon,
                contentDescription = null,
                colorFilter = ColorFilter.tint(tint),
                modifier = Modifier.padding(CichenAchievementDimens.rowIconPadding)
                    .size(CichenAchievementDimens.heroBadgeIconSize),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.milestoneTextGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.summaryDurationGap),
            ) {
                Text(
                    text = stringResource(milestone.titleRes),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (milestone.unlocked) stringResource(R.string.rr_ach_unlocked)
                    else stringResource(R.string.rr_ach_progress_value, milestone.current, milestone.target),
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                )
            }
            LinearProgressIndicator(
                progress = { milestone.progress },
                modifier = Modifier.fillMaxWidth().height(CichenAchievementDimens.milestoneProgressHeight)
                    .clip(cichenAchievementMilestoneProgressShape()),
                color = if (milestone.unlocked) accent else cichenAchievementSecondaryAccentColor(),
                trackColor = cichenAchievementTrackColor(),
            )
        }
    }
}
