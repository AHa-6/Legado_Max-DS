package io.legado.app.ui.source

import io.legado.app.data.entities.BookSourcePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceListStateTest {
    private val saved = mutableListOf<BookSourcePart>()
    private val state = SourceListState<BookSourcePart>(
        keyOf = BookSourcePart::bookSourceUrl,
        orderOf = BookSourcePart::customOrder,
        withOrder = { source, order -> source.copy(customOrder = order) },
        saveOrder = { saved.addAll(it) },
    )
    private val sources = listOf("a", "b", "c").map { BookSourcePart(bookSourceUrl = it) }

    @Test
    fun sameUrlRefreshesNameGroupAndSwitchWithoutLosingSelection() {
        state.submitItems(sources, true, true, false)
        state.toggle("b")
        val edited = sources[1].copy(bookSourceName = "新名称", bookSourceGroup = "小说", enabled = false)
        state.submitItems(listOf(sources[0], edited, sources[2]), true, true, false)
        val item = state.selection.single()
        assertEquals("新名称", item.bookSourceName)
        assertEquals("小说", item.bookSourceGroup)
        assertEquals(false, item.enabled)
        state.submitItems(listOf(sources.first()), true, true, false)
        assertEquals(0, state.selectedCount)
        assertEquals(1, state.itemCount)
    }

    @Test
    fun selectionUsesDisplayedOrderAndTiedOrdersRespectDescendingSort() {
        state.submitItems(sources, true, false, false)
        state.toggle("a")
        state.toggle("c")
        state.checkSelectedInterval()
        assertEquals(3, state.selectedCount)
        state.move(0, 2)
        assertEquals(listOf("b", "c", "a"), state.selection.map { it.bookSourceUrl })
        assertTrue(saved.zipWithNext().all { (a, b) -> a.customOrder > b.customOrder })
        assertEquals(3, saved.size)
        state.revertSelection()
        assertEquals(0, state.selectedCount)
    }

    @Test
    fun slideSelectionFollowsFirstItemAndReversesWhenRetracing() {
        state.submitItems(sources, true, true, false)
        state.toggle("a")
        state.slideSelect(0, 0, 2, true)
        state.slideSelect(0, 2, 1, true)
        assertEquals(listOf("a", "b"), state.selection.map { it.bookSourceUrl })
    }

    @Test
    fun groupingDisablesReordering() {
        state.submitItems(sources, true, true, true)
        state.move(0, 1)
        assertTrue(saved.isEmpty())
        assertEquals(sources, state.items)
    }
}
