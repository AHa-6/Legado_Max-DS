package io.legado.app.data.repository

import io.legado.app.R
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.gateway.CacheQualityGateway
import io.legado.app.help.book.CacheBookManifest
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.help.book.CacheQualityScanner
import io.legado.app.help.book.CacheQualitySettings
import io.legado.app.help.book.CacheQualityStore
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.model.CacheBook
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import splitties.init.appCtx

/** 质量报告的数据入口；沿用现有缓存任务和缓存清单，不发起检查用的网络请求。 */
class CacheQualityRepository(
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
    private val startCache: (Book, List<BookChapter>) -> Int,
) : CacheQualityGateway {
    override fun observeReport() = CacheQualityStore.observeReport().flowOn(Dispatchers.IO)

    override suspend fun settings() = withContext(Dispatchers.IO) { CacheQualityStore.settings() }

    override suspend fun saveSettings(settings: CacheQualitySettings) = withContext(Dispatchers.IO) {
        CacheQualityStore.saveSettings(settings)
    }

    override suspend fun check(bookUrls: Set<String>) = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        val manifests = CacheManifestHelper.listManifests().associateBy { it.bookUrl }
        bookUrls.forEach { url ->
            context.ensureActive()
            val manifest = manifests[url]
            val book = bookDao.getBook(url) ?: manifest?.let(CacheManifestHelper::toBook)
                ?: return@forEach
            if (!book.isOnLineTxt) return@forEach
            check(CacheBook.cacheBookMap[url]?.isRun() != true) {
                appCtx.getString(R.string.cache_quality_busy)
            }
            CacheQualityScanner.check(book, chapters(book, manifest), manifest) { context.ensureActive() }
        }
    }

    override suspend fun delete(issues: List<CacheQualityIssue>): Int = withContext(Dispatchers.IO) {
        val manifests = CacheManifestHelper.listManifests().associateBy { it.bookUrl }
        var deleted = 0
        val removed = hashSetOf<String>()
        issues.groupBy { it.bookUrl }.forEach { (url, selected) ->
            val manifest = manifests[url]
            val book = bookDao.getBook(url) ?: manifest?.let(CacheManifestHelper::toBook)
                ?: return@forEach
            if (!book.isOnLineTxt) return@forEach
            check(CacheBook.cacheBookMap[url]?.isRun() != true) {
                appCtx.getString(R.string.cache_quality_busy)
            }
            val directory = CacheQualityScanner.directory(book, manifest)
            selected.forEach { issue ->
                currentCoroutineContext().ensureActive()
                // 仅删除报告看到的同一份正文；已经重下或不存在的条目移出旧报告，等待重查。
                require(File(issue.fileName).name == issue.fileName && issue.fileName.endsWith(".nb"))
                val file = File(directory, issue.fileName)
                if (file.isFile && MD5Utils.md5Encode(file.readText()) == issue.contentHash) {
                    check(file.delete()) { "Unable to delete chapter cache" }
                    deleted++
                }
                removed += issue.id
            }
            CacheManifestHelper.refresh(book, chapters(book, manifest))
        }
        CacheQualityStore.removeIssues(removed)
        deleted
    }

    override suspend fun retry(failure: CacheQualityFailure): Int {
        val target = withContext(Dispatchers.IO) {
            val book = bookDao.getBook(failure.bookUrl) ?: return@withContext null
            if (!book.isOnLineTxt) return@withContext null
            val chapter = chapterDao.getChapterList(book.bookUrl)
                .firstOrNull { it.url == failure.chapterUrl && !it.isVolume }
                ?: return@withContext null
            val manifest = CacheManifestHelper.read(book)
            // 已有正文必须先经过报告中的复核和清理确认，重试入口不删除文件。
            if (CacheManifestHelper.cachedTextFileName(book, chapter, manifest) != null) {
                return@withContext null
            }
            book to chapter
        } ?: return 0
        CacheBook.errorDownloadMap.remove(target.second.primaryStr())
        return startCache(target.first, listOf(target.second))
    }

    private fun chapters(book: Book, manifest: CacheBookManifest?): List<BookChapter> =
        chapterDao.getChapterList(book.bookUrl).ifEmpty {
            manifest?.let { CacheManifestHelper.toChapters(it) }.orEmpty()
        }
}
