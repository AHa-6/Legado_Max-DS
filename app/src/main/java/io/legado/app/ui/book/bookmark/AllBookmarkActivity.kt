package io.legado.app.ui.book.bookmark

import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Bookmark
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivityForBook
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 所有书签。
 *
 * 现在是**两层页面**（问题 #9）：
 * 1. 书架层 [AllBookmarkBooksScreen]：按书聚合，一本书一行/一格，点进去看它的书签；
 * 2. 书内层 [AllBookmarkScreen]：某本书的书签时间线（章节分组、搜索、筛选、批量删除）；
 * 3. 另外保留一个「跨书时间线」= 原来的全局 [AllBookmarkScreen]（无 lockedBookKey），
 *    从书架层右上「更多 → 所有书签」进入，用来找回"只记得内容、不记得是哪本书"的划线，
 *    批量管理与导出也在这里。
 *
 * 为什么把三层塞在同一个 Activity：三者共享同一份 DAO Flow、同一套删除确认弹窗、
 * 同一个导出 launcher；拆成三个 Activity 就要复制这三份状态，且「书内层删完最后一本书签」
 * 还得反向把书架层的缓存打回。用一层 [BookmarkPage] 状态在 Activity 内切换最省。
 *
 * 入口不变：MyFragment 的 "bookmark" 项与 AndroidManifest 里的注册都指向本类。
 */
class AllBookmarkActivity : BaseComposeActivity() {

    private val viewModel by viewModels<AllBookmarkViewModel>()
    private val booksViewModel by viewModels<AllBookmarkBooksViewModel>()

