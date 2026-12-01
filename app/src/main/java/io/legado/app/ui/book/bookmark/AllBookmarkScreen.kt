package io.legado.app.ui.book.bookmark

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import io.legado.app.R
import io.legado.app.data.entities.Bookmark
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.navigationBarBottomInset
import kotlin.math.roundToInt

/**
 * 「所有书签」页。
 *
 * 结构沿用 NG：顶栏（搜索 / 筛选 / 溢出菜单）+ 按书分组的时间线列表。
 * 视觉体系换成 Max 自己的页面级配色（[BookmarkColors]）与脚手架
 * （[AppScaffold] / [AppPageTopBar] / [AppSearchBar] / [AppModalBottomSheet]），
 * NG 的 `NgVisualSurface` / `NgFloatingSearchToolbar` / `NgExpandableActionMenu`
 * 在本仓不存在，也不打算为此引入一套并行的主题层。
 */

/** 页面能发出的全部动作，Activity 侧统一处理（导出、跳转、弹窗） */
internal sealed interface AllBookmarkScreenAction {
    data object Back : AllBookmarkScreenAction
    data object ExportJson : AllBookmarkScreenAction
    data object ExportMarkdown : AllBookmarkScreenAction
    data class QueryChanged(val query: String) : AllBookmarkScreenAction

    /** @param position 该书签在全量列表里的下标，编辑弹窗用它判断是否"可删除" */
    data class Open(val bookmark: Bookmark, val position: Int) : AllBookmarkScreenAction
    data class Edit(val bookmark: Bookmark, val position: Int) : AllBookmarkScreenAction

    // ---- 批量管理（第 8 项）----
    /** 批量态下切换某条书签的选中 */
    data class ToggleSelected(val time: Long) : AllBookmarkScreenAction

    /** 直接设定选中集合（全选 / 全不选） */
    data class SetSelected(val times: Set<Long>) : AllBookmarkScreenAction

    /** 退出批量态：同时清掉 ViewModel 里的选中 */
    data object ExitMultiSelect : AllBookmarkScreenAction
    /** 请求删除当前选中项，确认弹窗由 Activity 渲染 */
    data object RequestDeleteSelected : AllBookmarkScreenAction

    /**
     * 请求删除**单条**书签（卡片右滑）。
     *
     * 与 [RequestDeleteSelected] 共用同一个确认弹窗：单条删除只是 `listOf(bookmark)`，
     * 但若走批量那条路就得先把书签塞进选中集合，滑完一次卡片会保持"已选中"的外观，
     * 与用户以为的"滑一下就删掉"完全不符。
     */
    data class RequestDelete(val bookmark: Bookmark) : AllBookmarkScreenAction
}

/** 时间线列表项：分组头或书签条目 */
private sealed interface BookmarkTimelineItem {
    /** LazyColumn 的稳定 key */
    val stableKey: String

    data class Header(
        val book: BookmarkBookOption,
        val matchedCount: Int,
        val filtered: Boolean,
        val collapsed: Boolean,
        val firstGroup: Boolean,
    ) : BookmarkTimelineItem {
        override val stableKey: String = book.key
    }

    /**
     * 章节分组头，从属于它上面那条 [Header]（书）。
     *
     * 折叠是**真折叠**：折叠时其下条目根本不进列表，所以「全选」不会命中看不见的书签。
     */
    data class ChapterHeader(
        val key: String,
        val chapterIndex: Int,
        val chapterName: String,
        val matchedCount: Int,
        val totalCount: Int,
        val filtered: Boolean,
        val collapsed: Boolean,
    ) : BookmarkTimelineItem {
        override val stableKey: String = key
    }

