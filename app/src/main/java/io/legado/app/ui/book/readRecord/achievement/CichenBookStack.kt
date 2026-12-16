package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reference geometry; AppBookCover supplies bounded Glide Drawable loading and cleanup. */
@Composable
internal fun CichenBookStack(
    modifier: Modifier = Modifier,
    records: List<ReadRecord>,
    coverProvider: suspend (ReadRecord) -> String?,
) {
    val stackWidth = CichenAchievementDimens.summaryCoverWidth +
        CichenAchievementDimens.summaryCoverOffset * (records.size - 1).coerceAtLeast(0)
    Box(
        modifier = modifier
            .width(stackWidth)
            .height(CichenAchievementDimens.summaryCoverHeight)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.CenterStart,
    ) {
        records.forEachIndexed { index, record ->
            CichenCoverSlot(
                record = record,
                coverProvider = coverProvider,
                modifier = Modifier
                    .padding(start = CichenAchievementDimens.summaryCoverOffset * index)
                    .zIndex(index.toFloat())
                    .rotate(if (index % 2 == 0) 3f else -3f),
            )
        }
    }
}

@Composable
private fun CichenCoverSlot(
    modifier: Modifier = Modifier,
    record: ReadRecord,
    coverProvider: suspend (ReadRecord) -> String?,
) {
    var coverPath by remember(record.deviceId, record.bookName, record.bookAuthor) {
        mutableStateOf<String?>(null)
    }
    val currentProvider by rememberUpdatedState(coverProvider)
    LaunchedEffect(record.deviceId, record.bookName, record.bookAuthor, record.lastRead) {
        try {
            coverPath = withContext(Dispatchers.IO) { currentProvider(record) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Missing metadata uses AppBookCover's existing default-cover pipeline.
            coverPath = null
        }
    }
    val shape = RoundedCornerShape(AppDimens.bookCoverCornerRadius)
    Box(
        modifier = modifier
            .width(CichenAchievementDimens.summaryCoverWidth)
            .height(CichenAchievementDimens.summaryCoverHeight)
            .shadow(
                if (AppConfig.isEInkMode) CichenAchievementDimens.noElevation
                else CichenAchievementDimens.summaryStackShadowElevation,
                shape,
            )
            .clip(shape)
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
