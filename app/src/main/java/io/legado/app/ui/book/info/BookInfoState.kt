package io.legado.app.ui.book.info

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 详情页的展示数据；行为由宿主提供，横竖屏沿用同一份书籍状态。 */
data class BookInfoUiState(
    val bookUrl: String = "",
    val name: String = "",
    val author: String = "",
    val originName: String = "",
    val origin: String? = null,
    val coverPath: String? = null,
    // Book.equals 只比较 bookUrl；简介必须保留当次字符串，才能响应同实例的详情更新。
    val introText: String? = null,
    val kinds: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val groupNames: String? = null,
    val inBookshelf: Boolean = false,
    val totalChapterNum: Int = 0,
    val durChapterIndex: Int = 0,
    val durChapterPos: Int = 0,
    val durChapterTitle: String? = null,
    val latestChapterTitle: String? = null,
    val tocLoading: Boolean = false,
    val tocLoadFailed: Boolean = false,
    val readTimeMillis: Long = 0L,
    val showReadRecord: Boolean = false,
    val showTagRow: Boolean = false,
    val isLocal: Boolean = false,
    val isWebFile: Boolean = false,
    val showAuthorOtherWorks: Boolean = false,
)

/** 多个 ComposeView 共用状态，避免刷新书籍时头部与正文各自保留旧值。 */
@Stable
class BookInfoComposeState {
    var state: BookInfoUiState by mutableStateOf(BookInfoUiState())
        private set

    fun update(block: BookInfoUiState.() -> BookInfoUiState) {
        state = state.block()
    }

    fun set(newState: BookInfoUiState) {
        state = newState
    }
}