    data class Entry(
        val bookmark: Bookmark,
        val position: Int,
        val firstInGroup: Boolean,
        val lastInGroup: Boolean,
        /**
         * 卡片是否自己显示章节名。
         *
         * 书下只有一章时没有章节头，章节名仍由卡片承担；有章节头时卡片再写一遍就是重复。
         */
        val showChapterName: Boolean,
        /**
         * 卡片是否自己显示书名。
         *
         * 只在**平铺模式**为 true（用户反馈「全部书签不要按书籍分组」）：
         * 那时列表里没有书头，不写书名就无法分辨这条书签出自哪本书。
         * 分组模式下恒为 false——书名已经在书头里写了一次。
         */
        val showBookName: Boolean = false,
    ) : BookmarkTimelineItem {
        override val stableKey: String = "bookmark:${bookmark.time}"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AllBookmarkScreen(
    bookmarks: List<Bookmark>,
    query: String,
    onAction: (AllBookmarkScreenAction) -> Unit,
    modifier: Modifier = Modifier,
    selectedTimes: Set<Long> = emptySet(),
    /**
     * 书内层模式：由「我的 → 书签」书架层点某本书进来时传入，页面只显示这本书的书签。
     *
     * 为什么不用普通的初始筛选值：书内层里「书」是页面身份而非筛选条件，
     * 筛选面板不该再让用户换书（换了就应该回书架层重选），
     * 因此本模式隐藏书籍选择行、清空条件时也保留这个键。
     */
    lockedBookKey: String? = null,
    /**
     * 平铺模式（用户反馈「全部书签不要按书籍分组」）。
     *
     * 为 true 时不渲染任何书头与章节头，所有书签连成一条平铺列表，
     * 每条卡片自带书名与章节名以便分辨出处。折叠、分组相关的面板在本模式下不出现。
     */
    flat: Boolean = false,
) {
    // 筛选条件用三个独立字段而不是一个 data class 装进 rememberSaveable：
    // AllBookmarkFilter 是 internal data class，进程重建时 Bundle 里没有它的 Parcelable/Saver
    var selectedBookKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedNoteFilter by rememberSaveable { mutableStateOf(BookmarkNoteFilter.ALL) }
    var selectedColor by rememberSaveable { mutableStateOf<Int?>(null) }
    // 书内层：书键来自参数，压制用户的书籍筛选（面板里也不给换书入口）
    val effectiveBookKey = lockedBookKey ?: selectedBookKey
    val filter = remember(effectiveBookKey, selectedNoteFilter, selectedColor) {
        AllBookmarkFilter(effectiveBookKey, selectedNoteFilter, selectedColor)
    }
    val normalizedQuery = query.trim()
    // 书内层里「锁定这本书」是页面身份，不算筛选条件：否则筛选按钮永远带红点、
    // 空态永远显示「没有符合当前条件的书签」、折叠状态还会被切成另一套
    val hasConditions = if (lockedBookKey != null) {
        selectedNoteFilter != BookmarkNoteFilter.ALL || selectedColor != null ||
            normalizedQuery.isNotEmpty()
    } else {
        filter.isActive || normalizedQuery.isNotEmpty()
    }

    // 批量管理态。multiSelectMode 独立于"选中数 > 0"：从溢出菜单进入时选中为空，
    // 也要显示选择态 UI 让用户点选；退出时两者一起清掉。
    var multiSelectMode by rememberSaveable { mutableStateOf(false) }
    val isSelectionMode = multiSelectMode || selectedTimes.isNotEmpty()

    // 折叠状态分两套：有条件时的折叠不应污染无条件的视图，清空条件后要回到原样
    var collapsedBookKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var filteredCollapsedBookKeys by rememberSaveable(
        selectedBookKey, selectedNoteFilter, selectedColor, normalizedQuery,
    ) { mutableStateOf(emptyList<String>()) }
    val collapsedKeys = if (hasConditions) filteredCollapsedBookKeys else collapsedBookKeys

    // 章节折叠另存一套：书的折叠键与章的折叠键虽然混不进彼此（键前缀不同），
    // 但「展开这本书」不该顺带把它下面每一章都展开，两级要能各走各的
    var collapsedChapterKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var filteredCollapsedChapterKeys by rememberSaveable(
        selectedBookKey, selectedNoteFilter, selectedColor, normalizedQuery,
    ) { mutableStateOf(emptyList<String>()) }
    val chapterCollapsedKeys =
        if (hasConditions) filteredCollapsedChapterKeys else collapsedChapterKeys

    val collection = remember(bookmarks, normalizedQuery, filter) {
        buildAllBookmarkCollection(bookmarks, normalizedQuery, filter)
    }
    val timelineItems = remember(
        collection.groups, collapsedKeys, chapterCollapsedKeys, hasConditions, lockedBookKey, flat,
    ) {
        buildBookmarkTimelineItems(
            groups = collection.groups,
            collapsedBookKeys = collapsedKeys.toSet(),
            collapsedChapterKeys = chapterCollapsedKeys.toSet(),
            filtered = hasConditions,
            // 书内层不画书名条：书名已经是顶栏标题，再画一遍就是同一句话出现两次
            showBookHeader = lockedBookKey == null,
            flat = flat,
        )
    }
    // 当前实际展开、因而可被"全选"命中的书签。折叠组里的条目不进这个集合，
    // 否则用户看到"全选"却把看不见的书签也删了。
    val visibleTimes = remember(timelineItems) {
        timelineItems
            .filterIsInstance<BookmarkTimelineItem.Entry>()
            .mapTo(linkedSetOf()) { it.bookmark.time }
    }
    val allVisibleSelected = visibleTimes.isNotEmpty() &&
        visibleTimes.all { it in selectedTimes }

    var showSearch by rememberSaveable { mutableStateOf(query.isNotBlank()) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    var showOverflowMenu by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // 条件变化后滚回顶部：分组结构整体换掉，停留在旧偏移会落到不相干的书上
    var previousConditions by remember { mutableStateOf(filter to normalizedQuery) }
    LaunchedEffect(filter, normalizedQuery) {
        val conditions = filter to normalizedQuery
        if (previousConditions != conditions) {
            previousConditions = conditions
            listState.scrollToItem(0)
        }
    }

    fun updateCollapsed(keys: List<String>) {
        if (hasConditions) filteredCollapsedBookKeys = keys else collapsedBookKeys = keys
    }

    fun updateCollapsedChapters(keys: List<String>) {
        if (hasConditions) filteredCollapsedChapterKeys = keys else collapsedChapterKeys = keys
    }

    fun closeTransientUi() {
        focusManager.clearFocus()
        keyboardController?.hide()
        showOverflowMenu = false
        showFilterSheet = false
    }

    // 批量态下返回键先退出批量态，而不是直接离开页面
    BackHandler(enabled = isSelectionMode) {
        multiSelectMode = false
        onAction(AllBookmarkScreenAction.ExitMultiSelect)
    }

    AppScaffold(
        modifier = modifier,
        topBar = {
            // 书内层的标题就是书名（副标题是这本书的书签数），不是「所有书签」
            val lockedBook = remember(bookmarks, lockedBookKey) {
                lockedBookKey?.let { key ->
                    bookmarks.firstOrNull {
                        bookmarkBookKey(it.bookName, it.bookAuthor) == key
                    }
                }
            }
            val scopeBookmarks = remember(bookmarks, lockedBookKey) {
                if (lockedBookKey == null) {
                    bookmarks
                } else {
                    bookmarks.filter {
                        bookmarkBookKey(it.bookName, it.bookAuthor) == lockedBookKey
                    }
                }
            }
            AppPageTopBar(
                title = if (isSelectionMode) {
                    stringResource(R.string.selected, selectedTimes.size)
                } else {
                    lockedBook?.bookName ?: stringResource(R.string.all_bookmark)
                },
                subtitle = if (isSelectionMode) {
                    stringResource(R.string.select_count, selectedTimes.size, bookmarks.size)
                } else {
                    stringResource(R.string.all_bookmark_count, scopeBookmarks.size)
                },
                onBackClick = {
                    if (isSelectionMode) {
                        multiSelectMode = false
                        onAction(AllBookmarkScreenAction.ExitMultiSelect)
                    } else {
                        onAction(AllBookmarkScreenAction.Back)
                    }
                },
                backIcon = if (isSelectionMode) {
                    Icons.Default.Close
                } else {
                    Icons.AutoMirrored.Filled.ArrowBack
                },
                backContentDescription = stringResource(
                    if (isSelectionMode) R.string.cancel else R.string.back
                ),
                actions = {
                    if (isSelectionMode) {
                        // 批量态：全选/全不选 + 删除。搜索、筛选与溢出菜单在此态无意义，整体隐藏
                        IconButton(onClick = {
                            onAction(
                                AllBookmarkScreenAction.SetSelected(
                                    if (allVisibleSelected) emptySet() else visibleTimes
                                )
                            )
                        }) {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = stringResource(
                                    if (allVisibleSelected) R.string.un_select_all
                                    else R.string.select_all
                                ),
                                tint = if (allVisibleSelected) {
                                    bookmarkAccentColor()
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                        IconButton(
                            enabled = selectedTimes.isNotEmpty(),
                            onClick = {
                                onAction(AllBookmarkScreenAction.RequestDeleteSelected)
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteForever,
                                contentDescription = stringResource(R.string.delete),
                                tint = if (selectedTimes.isNotEmpty()) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    bookmarkMutedIconTint()
                                },
                            )
                        }
                    } else {
                        IconButton(onClick = {
                            showSearch = !showSearch
                            if (!showSearch && normalizedQuery.isNotEmpty()) {
                                onAction(AllBookmarkScreenAction.QueryChanged(""))
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = stringResource(R.string.search),
                            )
                        }
                        // 筛选按钮：条件生效时图标染色 + 右上角红点
                        IconButton(onClick = {
                            closeTransientUi()
                            showFilterSheet = true
                        }) {
                            Box {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = stringResource(
                                        if (filter.isActive) R.string.all_bookmark_filter_active
                                        else R.string.all_bookmark_filter_title
                                    ),
                                    tint = if (filter.isActive) {
                                        bookmarkAccentColor()
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                if (filter.isActive) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 5.dp, end = 5.dp)
                                            .size(5.dp)
                                            .background(bookmarkAccentColor(), CircleShape)
                                    )
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = {
                                closeTransientUi()
                                showOverflowMenu = true
                            }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.menu),
                                )
                            }
                            DropdownMenu(
                                modifier = Modifier.eInkGrayscale(),
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.all_bookmark_multi_select)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.DoneAll,
                                            contentDescription = null,
                                        )
                                    },
                                    enabled = timelineItems.isNotEmpty(),
                                    onClick = {
                                        showOverflowMenu = false
                                        multiSelectMode = true
                                    },
                                )
                                HorizontalDivider()
                                val allCollapsed = collection.groups.isNotEmpty() &&
                                    collection.groups.all { it.book.key in collapsedKeys }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (allCollapsed) R.string.expand_all else R.string.collapse_all
                                            )
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (allCollapsed) {
                                                Icons.Default.ExpandLess
                                            } else {
                                                Icons.Default.ExpandMore
                                            },
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        if (allCollapsed) {
                                            updateCollapsed(emptyList())
                                            updateCollapsedChapters(emptyList())
                                        } else {
                                            updateCollapsed(collection.groups.map { it.book.key })
                                            // 章节折叠态一并写上：只折书不折章的话，
                                            // 下次展开某本书会看到它下面所有章节摊开，
                                            // 与「全部折叠」的语义不符
                                            updateCollapsedChapters(
                                                collection.groups.flatMap { group ->
                                                    group.chapters.map { it.key }
                                                }
                                            )
                                        }
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onAction(AllBookmarkScreenAction.ExportJson)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export_md)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onAction(AllBookmarkScreenAction.ExportMarkdown)
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            AnimatedVisibility(visible = showSearch && !isSelectionMode) {
                AppSearchBar(
                    query = query,
                    onQueryChange = { onAction(AllBookmarkScreenAction.QueryChanged(it)) },
                    hint = stringResource(R.string.all_bookmark_search_hint),
                )
            }
            if (timelineItems.isEmpty()) {
                BookmarkEmptyState(
                    searching = hasConditions,
                    onClearConditions = if (hasConditions) {
                        {
                            selectedBookKey = null
                            selectedNoteFilter = BookmarkNoteFilter.ALL
                            selectedColor = null
                            onAction(AllBookmarkScreenAction.QueryChanged(""))
                        }
                    } else null,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        top = 6.dp,
                        end = 14.dp,
                        bottom = 14.dp + navigationBarBottomInset,
                    ),
                ) {
                    items(
                        items = timelineItems,
                        key = BookmarkTimelineItem::stableKey,
                        contentType = {
                            when (it) {
                                is BookmarkTimelineItem.Header -> "bookmark_group"
                                is BookmarkTimelineItem.ChapterHeader -> "bookmark_chapter"
                                is BookmarkTimelineItem.Entry -> "bookmark_entry"
                            }
                        },
                    ) { item ->
                        when (item) {
                            is BookmarkTimelineItem.Header -> BookmarkBookHeader(item) {
                                updateCollapsed(
                                    if (item.collapsed) collapsedKeys - item.book.key
                                    else collapsedKeys + item.book.key
                                )
                            }

                            is BookmarkTimelineItem.ChapterHeader -> BookmarkChapterHeader(item) {
                                updateCollapsedChapters(
                                    if (item.collapsed) chapterCollapsedKeys - item.key
                                    else chapterCollapsedKeys + item.key
                                )
                            }

                            is BookmarkTimelineItem.Entry -> BookmarkTimelineCard(
                                item = item,
                                selectionMode = isSelectionMode,
                                selected = item.bookmark.time in selectedTimes,
                                onAction = onAction,
                            )
                        }
                    }
                }
            }
        }
    }