    private val exportDir = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            when (it.requestCode) {
                1 -> viewModel.exportBookmark(uri)
                2 -> viewModel.exportBookmarkMd(uri)
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        // 直接收 DAO 的 Flow：书签的增删改都走 insert/delete，Room 会自动重发，
        // 不需要再引一层 ViewModel 状态（导出逻辑仍在 AllBookmarkViewModel 里）
        val bookmarks by remember {
            appDb.bookmarkDao.flowAll()
                .catch {
                    AppLog.put("所有书签界面获取数据失败\n${it.localizedMessage}", it)
                }
                .flowOn(IO)
        }.collectAsState(initial = emptyList())
        val entries by remember {
            booksViewModel.flowEntries()
        }.collectAsState(initial = emptyList())

        var query by rememberSaveable { mutableStateOf("") }
        // 主页搜索覆盖书名、作者、章节、原文和备注；按命中的书过滤书架。
        // 点击书后保留同一搜索词，书内页继续显示对应的命中条目。
        val visibleEntries = remember(entries, bookmarks, query) {
            if (query.isBlank()) {
                entries
            } else {
                val matchingBookKeys = buildAllBookmarkCollection(
                    bookmarks, query, AllBookmarkFilter(),
                ).groups.mapTo(hashSetOf()) { it.book.key }
                entries.filter { bookmarkBookKey(it.bookName, it.bookAuthor) in matchingBookKeys }
            }
        }
        // 当前层级。存成「层 + 书键」两个可保存字符串而不是一个 sealed 对象：
        // rememberSaveable 对 sealed 需要自定义 Saver，两个字符串直接就存得住。
        var page by rememberSaveable { mutableStateOf(BookmarkPage.BOOKS.name) }
        var lockedBookKey by rememberSaveable { mutableStateOf<String?>(null) }
        // 版式从全局偏好读，改了就落盘（用户长期选择，不随 Activity 重建丢失）
        var layout by rememberSaveable { mutableStateOf(readBooksLayout()) }

        // 批量选中态与删除确认弹窗都放在 ViewModel：书签删除是异步落库，
        // 放在 Compose 侧的 remember 里会随重组丢失，删除进行中切后台回来就选不回来了
        val selectedTimes by viewModel.selectedTimes.collectAsState()
        val deleteTargets by viewModel.deleteConfirm.collectAsState()
        val selectedBookmarks = remember(bookmarks, selectedTimes) {
            if (selectedTimes.isEmpty()) emptyList()
            else bookmarks.filter { it.time in selectedTimes }
        }
        // 书签在别处（阅读页、编辑弹窗）被删掉后，选中集合里会留下失效主键
        LaunchedEffect(bookmarks) {
            viewModel.pruneInvalidSelection(bookmarks)
        }

        // 书内和跨书时间线都由书架进入，返回时都回到书架。
        // 这一处必须注册在 AllBookmarkScreen 之前：androidx 的 BackHandler 后注册者优先，
        // 排在后面就会把批量态里 Screen 自己的「先退批量态」抢掉。
        BackHandler(enabled = page != BookmarkPage.BOOKS.name) {
            lockedBookKey = null
            viewModel.clearSelection()
            page = BookmarkPage.BOOKS.name
        }

        when (page) {
            // 搜索直出（用户反馈第 2 项）：搜索词非空时**不显示书架层**，
            // 直接切到 FLAT 层把命中的书签平铺出来。
            //
            // 旧行为是「用搜索词过滤书格子」，用户必须点进某本书才看得到命中条目，
            // 反馈里说的就是这一点。现在复用 flat 渲染器一次解决两个需求：
            // 平铺列表与搜索结果用的是同一套卡片（自带书名 + 章节名），
            // 不存在「搜索结果看起来和普通列表不一样」的问题。
            //
            // 注意 page 仍是 rememberSaveable 的状态，这里不改它，只改渲染分支：
            // 用户清空搜索框就自动回到书架层，不会把页面状态留在 FLAT 上。
            BookmarkPage.BOOKS.name -> if (query.isNotBlank()) {
                AllBookmarkScreen(
                    bookmarks = bookmarks,
                    query = query,
                    lockedBookKey = null,
                    selectedTimes = selectedTimes,
                    flat = true,
                    onAction = { action ->
                        // 搜索结果里的返回 = 清空搜索词回到书架层
                        if (action == AllBookmarkScreenAction.Back) {
                            viewModel.clearSelection()
                            query = ""
                        } else {
                            handleAction(action, selectedBookmarks) { query = it }
                        }
                    },
                )
            } else {
                AllBookmarkBooksScreen(
                    entries = visibleEntries,
                    query = query,
                    onQueryChange = { query = it },
                    layout = layout,
                    onLayoutChange = { value ->
                        layout = value
                        putPrefString(PreferKey.bookmarkBooksLayout, value.name)
                    },
                    onAction = { action ->
                        when (action) {
                            AllBookmarkBooksAction.Back -> finish()
                            AllBookmarkBooksAction.ShowAll -> {
                                lockedBookKey = null
                                page = BookmarkPage.TIMELINE.name
                            }
                            // 平铺层：不分组，一条书签一张卡（用户反馈第 1 项）
                            AllBookmarkBooksAction.ShowFlat -> {
                                lockedBookKey = null
                                viewModel.clearSelection()
                                page = BookmarkPage.FLAT.name
                            }
                            is AllBookmarkBooksAction.OpenBook -> {
                                lockedBookKey = bookmarkBookKey(
                                    action.entry.bookName,
                                    action.entry.bookAuthor,
                                )
                                page = BookmarkPage.TIMELINE.name
                            }
                        }
                    },
                )
            }
            else -> AllBookmarkScreen(
                bookmarks = bookmarks,
                query = query,
                lockedBookKey = lockedBookKey,
                selectedTimes = selectedTimes,
                // FLAT 层走平铺渲染；TIMELINE 层保持原有的书/章两级分组
                flat = page == BookmarkPage.FLAT.name,
                onAction = { action ->
                    // 顶栏与系统返回键一致；跨书时间线 / 平铺层都必须能回到书架。
                    if (action == AllBookmarkScreenAction.Back) {
                        lockedBookKey = null
                        viewModel.clearSelection()
                        page = BookmarkPage.BOOKS.name
                    } else {
                        handleAction(action, selectedBookmarks) { query = it }
                    }
                },
            )
        }

        // 删除确认：单条与批量共用一个弹窗，按条数切换文案
        deleteTargets?.let { targets ->
            AppConfirmDialog(
                onDismissRequest = { viewModel.dismissDeleteConfirm() },
                title = stringResource(R.string.delete),
                text = if (targets.size == 1) {
                    stringResource(R.string.all_bookmark_delete_confirm)
                } else {
                    stringResource(R.string.all_bookmark_batch_delete_confirm, targets.size)
                },
                confirmText = stringResource(R.string.delete),
                destructive = true,
                onConfirm = { viewModel.deleteBookmarks(targets) },
            )
        }
    }

