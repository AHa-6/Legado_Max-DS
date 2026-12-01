package io.legado.app.ui.book.toc

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.VerticalScrollbar
import io.legado.app.ui.widget.components.AppUnderlineTabRow
import io.legado.app.ui.widget.components.CollapsibleLargeTitleTopBar
import io.legado.app.ui.widget.components.EmptyContent
import io.legado.app.ui.widget.components.expandImmediately
import io.legado.app.ui.widget.components.rememberCollapsibleTopBarState
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.navigationBarBottomInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 目录页的不可变视图状态。由 `TocActivity` 组装并传入。
 *
 * 把所有「会影响渲染」的配置项都显式列出来，而不是在 Composable 里直接读 `AppConfig`：
 * `AppConfig` 是全局可变静态，Compose 感知不到它的变化，菜单里改了配置后界面不会刷新。
 * 走 state 就在一条链路上（Activity 改配置 → 重组），不会出现「点了勾选但列表没变」。
 */
internal data class TocScreenState(
    val book: Book? = null,
    val chapters: List<BookChapter> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val cachedFileNames: Set<String> = emptySet(),
    val query: String = "",
    val durChapterIndex: Int = 0,
    /** 目录正在渐进加载（网络书首次打开、章节还没全部入库） */
    val tocLoading: Boolean = false,
    /** 本地书没有「缓存」概念，全部章节视为已缓存，不画云端图标 */
    val isLocalBook: Boolean = false,
    // ---- 菜单里的可勾选项，值即当前状态 ----
    val splitLongChapter: Boolean = false,
    val useReplace: Boolean = false,
    val loadWordCount: Boolean = true,
    val collapseVolumeName: Boolean = false,
    val showFullChapterName: Boolean = false,
    val bookmarkSearchChapterName: Boolean = true,
    val bookmarkSearchBookText: Boolean = true,
    val bookmarkSearchContent: Boolean = true,
)

/** 目录页向外抛出的用户动作 */
internal sealed interface TocScreenAction {
    /** 返回键 / 顶栏返回 */
    data object Back : TocScreenAction

    /** 搜索关键字变化（空串表示清空搜索） */
    data class QueryChanged(val query: String) : TocScreenAction

    /** 打开某一章 */
    data class OpenChapter(val chapter: BookChapter) : TocScreenAction

    /** 跳转到某条书签（同时带位置，阅读页要精确落到段落） */
    data class OpenBookmark(val bookmark: Bookmark, val position: Int) : TocScreenAction

    /** 长按书签 → 编辑弹窗 */
    data class EditBookmark(val bookmark: Bookmark, val position: Int) : TocScreenAction

    /** 溢出菜单里的动作 */
    data class Menu(val action: TocMenuAction) : TocScreenAction
}

/**
 * 溢出菜单项。
 *
 * 与 `res/menu/book_toc.xml` 的 id 一一对应。改名时两边一起改——
 * Kotlin 的 enum `when` 是穷尽的，漏项编译不过，这点比旧 XML 菜单安全。
 */
internal enum class TocMenuAction {
    TocRegex,
    SplitLongChapter,
    ReverseToc,
    UseReplace,
    LoadWordCount,
    CollapseVolumeName,
    ShowFullChapterName,
    ExportBookmark,
    ExportMarkdown,
    BookmarkSearchChapterName,
    BookmarkSearchBookText,
    BookmarkSearchContent,
    Log,
}

/**
 * 目录页（Compose 版）。
 *
 * 替换旧 View 架构：`TocActivity` + `TabLayout`/`ViewPager` +
 * `ChapterListFragment`/`ChapterListAdapter` + `BookmarkFragment`/`BookmarkAdapter`。
 *
 * ## 为什么重写
 * 旧实现是 6 个文件约 1586 行的 View 体系，且多处靠 `notifyItemRangeChanged`
 * 打补丁绕过闪烁（见 `ChapterListAdapter.upDisplayTitles` 的注释）。Compose 的
 * `LazyColumn` + 稳定 key 没有 item 动画，折叠/展开不会再跳。
 *
 * ## 状态归属
 * 本文件只做**无状态 UI**：数据与配置项由 Activity 通过 [TocScreenState] 传入，
 * 用户动作通过 [TocScreenAction] 回传。只有「纯 UI、与数据库无关」的状态留在组合内：
 * 搜索栏展开态、卷折叠集、书签分组折叠集、菜单展开态。
 *
 * 书签分组折叠集特意放在这一层而不是 [BookmarkTab] 里：溢出菜单要读它来决定
 * 显示「全部展开」还是「全部折叠」，状态下沉就够不着了。
 */
