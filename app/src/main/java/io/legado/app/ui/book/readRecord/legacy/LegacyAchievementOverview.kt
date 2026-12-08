package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.theme.AppDimens

/** Read-only union of the original SummaryCard and MetricGrid, with no repeated metrics. */
@Composable
fun LegacyAchievementOverview(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState
) {
    val context = LocalContext.current
    val metrics = listOf(
        LegacyMetric(
            stringResource(R.string.rr_active_days),
            stringResource(
                if (state.activeDays == 1) R.string.rr_active_days_value_single else R.string.rr_active_days_value,
                state.activeDays
            ), Icons.Default.CalendarMonth
        ),
        LegacyMetric(
            stringResource(R.string.rr_books_read),
            stringResource(
                if (state.latestRecords.size == 1) R.string.rr_book_count_value_single else R.string.rr_book_count_value,
                state.latestRecords.size
            ), Icons.Default.MenuBook
        ),
        LegacyMetric(
            stringResource(R.string.rr_current_streak),
            stringResource(
                if (state.currentStreak == 1) R.string.rr_streak_value_single else R.string.rr_streak_value,
                state.currentStreak
            ), Icons.Default.LocalFireDepartment
        ),
        LegacyMetric(
            stringResource(R.string.rr_longest_streak),
            stringResource(
                if (state.longestStreak == 1) R.string.rr_streak_value_single else R.string.rr_streak_value,
                state.longestStreak
            ), Icons.Default.Timeline
        ),
        LegacyMetric(
            stringResource(R.string.rr_today_read_time),
            legacyOverviewDuration(context, state.todayReadTime), Icons.Default.Schedule
        ),
        LegacyMetric(
            stringResource(R.string.rr_month_read_time),
            legacyOverviewDuration(context, state.monthReadTime), Icons.Default.CalendarMonth
        ),
        LegacyMetric(
            stringResource(R.string.rr_ach_legacy_today_books),
            stringResource(
                if (state.todayBookCount == 1) R.string.rr_book_count_value_single else R.string.rr_book_count_value,
                state.todayBookCount
            ), Icons.Default.MenuBook
        )
    )
    LegacySectionCard(
        modifier = modifier,
        title = stringResource(R.string.rr_total_read_achievement)
    ) {
        LegacyStat(
            label = stringResource(R.string.rr_total_read_time_label),
            value = legacyOverviewDuration(context, state.totalReadTime),
            valueStyle = MaterialTheme.typography.headlineMedium
        )
        HorizontalDivider(color = legacyTrackColor())
        LegacyMetricGrid(metrics = metrics)
    }
}

@Composable
internal fun LegacyMetricGrid(
    modifier: Modifier = Modifier,
    metrics: List<LegacyMetric>
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)
    ) {
        metrics.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)
            ) {
                row.forEach { metric ->
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = metric.icon,
                            contentDescription = null,
                            tint = legacyAccentColor(),
                            modifier = Modifier.size(AppDimens.panelRowIconSize)
                        )
                        LegacyStat(
                            modifier = Modifier.weight(1f),
                            label = metric.label,
                            value = metric.value
                        )
                    }
                }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}
