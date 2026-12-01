@file:Suppress("DEPRECATION")
package io.legado.app.ui.book.toc

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.bookmark.BookmarkDialog
import io.legado.app.ui.book.toc.rule.TxtTocRuleDialog
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.showDialogFragment
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
 * 书签导出）与 `bookData`，这里用 `mutableStateOf` 保存 Compose 需要的快照。
 */
class TocActivity : BaseComposeActivity(), TxtTocRuleDialog.CallBack {

    private val viewModel by viewModels<TocViewModel>()
    private val waitDialog by lazy { WaitDialog(this) }

    // ---- Compose 侧状态 ----
    private var bookState by mutableStateOf<Book?>(null)
    private var chaptersState by mutableStateOf<List<BookChapter>>(emptyList())
    private var bookmarksState by mutableStateOf<List<Bookmark>>(emptyList())
    private var cachedFilesState by mutableStateOf<Set<String>>(emptySet())
    private var queryState by mutableStateOf("")
    private var tocLoadingState by mutableStateOf(false)
    /** 配置项变更计数：菜单改完 AppConfig 后自增，驱动 Compose 重新读取配置值 */
    private var configVersion by mutableIntStateOf(0)

    // 书签搜索范围三开关。旧实现在 `TocViewModel` 里，只是内存态、不落盘，
    // 退出目录页就回默认全选。这里同样不持久化，保持行为一致。
    private var bookmarkSearchChapterName by mutableStateOf(true)
    private var bookmarkSearchBookText by mutableStateOf(true)
    private var bookmarkSearchContent by mutableStateOf(true)