@Composable
internal fun TocScreen(
    modifier: Modifier = Modifier,
    state: TocScreenState,
    onAction: (TocScreenAction) -> Unit,
) {
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val pagerState = rememberPagerState { TocTab.entries.size }
    val scope = rememberCoroutineScope()
    // pagerState 是分页的单一真相，selectedTab 只是它的派生值：
    // 这样点 Tab / 滑页面 / 系统恢复三路都指向同一状态，不会互相打架
    val selectedTab = TocTab.entries[pagerState.currentPage]

    // ---- 顶栏文案（MD3 口径）----
    // 章节 Tab 显示「当前阅读章标题」+「序号 / 总数」；书签 Tab 显示「书签」，
    // 因为书签列表的标题语境是「这本书的书签」，沿用章节标题会误导。
    //
    // ⚠️ 问题 #18：目录含分卷时 `durChapterIndex` 可能正好落在**卷项**上
    // （用户实测截图里大标题写着「第一卷」、副标题「1 / 7」，顶部按钮还偏到中右）。
    // 卷项 `isVolume=true`，它不代表阅读位置，把它当章名显示会让人以为「在读卷」。
    // md3 的目录是层级结构（卷/章分类型存），本仓 `BookChapter` 只有 isVolume 布尔、
    // 且卷与章混在同一个平铺列表里，所以这里必须自己往下找第一个真正的章节。
    val currentChapter = remember(state.chapters, state.durChapterIndex, state.book?.durChapterTitle) {
        val chapters = state.chapters
        // 优先按 index 定位；若是卷项（或是脏数据越界），向下找第一个非卷章节
        val byIndex = chapters.firstOrNull { it.index == state.durChapterIndex }
        val resolved = when {
            byIndex != null && !byIndex.isVolume -> byIndex
            else -> chapters.firstOrNull {
                !it.isVolume && it.index >= state.durChapterIndex
            } ?: chapters.firstOrNull { !it.isVolume }
        }
        resolved
    }
    val chapterTitleForBar = when (selectedTab) {
        TocTab.CHAPTERS -> {
            // 书名兜底而不是空串：目录还在加载时顶栏不能一片空白
            currentChapter?.title?.takeIf { it.isNotBlank() }
                ?: state.book?.durChapterTitle?.takeIf { it.isNotBlank() }
                ?: state.book?.name.orEmpty()
        }
        TocTab.BOOKMARKS -> stringResource(R.string.bookmark)
    }
    val chapterProgressForBar = when (selectedTab) {
        TocTab.CHAPTERS -> {
            // 用 simulatedTotalChapterNum：目录可能在渐进加载，真实入库数会少于显示总数，
            // 直接读 chapters.size 会出现「1 / 120」之后又跳成「1 / 489」
            val total = state.book?.simulatedTotalChapterNum() ?: 0
            // 序号取「真实章节」的 index：分卷书里 chapter.index 已包含卷项占位，
            // 用 durChapterIndex 直接 +1 会在卷项上显示成「1 / 7」（问题 #18 的截图）。
            val current = currentChapter?.index ?: state.durChapterIndex
            if (total > 0) "${current + 1} / $total" else null
        }
        TocTab.BOOKMARKS -> null
    }

    // 搜索栏收掉时把关键字一起清空，否则列表仍被上一次搜索过滤，看起来像「章节丢了」
    val closeSearch = {
        searchExpanded = false
        if (state.query.isNotEmpty()) onAction(TocScreenAction.QueryChanged(""))
    }
    BackHandler(enabled = searchExpanded) { closeSearch() }

    // ---- 书签分组折叠（提到顶层：菜单要读）----
    val bookmarkChapterKeys = remember(state.bookmarks) {
        state.bookmarks.map { it.chapterIndex }.distinct()
    }
    var collapsedBookmarkChapters by rememberSaveable(state.book?.bookUrl) {
        mutableStateOf(emptyList<Int>())
    }
    // 首次拿到书签时只展开当前阅读章，其余全折叠（旧 BookmarkAdapter 的行为）。
    // 搜索期间不初始化：搜索会强制展开，初始化了反而在退出搜索后留下一堆折叠组。
    var didInitBookmarkCollapse by rememberSaveable(state.book?.bookUrl) {
        mutableStateOf(false)
    }
    LaunchedEffect(bookmarkChapterKeys, state.durChapterIndex) {
        if (didInitBookmarkCollapse || bookmarkChapterKeys.isEmpty()) return@LaunchedEffect
        collapsedBookmarkChapters = bookmarkChapterKeys.filter { it != state.durChapterIndex }
        didInitBookmarkCollapse = true
    }
    val allBookmarkCollapsed = bookmarkChapterKeys.isNotEmpty() &&
        bookmarkChapterKeys.all { it in collapsedBookmarkChapters }

    // MD3 目录页顶栏是可折叠的（`DynamicTopAppBar` + `GlassTopAppBarDefaults.defaultScrollBehavior()`）。
    // 本仓没有那套四引擎设施，用自研的 [CollapsibleLargeTitleTopBar] 对齐行为：
    // 上滑收大标题、滚回顶部展开，actions 行与页签行常驻。
    //
    // `nestedScroll` 必须挂在 AppScaffold 上（而不是 Pager 内部的 LazyColumn 上）：
    // 目录页的滚动发生在 HorizontalPager 的两个页里，挂在外层才能同时覆盖
    // 章节列表与书签列表，且不受换页影响。
    val topBarState = rememberCollapsibleTopBarState()

    AppScaffold(
        modifier = modifier.nestedScroll(topBarState.nestedScrollConnection),
        topBar = {
            Column {
                // MD3 目录页顶栏：右上角按钮行 + 大标题 + `当前/总数` 副标题 + 下划线页签。
                // 与旧的「52dp 卡片 + 居中标题 + 胶囊页签」是两种版式，按用户要求对齐全 MD3。
                CollapsibleLargeTitleTopBar(
                    state = topBarState,
                    title = chapterTitleForBar,
                    subtitle = chapterProgressForBar,
                    // 收起态标题（问题 2）：大标题卷上去之后，顶栏要显示「当前章节名」——
                    // 与 md3 的 LargeFlexibleTopAppBar 收起态一致（它把大标题原样缩进 actions 行）。
                    // 旧实现显示页签名（「目录」/「书签」），那是位置提示而不是章节，
                    // 用户实测指出与 md3 不符；章名在收起后仍需可见（上滑读目录时最需要的正是它）。
                    collapsedTitle = chapterTitleForBar,
                    onBackClick = { onAction(TocScreenAction.Back) },
                    actions = {
                        IconButton(onClick = {
                            // 展开搜索栏前先把顶栏拉回完整高度：
                            // 列表滚到一半时顶栏是收缩态，输入框会被挤进很矮的一条里，
                            // 甚至被顶出可视区（用户在收缩态点搜索基本无法输入）。
                            // 收起搜索栏时不动顶栏——那是纯收起，没必要改变滚动位置对应的状态。
                            if (!searchExpanded) topBarState.expandImmediately()
                            searchExpanded = !searchExpanded
                        }) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = stringResource(R.string.search),
                            )
                        }
                        TocOverflowMenu(
                            selectedTab = selectedTab,
                            state = state,
                            bookmarkAllCollapsed = allBookmarkCollapsed,
                            onToggleBookmarkGroup = {
                                // 全部折叠时下一跳是「全部展开」，反之亦然
                                collapsedBookmarkChapters =
                                    if (allBookmarkCollapsed) emptyList() else bookmarkChapterKeys
                            },
                            onAction = onAction,
                        )
                    },
                    tabs = {
                        AppUnderlineTabRow(
                            tabs = TocTab.entries.map { stringResource(it.labelRes) },
                            selectedIndex = pagerState.currentPage,
                            onSelect = { index ->
                                if (index != pagerState.currentPage) {
                                    scope.launch { pagerState.animateScrollToPage(index) }
                                }
                            },
                            // 页签靠左紧凑排列：MD3 目录页的两个页签不铺满整行，
                            // 平分会让「目录/书签」两字间隔一大段、看起来像被拉开的分段控件
                            scrollable = true,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    },
                )
                // 搜索栏刻意**不进** `belowTabs`：那里会跟随页签一起上移，
                // 但搜索栏展开时用户正在输入，顶栏一收缩输入框就会跑到屏幕外。
                // 放在 topBar 的 Column 里（折叠区之外）保证它始终贴在页签下方可见。
                AnimatedVisibility(visible = searchExpanded) {
                    AppSearchBar(
                        query = state.query,
                        onQueryChange = { onAction(TocScreenAction.QueryChanged(it)) },
                        hint = stringResource(R.string.search),
                    )
                }
            }
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            verticalAlignment = Alignment.Top,
        ) { page ->
            when (TocTab.entries[page]) {
                TocTab.CHAPTERS -> ChapterTab(state = state, onAction = onAction)
                TocTab.BOOKMARKS -> BookmarkTab(
                    state = state,
                    collapsedChapters = collapsedBookmarkChapters,
                    onCollapsedChange = { collapsedBookmarkChapters = it },
                    onAction = onAction,
                )
            }
        }
    }
}