    BookmarkFilterSheet(
        show = showFilterSheet,
        onDismissRequest = { showFilterSheet = false },
        filter = filter,
        collection = collection,
        // 书内层不给换书入口：书是页面身份，换书应该退回书架层重选
        lockedBookKey = lockedBookKey,
        onFilterChanged = { value ->
            selectedBookKey = value.bookKey
            selectedNoteFilter = value.noteFilter
            selectedColor = value.color
        },
    )
}

/** 分组头：书名 · 作者 + 命中计数 + 折叠箭头 */
@Composable
private fun BookmarkBookHeader(item: BookmarkTimelineItem.Header, onToggle: () -> Unit) {
    val accent = bookmarkAccentColor()
    val secondary = bookmarkSecondaryTextColor()
    val expandedDescription = stringResource(
        if (item.collapsed) R.string.all_bookmark_collapsed else R.string.all_bookmark_expanded
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .semantics { stateDescription = expandedDescription }
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(
                start = 2.dp,
                top = if (item.firstGroup) 4.dp else 12.dp,
                end = 2.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = bookmarkGroupTitle(
                bookName = item.book.bookName,
                bookAuthor = item.book.bookAuthor,
                primary = accent,
                secondary = secondary,
            ),
            modifier = Modifier.weight(1f),
            fontSize = 16.sp,
            lineHeight = 21.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (item.filtered) {
                stringResource(
                    R.string.all_bookmark_filtered_count,
                    item.matchedCount,
                    item.book.count,
                )
            } else {
                stringResource(R.string.all_bookmark_count, item.book.count)
            },
            color = secondary.copy(alpha = 0.72f),
            fontSize = 11.sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = if (item.collapsed) {
                Icons.AutoMirrored.Filled.ArrowRight
            } else {
                Icons.Default.ExpandMore
            },
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = secondary.copy(alpha = 0.72f),
        )
    }
}

