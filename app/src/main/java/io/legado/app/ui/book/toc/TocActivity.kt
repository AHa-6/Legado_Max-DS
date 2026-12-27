@file:Suppress("DEPRECATION")
package io.legado.app.ui.book.toc

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.EventBus
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.isVideo
import io.legado.app.model.ReadBook
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.bookmark.BookmarkDialog
import io.legado.app.ui.book.toc.rule.TxtTocRuleDialog
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.showDialogFragment

/**
 * 目录页。
 *
 * View 版（`TabLayout`/`ViewPager` + `ChapterListFragment`/`BookmarkFragment`）
 * 已换成 Compose：[TocScreen] 负责两个 Tab 的渲染，这里只做数据收集与动作落地。
 *
 * 入口不变：阅读页、详情页、`AndroidManifest` 都仍指向本类，`intent` 参数
 * `bookUrl` 的语义也没变。
 *
 * `TocViewModel` 只保留「会落库的操作」（`reverseToc`、`upBookTocRule`、
 * 书签导出）与 `bookData`，[TocListState] 保存两个入口共用的列表状态。
 */
class TocActivity : BaseComposeActivity(), TxtTocRuleDialog.CallBack {

    private val viewModel by viewModels<TocViewModel>()
    private val waitDialog by lazy { WaitDialog(this) }

    private val lists = TocListState(this)
    private val bookState get() = lists.bookState
    private val chaptersState get() = lists.chaptersState

    private val exportDir = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            when (it.requestCode) {
                1 -> viewModel.saveBookmark(uri)
                2 -> viewModel.saveBookmarkMd(uri)
            }
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        viewModel.bookData.observe(this) { book ->
            lists.showBook(book)
        }
        intent.getStringExtra("bookUrl")?.let {
            viewModel.initBook(it)
        }
    }

    override fun observeLiveBus() {
        observeEvent<Pair<Book, BookChapter>>(EventBus.SAVE_CONTENT) { (book, chapter) ->
            lists.onCacheSaved(book, chapter)
        }
        observeEventSticky<String>(EventBus.TOC_PARTIAL_LOADED) { bookUrl ->
            if (bookUrl == viewModel.bookUrl) {
                lists.tocLoadingState = true
                lists.reloadChapters()
            }
        }
        observeEventSticky<String>(EventBus.TOC_LOAD_COMPLETE) { bookUrl ->
            if (bookUrl == viewModel.bookUrl) {
                lists.tocLoadingState = false
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        TocScreen(state = lists.snapshot(), onAction = ::handleAction)
    }

    private fun handleAction(action: TocScreenAction) {
        when (action) {
            TocScreenAction.Back -> finish()
            is TocScreenAction.QueryChanged -> lists.changeQuery(action.query)
            is TocScreenAction.OpenChapter -> openChapter(action.chapter)

            is TocScreenAction.OpenBookmark -> {
                setResult(
                    RESULT_OK,
                    Intent().apply {
                        putExtra("index", action.bookmark.chapterIndex)
                        putExtra("chapterPos", action.bookmark.chapterPos)
                    },
                )
                finish()
            }

            is TocScreenAction.EditBookmark -> {
                showDialogFragment(BookmarkDialog(action.bookmark, action.position))
            }

            is TocScreenAction.Menu -> handleMenu(action.action)
        }
    }

    /**
     * 章节跳转。
     *
     * 视频书（`book.isVideo`）需要额外算出「第几卷 / 卷内第几章」，
     * 阅读页的多集播放靠这两个值定位。这套算法照搬旧
     * `ChapterListFragment.openChapter`——它是踩过坑的（卷为空时回退到 chapter.index）。
     */
    private fun openChapter(chapter: BookChapter) {
        if (bookState?.isVideo == true) {
            val volumes = chaptersState.filter { it.isVolume }
            var chapterInVolumeIndex = 0
            var durVolumeIndex = 0
            val chapterPosition = chaptersState.indexOfFirst { it.index == chapter.index }
            if (volumes.isNotEmpty() && chapterPosition >= 0) {
                volumes.forEachIndexed { index, volume ->
                    val volumePosition =
                        chaptersState.indexOfFirst { it.isVolume && it.index == volume.index }
                    if (volumePosition < 0 || volumePosition > chapterPosition) {
                        return@forEachIndexed
                    }
                    val nextVolumePosition = volumes.getOrNull(index + 1)
                        ?.let { next ->
                            chaptersState.indexOfFirst {
                                it.isVolume && it.index == next.index
                            }
                        }
                        ?.takeIf { it > volumePosition }
                        ?: chaptersState.size
                    if (chapterPosition < nextVolumePosition) {
                        durVolumeIndex = index
                        chapterInVolumeIndex = chaptersState
                            .subList(volumePosition + 1, chapterPosition + 1)
                            .count { !it.isVolume } - 1
                        if (chapterInVolumeIndex < 0) chapterInVolumeIndex = 0
                        return@forEachIndexed
                    }
                }
            } else {
                chapterInVolumeIndex = chapter.index
            }
            setResult(
                RESULT_OK,
                Intent()
                    .putExtra("index", chapter.index)
                    .putExtra("chapterChanged", chapter.index != (bookState?.durChapterIndex ?: 0))
                    .putExtra("durVolumeIndex", durVolumeIndex)
                    .putExtra("chapterInVolumeIndex", chapterInVolumeIndex),
            )
            finish()
            return
        }
        setResult(
            RESULT_OK,
            Intent()
                .putExtra("index", chapter.index)
                .putExtra("chapterChanged", chapter.index != (bookState?.durChapterIndex ?: 0)),
        )
        finish()
    }

    private fun handleMenu(action: TocMenuAction) {
        when (action) {
            TocMenuAction.TocRegex -> showDialogFragment(
                TxtTocRuleDialog(bookState?.tocUrl),
            )

            TocMenuAction.SplitLongChapter -> {
                val book = bookState ?: return
                val next = !(book.getSplitLongChapter() == true)
                book.setSplitLongChapter(next)
                lists.configVersion++
                upBookAndToc(book)
            }

            TocMenuAction.ReverseToc -> viewModel.reverseToc {
                lists.configVersion++
                // 目录反转后章节序号全部重排，阅读页必须同步到新的当前章
                setResult(
                    RESULT_OK,
                    Intent().apply {
                        putExtra("index", it.durChapterIndex)
                        putExtra("chapterPos", 0)
                    },
                )
            }

            TocMenuAction.ExportBookmark -> exportDir.launch { requestCode = 1 }

            TocMenuAction.ExportMarkdown -> exportDir.launch { requestCode = 2 }

            TocMenuAction.Log -> showDialogFragment<AppLogDialog>()
            else -> lists.handleDisplayMenu(action)
        }
    }

    override fun onTocRegexDialogResult(tocRegex: String) {
        bookState?.let { book ->
            book.tocUrl = tocRegex
            upBookAndToc(book)
        }
    }

    private fun upBookAndToc(book: Book) {
        waitDialog.show()
        viewModel.upBookTocRule(book) {
            waitDialog.dismiss()
            if (ReadBook.book == book) {
                if (it == null) {
                    ReadBook.upMsg(null)
                } else {
                    ReadBook.upMsg("LoadTocError:${it.localizedMessage}")
                }
            }
        }
    }
}