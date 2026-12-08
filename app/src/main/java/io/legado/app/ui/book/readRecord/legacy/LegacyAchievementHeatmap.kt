package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.book.readRecord.components.HeatmapCalendarSection
import io.legado.app.ui.book.readRecord.components.HeatmapMode

@Composable
internal fun LegacyAchievementHeatmap(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState,
    onDateSelected: (java.time.LocalDate?) -> Unit,
) {
    LegacySectionCard(
        modifier = modifier,
        title = stringResource(R.string.rr_ach_heatmap_title),
        subtitle = stringResource(R.string.rr_ach_heatmap_subtitle),
    ) {
        Column {
            HeatmapCalendarSection(
                dailyReadCounts = state.dailyReadCounts,
                dailyReadTimes = state.dailyReadTimes,
                currentMode = HeatmapMode.TIME,
                selectedDate = state.selectedDate,
                onDateSelected = onDateSelected,
            )
        }
    }
}