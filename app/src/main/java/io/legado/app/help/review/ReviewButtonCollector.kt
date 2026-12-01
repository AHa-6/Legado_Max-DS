package io.legado.app.help.review

import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.column.ImageColumn

/**
 * 从**已排版完成**的章节里收集段评按钮。
 *
 * ## 为什么从排版结果里收集，而不是重新解析正文
 *
 * 这是本模块唯一能保证「缓存时的 key」与「点击时的 key」完全一致的做法。
 *
 * 段评气泡的 src 要经过一大串改写才会落到列上：`tryParseForcedBubbleSrcWithClick`
 * 认 `dp:` 协议、认 `data:image/svg+xml`、认带 option 的 img，`preprocessBubbleJs`
 * 还会异步跑书源的 `js` 字段回填。这些逻辑全在排版层里，且带上下文（书、章节、
 * 图片样式）。如果缓存链自己再解析一遍正文，只要有一处细节不同（比如排版侧用的是
 * 改写后的 click、而这里取的是原始 click），写进去的快照主键就和点击时算出来的
 * 对不上，表现为**缓存了却永远打不开**——而且不会报错。
 *
 * 所以这里只做一件事：遍历已经排好的列，把 [ImageColumn.reviewKey] 摘出来。
 * 排版层给什么，缓存就存什么；点击时读的也是同一个字段。三方共用同一份数据。
 *
 * ## 为什么要去重
 *
 * 同一章里同一段落的列可能被重复排版（懒加载追加、改字号重排、横竖屏切换），
 * 而 [TextChapter.pages] 只保留当前这一轮的页。即便如此，`reviewKey` 里带着
 * `para`（正文行号）与条目 id，重复值一定是「同一个按钮」，去重后不会漏。
 * 反过来若不去重，`totalSnapshots` 会被虚增，缓存管理页会永远显示「3/5 未完成」。
 */
object ReviewButtonCollector {

    /**
     * 收集本章所有段评按钮的 click 脚本，按出现顺序去重。
     *
     * 只认 [ImageColumn.reviewKey] 非空的列——排版层已经把「是气泡」这件事判断过了
     * （`ParagraphBubbleRenderer.isBubbleSrc`），这里不重复判断 src 形态。
     */
    fun collect(chapter: TextChapter?): List<String> {
        if (chapter == null) return emptyList()
        val result = LinkedHashSet<String>()
        for (page in chapter.pages) {
            for (line in page.lines) {
                for (column in line.columns) {
                    if (column is ImageColumn) {
                        val key = column.reviewKey
                        if (!key.isNullOrBlank()) result.add(key.trim())
                    }
                }
            }
        }
        return result.toList()
    }
}