/** 目录页 Tab。顺序即 pager 顺序，不要往前插入新项，否则用户的分页位置会错位 */
private enum class TocTab(val labelRes: Int) {
    CHAPTERS(R.string.chapter_list),
    BOOKMARKS(R.string.bookmark),
}

/** 列表行最小高度：UI-ARCHITECTURE.md §15.3 要求可点击区不小于 48dp */
private val TocRowMinHeight = 48.dp

/**
 * 章节 Tab。
 *
 * 折叠用「可见列表」而不是「逐项隐藏」：卷被折叠时其下的章节根本不进 [LazyColumn]，
 * 于是滚动条长度、`scrollToItem` 的位置都与视觉一致。旧实现也是这个思路
 * （见 `ChapterListAdapter.applyFilter`），沿用。
 */
@Composable
private fun ChapterTab(
    state: TocScreenState,
    onAction: (TocScreenAction) -> Unit,
) {
    val chapters = state.chapters
    if (chapters.isEmpty()) {
        EmptyContent(
            message = if (state.tocLoading) {
                stringResource(R.string.loading)
            } else {
                stringResource(R.string.empty)
            },
        )
        return
    }

    // 折叠集用卷的 index（本书内唯一）
    var collapsedVolumes by rememberSaveable(state.book?.bookUrl) {
        mutableStateOf(emptyList<Int>())
    }
    // 换书 / 首次拿到目录时按配置初始化折叠集，并强制展开当前阅读章所在的卷
    LaunchedEffect(state.book?.bookUrl, chapters.size) {
        if (chapters.isEmpty()) return@LaunchedEffect
        if (!state.collapseVolumeName) {
            collapsedVolumes = emptyList()
            return@LaunchedEffect
        }
        val initial = mutableListOf<Int>()
        chapters.forEachIndexed { i, item ->
            // 末尾的卷后面没有正文，折叠了也看不出变化，不加入
            if (item.isVolume && i < chapters.lastIndex && !chapters[i + 1].isVolume) {
                initial.add(item.index)
            }
        }
        // 当前阅读章所在的卷必须展开，否则一进来看到的是别人的卷
        var inVolume = -1
        for (item in chapters) {
            if (item.isVolume) inVolume = item.index
            if (item.index == state.durChapterIndex) break
        }
        if (inVolume >= 0) initial.remove(inVolume)
        collapsedVolumes = initial
    }

    val visibleChapters = remember(chapters, collapsedVolumes) {
        if (collapsedVolumes.isEmpty()) {
            chapters
        } else {
            val collapsed = collapsedVolumes.toHashSet()
            buildList(chapters.size) {
                var skip = false
                for (item in chapters) {
                    if (item.isVolume) {
                        skip = item.index in collapsed
                        add(item)
                    } else if (!skip) {
                        add(item)
                    }
                }
            }
        }
    }

    // 标题替换（可能是正则）是 CPU 活，几百章同步算会卡首帧，扔到 Default 线程。
    // 旧实现在滚动时逐项惰性计算 + 缓存（upDisplayTitles），Compose 里一次算完更简单：
    // 结果存 Map，滚动时直接查表，没有「越滚越卡」的路径。
    val displayTitles by produceState(
        initialValue = emptyMap<Int, String>(),
        chapters,
        state.useReplace,
        state.book?.bookUrl,
    ) {
        val book = state.book
        if (book == null) {
            value = emptyMap()
            return@produceState
        }
        val rules = withContext(Dispatchers.IO) {
            runCatching {
                ContentProcessor.get(book.name, book.origin).getTitleReplaceRules()
            }.getOrDefault(emptyList())
        }
        val useReplaceRule = state.useReplace && book.getUseReplaceRule()
        val replaceBook = book.toReplaceBook()
        value = withContext(Dispatchers.Default) {
            chapters.associate { chapter ->
                chapter.index to chapter.getDisplayTitle(
                    replaceRules = rules,
                    useReplace = useReplaceRule,
                    replaceBook = replaceBook,
                )
            }
        }
    }

    val listState = rememberLazyListState()

    // 首屏定位到当前阅读章。只做一次：用户自己滚走后不该被拽回来。
    // 目录渐进加载时 size 会变大，此时允许再定位一次，所以 key 里带上 size。
    var didAutoScroll by rememberSaveable(state.book?.bookUrl) { mutableStateOf(false) }
    LaunchedEffect(visibleChapters.size, state.durChapterIndex) {
        if (didAutoScroll || visibleChapters.isEmpty()) return@LaunchedEffect
        val pos = visibleChapters.indexOfFirst { it.index == state.durChapterIndex }
        if (pos >= 0) {
            listState.scrollToItem(pos)
            didAutoScroll = true
        }
    }

    // 目录页按 md3 只留一个通栏列表，不再压一条「置顶/章节信息/置底」底栏：
    // 那栏是旧 View 版 `ll_chapter_base_info` 的遗留，md3 里没有对应组件。
    // 它的三个能力（回顶、定位当前章、到底）都在别处有等价入口 ——
    // 当前章定位靠首屏自动滚动（见 didAutoScroll），顶/底用列表自身甩动即可。
    // tocListScrollbarMarker
    // 滚动条与列表放在同一个 Box 里（问题 #7：同框滚动条）：
    // 与书架 / 订阅源管理页用同一个 VerticalScrollbar，滚动中显示、静止后淡出。
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // 底部只让位导航栏：AppScaffold 的 contentWindowInsets 被强制为 0，
            // 三键导航模式下导航条不占布局空间，不补这段 inset 最后几章会滚到导航键下面点不到。
            // 额外加 16dp 是列表自身的呼吸空间，让最后一项不贴屏幕底边。
            contentPadding = PaddingValues(
                bottom = 16.dp + navigationBarBottomInset,
            ),
        ) {
            items(
                items = visibleChapters,
                key = { "toc_${it.index}" },
            ) { chapter ->
                TocChapterRow(
                    // MD3 每个列表项都挂 animateItem()：增删章节（换源、目录更新）时
                    // 其它行平滑位移，不会整列表瞬移
                    modifier = Modifier.animateItem(),
                    chapter = chapter,
                    title = displayTitles[chapter.index] ?: chapter.title,
                    isCurrent = chapter.index == state.durChapterIndex,
                    isCurrentVolume = chapter.isVolume &&
                        isChapterInVolume(visibleChapters, chapter.index, state.durChapterIndex),
                    collapsed = chapter.index in collapsedVolumes,
                    hasSubChapters = chapter.isVolume &&
                        hasChaptersAfter(visibleChapters, chapter.index),
                    cached = state.isLocalBook ||
                        chapter.isVolume ||
                        state.cachedFileNames.contains(chapter.getFileName()),
                    showWordCount = state.loadWordCount,
                    fullTitle = state.showFullChapterName,
                    onClick = {
                        if (chapter.isVolume) {
                            collapsedVolumes = if (chapter.index in collapsedVolumes) {
                                collapsedVolumes - chapter.index
                            } else {
                                collapsedVolumes + chapter.index
                            }
                        } else {
                            onAction(TocScreenAction.OpenChapter(chapter))
                        }
                    },
                )
            }
        }
        VerticalScrollbar(
            state = listState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun TocChapterRow(
    modifier: Modifier = Modifier,
    chapter: BookChapter,
    title: String,
    isCurrent: Boolean,
    isCurrentVolume: Boolean,
    collapsed: Boolean,
    hasSubChapters: Boolean,
    cached: Boolean,
    showWordCount: Boolean,
    fullTitle: Boolean,
    onClick: () -> Unit,
) {
    // 卷头与章节项在 MD3 里是两个完全不同的组件（CollapsibleHeader / ChapterItem），
    // 这里保持同样的分流：卷头是浮起的卡片，章节项是贴边的 Surface
    if (chapter.isVolume) {
        TocVolumeHeader(
            modifier = modifier,
            title = title,
            isCurrentVolume = isCurrentVolume,
            collapsed = collapsed,
            hasSubChapters = hasSubChapters,
            fullTitle = fullTitle,
            onClick = onClick,
        )
    } else {
        TocChapterItem(
            modifier = modifier,
            chapter = chapter,
            title = title,
            isCurrent = isCurrent,
            cached = cached,
            showWordCount = showWordCount,
            fullTitle = fullTitle,
            onClick = onClick,
        )
    }
}

/**
 * 卷头。外观照 MD3 `ui/widget/components/CollapsibleHeader.kt`：
 * 圆角 12dp 的 `surfaceContainer` 卡片 + 圆点 leading + 右侧旋转箭头。
 *
 * 与章节项刻意不共用样式：MD3 的章节项是贴边无卡的 `Surface`，卷头是浮起的卡片，
 * 层级靠「卡片 + 字重 + 箭头」表达，不靠缩进对齐。旧实现用 28dp 空白把章节名
 * 推到卷标题左缘，结果整列章节名从 44dp 起排（用户反馈「章节名称太靠中间」）。
 *
 * 与 MD3 的唯一偏离：MD3 卷标题恒为主色，本仓保留「当前卷主色 / 其它卷
 * onSurfaceVariant」的区分——卷折叠后列表里只剩卷头，不区分就看不出读到哪一卷。
 */
@Composable
private fun TocVolumeHeader(
    modifier: Modifier = Modifier,
    title: String,
    isCurrentVolume: Boolean,
    collapsed: Boolean,
    hasSubChapters: Boolean,
    fullTitle: Boolean,
    onClick: () -> Unit,
) {
    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            // MD3 调用处是 `.adaptiveHorizontalPadding()`（Material 引擎下 = 水平 16dp），
            // 卡片因此左右各留 16dp 露出页面背景，读起来才像「浮起的卷头」而不是通栏色块
            .padding(horizontal = 16.dp, vertical = 4.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        cornerRadius = 12.dp,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // MD3 按 tocLevel 画 1..7 个圆点表示卷层级；本仓 BookChapter 没有
            // tocLevel 字段（只有 isVolume 布尔），卷只有一级，一个圆点即可
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                color = if (isCurrentVolume) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                maxLines = if (fullTitle) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hasSubChapters) {
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    // 装饰性图标：整张卡片可点，读屏念标题即可，
                    // 再给描述会让同一项被念两遍
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    // 收起朝右(-90°)、展开朝下(0°)，与旧 ivVolumeIndicator 语义一致
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(if (collapsed) -90f else 0f),
                )
            }
        }
    }
}

