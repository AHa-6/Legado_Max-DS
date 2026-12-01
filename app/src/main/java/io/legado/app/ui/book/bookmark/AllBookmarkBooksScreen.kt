package io.legado.app.ui.book.bookmark

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.AppBookCover
import io.legado.app.ui.widget.components.EmptyContent
import io.legado.app.ui.widget.components.VerticalScrollbar
import io.legado.app.ui.widget.components.navigationBarBottomInset
import io.legado.app.data.entities.Book
import androidx.compose.material3.ExperimentalMaterial3Api

/**
 * 「我的 → 书签」的第一层：按书聚合的书签书架（问题 #9）。
 *
 * 为什么要有这一层：直接用 [AllBookmarkScreen] 会把**所有书的所有书签**摊成一个长列表，
 * 书一多就完全没法定位「我想看某本书的划线」。用户要求改成书架式：先按书浏览，
 * 点进某本书再看它的书签——与阅读页目录里的「书签」Tab 语义一致。
 *
 * 两种版式（用户指定，切换入口在右上角「更多」里）：
 * - [BookmarkBooksLayout.LIST]：一行一本，左封面 + 右书名/作者/书签数；
 * - [BookmarkBooksLayout.GRID]：一行三个宫格，封面在上、书名在下（书架宫格同款）。
 *
 * 章节名（即分组名）在下一层 [AllBookmarkScreen] 里用**强调色**显示，见那里的
 * `BookmarkGroupRow`；本页只负责「选书」。
 */
internal enum class BookmarkBooksLayout { LIST, GRID }

/**
 * 一笔「这本书有多少书签」的展示模型。
 *
 * @param book 数据库里的书。书可能已被删除（书签是独立表，不随书级联删除），
 *   为 null 时本页仍要能显示——用书签名/作者名兜底，无法显示封面。
 * @param bookmarkCount 该书下的书签条数
 */
internal data class BookmarkBookEntry(
    val bookName: String,
    val bookAuthor: String,
    val bookmarkCount: Int,
    val book: Book?,
) {
    /** 封面身份：书在库里就用 bookUrl（能命中封面图集），否则退化成书名键 */
    val coverIdentity: String get() = book?.bookUrl ?: "bookmarkBook:$bookName\u0000$bookAuthor"
}

/** 页面动作：本层真正需要的三个 */
internal sealed interface AllBookmarkBooksAction {
    data object Back : AllBookmarkBooksAction
    data class OpenBook(val entry: BookmarkBookEntry) : AllBookmarkBooksAction

    /**
     * 进入跨书时间线（原「所有书签」视图）。
     *
     * 书架层取代了原来的全局列表成为默认页，但批量管理、导出、跨书搜索这些
     * 全局能力不能跟着消失——它们放在「更多」里，需要时再进。
     */
    data object ShowAll : AllBookmarkBooksAction

    /**
     * 进入平铺列表（用户反馈第 1 项：「列出全部书签，不以书籍为分组」）。
     *
     * 与 [ShowAll] 的区别只有渲染方式：ShowAll 仍按「书 → 章」两级分组，
     * 适合按出处找回；ShowFlat 去掉全部头，一条书签一张卡，适合通读与快速定位。
     */
    data object ShowFlat : AllBookmarkBooksAction
}

