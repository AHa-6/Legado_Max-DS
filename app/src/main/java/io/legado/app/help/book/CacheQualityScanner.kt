package io.legado.app.help.book

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.MD5Utils
import java.io.File

/** 只扫描本地在线文本缓存；由后台缓存任务或报告仓库在 IO 线程调用。 */
object CacheQualityScanner {
    fun check(
        book: Book,
        chapters: List<BookChapter>,
        manifest: CacheBookManifest?,
        checkCancellation: () -> Unit = {},
    ) {
        if (!book.isOnLineTxt) return
        val directory = directory(book, manifest)
        val fileNames = directory.list()?.toSet().orEmpty()
        val settings = CacheQualityStore.settings()
        val checker = CacheQualityChecker(settings)
        var checked = 0
        val issues = chapters.filterNot { it.isVolume }.mapNotNull { chapter ->
            checkCancellation()
            val fileName = CacheManifestHelper.cachedTextFileName(book, chapter, manifest, fileNames)
                ?: return@mapNotNull null
            val content = File(directory, fileName).readText()
            checked++
            val result = checker.inspect(content)
            if (!result.suspicious) return@mapNotNull null
            CacheQualityIssue(
                bookUrl = book.bookUrl,
                bookName = book.name,
                chapterUrl = chapter.url,
                chapterIndex = chapter.index,
                chapterTitle = chapter.title,
                fileName = fileName,
                contentHash = MD5Utils.md5Encode(content),
                preview = content.take(160),
                effectiveCharacterCount = result.effectiveCharacterCount,
                tooShort = result.tooShort,
                matches = result.matches,
            )
        }
        checkCancellation()
        CacheQualityStore.checked(
            CacheQualityCheck(book.bookUrl, checked, System.currentTimeMillis(), settings),
            issues,
        )
    }

    fun directory(book: Book, manifest: CacheBookManifest?): File = manifest?.folderName
        ?.takeIf(String::isNotBlank)
        ?.let { File(BookHelp.cachePath, it).takeIf(File::isDirectory) }
        ?: BookHelp.getCacheDir(book)
}
