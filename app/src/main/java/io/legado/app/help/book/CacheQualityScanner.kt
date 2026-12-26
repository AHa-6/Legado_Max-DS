package io.legado.app.help.book

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.model.ReadBook
import io.legado.app.utils.MD5Utils
import java.io.File

// 写入与删除共用；不锁住整书扫描。
internal val chapterTextLock = Any()

/** 批量下载期间保留文件供队列判重；不能覆盖旧清单命中的正文或并发写入的新文件。 */
internal fun savePendingChapter(file: File, content: String, alreadyCached: () -> Boolean): Boolean =
    synchronized(chapterTextLock) {
        if (alreadyCached()) return false
        file.parentFile?.mkdirs()
        if (!file.createNewFile()) return false
        file.writeText(content)
        true
    }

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
     * 每章识别后就地核验和清理。普通章节管理只刷新报告，不传 [canAutoClear]。
     * @return 实际删除的文件数，非零时已刷新清单。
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
        val fileNames = directory.list()?.toMutableSet() ?: mutableSetOf()
        val checker = CacheQualityChecker(settings)
        val allowCleanup = settings.autoClear && canAutoClear != null &&
            directory.canonicalFile.parentFile == File(BookHelp.cachePath).canonicalFile &&
            directory.canonicalFile == BookHelp.getCacheDir(book).canonicalFile
        val issues = mutableListOf<CacheQualityIssue>()
        val cleared = hashSetOf<String>()
        var checked = 0
        var completed = false
        try {
            for (chapter in chapters) {
                checkCancellation()
                if (chapter.isVolume) continue
                val fileName = CacheManifestHelper.cachedTextFileName(book, chapter, manifest, fileNames)
                    ?: continue
                val content = File(directory, fileName).readText()
                val result = checker.inspect(content)
                checked++
                if (!result.suspicious) continue
                val issue = CacheQualityIssue(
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
                if (allowCleanup && canAutoClear != null && settings.shouldAutoClear(issue) && canAutoClear()) {
                    val deleted = issue.deleteIfUnchanged(directory) {
                        checkCancellation()
                        canAutoClear() && CacheQualityStore.settings() == settings
                    }
                    if (deleted) {
                        cleared.add(fileName)
                        fileNames.remove(fileName)
                        ReadBook.onCacheCleared(book.bookUrl, chapter)
                        continue
                    }
                }
                issues.add(issue)
            }
            checkCancellation()
            completed = true
        } finally {
            if (cleared.isNotEmpty()) CacheManifestHelper.refresh(book, chapters)
            val check = CacheQualityCheck(
                book.bookUrl, checked, System.currentTimeMillis(), settings,
                autoCleared = cleared.size,
            )
            if (completed) {
                CacheQualityStore.checked(check, issues)
            } else if (check.autoCleared > 0) {
                CacheQualityStore.partiallyCleared(check, cleared)
            }
        }
        return cleared.size
    }

    fun directory(book: Book, manifest: CacheBookManifest?): File = manifest?.folderName
        ?.takeIf(String::isNotBlank)
        ?.let { File(BookHelp.cachePath, it).takeIf(File::isDirectory) }
        ?: BookHelp.getCacheDir(book)
}
