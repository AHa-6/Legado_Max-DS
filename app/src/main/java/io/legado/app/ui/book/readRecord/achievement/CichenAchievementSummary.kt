package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.mergeDescendants
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.shape.RoundedCornerShape
import io.legado.app.R
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CichenAchievementSummary(
    modifier: Modifier = Modifier,
    totalReadTime: Long,
    records: List<ReadRecord>,
    coverProvider: suspend (ReadRecord) -> String?,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    val recentRecords = remember(records) {
        records.sortedByDescending { it.lastRead }.take(3)
    }
    val duration = remember(context, totalReadTime) {
        formatCichenDuration(context, totalReadTime)
    }
    val cardModifier = modifier
        .fillMaxWidth()
        .padding(
            horizontal = CichenAchievementDimens.summaryContentPadding,
            vertical = CichenAchievementDimens.summaryVerticalPadding,
        )
        .minimumInteractiveComponentSize()
        .semantics(mergeDescendants = true) { role = Role.Button }
        .clickableIf(onClick)

    Surface(
        modifier = cardModifier,
        shape = cichenAchievementPanelShape(),
        color = cichenAchievementCardColor(),
        border = cichenAchievementCardBorder(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CichenAchievementDimens.summaryContentPadding),
        ) {
            val compact = maxWidth < CichenAchievementDimens.narrowBreakpoint || fontScale >= 1.3f
            if (compact) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.heroTitleGap),
                ) {
                    CichenSummaryText(totalReadTime, records.size, duration)
                    if (recentRecords.isNotEmpty()) {
                        CichenBookStack(recentRecords, coverProvider, Modifier.align(Alignment.End))
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CichenSummaryText(
                        totalReadTime = totalReadTime,
                        bookCount = records.size,
                        duration = duration,
                        modifier = Modifier.weight(1f).padding(end = CichenAchievementDimens.heroTitleGap),
                    )
                    if (recentRecords.isNotEmpty()) {
                        CichenBookStack(recentRecords, coverProvider)
                    }
                }
            }
        }
    }
}

@Composable
private fun CichenSummaryText(
    totalReadTime: Long,
    bookCount: Int,
    duration: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.wrapContentHeight()) {
        androidx.compose.material3.Text(
            text = stringResource(R.string.rr_total_read_achievement),
            style = MaterialTheme.typography.labelSmall,
            color = cichenAchievementSecondaryTextColor(),
        )
        Spacer(Modifier.height(CichenAchievementDimens.heroTitleGap))
        androidx.compose.material3.Text(
            text = stringResource(R.string.rr_cichen_summary_read, bookCount),
            style = MaterialTheme.typography.headlineSmall,
            color = cichenAchievementAccentColor(),
        )
        androidx.compose.material3.Text(
            text = stringResource(R.string.rr_cichen_summary_duration, duration),
            style = MaterialTheme.typography.bodyMedium,
            color = cichenAchievementSecondaryTextColor(),
        )
    }
}

@Composable
private fun CichenBookStack(
    records: List<ReadRecord>,
    coverProvider: suspend (ReadRecord) -> String?,
    modifier: Modifier = Modifier,
) {
    val stackWidth = CichenAchievementDimens.summaryCoverWidth +
        CichenAchievementDimens.summaryCoverOffset * (records.size - 1).coerceAtLeast(0)
    Box(
        modifier = modifier
            .width(stackWidth)
            .height(CichenAchievementDimens.summaryCoverHeight)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.CenterStart,
    ) {
        records.forEachIndexed { index, record ->
            CichenCoverSlot(
                record = record,
                coverProvider = coverProvider,
                modifier = Modifier
                    .padding(start = CichenAchievementDimens.summaryCoverOffset * index)
                    .rotate(if (index % 2 == 0) 3f else -3f)
                    .shadow(CichenAchievementDimens.summaryStackShadowElevation, RoundedCornerShape(4.dp))
                    .zIndex(index.toFloat()),
            )
        }
    }
}

@Composable
private fun CichenCoverSlot(
    record: ReadRecord,
    coverProvider: suspend (ReadRecord) -> String?,
    modifier: Modifier = Modifier,
) {
    var coverPath by remember(record.deviceId, record.bookName, record.bookAuthor) {
        mutableStateOf<String?>(null)
    }
    val currentProvider by rememberUpdatedState(coverProvider)
    LaunchedEffect(record.deviceId, record.bookName, record.bookAuthor) {
        try {
            coverPath = withContext(Dispatchers.IO) { currentProvider(record) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            coverPath = null
        }
    }
    Box(
        modifier = modifier
            .width(CichenAchievementDimens.summaryCoverWidth)
            .height(CichenAchievementDimens.summaryCoverHeight)
            .clip(RoundedCornerShape(4.dp))
            .background(cichenAchievementBookStackColor()),
    ) {
        AppBookCover(
            modifier = Modifier.fillMaxSize(),
            name = record.bookName,
            author = record.bookAuthor,
            coverPath = coverPath,
            galleryIdentity = "read-record:${record.deviceId}:${record.bookName}:${record.bookAuthor}",
            contentDescription = null,
            cornerRadius = AppDimens.bookCoverCornerRadius,
        )
    }
}

private fun Modifier.clickableIf(onClick: (() -> Unit)?): Modifier =
    if (onClick == null) this else androidx.compose.foundation.clickable { onClick() }
