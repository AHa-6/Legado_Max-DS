package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.legado.app.ui.book.readRecord.ReadRecordUiState
import io.legado.app.ui.widget.components.navigationBarBottomInset
import java.time.LocalDate

/** The reference's section sequence has one scroll owner and no legacy overview appended. */
@Composable
internal fun CichenAchievementContent(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState,
    onDateSelected: (LocalDate?) -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = CichenAchievementDimens.summaryContentPadding,
            end = CichenAchievementDimens.summaryContentPadding,
            top = CichenAchievementDimens.summaryContentPadding,
            bottom = CichenAchievementDimens.summaryContentPadding + navigationBarBottomInset,
        ),
        verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.sectionGap),
    ) {
        item(key = "cichen:hero", contentType = "hero") {
            CichenAchievementHero(
                totalReadTime = state.totalReadTime,
                bookCount = state.latestRecords.size,
                currentStreak = state.currentStreak,
            )
        }
        item(key = "cichen:metrics", contentType = "metrics") {
            CichenAchievementMetricGrid(state = state)
        }
        cichenAchievementItems(state = state, onDateSelected = onDateSelected)
    }
}
