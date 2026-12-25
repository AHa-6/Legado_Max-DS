package io.legado.app.help.book

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.MD5Utils
import java.io.File

// 与 BookHelp.saveText 共用；只保护最后一次核对和删除，不锁住整书扫描。
internal val chapterTextLock = Any()

/** 只清理扫描时看到的同一份章节正文。文件变化或任务状态不允许时保留文件。 */
internal fun CacheQualityIssue.deleteIfUnchanged(directory: File, canDelete: () -> Boolean): Boolean {
    require(File(fileName).name == fileName && fileName.endsWith(".nb"))
    val file = File(directory, fileName)
    return synchronized(chapterTextLock) {
        if (!file.isFile || file.canonicalFile.parentFile != directory.canonicalFile) return false
        if (MD5Utils.md5Encode(file.readText()) != contentHash || !canDelete()) return false
        check(file.delete()) { "Unable to delete chapter cache" }
        true
    }
}

/** 只处理本地在线文本缓存，由后台缓存任务或报告仓库在 IO 线程调用。 */
object CacheQualityScanner {
    /**
     * 扫描完成后才可清理。普通章节管理删除后的报告刷新不传 [canAutoClear]，不会连带删除别章。
     * @return 实际自动清理的章数。发生清理时已同步刷新清单。
     */
    fun check(
        book: Book,
        chapters: List<BookChapter>,
        manifest: CacheBookManifest?,
        settings: CacheQualitySettings = CacheQualityStore.settings(),
        canAutoClear: (() -> Boolean)? = null,
        checkCancellation: () -> Unit = {},
    ): Int {
        if (!book.isOnLineTxt) return 0
        val directory = directory(book, manifest)
        val fileNames = directory.list()?.toSet().orEmpty()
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
        val cleared = hashSetOf<String>()
        try {
            if (settings.autoClear && canAutoClear != null && issues.isNotEmpty() &&
                directory.canonicalFile.parentFile == File(BookHelp.cachePath).canonicalFile &&
                directory.canonicalFile == BookHelp.getCacheDir(book).canonicalFile
            ) {
                for (issue in issues) {
                    if (!settings.shouldAutoClear(issue)) continue
                    checkCancellation()
                    if (!canAutoClear()) break
                    val deleted = issue.deleteIfUnchanged(directory) {
                        checkCancellation()
                        canAutoClear() && CacheQualityStore.settings() == settings
                    }
                    if (deleted) cleared.add(issue.fileName)
                }
            }
        } finally {
            // 即使用户在清理中途关闭报告，已删的部分也要从待复核列表移出。
            if (cleared.isNotEmpty()) CacheManifestHelper.refresh(book, chapters)
            CacheQualityStore.checked(
                CacheQualityCheck(
                    book.bookUrl, checked, System.currentTimeMillis(), settings,
                    autoCleared = cleared.size,
                ),
                issues.filterNot { it.fileName in cleared },
            )
        }
        return cleared.size
    }

    fun directory(book: Book, manifest: CacheBookManifest?): File = manifest?.folderName
        ?.takeIf(String::isNotBlank)
        ?.let { File(BookHelp.cachePath, it).takeIf(File::isDirectory) }
        ?: BookHelp.getCacheDir(book)
}