/**
 * 章节分组头：章节名 + 条数 + 折叠箭头。
 *
 * 层级靠**字号与粗细**拉开，不靠压暗：书名条由 [BookmarkBookHeader] 承担（书内层不画），
 * 所以章节头就是这一层的主标题，章节名用强调色（用户 #9 的明确要求），
 * 条数与箭头才降到次要色。原来整行都是次要色，在书内层里看不出"这一章是标题"。
 */
@Composable
private fun BookmarkChapterHeader(
    item: BookmarkTimelineItem.ChapterHeader,
    onToggle: () -> Unit,
) {
    val accent = bookmarkAccentColor()
    val secondary = bookmarkSecondaryTextColor()
    val expandedDescription = stringResource(
        if (item.collapsed) R.string.all_bookmark_collapsed else R.string.all_bookmark_expanded
    )
    // 老备份包 / 异常数据里章节名可能是空的，退回「章 N」，与目录侧书签栏
    // （BookmarkAdapter 里 `getString(R.string.chapter) + " " + (index + 1)`）同口径，
    // 不新增字符串资源
    val chapterLabel = stringResource(R.string.chapter)
    val title = item.chapterName.ifBlank { "$chapterLabel ${item.chapterIndex + 1}" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .semantics { stateDescription = expandedDescription }
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(start = 30.dp, end = 2.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 章名前的短竖条：碰撞到分组边界时给一个不用读文字的锚点，
        // 与左侧时间线导轨同色，视觉上"这一章从这里开始"
        Box(
            modifier = Modifier
                .size(width = 2.dp, height = 12.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(accent.copy(alpha = 0.9f)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = accent,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (item.filtered) {
                stringResource(
                    R.string.all_bookmark_filtered_count,
                    item.matchedCount,
                    item.totalCount,
                )
            } else {
                stringResource(R.string.all_bookmark_count, item.matchedCount)
            },
            color = secondary.copy(alpha = 0.72f),
            fontSize = 11.sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = if (item.collapsed) {
                Icons.AutoMirrored.Filled.ArrowRight
            } else {
                Icons.Default.ExpandMore
            },
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = secondary.copy(alpha = 0.72f),
        )
    }
}

/** 书名加粗强调色、作者常规次要色，拼成一行 */
private fun bookmarkGroupTitle(
    bookName: String,
    bookAuthor: String,
    primary: Color,
    secondary: Color,
): AnnotatedString = buildAnnotatedString {
    pushStyle(SpanStyle(color = primary, fontWeight = FontWeight.Bold))
    append(bookName)
    pop()
    if (bookAuthor.isNotBlank()) {
        pushStyle(SpanStyle(color = secondary, fontWeight = FontWeight.Normal))
        append(" · ")
        append(bookAuthor)
        pop()
    }
}

/** 书签卡片：左侧时间线导轨 + 右侧内容卡，点击跳转、长按编辑 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkTimelineCard(
    item: BookmarkTimelineItem.Entry,
    selectionMode: Boolean,
    selected: Boolean,
    onAction: (AllBookmarkScreenAction) -> Unit,
) {
    // 批量态下关掉滑动：此时每一行的语义是"勾选"，横向拖会与"点一下就选中"打架
    if (selectionMode) {
        BookmarkTimelineCardContent(
            item = item,
            selectionMode = true,
            selected = selected,
            onAction = onAction,
        )
        return
    }
    BookmarkSwipeableCard(
        onSwipeLeft = { onAction(AllBookmarkScreenAction.Edit(item.bookmark, item.position)) },
        onSwipeRight = { onAction(AllBookmarkScreenAction.RequestDelete(item.bookmark)) },
    ) {
        BookmarkTimelineCardContent(
            item = item,
            selectionMode = false,
            selected = false,
            onAction = onAction,
        )
    }
}

/**
 * 卡片的左右滑动：
 * - 左滑 → 编辑（打开 [BookmarkDialog]，与长按等价）；
 * - 右滑 → 请求删除（走 [AllBookmarkScreenAction.RequestDelete]，由 Activity 弹二次确认）。
 *
 * 为什么不用 material3 的 `SwipeToDismissBox`：它的语义是"滑完这一项就不存在了"，
 * 而我们两侧的动作一个不删数据、另一个还要二次确认，用它得先把
 * `confirmValueChange` 全部拦掉再把值 reset 回去，等于绕着它的状态机走一圈；
 * 自己量一个位移量反而更直白，也不会随 material3 版本变化（1.4.0 里两组重载已标废弃）。
 *
 * 阈值取卡片宽度的 28%：太小会在竖向滚动的斜向手势里误触，太大又滑不动
 * （单手拇指在 6 寸屏上的舒适行程大约就是屏宽的 1/4）。
 */
@Composable
private fun BookmarkSwipeableCard(
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    content: @Composable () -> Unit,
) {
    // 位移量用 Float 存 px：手势回调本身就是 px，避免每帧 dp↔px 换算
    var offsetX by remember { mutableStateOf(0f) }
    var widthPx by remember { mutableStateOf(0) }
    val threshold = widthPx * SwipeTriggerFraction
    val accent = bookmarkAccentColor()
    val errorColor = MaterialTheme.colorScheme.error
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width },
    ) {
        // 滑动时从底下透出的动作提示：右滑（正位移）是删除，左滑（负位移）是编辑。
        // 提示用 matchParentSize 铺满整张卡而无视内容高度——它是估尺寸的参照物之一，
        // 若让它参与测量，卡片高度会随提示行高变化。
        if (offsetX > 0f) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterStart) {
                SwipeHint(
                    icon = Icons.Default.DeleteForever,
                    label = stringResource(R.string.delete),
                    tint = errorColor,
                    alpha = (offsetX / threshold).coerceIn(0f, 1f),
                )
            }
        } else if (offsetX < 0f) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                SwipeHint(
                    icon = Icons.Default.Edit,
                    label = stringResource(R.string.edit),
                    tint = accent,
                    alpha = (-offsetX / threshold).coerceIn(0f, 1f),
                )
            }
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            // 松手先归位：动作要么只是弹窗（编辑）、要么还要二次确认（删除），
                            // 两种都不该让卡片停在半滑出的状态
                            val current = offsetX
                            offsetX = 0f
                            when {
                                threshold <= 0f -> Unit
                                current >= threshold -> onSwipeRight()
                                current <= -threshold -> onSwipeLeft()
                            }
                        },
                        onDragCancel = { offsetX = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            // 只吃水平分量：竖向列表还在滚动时别把手指抢过来
                            change.consume()
                            offsetX = (offsetX + dragAmount).coerceIn(
                                -widthPx * SwipeMaxFraction,
                                widthPx * SwipeMaxFraction,
                            )
                        },
                    )
                },
        ) {
            content()
        }
    }
}

