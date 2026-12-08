package io.legado.app.help.storage

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter

/**
 * 覆盖恢复前捕获的字段来源。书架 deleteAll 会级联删除章节，不能在删除后才查旧变量。
 * 只根据稳定主键合并；新书、新章节没有本地值时保留空值，不借用其他条目的变量。
 */
internal class RestoreSensitiveSnapshot(
    private val manifest: BackupManifest?,
    books: List<Book>,
    chapters: Map<String, List<BookChapter>>,
) {
    private val keepVariables = !BackupSensitiveData.selectionForRestore(manifest).includeBookVariables
    private val booksByUrl = if (keepVariables) books.associateBy { it.bookUrl } else emptyMap()
    private val chaptersByKey = if (keepVariables) {
        chapters.values.flatten().associateBy { it.bookUrl to it.url }
    } else {
        emptyMap()
    }

    fun book(incoming: Book): Book = BackupSensitiveData.mergeBookForRestore(
        incoming, booksByUrl[incoming.bookUrl], manifest,
    )

    fun chapter(incoming: BookChapter): BookChapter = BackupSensitiveData.mergeChapterForRestore(
        incoming, chaptersByKey[incoming.bookUrl to incoming.url], manifest,
    )
}
