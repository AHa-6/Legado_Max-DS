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
import io.legado.app.help.book.deleteIfUnchanged
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.model.CacheBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/** 质量报告的数据入口；沿用现有缓存任务和缓存清单，不发起检查用的网络请求。 */
class CacheQualityRepository(
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
    private val startCache: (Book, List<BookChapter>) -> Int,
    private val isExporting: (String) -> Boolean,
) : CacheQualityGateway {
    override fun observeReport() = CacheQualityStore.observeReport().flowOn(Dispatchers.IO)

    override suspend fun settings() = withContext(Dispatchers.IO) { CacheQualityStore.settings() }

    override suspend fun saveSettings(settings: CacheQualitySettings) = withContext(Dispatchers.IO) {
        CacheQualityStore.saveSettings(settings)
    }

    override suspend fun check(
        bookUrls: Set<String>,
        settings: CacheQualitySettings,
    ) = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        val manifests = CacheManifestHelper.listManifests().associateBy { it.bookUrl }
        bookUrls.forEach { url ->
            context.ensureActive()
            val manifest = manifests[url]
            val book = bookDao.getBook(url) ?: manifest?.let(CacheManifestHelper::toBook)
                ?: return@forEach
            if (!book.isOnLineTxt) return@forEach
            if (CacheBook.isBusy(url)) {
                // 这一书的批量任务会自行检查，不能让它阻断后续空闲书的自动清理。
                if (settings.autoClear) return@forEach
                error(appCtx.getString(R.string.cache_quality_busy))
            }
            CacheQualityScanner.check(
                book, chapters(book, manifest), manifest, settings,
                canAutoClear = { !CacheBook.isBusy(url) && !isExporting(url) },
                checkCancellation = { context.ensureActive() },
            )
        }
    }

    private fun checkCanClear(url: String) {
        check(!CacheBook.isBusy(url)) { appCtx.getString(R.string.cache_quality_busy) }
        check(!isExporting(url)) { appCtx.getString(R.string.cache_quality_export_busy) }
    }

    override suspend fun delete(issues: List<CacheQualityIssue>): Int = withContext(Dispatchers.IO) {
        val byBook = issues.groupBy { it.bookUrl }
        // 先校验整批，避免排到正在导出的书时，前面的书已清理。
        byBook.keys.forEach(::checkCanClear)
        val manifests = CacheManifestHelper.listManifests().associateBy { it.bookUrl }
        var deleted = 0
        val removed = hashSetOf<String>()
        byBook.forEach { (url, selected) ->
            val manifest = manifests[url]
            val book = bookDao.getBook(url) ?: manifest?.let(CacheManifestHelper::toBook)
                ?: return@forEach
            if (!book.isOnLineTxt) return@forEach
            val directory = CacheQualityScanner.directory(book, manifest)
            selected.forEach { issue ->
                val context = currentCoroutineContext()
                context.ensureActive()
                // 手动和自动清理共用文件核验；旧报告中已重下或不存在的条目等待重查。
                val didDelete = issue.deleteIfUnchanged(directory) {
                    context.ensureActive()
                    checkCanClear(url)
                    true
                }
                if (didDelete) deleted++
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
