package io.legado.app.ui.book.info

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.core.os.ConfigurationCompat
import io.legado.app.R
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailSectionKey
import io.legado.app.help.config.visibleKeys
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.isSectionVisible
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.formatReadDuration
import java.util.Locale

/** MD3 的目录标题、最新章节、章节进度三档排版，保留蝶书累计阅读时长。 */
@Composable
fun BookInfoSummary(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    template: DetailPageTemplate,
    onReadRecordClick: () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(
            start = template.horizontalPadding?.dp ?: AppDimens.screenPadding,
            end = template.horizontalPadding?.dp ?: AppDimens.screenPadding,
            top = AppDimens.bookInfoSectionSpacing, bottom = AppDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
    ) {
        val visible = template.visibleKeys()
        visible.forEach { section ->
            when (section) {
                DetailSectionKey.TOC -> Text(
                    text = stringResource(R.string.toc_s,
                        state.durChapterTitle ?: stringResource(R.string.loading)),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = template.infoFontSize.sp,
                        lineHeight = (template.infoFontSize + 8).coerceAtLeast(16).sp,
                    ),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                DetailSectionKey.LASTED -> Text(
                    text = stringResource(R.string.lasted_show, state.latestChapterTitle ?: ""),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = (template.infoFontSize - 2).coerceAtLeast(11).sp,
                        lineHeight = (template.infoFontSize + 4).coerceAtLeast(16).sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                DetailSectionKey.PROGRESS -> ProgressRow(state, template, onReadRecordClick)
                else -> Unit
            }
        }
        // 时长链接与加载错误不依赖章数开关，关闭进度后单独保留。
        if (DetailSectionKey.PROGRESS !in visible) ProgressRow(state, template, onReadRecordClick)
    }
}

@Composable
private fun ProgressRow(
    state: BookInfoUiState,
    template: DetailPageTemplate,
    onReadRecordClick: () -> Unit,
) {
    val isChinese = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]?.language ==
        Locale.CHINESE.language
    val readChapter = if (isChinese) {
        // 共用 read_chapter_index 仍被其他页面使用；详情页只复用已有词条，不改其全局句式。
        stringResource(R.string.rr_cichen_read_prefix).trim() + " " +
            (state.durChapterIndex + 1) + " " + stringResource(R.string.chapter)
    } else {
        stringResource(R.string.read_chapter_index, state.durChapterIndex + 1)
    }
    val progress = when {
        state.durChapterIndex == 0 && state.durChapterPos == 0 -> stringResource(R.string.is_unread)
        state.totalChapterNum > 0 && state.durChapterIndex + 1 == state.totalChapterNum ->
            stringResource(R.string.smart_tag_rule_finished)
        else -> readChapter
    }
    val total = stringResource(R.string.all_chapter_num, state.totalChapterNum)
    val readTime = if (template.isSectionVisible(DetailSectionKey.READ_RECORD) &&
        state.showReadRecord && state.readTimeMillis > 0L
    ) {
        stringResource(R.string.book_read_time_label,
            formatReadDuration(LocalContext.current, state.readTimeMillis))
    } else null
    val failure = if (state.tocLoadFailed) stringResource(R.string.error_load_toc) else null
    val scheme = MaterialTheme.colorScheme
    // 同一 Text 内合成，换行和字体放大时也不会把独立分隔符挤落、丢失或重排。
    val metadata = buildAnnotatedString {
        if (template.isSectionVisible(DetailSectionKey.PROGRESS)) {
            withStyle(SpanStyle(color = scheme.primary, fontWeight = FontWeight.Bold)) {
                append(total)
            }
            append(" | ")
            append(progress)
        }
        if (readTime != null) {
            if (length > 0) append(" · ")
            withLink(
                LinkAnnotation.Clickable(
                    tag = "book_read_time",
                    styles = TextLinkStyles(
                        style = SpanStyle(color = scheme.primary),
                        pressedStyle = SpanStyle(background = scheme.secondaryContainer),
                    ),
                ) { onReadRecordClick() }
            ) {
                append(readTime)
            }
        }
        if (failure != null) {
            if (length > 0) append(" · ")
            withStyle(SpanStyle(color = scheme.error)) { append(failure) }
        }
    }
    if (metadata.isEmpty()) return
    Text(
        text = metadata,
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.labelMedium.copy(
            fontSize = (template.infoFontSize - 4).coerceAtLeast(11).sp,
            lineHeight = template.infoFontSize.coerceAtLeast(16).sp,
        ),
        color = scheme.secondary,
    )
}
