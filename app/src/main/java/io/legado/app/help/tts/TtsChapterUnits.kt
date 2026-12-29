package io.legado.app.help.tts

import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.utils.getPrefBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import splitties.init.appCtx

/**
 * 章节朗读单元的推导。
 *
 * 必须与 [io.legado.app.service.BaseReadAloudService.prepareReadAloudChapter] 同源：
 * 同样的排版配置 → 同样的 `getNeedReadAloud` 切分，否则批量预缓存算出的文本
 * 与播放时实际送进引擎的文本不一致，缓存 key 永远对不上，等于白合成。
 *
 * 这是从 legadoC 的 `TtsChapterUnits` 移植的，逻辑完全一致；
 * 差异只在蝶书没有 `book.pageSplitEnabled()` 扩展，改用与朗读服务相同的
 * `getPrefBoolean(PreferKey.readAloudByPage)`。
 */
object TtsChapterUnits {

    sealed interface Result {
        /** 排版成功。units 为完整朗读单元序列（可能含卷标记等不可朗读行，由调用方过滤）。 */
        /** 朗读单元下标对应的章节原文起点；数量不一致时为空，调用方不得猜坐标。 */
        data class Ok(val units: List<String>, val chapterPositions: List<Int?> = emptyList()) : Result

        /** 正文还没下载/加载。 */
        data object ContentUnavailable : Result

        /** 排版失败或未完成。 */
        data object LayoutFailed : Result
    }

    suspend fun of(book: Book, chapter: BookChapter, scope: CoroutineScope): Result {
        val rawContent = BookHelp.getContent(book, chapter)
        if (rawContent.isNullOrBlank()) {
            return Result.ContentUnavailable
        }
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val displayTitle = chapter.getDisplayTitle(
            contentProcessor.getTitleReplaceRules(),
            book.getUseReplaceRule(),
            replaceBook = book.toReplaceBook()
        )
        val contents = contentProcessor.getContent(
            book,
            chapter,
            rawContent,
            includeTitle = false
        )
        val textChapter = ChapterProvider.getTextChapterAsync(
            scope,
            book,
            chapter,
            displayTitle,
            contents,
            // 章节总数只影响分页与进度百分比，不影响朗读文本的切分结果。
            // 缓存推导用真实总数即可，不必复刻「模拟阅读」的动态解锁数。
            appDb.bookChapterDao.getChapterCount(book.bookUrl)
        )
        textChapter.layoutChannel.receiveAsFlow().collect()
        if (!textChapter.isCompleted || textChapter.pages.isEmpty()) {
            return Result.LayoutFailed
        }
        val readAloudByPage = appCtx.getPrefBoolean(PreferKey.readAloudByPage)
        val units = textChapter.getNeedReadAloud(0, readAloudByPage, 0)
            .split("\n").filter { it.isNotEmpty() }
        val textParagraphs = textChapter.getParagraphs(readAloudByPage)
        val chapterPositions = if (textParagraphs.size == units.size) {
            textParagraphs.map { it.chapterPosition }
        } else emptyList()
        return Result.Ok(units, chapterPositions)
    }
}