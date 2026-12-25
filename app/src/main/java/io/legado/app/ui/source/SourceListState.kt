package io.legado.app.ui.source

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue

/** 两类源共用的显示顺序和选择集。只在用户确认移动时写回顺序，不改 Room 发来的实体。 */
internal class SourceListState<T>(
    val keyOf: (T) -> String,
    private val orderOf: (T) -> Int,
    private val withOrder: (T, Int) -> T,
    private val saveOrder: (List<T>) -> Unit,
) {
    // BookSourcePart 和 RssSource 的 equals 都只比较 URL，结构相等不代表显示内容相等。
    var items by mutableStateOf<List<T>>(emptyList(), referentialEqualityPolicy())
        private set
    var showSourceHost by mutableStateOf(false)
        private set
    var canReorder by mutableStateOf(false)
        private set
    private var sortAscending = true
    private var selected by mutableStateOf(emptySet<String>())
    val selectedCount get() = selected.size
    val itemCount get() = items.size
    val selection get() = items.filter { keyOf(it) in selected }
    var scrollToUrl by mutableStateOf<String?>(null)
        private set

    fun submitItems(list: List<T>, manual: Boolean, ascending: Boolean, byDomain: Boolean) {
        items = list
        showSourceHost = byDomain
        canReorder = manual && !byDomain
        sortAscending = ascending
        if (selected.isNotEmpty()) selected = selected.intersect(list.mapTo(hashSetOf(), keyOf))
    }

    fun replace(item: T) {
        val index = items.indexOfFirst { keyOf(it) == keyOf(item) }
        if (index >= 0) items = items.toMutableList().apply { this[index] = item }
    }

    fun locate(index: Int, clearPrevious: Boolean) {
        val key = keyOf(items[index])
        scrollToUrl = key
        selected = if (clearPrevious) setOf(key) else selected + key
    }

    fun consumeLocation() {
        scrollToUrl = null
    }

    fun isSelected(key: String) = key in selected

    fun toggle(key: String) {
        selected = if (key in selected) selected - key else selected + key
    }

    fun selectAll(checked: Boolean) {
        selected = if (checked) items.mapTo(hashSetOf(), keyOf) else emptySet()
    }

    fun revertSelection() {
        selected = items.mapTo(hashSetOf(), keyOf) - selected
    }

    fun checkSelectedInterval() {
        val first = items.indexOfFirst { keyOf(it) in selected }
        if (first < 0) return
        val last = items.indexOfLast { keyOf(it) in selected }
        selected = items.subList(first, last + 1).mapTo(hashSetOf(), keyOf)
    }

    /** 沿用书源复选区的滑选语义：越过的条目跟随起点，折返时反向切换。 */
    fun slideSelect(anchor: Int, previous: Int, target: Int, checked: Boolean) {
        val next = selected.toMutableSet()
        for (index in minOf(previous, target)..maxOf(previous, target)) {
            val key = keyOf(items[index])
            val inside = index in minOf(anchor, target)..maxOf(anchor, target)
            if (inside == checked) next.add(key) else next.remove(key)
        }
        selected = next
    }

    /** 单步移动与拖放共用。复用原位置的序号，避免挤乱筛选结果之外的源。 */
    fun move(from: Int, to: Int) {
        val before = items
        if (!canReorder || from == to || from !in before.indices || to !in before.indices) return
        val reordered = before.toMutableList().apply { add(to, removeAt(from)) }
        val range = minOf(from, to)..maxOf(from, to)
        // 新导入的源常有相同序号，此时只交换序号无法落库。
        val tied = range.any { i ->
            (i > 0 && orderOf(before[i]) == orderOf(before[i - 1])) ||
                (i < before.lastIndex && orderOf(before[i]) == orderOf(before[i + 1]))
        }
        val changed = if (tied) before.indices else range
        val updates = changed.map { i ->
            val order = when {
                !tied -> orderOf(before[i])
                sortAscending -> i + 1
                else -> before.size - i
            }
            withOrder(reordered[i], order).also { reordered[i] = it }
        }
        items = reordered
        saveOrder(updates)
    }
}