    private var chapterJob: Job? = null
    private var bookmarkJob: Job? = null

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
            bookState = book
            reloadChapters()
            reloadBookmarks()
        }
        intent.getStringExtra("bookUrl")?.let {
            viewModel.initBook(it)
        }
    }

    override fun observeLiveBus() {
        observeEvent<Pair<Book, BookChapter>>(EventBus.SAVE_CONTENT) { (book, chapter) ->
            // 新章节缓存完成：只把它加进集合，不重新扫盘。
            // 旧实现也是 add 单个文件名 + notifyChapterChanged，扫盘只在全量刷新时做。
            if (book.bookUrl == bookState?.bookUrl) {
                cachedFilesState = cachedFilesState + chapter.getFileName()
            }
        }
        observeEventSticky<String>(EventBus.TOC_PARTIAL_LOADED) { bookUrl ->
            if (bookUrl == viewModel.bookUrl) {
                tocLoadingState = true
                reloadChapters()
            }
        }
        observeEventSticky<String>(EventBus.TOC_LOAD_COMPLETE) { bookUrl ->
            if (bookUrl == viewModel.bookUrl) {
                tocLoadingState = false
            }
        }
    }

    /**
     * 读取章节列表。
     *
     * 渐进加载（`AppConfig.isTocPartialLoad` + 网络书 + 非模拟阅读）时 `end` 给
     * `Int.MAX_VALUE`：目录还在陆续入库，上限取实际总数会把后到的章节截掉。
     * 这个判断照搬旧 `ChapterListFragment.upChapterList`，两版行为一致。
     */
    private fun reloadChapters() {
        val book = bookState ?: return
        val key = queryState
        chapterJob?.cancel()
        chapterJob = lifecycleScope.launch {
            val list = withContext(IO) {
                val partial = AppConfig.isTocPartialLoad &&
                    !book.isLocal &&
                    !book.readSimulating()
                val end = if (partial) Int.MAX_VALUE else book.simulatedTotalChapterNum() - 1
                if (key.isBlank()) {
                    appDb.bookChapterDao.getChapterList(book.bookUrl, 0, end)
                } else {
                    appDb.bookChapterDao.search(book.bookUrl, key, 0, end)
                }
            }
            chaptersState = list
            // 全量刷新时重扫缓存文件，保证云端/勾选图标与磁盘实际一致；
            // 搜索时列表只是原表子集，扫盘没有意义
            if (key.isBlank()) {
                cachedFilesState = withContext(IO) {
                    runCatching { BookHelp.getChapterFiles(book).toSet() }.getOrDefault(emptySet())
                }
            }
        }
    }

    /**
     * 读取书签。
     *
     * 搜索走 `flowSearch*` 系列：三个范围开关（章节名 / 原文 / 备注）在 DAO 层组合，
     * 全关时退回 `flowByBook` 而不是返回空列表——这与旧 `BookmarkFragment` 一致，
     * 否则用户把三个勾全取消会看到「一本书没有任何书签」。
     */
    private fun reloadBookmarks() {
        val book = bookState ?: return
        val key = queryState
        bookmarkJob?.cancel()
        val flow = if (key.isBlank()) {
            appDb.bookmarkDao.flowByBook(book.name, book.author)
        } else {
            when {
                bookmarkSearchChapterName && bookmarkSearchBookText && bookmarkSearchContent ->
                    appDb.bookmarkDao.flowSearch(book.name, book.author, key)

                bookmarkSearchChapterName ->
                    appDb.bookmarkDao.flowSearchChapter(book.name, book.author, key)

                bookmarkSearchBookText ->
                    appDb.bookmarkDao.flowSearchBookText(book.name, book.author, key)

                bookmarkSearchContent ->
                    appDb.bookmarkDao.flowSearchContent(book.name, book.author, key)

                else -> appDb.bookmarkDao.flowByBook(book.name, book.author)
            }
        }
        bookmarkJob = lifecycleScope.launch {
            flow.catch {
                AppLog.put("目录界面获取书签数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).collect {
                bookmarksState = it
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        // 读一次 configVersion，让菜单改完配置后能触发重组重新取值
        val version = configVersion
        val state = TocScreenState(
            book = bookState,
            chapters = chaptersState,
            bookmarks = bookmarksState,
            cachedFileNames = cachedFilesState,
            query = queryState,
            durChapterIndex = bookState?.durChapterIndex ?: 0,
            tocLoading = tocLoadingState,
            isLocalBook = bookState?.isLocal == true,
            splitLongChapter = remember(version) {
                bookState?.getSplitLongChapter() == true
            },
            useReplace = remember(version) { AppConfig.tocUiUseReplace },
            loadWordCount = remember(version) { AppConfig.tocCountWords },
            collapseVolumeName = remember(version) { AppConfig.tocCollapseVolumeName },
            showFullChapterName = remember(version) { AppConfig.tocShowFullChapterName },
            bookmarkSearchChapterName = bookmarkSearchChapterName,
            bookmarkSearchBookText = bookmarkSearchBookText,
            bookmarkSearchContent = bookmarkSearchContent,
        )
        TocScreen(state = state, onAction = ::handleAction)
    }

    private fun handleAction(action: TocScreenAction) {
        when (action) {
            TocScreenAction.Back -> finish()

            is TocScreenAction.QueryChanged -> {
                if (queryState == action.query) return
                queryState = action.query
                reloadChapters()
                reloadBookmarks()
            }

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
                configVersion++
                upBookAndToc(book)
            }

            TocMenuAction.ReverseToc -> viewModel.reverseToc {
                configVersion++
                // 目录反转后章节序号全部重排，阅读页必须同步到新的当前章
                setResult(
                    RESULT_OK,
                    Intent().apply {
                        putExtra("index", it.durChapterIndex)
                        putExtra("chapterPos", 0)
                    },
                )
            }

            TocMenuAction.UseReplace -> {
                AppConfig.tocUiUseReplace = !AppConfig.tocUiUseReplace
                // displayTitle 由 TocScreen 的 produceState 重算（它把 useReplace 当 key），
                // 这里只需让配置值变更传导到 state
                configVersion++
            }

            TocMenuAction.LoadWordCount -> {
                AppConfig.tocCountWords = !AppConfig.tocCountWords
                configVersion++
            }

            TocMenuAction.CollapseVolumeName -> {
                AppConfig.tocCollapseVolumeName = !AppConfig.tocCollapseVolumeName
                configVersion++
            }

            TocMenuAction.ShowFullChapterName -> {
                AppConfig.tocShowFullChapterName = !AppConfig.tocShowFullChapterName
                configVersion++
            }

            TocMenuAction.ExportBookmark -> exportDir.launch { requestCode = 1 }

            TocMenuAction.ExportMarkdown -> exportDir.launch { requestCode = 2 }

            TocMenuAction.BookmarkSearchChapterName -> {
                bookmarkSearchChapterName = !bookmarkSearchChapterName
                reloadBookmarks()
            }

            TocMenuAction.BookmarkSearchBookText -> {
                bookmarkSearchBookText = !bookmarkSearchBookText
                reloadBookmarks()
            }

            TocMenuAction.BookmarkSearchContent -> {
                bookmarkSearchContent = !bookmarkSearchContent
                reloadBookmarks()
            }

            TocMenuAction.Log -> showDialogFragment<AppLogDialog>()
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