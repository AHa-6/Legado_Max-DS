package io.legado.app.ui.book.read.config

/** 同窗快捷入口；Activity 传入的初始页与保存恢复使用同一组名字。 */
enum class ReadAloudDrawerPage { ENGINES, VOICE, CAST, MODE, SPEED, TIMER }

/** 一个窗口持有完整子页栈；引擎浏览和返回不触发实际播放路由修改。 */
internal data class ReadAloudDrawerState(
    val pages: List<ReadAloudDrawerPage> = listOf(ReadAloudDrawerPage.ENGINES),
) {
    init { require(pages.isNotEmpty()) }

    val page: ReadAloudDrawerPage get() = pages.last()

    /** 已在栈中的入口直接回到该页，避免模式→引擎→模式形成循环。 */
    fun open(next: ReadAloudDrawerPage): ReadAloudDrawerState {
        val index = pages.indexOf(next)
        return when {
            next == page -> this
            index >= 0 -> copy(pages = pages.take(index + 1))
            else -> copy(pages = pages + next)
        }
    }

    fun back(): ReadAloudDrawerState? =
        if (pages.size <= 1) null else copy(pages = pages.dropLast(1))

    /** 子页进入引擎后保存返回调用页；直接打开引擎保存后关闭。 */
    fun engineSaved(): ReadAloudDrawerState? =
        if (page == ReadAloudDrawerPage.ENGINES) back() else null

    companion object {
        fun fromNames(names: List<String>): ReadAloudDrawerState {
            val restored = names.mapNotNull { name -> ReadAloudDrawerPage.entries.firstOrNull { it.name == name } }
            return restored.drop(1).fold(ReadAloudDrawerState(listOf(restored.firstOrNull()
                ?: ReadAloudDrawerPage.ENGINES))) { state, page -> state.open(page) }
        }
    }
}