/** 滑动手势露出的一侧提示（图标 + 文案），alpha 随位移增长 */
@Composable
private fun SwipeHint(
    icon: ImageVector,
    label: String,
    tint: Color,
    alpha: Float,
) {
    Row(
        modifier = Modifier.padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint.copy(alpha = alpha),
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = tint.copy(alpha = alpha),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 滑过卡片宽度的这个比例才触发动作 */
private const val SwipeTriggerFraction = 0.28f

/** 卡片最多能拖出自身宽度的这个比例（留一点边界感，避免整张卡滑出屏幕） */
private const val SwipeMaxFraction = 0.45f

/** 卡片本体（导轨 + 内容卡），与滑动层分开，便于批量态直接复用 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkTimelineCardContent(
    item: BookmarkTimelineItem.Entry,
    selectionMode: Boolean,
    selected: Boolean,
    onAction: (AllBookmarkScreenAction) -> Unit,
) {
    val bookmark = item.bookmark
    val cardShape = RoundedCornerShape(10.dp)
    val contentColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = bookmarkSecondaryTextColor()
    val accentColor = bookmarkAccentColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        if (selectionMode) {
            // 批量态下导轨换成勾选框：位置、宽度与导轨一致，列表不会左右跳动。
            // onCheckedChange 传 null —— 勾选框只做视觉呈现，命中区域是整张卡片。
            Box(
                modifier = Modifier
                    .width(30.dp)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier.size(19.dp),
                )
            }
        } else {
            BookmarkTimelineRail(
                firstInGroup = item.firstInGroup,
                lastInGroup = item.lastInGroup,
                modifier = Modifier
                    .width(30.dp)
                    .fillMaxHeight(),
            )
        }
        Surface(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = 8.dp)
                .clip(cardShape)
                .combinedClickable(
                    onClick = {
                        if (selectionMode) {
                            onAction(AllBookmarkScreenAction.ToggleSelected(bookmark.time))
                        } else {
                            onAction(AllBookmarkScreenAction.Open(bookmark, item.position))
                        }
                    },
                    onLongClickLabel = stringResource(R.string.edit),
                    onLongClick = {
                        // 批量态下长按不再弹编辑框：此时长按的唯一语义是选中/取消选中
                        if (selectionMode) {
                            onAction(AllBookmarkScreenAction.ToggleSelected(bookmark.time))
                        } else {
                            onAction(AllBookmarkScreenAction.Edit(bookmark, item.position))
                        }
                    },
                ),
            shape = cardShape,
            color = bookmarkCardContainerColor(),
            contentColor = contentColor,
            border = bookmarkCardBorder(selected),
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(
                    start = 14.dp,
                    top = 11.dp,
                    end = 14.dp,
                    bottom = 10.dp,
                ),
            ) {
                // 平铺模式下没有书头，书名必须由卡片自己显示（用户反馈：全部书签不分组）。
                // 放在章节名**上方**、用更小的字号与更弱的颜色，形成「书名 › 章节名」的层级：
                // 书名是出处标识，章节名才是这条书签的定位，主次要分清。
                // 分组模式下 showBookName 恒为 false，这里整段跳过，观感一字不改。
                if (item.showBookName && bookmark.bookName.isNotBlank()) {
                    Text(
                        text = bookmark.bookName,
                        modifier = Modifier.padding(bottom = 2.dp),
                        color = mutedColor.copy(alpha = 0.86f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // 章节名已由章节头承载时不再重复一遍（同目录侧书签栏的处理）；
                // 整行一起跳过，否则色点会孤零零浮在卡片顶部
                if (item.showChapterName) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = bookmark.chapterName,
                            modifier = Modifier.weight(1f, fill = false),
                            color = contentColor,
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 高亮条目在标题右侧挂一个色点，和筛选面板的色块同色
                        if (bookmark.isTextHighlight) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(bookmark.highlightColor))
                            )
                        }
                    }
                }
                if (bookmark.bookText.isNotBlank()) {
                    Text(
                        text = bookmark.bookText.replace('\n', ' ').trim(),
                        modifier = Modifier.padding(top = 5.dp),
                        color = contentColor.copy(alpha = 0.82f),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (bookmark.content.isNotBlank()) {
                    Text(
                        text = bookmark.content.replace('\n', ' ').trim(),
                        modifier = Modifier.padding(top = 5.dp),
                        color = accentColor.copy(alpha = 0.86f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(
                        R.string.all_bookmark_position,
                        bookmark.chapterIndex.coerceAtLeast(0) + 1,
                        bookmark.chapterPos.coerceAtLeast(0),
                    ),
                    modifier = Modifier.padding(top = 5.dp),
                    color = mutedColor.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 时间线导轨：一条竖线 + 一个圆点。
 *
 * 组内首项竖线从圆点起、末项到圆点止，中间项贯穿，视觉上把同书书签串成一条线。
 * 节点内圈用卡片色盖住竖线，避免线穿过圆心。
 */
@Composable
private fun BookmarkTimelineRail(
    firstInGroup: Boolean,
    lastInGroup: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = bookmarkAccentColor()
    val nodeSurface = bookmarkCardContainerColor()
    Canvas(modifier = modifier) {
        val x = size.width / 2f
        val nodeY = 22.dp.toPx().coerceAtMost(size.height / 2f)
        drawLine(
            color = accent.copy(alpha = 0.74f),
            start = Offset(x, if (firstInGroup) nodeY else 0f),
            end = Offset(x, if (lastInGroup) nodeY else size.height),
            strokeWidth = 1.25.dp.toPx(),
        )
        drawCircle(
            color = nodeSurface,
            radius = 7.dp.toPx(),
            center = Offset(x, nodeY),
        )
        drawCircle(
            color = accent,
            radius = 5.dp.toPx(),
            center = Offset(x, nodeY),
        )
        drawCircle(
            color = nodeSurface.copy(alpha = 0.70f),
            radius = 5.dp.toPx(),
            center = Offset(x, nodeY),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

/** 空状态：区分"没书签"与"条件太窄"，后者给出清空入口 */
@Composable
private fun BookmarkEmptyState(searching: Boolean, onClearConditions: (() -> Unit)?) {
    val mutedColor = bookmarkSecondaryTextColor()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_bookmark),
            contentDescription = null,
            modifier = Modifier.size(30.dp),
            tint = bookmarkAccentColor(),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(
                if (searching) R.string.all_bookmark_filter_empty else R.string.all_bookmark_empty
            ),
            color = mutedColor,
            fontSize = 14.sp,
        )
        if (onClearConditions != null) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onClearConditions) {
                Text(
                    text = stringResource(R.string.all_bookmark_filter_clear_conditions),
                    color = bookmarkAccentColor(),
                )
            }
        }
    }
}

