package io.legado.app.ui.book.toc

import io.legado.app.data.entities.BookChapter

/** 进度落在卷头时，只有未筛选的目录才能确定下一条正文；还没加载到时等待下一批。 */
internal fun resolveTocChapter(
    chapters: List<BookChapter>,
    currentIndex: Int,
    filtered: Boolean,
): BookChapter? {
    val position = chapters.indexOfFirst { it.index == currentIndex }
    if (position < 0) return null
    val chapter = chapters[position]
    if (!chapter.isVolume) return chapter
    if (filtered) return null
    return chapters.subList(position + 1, chapters.size).firstOrNull { !it.isVolume }
}

/** 只改变显示顺序。完整目录倒序时卷头仍在所属章节之前，搜索结果只按命中项排序。 */
internal fun visibleTocChapters(
    chapters: List<BookChapter>,
    collapsedVolumes: List<Int>,
    descending: Boolean,
    filtered: Boolean = false,
): List<BookChapter> {
    // 搜索可能漏掉中间的卷头，不能按上一个命中卷头折叠其它卷的章节。
    if (filtered) return if (descending) chapters.asReversed() else chapters
    if (collapsedVolumes.isEmpty() && !descending) return chapters
    val collapsed = collapsedVolumes.toHashSet()
    return buildList(chapters.size) {
        if (!descending) {
            var hidden = false
            for (chapter in chapters) {
                if (chapter.isVolume) hidden = chapter.index in collapsed
                if (chapter.isVolume || !hidden) add(chapter)
            }
        } else {
            var end = chapters.lastIndex
            for (i in chapters.indices.reversed()) {
                val header = chapters[i]
                if (!header.isVolume) continue
                add(header)
                if (header.index !in collapsed) {
                    for (j in end downTo i + 1) add(chapters[j])
                }
                end = i - 1
            }
            // 第一卷之前的序章（也包括整本无分卷的情形）。
            for (i in end downTo 0) add(chapters[i])
        }
    }
}