/**
 * 书签书架页。
 *
 * @param entries 按书聚合后的列表，顺序由调用方决定（当前按书签名排序）
 * @param layout 当前版式，由调用方持久化
 * @param onLayoutChange 用户切换版式
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun AllBookmarkBooksScreen(
    modifier: Modifier = Modifier,
    entries: List<BookmarkBookEntry>,
    query: String,
    onQueryChange: (String) -> Unit,
    layout: BookmarkBooksLayout,
    onLayoutChange: (BookmarkBooksLayout) -> Unit,
    onAction: (AllBookmarkBooksAction) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    BackHandler { onAction(AllBookmarkBooksAction.Back) }
    // 空态也走 AppScaffold：顶栏的返回键必须一直在，否则用户进了空页退不出去
    AppScaffold(
        modifier = modifier,
        topBar = {
            Column {
                AppPageTopBar(
                    title = stringResource(R.string.bookmark),
                    onBackClick = { onAction(AllBookmarkBooksAction.Back) },
                    actions = {
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.more_menu),
                                )
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.all_bookmark)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.ViewList,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAction(AllBookmarkBooksAction.ShowAll)
                                    },
                                )
                                // 平铺列表（用户反馈第 1 项）：与上一项并列，
                                // 后者按书分组、这一项不分组，用户按习惯二选一
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.all_bookmark_flat)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.ViewList,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAction(AllBookmarkBooksAction.ShowFlat)
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.layout_list)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.ViewList,
                                            contentDescription = null,
                                            tint = if (layout == BookmarkBooksLayout.LIST) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onLayoutChange(BookmarkBooksLayout.LIST)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.layout_grid3)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.GridView,
                                            contentDescription = null,
                                            tint = if (layout == BookmarkBooksLayout.GRID) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onLayoutChange(BookmarkBooksLayout.GRID)
                                    },
                                )
                            }
                        }
                    },
                )
                AppSearchBar(
                    query = query,
                    onQueryChange = onQueryChange,
                    hint = stringResource(R.string.all_bookmark_search_hint),
                )
            }
        },
    ) { padding ->
        if (entries.isEmpty()) {
            EmptyContent(
                modifier = Modifier.padding(padding),
                message = stringResource(R.string.empty),
            )
            return@AppScaffold
        }
        when (layout) {
            BookmarkBooksLayout.LIST -> BookmarkBooksList(
                entries = entries,
                padding = padding,
                onOpen = { onAction(AllBookmarkBooksAction.OpenBook(it)) },
            )

            BookmarkBooksLayout.GRID -> BookmarkBooksGrid(
                entries = entries,
                padding = padding,
                onOpen = { onAction(AllBookmarkBooksAction.OpenBook(it)) },
            )
        }
    }
}

@Composable
private fun BookmarkBooksList(
    entries: List<BookmarkBookEntry>,
    padding: PaddingValues,
    onOpen: (BookmarkBookEntry) -> Unit,
) {
    val listState = rememberLazyListState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 4.dp,
                bottom = 16.dp + navigationBarBottomInset,
            ),
        ) {
            items(items = entries, key = { "${it.bookName}\u0000${it.bookAuthor}" }) { entry ->
                BookmarkBookRow(entry = entry, onClick = { onOpen(entry) })
            }
        }
        VerticalScrollbar(
            state = listState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxSize(),
        )
    }
}

@Composable
private fun BookmarkBookRow(
    entry: BookmarkBookEntry,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppBookCover(
            modifier = Modifier
                .width(48.dp)
                .aspectRatio(1f / 1.4f)
                .clip(RoundedCornerShape(4.dp)),
            name = entry.bookName,
            author = entry.bookAuthor,
            coverPath = entry.book?.getDisplayCover(),
            galleryIdentity = entry.coverIdentity,
            sourceOrigin = entry.book?.origin,
            contentDescription = entry.bookName,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.bookName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = entry.bookAuthor,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = entry.bookmarkCount.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkBooksGrid(
    entries: List<BookmarkBookEntry>,
    padding: PaddingValues,
    onOpen: (BookmarkBookEntry) -> Unit,
) {
    val gridState = rememberLazyGridState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 16.dp + navigationBarBottomInset,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = entries, key = { "${it.bookName}\u0000${it.bookAuthor}" }) { entry ->
                BookmarkBookGridItem(entry = entry, onClick = { onOpen(entry) })
            }
        }
        VerticalScrollbar(
            state = gridState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxSize(),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkBookGridItem(
    entry: BookmarkBookEntry,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick),
    ) {
        Box {
            AppBookCover(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f / 1.4f)
                    .clip(RoundedCornerShape(6.dp)),
                name = entry.bookName,
                author = entry.bookAuthor,
                coverPath = entry.book?.getDisplayCover(),
                galleryIdentity = entry.coverIdentity,
                sourceOrigin = entry.book?.origin,
                contentDescription = entry.bookName,
            )
            // 书签条数角标：宫格里没地方放文字行，数量压在封面右上
            Text(
                text = entry.bookmarkCount.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = entry.bookName,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}