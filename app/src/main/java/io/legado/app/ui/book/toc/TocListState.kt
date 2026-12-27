package io.legado.app.ui.book.toc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.domain.gateway.TocProgressGateway
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.flowWithLifecycleFirst
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 全屏目录与阅读浮窗共用原目录的查询、搜索和显示开关，每个窗口独立持有。 */
internal class TocListState(
    private val owner: LifecycleOwner,
    private val progress: TocProgressGateway? = null,
) {
    // ---- Compose 侧状态 ----
    var bookState by mutableStateOf<Book?>(null)
        private set
    var chaptersState by mutableStateOf<List<BookChapter>>(emptyList(), referentialEqualityPolicy())
        private set
    // BookChapter.equals 只比较 URL。相同 URL 的改名、字数更新也要让标题缓存失效。
    private var chapterRevision by mutableIntStateOf(0)
    private var chapterQuery by mutableStateOf("")
    private var bookmarksState by mutableStateOf<List<Bookmark>>(emptyList())
    // 跟随查询结果切换，避免清空搜索词时把尚未替换的命中列表当成全部分组。
    private var bookmarksFiltered by mutableStateOf(false)
    private var cachedFilesState by mutableStateOf<Set<String>>(emptySet())
    private var queryState by mutableStateOf("")
    var tocLoadingState by mutableStateOf(false)
    /** 配置项变更计数：菜单改完 AppConfig 后自增，驱动 Compose 重新读取配置值 */
    var configVersion by mutableIntStateOf(0)

    // 书签搜索范围三开关。旧实现在 `TocViewModel` 里，只是内存态、不落盘，
    // 退出目录页就回默认全选。这里同样不持久化，保持行为一致。
    private var bookmarkSearchChapterName by mutableStateOf(true)
    private var bookmarkSearchBookText by mutableStateOf(true)
    private var bookmarkSearchContent by mutableStateOf(true)

    private var chapterCountJob: Job? = null
    private var chapterJob: Job? = null
    private var cacheScanned = false
    private var bookmarkJob: Job? = null

    fun showBook(book: Book) {
        chapterCountJob?.cancel()
        chapterJob?.cancel()
        bookState = book
        cacheScanned = false
        if (progress != null && AppConfig.isTocPartialLoad && !book.isLocal && !book.readSimulating()) {
            // 阅读页直接加载时不会发送详情页的分批事件。首次发射也负责初查，避免漏掉订阅前的写入。
            val url = book.bookUrl
            chapterCountJob = owner.lifecycleScope.launch {
                progress.observeChapterCount(url)
                    .flowWithLifecycleFirst(owner.lifecycle)
                    .distinctUntilChanged()
                    .conflate()
                    .catch { error ->
                        AppLog.put("目录进度监听失败，改用单次查询", error)
                        reloadChapters()
                    }
                    .collect { count ->
                        // 逐页替换会先删旧行再插入，短暂的零行不能清空用户正在浏览的目录。
                        if (book.bookUrl == url && (count > 0 || chaptersState.isEmpty())) {
                            reloadChapters()
                        }
                    }
            }
        } else {
            reloadChapters()
        }
        reloadBookmarks()
    }

    fun onCacheSaved(book: Book, chapter: BookChapter) {
        if (book.bookUrl == bookState?.bookUrl) {
            cachedFilesState = cachedFilesState + chapter.getFileName()
        }
    }

    fun changeQuery(query: String) {
        if (queryState == query) return
        queryState = query
        reloadChapters()
        reloadBookmarks()
    }

    /**
     * 读取章节列表。
     *
     * 渐进加载（`AppConfig.isTocPartialLoad` + 网络书 + 非模拟阅读）时 `end` 给
     * `Int.MAX_VALUE`：目录还在陆续入库，上限取实际总数会把后到的章节截掉。
     * 这个判断照搬旧 `ChapterListFragment.upChapterList`，两版行为一致。
     */
    fun reloadChapters() {
        val book = bookState ?: return
        val key = queryState
        chapterJob?.cancel()
        chapterJob = owner.lifecycleScope.launch {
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
            chapterQuery = key
            chapterRevision++
            // 浮窗只在打开或手动刷新时扫盘，后续分批入库复用缓存状态，新下载由 onCacheSaved 追加。
            if (key.isBlank() && (progress == null || !cacheScanned)) {
                cachedFilesState = withContext(IO) {
                    runCatching { BookHelp.getChapterFiles(book).toSet() }.getOrDefault(emptySet())
                }
                cacheScanned = true
            }
        }
    }

    private fun reloadBookmarks() {
        val book = bookState ?: return
        val key = queryState
        bookmarkJob?.cancel()
        // 与原目录一致：没有输入或取消所有范围时，显示本书全部书签。
        val filtering = key.isNotBlank() &&
            (bookmarkSearchChapterName || bookmarkSearchBookText || bookmarkSearchContent)
        val flow = if (filtering) {
            appDb.bookmarkDao.flowSearch(
                book.name, book.author, key,
                searchChapterName = bookmarkSearchChapterName,
                searchBookText = bookmarkSearchBookText,
                searchContent = bookmarkSearchContent,
            )
        } else {
            appDb.bookmarkDao.flowByBook(book.name, book.author)
        }
        bookmarkJob = owner.lifecycleScope.launch {
            flow.catch {
                AppLog.put("目录界面获取书签数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).collect {
                bookmarksState = it
                bookmarksFiltered = filtering
            }
        }
    }

    @Composable
    fun snapshot(currentChapter: Int = bookState?.durChapterIndex ?: 0): TocScreenState {
        // 读一次 configVersion，让菜单改完配置后能触发重组重新取值
        val version = configVersion
        return TocScreenState(
            book = bookState,
            chapters = chaptersState,
            chapterRevision = chapterRevision,
            chapterQuery = chapterQuery,
            bookmarks = bookmarksState,
            bookmarksFiltered = bookmarksFiltered,
            cachedFileNames = cachedFilesState,
            query = queryState,
            durChapterIndex = currentChapter,
            tocLoading = tocLoadingState,
            isLocalBook = bookState?.isLocal == true,
            splitLongChapter = remember(version, bookState?.bookUrl) {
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
    }

    fun handleDisplayMenu(action: TocMenuAction) {
        when (action) {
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

            else -> return // 导出、改目录等操作只由全屏页处理。
        }
    }
}
