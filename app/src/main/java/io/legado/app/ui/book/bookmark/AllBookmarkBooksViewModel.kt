package io.legado.app.ui.book.bookmark

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.Bookmark
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * 「我的 → 书签」书架层的 ViewModel（问题 #9）。
 *
 * 只做一件事：把 [appDb.bookmarkDao.flowAll] 摊平的书签流，按「书名 + 作者」聚合成
 * 一本一条的 [BookmarkBookEntry] 流。书签表里没有封面字段，所以每本书还要回查
 * [appDb.bookDao] 拿 [Book]（封面、bookUrl 都在它身上）。
 *
 * 为什么聚合放在 ViewModel 而不是 Composable 里：
 * - 每本书都要查一次数据库，放在组合阶段会随重组反复查；
 * - 书签增删会让 Flow 重发，聚合结果需要跟着重算，交给 map 一个管道写完最直观。
 *
 * 回查是逐本 [appDb.bookDao.getBook]（`name` + `author` 复合键）。书签只有书名与作者，
 * 没有 bookUrl，用复合键是与 [bookmarkBookKey] 完全相同的口径——两处若不一致，
 * 「书架里 5 条、点进去只剩 3 条」这种错位就会出现。
 */
class AllBookmarkBooksViewModel(application: Application) : BaseViewModel(application) {

    /**
     * 按书聚合的书签书架数据流。
     *
     * 排序：书签多的排前面。理由是这个页面用来「找回划线」，最近记得住的往往只有书名，
     * 但下意识会去头部找用得最多的那本；书签数相同时按书名兜底，保证顺序稳定
     * （HashMap 遍历顺序不确定，不兜底会让列表每次刷新都跳一下）。
     */
    internal fun flowEntries(): Flow<List<BookmarkBookEntry>> {
        return appDb.bookmarkDao.flowAll()
            .catch {
                AppLog.put("书签书架获取数据失败\n${it.localizedMessage}", it)
            }
            .map { bookmarks -> aggregate(bookmarks) }
            .flowOn(IO)
    }

    /**
     * 把扁平书签列表聚合成「一本一条」。
     *
     * 抽成 internal 函数而不是 inline 在 map 里，是为了能在需要时单测这段分组逻辑
     * （它有三个容易出错的点：分组键、封面回查、排序稳定性）。
     */
    internal fun aggregate(bookmarks: List<Bookmark>): List<BookmarkBookEntry> {
        if (bookmarks.isEmpty()) return emptyList()
        // LinkedHashMap 保留首次出现顺序，groupBy 内部就是它
        val grouped = bookmarks.groupBy { it.bookName to it.bookAuthor }
        return grouped.map { (key, items) ->
            val (bookName, bookAuthor) = key
            // 书可能已被删除（书签独立表，不随书级联删除）：此时 book 为 null，
            // Screen 侧用书名/作者兜底显示，只是没有封面
            val book = runCatching {
                appDb.bookDao.getBook(bookName, bookAuthor)
            }.getOrNull()
            BookmarkBookEntry(
                bookName = bookName,
                bookAuthor = bookAuthor,
                bookmarkCount = items.size,
                book = book,
            )
        }.sortedWith(
            compareByDescending<BookmarkBookEntry> { it.bookmarkCount }
                .thenBy { it.bookName }
        )
    }
}
