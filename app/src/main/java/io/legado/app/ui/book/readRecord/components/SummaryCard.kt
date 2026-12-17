package io.legado.app.ui.book.readRecord.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.ui.book.readRecord.achievement.CichenAchievementSummary

/** Pinned Cichen summary entry; the secondary page uses the same reference section sequence. */
@Composable
fun SummaryCard(
    modifier: Modifier = Modifier,
    totalReadTime: Long,
    records: List<ReadRecord>,
    coverProvider: suspend (ReadRecord) -> String?,
    onClick: (() -> Unit)? = null,
) {
    CichenAchievementSummary(
        modifier = modifier,
        totalReadTime = totalReadTime,
        records = records,
        coverProvider = coverProvider,
        onClick = onClick,
    )
}
