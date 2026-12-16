package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.book.readRecord.readRecordCardBorder
import io.legado.app.ui.book.readRecord.readRecordSummaryCardContainerColor

@Immutable
internal data class CichenMetricValue(val label: String, val value: String, val icon: ImageVector)

/** Four metrics in the same two-by-two inset grid as the pinned source. */
@Composable
internal fun CichenAchievementMetricGrid(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState,
) {
    val context = LocalContext.current
    val metrics = listOf(
        CichenMetricValue(stringResource(R.string.rr_feedback_metric_total), formatCichenHeroDuration(context, state.totalReadTime), Icons.Default.Schedule),
        CichenMetricValue(stringResource(R.string.rr_feedback_metric_books), stringResource(R.string.rr_feedback_books, state.latestRecords.size), Icons.Default.MenuBook),
        CichenMetricValue(stringResource(R.string.rr_feedback_metric_active), stringResource(R.string.rr_feedback_days, state.activeDays), Icons.Default.CalendarMonth),
        CichenMetricValue(stringResource(R.string.rr_feedback_metric_streak), stringResource(R.string.rr_feedback_days, state.longestStreak), Icons.Default.LocalFireDepartment),
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cichenAchievementPanelShape(),
        color = cichenAchievementCardColor(),
        border = cichenAchievementCardBorder(),
    ) {
        Column(
            modifier = Modifier.padding(CichenAchievementDimens.sectionPadding),
            verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricGap),
        ) {
            metrics.chunked(2).forEach { rowMetrics ->
                Row(horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricGap)) {
                    rowMetrics.forEach { metric ->
                        CichenCompactMetric(modifier = Modifier.weight(1f), metric = metric)
                    }
                }
            }
        }
    }
}

@Composable
private fun CichenCompactMetric(
    modifier: Modifier = Modifier,
    metric: CichenMetricValue,
) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricIconGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = cichenAchievementMetricIconShape(), color = cichenAchievementBadgeColor()) {
            Image(
                imageVector = metric.icon,
                contentDescription = null,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                modifier = Modifier.padding(CichenAchievementDimens.metricIconPadding)
                    .size(CichenAchievementDimens.metricIconSize),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(metric.label, style = MaterialTheme.typography.labelSmall, color = cichenAchievementSecondaryTextColor())
            Text(metric.value, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
        }
    }
}
