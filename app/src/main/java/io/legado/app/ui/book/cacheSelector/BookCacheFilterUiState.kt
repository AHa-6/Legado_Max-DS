package io.legado.app.ui.book.cacheSelector

import androidx.compose.runtime.Immutable
import io.legado.app.help.book.BookTagHelper

/** UI 使用只读快照，避免把可变 Room Entity 当作 Immutable 传入列表。 */
@Immutable
internal data class BookCacheItem(
    val bookUrl: String,
    val name: String,
    val author: String,
    val coverPath: String?,
    val sourceOrigin: String,
    val group: Long,
    val customTag: String?,
    val cacheSize: Long,
    val formattedSize: String,
    val isSelected: Boolean
)

@Immutable
internal data class BookCacheGroup(val id: Long, val name: String)

/** 分组/标签旧状态键保持兼容；搜索和弹层也由 SavedStateHandle 保存。 */
@Immutable
internal data class BookCacheFilterUiState(
    val query: String = "",
    val groupId: Long? = null,
    val tag: String? = null,
    val sheetOpen: Boolean = false
) {
    val filterCount: Int get() = (if (groupId != null) 1 else 0) + (if (tag != null) 1 else 0)
    val hasConditions: Boolean get() = query.isNotBlank() || filterCount > 0
}

internal data class BookCacheListUiState(
    val books: List<BookCacheItem> = emptyList(),
    val hasBooks: Boolean = false,
    val visibleSelectedCount: Int = 0,
    val selectedCount: Int = 0,
    val totalSelectedSize: Long = 0L
) {
    val allVisibleSelected: Boolean get() = books.isNotEmpty() && visibleSelectedCount == books.size
    val hiddenSelectedCount: Int get() = (selectedCount - visibleSelectedCount).coerceAtLeast(0)
}

/** 未分组只检查用户分组位，不把内置标志位误认为用户分组。 */
internal const val GROUP_FILTER_NONE = Long.MIN_VALUE

/** 搜索、分组、完整标签按「与」叠加；不修改输入列表或选择状态。 */
internal fun filterBookCacheItems(
    items: List<BookCacheItem>,
    searchKey: String,
    groupId: Long?,
    groupMask: Long,
    tag: String?
): List<BookCacheItem> {
    val key = searchKey.trim()
    if (key.isEmpty() && groupId == null && tag == null) return items
    return items.filter { bookItem ->
        val matchSearch = key.isEmpty() || bookItem.name.contains(key, ignoreCase = true) ||
            bookItem.author.contains(key, ignoreCase = true)
        val matchGroup = when (groupId) {
            null -> true
            GROUP_FILTER_NONE -> (bookItem.group and groupMask) == 0L
            else -> (bookItem.group and groupId) != 0L
        }
        matchSearch && matchGroup && (tag == null || BookTagHelper.has(bookItem.customTag, tag))
    }
}

/** 稳定 id 决定批选范围；同名书、过滤和重新排序都不能改变操作对象。 */
internal fun updateBookCacheSelection(
    items: List<BookCacheItem>,
    bookUrls: Set<String>,
    selected: Boolean
): List<BookCacheItem> = items.map { bookItem ->
    if (bookItem.bookUrl in bookUrls && bookItem.isSelected != selected) {
        bookItem.copy(isSelected = selected)
    } else {
        bookItem
    }
}
