package io.legado.app.ui.book.readRecord.legacy

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.ui.graphics.vector.ImageVector
import io.legado.app.R
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.utils.formatReadDuration
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal data class LegacyMetric(val label: String, val value: String, val icon: ImageVector)

internal data class LegacyMilestone(
    val title: String,
    val icon: ImageVector,
    val current: Int,
    val target: Int
) {
    val unlocked: Boolean get() = current >= target
    val progress: Float get() = (current.toFloat() / target).coerceIn(0f, 1f)
}

internal data class LegacyHighlight(val title: String, val subtitle: String, val icon: ImageVector)

/** Preserve the original six thresholds; streaks are supplied by the host state. */
internal fun legacyMilestones(context: Context, state: ReadRecordUiState): List<LegacyMilestone> {
    val hours = (state.totalReadTime / 3_600_000L).toInt()
    return listOf(
        LegacyMilestone(
            context.getString(R.string.rr_ach_milestone_first), Icons.Default.AutoAwesome,
            current = hours, target = 1
        ),
        LegacyMilestone(
            context.getString(R.string.rr_ach_milestone_10h), Icons.Default.Schedule,
            current = hours, target = 10
        ),
        LegacyMilestone(
            context.getString(R.string.rr_ach_milestone_100h), Icons.Default.MilitaryTech,
            current = hours, target = 100
        ),
        LegacyMilestone(
            context.getString(R.string.rr_ach_milestone_10books), Icons.Default.MenuBook,
            current = state.latestRecords.size, target = 10
        ),
        LegacyMilestone(
            context.getString(R.string.rr_ach_milestone_30days), Icons.Default.CalendarMonth,
            current = state.activeDays, target = 30
        ),
        LegacyMilestone(
            context.getString(R.string.rr_ach_milestone_7streak), Icons.Default.LocalFireDepartment,
            current = state.longestStreak, target = 7
        )
    )
}

internal fun legacyHighlights(context: Context, state: ReadRecordUiState): List<LegacyHighlight> {
    val bestReadDay = state.dailyReadTimes.maxByOrNull { it.value }
    val bestBook = state.readTimeRecords.firstOrNull()
    val latestBook = state.latestRecords.firstOrNull()
    val formatter = DateTimeFormatter.ofPattern(context.getString(R.string.rr_ach_date_pattern))
    return listOfNotNull(
        bestReadDay?.let {
            LegacyHighlight(
                title = context.getString(R.string.rr_ach_highlight_best_day),
                subtitle = context.getString(
                    R.string.rr_ach_highlight_best_day_sub,
                    it.key.format(formatter), formatReadDuration(context, it.value)
                ),
                icon = Icons.Default.TrendingUp
            )
        },
        bestBook?.let {
            LegacyHighlight(
                title = context.getString(R.string.rr_ach_top_books_title),
                subtitle = context.getString(
                    R.string.rr_ach_highlight_top_book_sub,
                    it.bookName, formatReadDuration(context, it.readTime)
                ),
                icon = Icons.Default.MenuBook
            )
        },
        latestBook?.let {
            LegacyHighlight(
                title = context.getString(R.string.rr_ach_highlight_latest_book),
                subtitle = context.getString(R.string.rr_ach_highlight_book_format, it.bookName),
                icon = Icons.Default.Timeline
            )
        },
        LegacyHighlight(
            title = context.getString(R.string.rr_ach_highlight_streak),
            subtitle = context.getString(R.string.rr_ach_highlight_streak_sub, state.longestStreak),
            icon = Icons.Default.LocalFireDepartment
        )
    )
}

/** Length prefixes avoid collisions when names/authors themselves contain separators. */
internal fun legacyBookKey(record: ReadRecord): String = with(record) {
    "legacy:top-book:${deviceId.length}:$deviceId${bookName.length}:$bookName${bookAuthor.length}:$bookAuthor"
}

/** SummaryCard's hours/minutes/seconds format: hours never roll over into days. */
internal fun legacyOverviewDuration(context: Context, durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> {
            val hour = context.getString(if (hours == 1L) R.string.rr_hour else R.string.rr_hours)
            if (minutes > 0) {
                val minute = context.getString(if (minutes == 1L) R.string.rr_minute else R.string.rr_minutes)
                "$hours$hour$minutes$minute"
            } else "$hours$hour"
        }
        minutes > 0 -> {
            val minute = context.getString(if (minutes == 1L) R.string.rr_minute else R.string.rr_minutes)
            "$minutes$minute"
        }
        else -> {
            val second = context.getString(if (seconds == 1L) R.string.rr_second else R.string.rr_seconds)
            "$seconds$second"
        }
    }
}

internal fun legacyMonthDates(month: java.time.YearMonth): List<LocalDate> =
    (1..month.lengthOfMonth()).map(month::atDay)
