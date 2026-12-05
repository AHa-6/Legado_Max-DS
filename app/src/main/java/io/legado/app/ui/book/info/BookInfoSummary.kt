package io.legado.app.ui.book.info

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.formatReadDuration

/** MD3 的目录标题、最新章节、章节进度三档排版，保留蝶书累计阅读时长。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookInfoSummary(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(
            start = AppDimens.screenPadding, end = AppDimens.screenPadding,
            top = AppDimens.bookInfoSectionSpacing, bottom = AppDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
    ) {
        Text(
            text = stringResource(R.string.toc_s,
                state.durChapterTitle ?: stringResource(R.string.loading)),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(R.string.lasted_show, state.latestChapterTitle ?: ""),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        val progress = when {
            state.durChapterIndex == 0 && state.durChapterPos == 0 -> stringResource(R.string.is_unread)
            state.totalChapterNum > 0 && state.durChapterIndex + 1 == state.totalChapterNum ->
                stringResource(R.string.smart_tag_rule_finished)
            else -> stringResource(R.string.read_chapter_index, state.durChapterIndex + 1)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing),
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
        ) {
            Text(stringResource(R.string.all_chapter_num, state.totalChapterNum),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("|", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(progress, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.showReadRecord && state.readTimeMillis > 0L) {
                Text(stringResource(R.string.book_read_time_label,
                    formatReadDuration(LocalContext.current, state.readTimeMillis)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.tocLoadFailed) {
                Text(stringResource(R.string.error_load_toc),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}