/**
 * 普通章节项。结构照 MD3 `TocScreen.kt` 的 `ChapterItem`：
 * 贴边 `Surface`（背景随状态用 `animateColorAsState` 过渡）+ 左侧标题列 +
 * 右侧状态位。**没有分隔线**——MD3 靠当前章的整行淡色底区分，不画线。
 *
 * 旧实现把「时间 / 字数」竖排在标题下方，用户反馈「章节数太靠中间」；
 * MD3 把它做成右侧圆角 12dp 的胶囊徽标，标题因此能占满整个左侧宽度。
 */
@Composable
private fun TocChapterItem(
    modifier: Modifier = Modifier,
    chapter: BookChapter,
    title: String,
    isCurrent: Boolean,
    cached: Boolean,
    showWordCount: Boolean,
    fullTitle: Boolean,
    onClick: () -> Unit,
) {
    // MD3 的三态配色：isSelected(primaryContainer 0.5f) / isDur(secondaryContainer 0.3f) / 默认透明。
    // 本仓目录是「点了就跳转」，没有多选态，isCurrent 对应 MD3 的 isDur
    val backgroundColor by animateColorAsState(
        targetValue = if (isCurrent) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
        } else {
            Color.Transparent
        },
        label = "tocRowBackground",
    )
    val textColor by animateColorAsState(
        targetValue = if (isCurrent) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        label = "tocRowText",
    )
    val detailColor by animateColorAsState(
        targetValue = if (isCurrent) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "tocRowDetail",
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = backgroundColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TocRowMinHeight)
                // MD3 是 `adaptiveHorizontalPadding(vertical = 16.dp)`：水平 16、垂直 16。
                // 垂直给足 16dp，两行标题（maxLines=2）也撑得开，行与行不挤在一起
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (chapter.isVip && !chapter.isPay) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            // MD3 原文是 size(14.dp).padding(end = 4.dp)，那样可绘制区会被压到
                            // 10dp；这里调换顺序保持图标 14dp，间距效果不变
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(14.dp),
                        )
                    }
                    Text(
                        text = title,
                        color = textColor,
                        // MD3 是 bodyMediumEmphasized + Medium；本仓没有 Emphasized 变体，
                        // 用 bodyMedium 等价（字号 14sp、字重 Medium 逐项对齐）
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = if (fullTitle) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val tag = chapter.tag.orEmpty()
                if (tag.isNotEmpty()) {
                    Text(
                        text = tag,
                        color = detailColor.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TocChapterStatus(
                isCurrent = isCurrent,
                cached = cached,
                wordCount = chapter.wordCount,
                showWordCount = showWordCount,
            )
        }
    }
}