/**
 * 分组 + 折叠状态 → 扁平列表项。
 *
 * 两级折叠：书头下面按章再插一层章节头，折叠的那一级其下条目**根本不进列表**
 * （不是靠隐藏视图），所以时间线导轨不会留出空档，「全选」也命中不到看不见的书签。
 *
 * @param flat 平铺模式（用户反馈「全部书签不要按书籍分组」）。
 *   为 true 时**不插任何分组头**——书头与章节头都不进列表，所有书签按原始顺序
 *   连成一条，`firstInGroup` / `lastInGroup` 只按「整条列表的首尾」计算，
 *   让时间线导轨串成一根完整的竖线。因为丢了分组头，每条卡片必须自带
 *   书名与章节名（`showChapterName = true` 在卡片里同时渲染两者，
 *   见 [BookmarkCard] 对 `flat` 的处理），否则用户分不清出处。
 *   折叠参数在平铺模式下无意义（没有头可点），一律忽略。
 */
private fun buildBookmarkTimelineItems(
    groups: List<BookmarkTimelineGroup>,
    collapsedBookKeys: Set<String>,
    collapsedChapterKeys: Set<String>,
    filtered: Boolean,
    showBookHeader: Boolean = true,
    flat: Boolean = false,
): List<BookmarkTimelineItem> {
    // 平铺：跳过全部头，直接按 groups 的原始顺序摊平。
    // 不做排序——groups 已经由 buildAllBookmarkCollection 按时间处理过，
    // 这里再排一次会与分组模式的顺序不一致，用户切换模式时会觉得「乱了」。
    if (flat) {
        val all = groups.flatMap { it.matches }
        return all.mapIndexed { index, indexedBookmark ->
            BookmarkTimelineItem.Entry(
                bookmark = indexedBookmark.value,
                position = indexedBookmark.index,
                firstInGroup = index == 0,
                lastInGroup = index == all.lastIndex,
                // 平铺没有章节头，章节名必须由卡片自己显示
                showChapterName = true,
                // 新增：平铺模式卡片还要显示书名
                showBookName = true,
            )
        }
    }
    return buildList {
        groups.forEachIndexed { groupIndex, group ->
            val collapsed = showBookHeader && group.book.key in collapsedBookKeys
            if (showBookHeader) {
                add(
                    BookmarkTimelineItem.Header(
                        book = group.book,
                        matchedCount = group.matches.size,
                        filtered = filtered,
                        collapsed = collapsed,
                        firstGroup = groupIndex == 0,
                    )
                )
                if (collapsed) return@forEachIndexed
            }

            // 只有一章的书不插章节头：书头下面紧跟一条同名章节头是纯重复。
            // 这时章节名交回卡片自己显示（showChapterName = true），信息一条不少。
            if (!group.hasMultipleChapters) {
                group.matches.forEachIndexed { itemIndex, indexedBookmark ->
                    add(
                        BookmarkTimelineItem.Entry(
                            bookmark = indexedBookmark.value,
                            position = indexedBookmark.index,
                            firstInGroup = itemIndex == 0,
                            lastInGroup = itemIndex == group.matches.lastIndex,
                            showChapterName = true,
                        )
                    )
                }
                return@forEachIndexed
            }

            group.chapters.forEach { chapter ->
                val chapterCollapsed = chapter.key in collapsedChapterKeys
                add(
                    BookmarkTimelineItem.ChapterHeader(
                        key = chapter.key,
                        chapterIndex = chapter.chapterIndex,
                        chapterName = chapter.chapterName,
                        matchedCount = chapter.matches.size,
                        totalCount = chapter.totalCount,
                        filtered = filtered,
                        collapsed = chapterCollapsed,
                    )
                )
                if (chapterCollapsed) return@forEach
                // 导轨的「首项 / 末项」按**所在章节**算：一条竖线串的是同一章内的书签，
                // 跨章连成一条会把两个章节头之间的空隙也画进线里
                chapter.matches.forEachIndexed { itemIndex, indexedBookmark ->
                    add(
                        BookmarkTimelineItem.Entry(
                            bookmark = indexedBookmark.value,
                            position = indexedBookmark.index,
                            firstInGroup = itemIndex == 0,
                            lastInGroup = itemIndex == chapter.matches.lastIndex,
                            showChapterName = false,
                        )
                    )
                }
            }
        }
    }
}