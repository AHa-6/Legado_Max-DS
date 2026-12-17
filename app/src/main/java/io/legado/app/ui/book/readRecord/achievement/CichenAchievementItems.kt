package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.book.readRecord.components.HeatmapCalendarSection
import io.legado.app.ui.book.readRecord.components.HeatmapMode
import java.time.LocalDate

internal fun LazyListScope.cichenAchievementItems(
    state: ReadRecordUiState,
    onDateSelected: (LocalDate?) -> Unit,
) {
    item(key = "cichen:heatmap", contentType = "section") {
        CichenSectionCard(
            title = stringResource(R.string.rr_ach_heatmap_title),
            subtitle = stringResource(R.string.rr_ach_heatmap_subtitle),
        ) {
            HeatmapCalendarSection(
                dailyReadCounts = state.dailyReadCounts,
                dailyReadTimes = state.dailyReadTimes,
                currentMode = HeatmapMode.TIME,
                selectedDate = state.selectedDate,
                onDateSelected = onDateSelected,
            )
        }
    }
    item(key = "cichen:milestones", contentType = "section") {
        CichenMilestonesCard(state = state)
    }
    item(key = "cichen:highlights", contentType = "section") {
        CichenHighlightsCard(state = state)
    }
    if (state.readTimeRecords.isNotEmpty()) {
        item(key = "cichen:top-books-heading", contentType = "heading") {
            CichenSectionHeader(
                title = stringResource(R.string.rr_ach_top_books_title),
                subtitle = stringResource(R.string.rr_ach_top_books_subtitle),
            )
        }
        items(
            items = state.readTimeRecords.take(5),
            key = { record ->
                // Names and authors may contain delimiters; length prefixes preserve identity.
                "cichen:top-books:${record.deviceId.length}:${record.deviceId}" +
                    "${record.bookName.length}:${record.bookName}${record.bookAuthor.length}:${record.bookAuthor}"
            },
            contentType = { "top-book" },
        ) { record -> CichenTopBookCard(record = record) }
    }
}