/**
 * 章节行右侧状态位。照 MD3 `TocScreen.kt` 的 `StatusIcon`：
 * 字数胶囊优先，其次当前章定位针，其余按缓存状态显示下载提示。
 *
 * MD3 用完整的下载状态机（NONE/DOWNLOADING/SUCCESS/ERROR/LOCAL）驱动，
 * 本仓目录页只区分「已缓存 / 未缓存」两态，映射到 LOCAL / NONE 两支，
 * 其余状态的图标与配色照抄。
 */
@Composable
private fun TocChapterStatus(
    isCurrent: Boolean,
    cached: Boolean,
    wordCount: String?,
    showWordCount: Boolean,
) {
    // MD3 的 showStatusIcon 判断：已缓存、既非当前章、又没有字数可显示时不占位。
    // 不这么做的话整列都是 24dp 的空 Box，白白吃掉标题宽度
    val showStatus = if (cached) {
        isCurrent || (showWordCount && !wordCount.isNullOrEmpty())
    } else {
        true
    }
    if (!showStatus) return

    val targetState = when {
        showWordCount && !wordCount.isNullOrEmpty() && cached -> TocStatus.WordCount
        isCurrent -> TocStatus.Current
        cached -> TocStatus.Empty
        else -> TocStatus.NotCached
    }

    AnimatedContent(
        targetState = targetState,
        transitionSpec = {
            (fadeIn(tween(200)) + scaleIn(initialScale = 0.8f)) togetherWith
                (fadeOut(tween(150)) + scaleOut(targetScale = 0.8f))
        },
        label = "tocChapterStatus",
    ) { state ->
        when (state) {
            // 已缓存且无可显示内容：留出与图标等宽的占位，保证右侧不对齐抖动
            TocStatus.Empty -> Box(Modifier.size(24.dp))
            TocStatus.Current -> Icon(
                imageVector = Icons.Rounded.LocationOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(24.dp),
            )
            TocStatus.WordCount -> Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = wordCount.orEmpty(),
                    // MD3 就是 9sp：胶囊只作弱提示，字号跟着正文会喧宾夺主
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
            }
            // 未缓存 = 点开要联网。旧实现用云朵图标，MD3 用下载图标，照 MD3
            TocStatus.NotCached -> Icon(
                imageVector = Icons.Outlined.DownloadForOffline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** [TocChapterStatus] 的可见状态，与 MD3 `StatusIcon` 的字符串 targetState 一一对应 */
private enum class TocStatus {
    WordCount,
    Current,
    Empty,
    NotCached,
}


/** [volumeIndex] 这个卷里有没有当前阅读章（决定卷头是否上色） */
private fun isChapterInVolume(
    chapters: List<BookChapter>,
    volumeIndex: Int,
    durChapterIndex: Int,
): Boolean {
    var inVolume = false
    for (item in chapters) {
        if (item.isVolume) inVolume = item.index == volumeIndex
        if (item.index == durChapterIndex) return inVolume
    }
    return false
}

/** 卷后面是否真的还有正文（末尾的空卷不画展开箭头） */
private fun hasChaptersAfter(chapters: List<BookChapter>, volumeIndex: Int): Boolean {
    var found = false
    for (item in chapters) {
        if (item.index == volumeIndex) {
            found = true
            continue
        }
        if (found) return !item.isVolume
    }
    return false
}

/**
 * 书签 Tab。
 *
 * 按 `chapterIndex` 分组，组头可折叠。与章节 Tab 相反，**默认全折叠、只展开当前阅读章**
 * （旧 `BookmarkAdapter.resetCollapsedChapters` 的行为）：书签少则几条、多则上百条，
 * 全展开会把当前章的书签冲到很远的地方。
 */
@Composable
private fun BookmarkTab(
    state: TocScreenState,
    collapsedChapters: List<Int>,
    onCollapsedChange: (List<Int>) -> Unit,
    onAction: (TocScreenAction) -> Unit,
) {
    val bookmarks = state.bookmarks
    if (bookmarks.isEmpty()) {
        EmptyContent(message = stringResource(R.string.empty))
        return
    }

    // 搜索时强制展开：命中的书签被折叠组藏起来，用户会以为搜不到
    val searching = state.query.isNotBlank()
    // 分组顺序沿用数据库返回顺序（flowByBook 已按章节先后排好），groupBy 保持插入序
    val groups = remember(bookmarks) { bookmarks.groupBy { it.chapterIndex } }

    val bookmarkListState = rememberLazyListState()
    // 滚动条与列表放在同一个 Box 里（问题 #7：同框滚动条）：
    // 与书架 / 订阅源管理页用同一个 VerticalScrollbar，滚动中显示、静止后淡出。
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = bookmarkListState,
            modifier = Modifier.fillMaxSize(),
            // 书签 Tab 没有底部信息条，但同样要让出导航栏：AppScaffold 的 contentWindowInsets=0，
            // 不补这段最后几条书签会压在导航键下。16dp 是原有的视觉留白下限。
            contentPadding = PaddingValues(bottom = 16.dp + navigationBarBottomInset),
        ) {
            groups.forEach { (chapterIndex, members) ->
                val collapsed = !searching && chapterIndex in collapsedChapters
                item(key = "bmh_$chapterIndex") {
                    BookmarkGroupRow(
                        chapterName = members.firstOrNull()?.chapterName.orEmpty(),
                        count = members.size,
                        collapsed = collapsed,
                        onClick = {
                            // 搜索期间折叠被强制忽略，点了也不写状态：否则退出搜索后状态错乱
                            if (searching) return@BookmarkGroupRow
                            onCollapsedChange(
                                if (chapterIndex in collapsedChapters) {
                                    collapsedChapters - chapterIndex
                                } else {
                                    collapsedChapters + chapterIndex
                                }
                            )
                        },
                    )
                }
                if (!collapsed) {
                    items(
                        items = members,
                        key = { "bm_${it.time}" },
                    ) { bookmark ->
                        val position = bookmarks.indexOf(bookmark)
                        BookmarkRow(
                            bookmark = bookmark,
                            isCurrent = chapterIndex == state.durChapterIndex,
                            onClick = {
                                onAction(TocScreenAction.OpenBookmark(bookmark, position))
                            },
                            onLongClick = {
                                onAction(TocScreenAction.EditBookmark(bookmark, position))
                            },
                        )
                    }
                }
            }
        }
        VerticalScrollbar(
            state = bookmarkListState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun BookmarkGroupRow(
    chapterName: String,
    count: Int,
    collapsed: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TocRowMinHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = chapterName,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            // 展开朝下(0°)、折叠朝右(-90°)
            modifier = Modifier
                .size(18.dp)
                .rotate(if (collapsed) -90f else 0f),
        )
    }
}

/**
 * 书签行。
 *
 * 结构照 MD3 `ui/widget/components/bookmark/BookmarkItem.kt` 的**内容层次**
 * （划线原文 → 备注），但**不再渲染章节名**（问题 4）：
 * 列表已经按章节分组，分组头 [BookmarkGroupRow] 上就写着章节名与条数，
 * 组内每条再重复一遍同一个章名，等于每组开头堆了 N 行完全相同的信息，
 * 真正要看的「划线原文」反而被压到更低的位置。用户实测指出这是冗余。
 *
 * 组内只保留与其他条目有差异的内容：
 * - 划线原文（bodyMedium，最多 2 行）
 * - 备注（bodyMedium 主色，最多 2 行）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkRow(
    bookmark: Bookmark,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (isCurrent) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
        } else {
            Color.Transparent
        },
        label = "bookmarkRowBackground",
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = stringResource(R.string.edit),
                onLongClickLabel = stringResource(R.string.edit),
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        color = backgroundColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TocRowMinHeight)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            // 章节名不再在这里重复：分组头已经显示了（问题 4）
            // bookmarkNoteCompact：文案紧凑口径抄 NG `AllBookmarkScreen.kt:477-497` ——
            // 摘录与备注里的原始换行一律压成空格，否则一段带换行的摘录会把行高撑到
            // NG 的两倍，整条书签看起来「特别大」（问题 #8）。
            if (bookmark.bookText.isNotEmpty()) {
                Text(
                    text = bookmark.bookText.replace('\n', ' ').trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                // 只有备注、没有划线原文的书签（备注型书签）：仍需至少一行文字，
                // 否则这一条会塌成一条只有底色的空行，点也点不到内容
                Text(
                    text = stringResource(R.string.bookmark),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (bookmark.content.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                // 备注降一档到 labelMedium（12sp）+ 单行：NG 同口径。
                // 备注是「补充说明」不是正文，原来 bodyMedium + 2 行时它比摘录还抢眼，
                // 用户实测反馈「书签备注预览太大」（问题 #8）。
                Text(
                    text = bookmark.content.replace('\n', ' ').trim(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 溢出菜单。
 *
 * 旧实现在 `TocActivity` 里挂了 14 个 `menu_toc_*` 项，靠 `onPrepareOptionsMenu`
 * 按 Tab 切可见性。Compose 里不必再分三组 XML：按 [selectedTab] 过滤即可，
 * 「哪些项在哪个 Tab 下出现」的语义不变。
 *
 * 可勾选项（替换规则、字数、折叠卷名、全书名、书签搜索范围）直接读 [state] 打勾，
 * 点完之后由 Activity 改配置并回灌 state，勾选态才会跟着变——这就是不在这里
 * 存本地 `remember` 的原因。
 */
@Composable
private fun TocOverflowMenu(
    selectedTab: TocTab,
    state: TocScreenState,
    bookmarkAllCollapsed: Boolean,
    onToggleBookmarkGroup: () -> Unit,
    onAction: (TocScreenAction) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val entry: @Composable (
                labelRes: Int,
                action: TocMenuAction?,
                checked: Boolean?,
                onClick: () -> Unit,
            ) -> Unit = { labelRes, action, checked, onClick ->
                DropdownMenuItem(
                    text = { Text(stringResource(labelRes)) },
                    onClick = {
                        expanded = false
                        if (action != null) {
                            onAction(TocScreenAction.Menu(action))
                        } else {
                            onClick()
                        }
                    },
                    trailingIcon = if (checked == true) {
                        {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        null
                    },
                )
            }

            if (selectedTab == TocTab.CHAPTERS) {
                entry(R.string.txt_toc_rule, TocMenuAction.TocRegex, null) {}
                entry(
                    R.string.split_long_chapter,
                    TocMenuAction.SplitLongChapter,
                    state.splitLongChapter,
                ) {}
                entry(R.string.reverse_toc, TocMenuAction.ReverseToc, null) {}
                HorizontalDivider()
                entry(R.string.use_replace, TocMenuAction.UseReplace, state.useReplace) {}
                entry(
                    R.string.load_word_count,
                    TocMenuAction.LoadWordCount,
                    state.loadWordCount,
                ) {}
                entry(
                    R.string.collapse_volume_name,
                    TocMenuAction.CollapseVolumeName,
                    state.collapseVolumeName,
                ) {}
                entry(
                    R.string.show_full_chapter_name,
                    TocMenuAction.ShowFullChapterName,
                    state.showFullChapterName,
                ) {}
            } else {
                entry(
                    if (bookmarkAllCollapsed) R.string.expand_all else R.string.collapse_all,
                    null,
                    null,
                    onToggleBookmarkGroup,
                )
                HorizontalDivider()
                entry(
                    R.string.bookmark_search_chapter_name,
                    TocMenuAction.BookmarkSearchChapterName,
                    state.bookmarkSearchChapterName,
                ) {}
                entry(
                    R.string.bookmark_search_book_text,
                    TocMenuAction.BookmarkSearchBookText,
                    state.bookmarkSearchBookText,
                ) {}
                entry(
                    R.string.bookmark_search_content,
                    TocMenuAction.BookmarkSearchContent,
                    state.bookmarkSearchContent,
                ) {}
                HorizontalDivider()
                entry(R.string.export, TocMenuAction.ExportBookmark, null) {}
                entry(R.string.export_md, TocMenuAction.ExportMarkdown, null) {}
            }
            HorizontalDivider()
            entry(R.string.log, TocMenuAction.Log, null) {}
        }
    }
}