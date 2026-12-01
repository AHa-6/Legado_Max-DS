package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter

/**
 * 换源后把整本书的书签（划线）按章节名重新挂到新目录上。
 *
 * 拆成独立 help 而不是塞进某个 ViewModel：换源入口有四处
 * （阅读页换源、阅读页自动换源、详情页换源、书架批量换源），
 * 漏掉任何一处都会出现「换了源划线就没了」的同一类反馈。
 *
 * 为什么必须在换源时做，而不是等排版时兜底：
 * `BookmarkDao.getHighlightsByChapter` 按 `chapterIndex` 区间过滤，
 * 旧源 index 与新目录错位后书签**根本查不出来**，排版层再聪明也拿不到数据。
 * 所以归位是让数据在新坐标系下可被查询，模糊偏移修正是第二层。
 */
object BookmarkSourceMigrator {

    /**
     * 归位并写回。失败只记日志——换源本身不能因为书签处理而出错。
     *
     * 只在「章节名与序号确实对不上新目录」时才写库，避免每次换源都做一遍
     * 无意义的 UPDATE。
     *
     * @param oldBook 换源前的书（提供 bookName / bookAuthor 做书签查询键）
     * @param newToc 新书源的目录
     */
    fun remapForBook(oldBook: Book, newToc: List<BookChapter>) {
        if (newToc.isEmpty()) return
        kotlin.runCatching {
            // 书签按 bookName + bookAuthor 归属，不看 bookUrl：换源不改书名作者
            val all = appDb.bookmarkDao.getByBook(oldBook.name, oldBook.author)
            if (all.isEmpty()) return

            // 位置书签也一起归位：它们同样按 chapterIndex 跳转，
            // 只处理文字高亮会让「书签」跳转到换源后的错误章节。
            // 两类混在一起送进 remapToToc，用同一套章节名匹配
            // （rebaseTo 内部已按 isTextHighlight 区分 endChapterIndex 的处理）。
            val sorted = all.sortedBy { it.chapterIndex }
            val remapped = BookmarkRelocator.remapToToc(sorted, newToc)

            // time 是主键，先建索引：书签上千条时 firstOrNull 会做上百万次比较
            val oldByTime = all.associateBy { it.time }
            var changed = 0
            remapped.forEach { bookmark ->
                val old = oldByTime[bookmark.time] ?: return@forEach
                val moved = old.chapterIndex != bookmark.chapterIndex ||
                    old.endChapterIndex != bookmark.endChapterIndex
                if (!moved) return@forEach
                val updated = old.copy(
                    chapterIndex = bookmark.chapterIndex,
                    endChapterIndex = bookmark.endChapterIndex,
                    // 章节换了，章节名也要跟着换，否则下次换源会拿旧标题再算一遍，
                    // 累积误差会越滚越大
                    chapterName = newToc.getOrNull(bookmark.chapterIndex)?.title
                        ?: old.chapterName,
                )
                appDb.bookmarkDao.update(updated)
                changed++
            }
            if (changed > 0) {
                AppLog.put("换源书签归位：${oldBook.name} 更新 $changed 条")
            }
        }.onFailure {
            AppLog.put("换源书签归位失败\n${it.localizedMessage}", it)
        }
    }
}