package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import java.time.LocalDate

/**
 * Append after the host's achievement hero in its existing LazyColumn.
 *
 * [state] must be the host's global achievementState: its latestRecords and
 * readTimeRecords contain all books, independent of record search/date filters.
 * selectedDate is selection only; choosing a heatmap date must not narrow totals.
 * The host owns collection, loading, outer padding and item spacing.
 */
fun LazyListScope.legacyAchievementItems(
    state: ReadRecordUiState,
    onDateSelected: (LocalDate?) -> Unit
) {
    item(key = "legacy:overview", contentType = "legacy:overview") {
        LegacyAchievementOverview(state = state)
    }
    item(key = "legacy:heatmap", contentType = "legacy:heatmap") {
        LegacyAchievementHeatmap(state = state, onDateSelected = onDateSelected)
    }
    item(key = "legacy:milestones", contentType = "legacy:section") {
        LegacyAchievementMilestones(state = state)
    }
    item(key = "legacy:highlights", contentType = "legacy:section") {
        LegacyAchievementHighlights(state = state)
    }
    if (state.readTimeRecords.isNotEmpty()) {
        item(key = "legacy:top-books-heading", contentType = "legacy:heading") {
            LegacySectionHeader(
                title = stringResource(R.string.rr_ach_top_books_title),
                subtitle = stringResource(R.string.rr_ach_top_books_subtitle)
            )
        }
        items(
            items = state.readTimeRecords.take(5),
            key = { legacyBookKey(it) },
            contentType = { "legacy:top-book" }
        ) { record ->
            LegacyAchievementTopBook(record = record)
        }
    }
}