    /** 层级枚举。只用来把当前层存成可保存的字符串 */
    private enum class BookmarkPage { BOOKS, TIMELINE, FLAT }

    private fun readBooksLayout(): BookmarkBooksLayout {
        return when (getPrefString(PreferKey.bookmarkBooksLayout)) {
            BookmarkBooksLayout.GRID.name -> BookmarkBooksLayout.GRID
            else -> BookmarkBooksLayout.LIST
        }
    }

    /**
     * 页面动作 → Activity 侧的实际行为（跳转、弹窗、导出、批量管理）。
     *
     * 时间线的返回由 ComposeContent 统一处理，回到书架并保留搜索词。
     * 本方法处理导出、查询与书签操作；Back 分支仅作为防御性兜底。
     *
     * @param selectedBookmarks 当前选中的书签实体，由 Screen 侧按主键从列表里取回后传入，
     * 这样删除走的是与列表完全一致的对象，不会因为中途编辑而删错版本。
     */
    private fun handleAction(
        action: AllBookmarkScreenAction,
        selectedBookmarks: List<Bookmark>,
        setQuery: (String) -> Unit,
    ) {
        when (action) {
            AllBookmarkScreenAction.Back -> finish()
            is AllBookmarkScreenAction.QueryChanged -> setQuery(action.query)
            AllBookmarkScreenAction.ExportJson -> exportDir.launch { requestCode = 1 }
            AllBookmarkScreenAction.ExportMarkdown -> exportDir.launch { requestCode = 2 }
            is AllBookmarkScreenAction.Open -> openBookmark(action.bookmark, action.position)
            is AllBookmarkScreenAction.Edit -> showDialogFragment(
                BookmarkDialog(action.bookmark, action.position)
            )
            is AllBookmarkScreenAction.ToggleSelected -> viewModel.toggleSelected(action.time)
            is AllBookmarkScreenAction.SetSelected -> viewModel.setSelected(action.times)
            AllBookmarkScreenAction.ExitMultiSelect -> viewModel.clearSelection()
            // 不直接删，先经 ViewModel 的弹窗状态让 Activity 渲染确认框
            AllBookmarkScreenAction.RequestDeleteSelected ->
                viewModel.requestDelete(selectedBookmarks)
            // 卡片右滑的单条删除：不进选中集合，直接借用同一个确认弹窗
            is AllBookmarkScreenAction.RequestDelete ->
                viewModel.requestDelete(listOf(action.bookmark))
        }
    }

    /**
     * 跳转到书签位置。
     *
     * 文字高亮也按起点 chapterPos 跳：Max 的阅读侧还没有"按书签 time 定位并滚动到高亮"的通道
     * （NG 是靠 chapterPos=0 + bookmarkTime extra 实现的），起点定位对高亮同样是正确落点，
     * 少改一处阅读页状态机。等阅读侧支持 bookmarkTime 再换成 NG 的方式。
     *
     * 书已被删除时退回编辑弹窗：用户至少还能看到原文与备注，不至于点了没反应。
     */
    private fun openBookmark(bookmark: Bookmark, position: Int) {
        lifecycleScope.launch {
            val book = withContext(IO) {
                appDb.bookDao.getBook(bookmark.bookName, bookmark.bookAuthor)
            }
            if (book == null) {
                showDialogFragment(BookmarkDialog(bookmark, position))
            } else {
                startActivityForBook(book) {
                    putExtra("index", bookmark.chapterIndex)
                    putExtra("chapterPos", bookmark.chapterPos)
                }
            }
        }
    }
}