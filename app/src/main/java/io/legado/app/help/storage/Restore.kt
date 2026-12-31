package io.legado.app.help.storage

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.Cache
import io.legado.app.data.entities.CoverGalleryGroup
import io.legado.app.data.entities.CoverGalleryImage
import io.legado.app.data.entities.DictRule
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.HomepageCustomSet
import io.legado.app.data.entities.HomepageModule
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.RuleSub
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.ui.book.read.websearch.SearchEngine
import io.legado.app.ui.book.read.websearch.SearchEngineHelper
import io.legado.app.data.entities.Server
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.help.AppWebDav
import io.legado.app.help.AppCacheManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ApplicationThemeManager
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.NavigationBarConfig
import io.legado.app.help.config.ShareNoteTemplateManager
import io.legado.app.help.config.TopBarConfig
import io.legado.app.help.config.WelcomePackageConfig
import io.legado.app.model.ImageProvider
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.CacheBook
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.upType
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.data.repository.CoverGalleryRepository
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStore
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.openInputStream
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * 恢复管理类
 *
 * 负责从备份文件恢复应用数据，包括：
 * - 解压备份ZIP文件
 * - 恢复数据库数据（书籍、书签、书源等）
 * - 恢复SharedPreferences配置
 * - 恢复自定义配置文件
 *
 * 恢复流程：
 * 1. 解压ZIP文件到临时目录
 * 2. 读取JSON文件并导入数据库
 * 3. 恢复SharedPreferences配置
 * 4. 应用主题和阅读配置
 * 5. 清理临时文件
 *
 * 特殊处理：
 * - 书籍数据：支持忽略本地书籍，更新已存在书籍
 * - 阅读记录：恢复前清空本地记录，再导入备份记录
 * - 服务器配置：需要解密
 * - WebDav密码：需要解密
 */
object Restore {
    private const val runtimeSourceCacheFileName = "runtimeSourceCache.json"
    private const val bookCacheFolderName = "book_cache"
    private const val bookCacheIndexFileName = "bookCacheIndex.json"
    private const val bookCacheBooksFileName = "bookCacheBooks.json"

    private const val TAG = "Restore"
    /** Result 容错仅处理恢复条目错误，不能把协程取消转为日志后继续写入。 */
    private inline fun <T> runRestoreCatching(block: () -> T): Result<T> =
        runCatching(block).onFailure {
            if (it is CancellationException) throw it
        }

    private inline fun <T, R> T.runRestoreCatching(block: T.() -> R): Result<R> =
        runCatching { block() }.onFailure {
            if (it is CancellationException) throw it
        }

    private val themeRestorePrefKeys = arrayOf(
        PreferKey.dThemeName,
        PreferKey.dNThemeName,
        PreferKey.cPrimary,
        PreferKey.cAccent,
        PreferKey.cBackground,
        PreferKey.cBBackground,
        PreferKey.bgImage,
        PreferKey.bgImageBlurring,
        PreferKey.tNavBar,
        PreferKey.cNPrimary,
        PreferKey.cNAccent,
        PreferKey.cNBackground,
        PreferKey.cNBBackground,
        PreferKey.bgImageN,
        PreferKey.bgImageNBlurring,
        PreferKey.tNavBarN,
    )

    /**
     * 兼容旧的文本回调和尾 lambda 调用；历史入口仍负责提示恢复错误。
     */
    suspend fun restore(
        context: Context,
        uri: Uri,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        onProgress: ((String) -> Unit)? = null,
    ) {
        try {
            restore(context, uri, policy, progressListener = null, onProgress = onProgress)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            appCtx.toastOnUi("恢复备份出错\n${e.localizedMessage}")
            AppLog.put("恢复备份出错\n${e.localizedMessage}", e)
        }
    }

    /**
     * 从 URI 恢复备份并报告真实阶段。复制、解密及解压没有总量时使用不定进度。
     *
     * [progressListener] 必须显式传入（可为 null），让旧尾 lambda 仍绑定文本回调。
     * 两种回调均在当前恢复协程执行，UI 调用方应切回主线程。此重载透传失败和取消。
     */
    suspend fun restore(
        context: Context,
        uri: Uri,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        progressListener: ((RestoreProgress) -> Unit)?,
        onProgress: ((String) -> Unit)? = null,
    ) {
        withContext(IO) {
            Backup.workMutex.withLock {
                try {
                    prepareUriLocked(context, uri, progressListener, onProgress)
                    executeRestore(Backup.backupPath, null, policy, progressListener, onProgress)
                } finally {
                    FileUtils.delete(Backup.backupPath)
                }
            }
        }
    }

    /** 仅供已持有工作区锁的入口使用；不可在主线程直接执行。 */
    private suspend fun prepareUriLocked(
        context: Context,
        uri: Uri,
        progressListener: ((RestoreProgress) -> Unit)?,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val restoreContext = currentCoroutineContext()
        fun preparing(res: Int) {
            restoreContext.ensureActive()
            val stage = appCtx.getString(res)
            onProgress?.invoke(stage)
            progressListener?.invoke(RestoreProgress(stage, 0, 0))
        }

        // 清理覆盖打开流、复制、解密和解压；任何早期失败也不能留下明文副本。
        val sourceFile = File(Backup.zipFilePath)
        val decryptedFile = File("${Backup.zipFilePath}.dec")
        try {
            preparing(R.string.restore_progress_copy)
            FileUtils.delete(Backup.backupPath)
            FileUtils.delete(sourceFile)
            FileUtils.delete(decryptedFile)
            val input = if (uri.isContentScheme()) {
                DocumentFile.fromSingleUri(context, uri)!!.openInputStream()!!
            } else {
                File(uri.path!!).inputStream()
            }
            input.use {
                sourceFile.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        restoreContext.ensureActive()
                        val count = it.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            restoreContext.ensureActive()
            val zipFile = if (BackupCrypto.isEncrypted(sourceFile)) {
                preparing(R.string.restore_progress_decrypt)
                val password = LocalConfig.password
                    ?: throw NoStackTraceException("备份已加密，请先设置备份密码")
                BackupCrypto.decrypt(sourceFile, decryptedFile, password)
                decryptedFile
            } else {
                sourceFile
            }
            preparing(R.string.restore_progress_unpack)
            ZipUtils.unZipToPath(zipFile, Backup.backupPath)
            restoreContext.ensureActive()
        } catch (error: Throwable) {
            FileUtils.delete(Backup.backupPath)
            throw error
        } finally {
            FileUtils.delete(sourceFile)
            FileUtils.delete(decryptedFile)
        }
    }

    /** 为文件选择器生成独立副本；等待用户确认期间不占有共用工作区。 */
    suspend fun prepareUriSelection(
        context: Context,
        uri: Uri,
        progressListener: ((RestoreProgress) -> Unit)? = null,
    ): String {
        var prepared: String? = null
        try {
            return withContext(IO) {
                Backup.workMutex.withLock {
                    try {
                        prepareUriLocked(context, uri, progressListener)
                        RestoreStaging.copyForSelection(Backup.backupPath).also { prepared = it }
                    } finally {
                        FileUtils.delete(Backup.backupPath)
                    }
                }
            }
        } catch (error: Throwable) {
            releaseSelectionAfterFailure(prepared)
            throw error
        }
    }

    /** 等待确认时持有独立副本；IO 返回主线程时取消也由本入口回收。 */
    suspend fun prepareWebDavSelection(
        name: String,
        progressListener: ((RestoreProgress) -> Unit)? = null,
    ): String {
        var prepared: String? = null
        try {
            return withContext(IO) {
                Backup.workMutex.withLock {
                    try {
                        prepareWebDavLocked(name, progressListener)
                        RestoreStaging.copyForSelection(Backup.backupPath).also { prepared = it }
                    } finally {
                        FileUtils.delete(Backup.backupPath)
                    }
                }
            }
        } catch (error: Throwable) {
            releaseSelectionAfterFailure(prepared)
            throw error
        }
    }

    private suspend fun releaseSelectionAfterFailure(path: String?) {
        if (path == null) return
        withContext(NonCancellable) {
            runRestoreCatching { RestoreStaging.release(path) }.onFailure {
                AppLog.put("清理未交接的恢复副本失败", it)
            }
        }
    }

    /** 网络常规恢复的单次持锁入口；准备阶段使用不定进度。 */
    suspend fun restoreFromWebDav(
        name: String,
        policy: RestorePolicy,
        progressListener: ((RestoreProgress) -> Unit)?,
    ) = withContext(IO) {
        Backup.workMutex.withLock {
            try {
                prepareWebDavLocked(name, progressListener)
                executeRestore(Backup.backupPath, null, policy, progressListener)
            } finally {
                FileUtils.delete(Backup.backupPath)
            }
        }
    }

    private suspend fun prepareWebDavLocked(
        name: String,
        progressListener: ((RestoreProgress) -> Unit)?,
    ) {
        checkWebDavConfigured()
        val restoreContext = currentCoroutineContext()
        try {
            AppWebDav.downloadAndUnzipBackup(name) { stage ->
                restoreContext.ensureActive()
                progressListener?.invoke(RestoreProgress(appCtx.getString(stage), 0, 0))
            }
            currentCoroutineContext().ensureActive()
            checkWebDavConfigured()
        } finally {
            FileUtils.delete(Backup.zipFilePath)
            FileUtils.delete("${Backup.zipFilePath}.dec")
        }
    }

    /** 仅释放本模块创建的选择性恢复缓存副本，任意外部路径均被忽略。 */
    suspend fun releasePreparedSelection(path: String) = RestoreStaging.release(path)

    private fun checkWebDavConfigured() {
        if (!AppWebDav.isOk) {
            throw NoStackTraceException(appCtx.getString(R.string.backup_target_webdav_unconfigured))
        }
    }

    /** 兼容旧的文本进度入口；默认恢复策略与尾 lambda 语义不变。 */
    suspend fun restoreLocked(
        path: String,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        onProgress: ((String) -> Unit)? = null,
    ) {
        restoreLocked(path, policy, progressListener = null, onProgress = onProgress)
    }

    /** 带锁恢复；结构化进度只属于本次调用，失败与取消透传。 */
    suspend fun restoreLocked(
        path: String,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        progressListener: ((RestoreProgress) -> Unit)?,
        onProgress: ((String) -> Unit)? = null,
    ) {
        withContext(IO) {
            Backup.workMutex.withLock {
                executeRestore(path, null, policy, progressListener, onProgress)
            }
        }
    }

    /** 兼容旧的选择性恢复文本回调与历史错误提示。 */
    suspend fun restoreSelected(
        context: Context,
        path: String,
        selectedFiles: List<String>,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        onProgress: ((String) -> Unit)? = null,
    ) {
        try {
            restoreSelected(context, path, selectedFiles, policy, progressListener = null, onProgress = onProgress)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            appCtx.toastOnUi("恢复备份出错\n${e.localizedMessage}")
            AppLog.put("选择性恢复备份出错\n${e.localizedMessage}", e)
        }
    }

    /**
     * 只恢复用户勾选的条目（与包内实际内容取交集）。此重载透传失败和取消，
     * 调用方只有在挂起函数正常返回后才能标记 UI 成功。
     */
    suspend fun restoreSelected(
        context: Context,
        path: String,
        selectedFiles: List<String>,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        progressListener: ((RestoreProgress) -> Unit)?,
        onProgress: ((String) -> Unit)? = null,
    ) {
        LogUtils.d(TAG, "开始选择性恢复 path:$path files:${selectedFiles.joinToString()} policy:${policy.key}")
        withContext(IO) {
            Backup.workMutex.withLock {
                executeRestore(path, selectedFiles.toSet(), policy, progressListener, onProgress)
            }
        }
    }

    /**
     * 校验、快照、预处理、数据库提交、配置文件、章节回填、应用设置、最终收尾共八阶段。
     * 计数表示已走完的阶段，不把事务内写入当成已提交，也不按耗时模拟百分比。
     */
    private suspend fun executeRestore(
        path: String,
        selected: Set<String>?,
        policy: RestorePolicy,
        progressListener: ((RestoreProgress) -> Unit)?,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val restoreContext = currentCoroutineContext()
        val progress = RestoreProgressReporter(progressListener) { restoreContext.ensureActive() }
        fun itemProgress(item: String) {
            restoreContext.ensureActive()
            onProgress?.invoke(item)
            progress.detail(item)
        }

        progress.beginStage(appCtx.getString(R.string.restore_progress_validate))
        val plan = RestorePlan.build(File(path), selected, policy)
        LogUtils.d(TAG, "恢复计划 ${plan.describe()}")
        // P1：按 manifest 校验完整性，损坏的包直接阻断，不做半套恢复。
        plan.manifest?.let { manifest ->
            val errors = BackupManifest.validate(plan.dir, manifest)
            if (errors.isNotEmpty()) {
                AppLog.put("备份文件校验失败：${errors.joinToString("；")}")
                throw NoStackTraceException(errors.first())
            }
        }
        // 即使没有手动点校验，也要在数据库和配置产生变更前检查整份模板。
        val detailTemplates = if (plan.has(DetailPageTemplateConfig.configFileName)) {
            val file = File(plan.dir, DetailPageTemplateConfig.configFileName)
            require(file.isFile) { "详情页模板必须是文件" }
            DetailPageTemplateConfig.parseBackup(file.readText())
        } else null
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_snapshot))
        // P0：保留原策略：可选快照失败只记日志，不阻断，但取消必须透传。
        if (AppConfig.preRestoreSnapshot) {
            itemProgress(BackupInfoHelper.getDisplayName("preRestoreSnapshot"))
            runRestoreCatching {
                Backup.createSnapshot(::itemProgress)
            }.onFailure {
                AppLog.put("生成恢复前快照失败\n${it.localizedMessage}", it)
            }
        }
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_prepare))
        // 停止缓存任务并释放 media3 目录锁，避免恢复缓存文件时被占用。
        runRestoreCatching {
            CacheBook.close()
            ExoPlayerHelper.releaseAllBookCaches()
        }.onFailure {
            AppLog.put("恢复前停止缓存任务失败\n${it.localizedMessage}", it)
            throw it
        }
        val chapterSnapshot = snapshotChapters()
        val sensitiveSnapshot = RestoreSensitiveSnapshot(plan.manifest, appDb.bookDao.all, chapterSnapshot)
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_database))
        try {
            appDb.withTransaction {
                restoreDatabase(plan, sensitiveSnapshot, ::itemProgress)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AppLog.put("恢复数据库失败，事务已回滚\n${e.localizedMessage}", e)
            throw e
        }
        // withTransaction 正常返回才算本阶段完成，事务内条目只更新说明。
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_files))
        restoreConfigAndFiles(plan, sensitiveSnapshot, detailTemplates, ::itemProgress)
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_chapters))
        refillChapters(plan, chapterSnapshot)
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_settings))
        itemProgress(BackupInfoHelper.getDisplayName("applyRestoreConfig"))
        ReadBookConfig.apply {
            comicStyleSelect = appCtx.getPrefInt(PreferKey.comicStyleSelect)
            readStyleSelect = appCtx.getPrefInt(PreferKey.readStyleSelect)
            shareLayout = appCtx.getPrefBoolean(PreferKey.shareLayout)
            hideStatusBar = appCtx.getPrefBoolean(PreferKey.hideStatusBar)
            hideNavigationBar = appCtx.getPrefBoolean(PreferKey.hideNavigationBar)
            autoReadSpeed = appCtx.getPrefInt(PreferKey.autoReadSpeed, 46)
        }
        progress.completeStage()

        progress.beginStage(appCtx.getString(R.string.restore_progress_finalize))
        withContext(Main) {
            delay(100)
            if (!BuildConfig.DEBUG) {
                LauncherIconHelp.changeIcon(appCtx.getPrefString(PreferKey.launcherIcon))
            }
            ThemeConfig.applyDayNight(appCtx)
        }
        restoreContext.ensureActive()
        LocalConfig.lastRestore = System.currentTimeMillis()
        appCtx.toastOnUi(R.string.restore_success)
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
        progress.completeStage()
    }

    /**
     * 数据库恢复。
     *
     * 统一模式：先解析，解析成功后才允许删除；只有显式覆盖策略才 deleteAll。
     * 任何"包内没有"的条目都不会触碰本地数据。
     */
    private suspend fun restoreDatabase(
        plan: RestorePlan,
        sensitiveSnapshot: RestoreSensitiveSnapshot,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val aes = BackupAES()
        fun progress(fileName: String) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(fileName))
        }

        // 书架
        if (plan.has("bookshelf.json")) {
            progress("bookshelf.json")
            fileToListT<Book>(plan.dir.path, "bookshelf.json")?.let { books ->
                books.forEach { book -> book.upType() }
                books.filter { it.isLocal }.forEach { book ->
                    book.coverUrl = LocalBook.getCoverPath(book)
                }
                val ignoreLocalBook = BackupConfig.ignoreLocalBook
                val importBooks = books.map(sensitiveSnapshot::book)
                    .filterNot { ignoreLocalBook && it.isLocal }
                if (plan.shouldReplace("bookshelf.json")) appDb.bookDao.deleteAll()
                upsertBooks(importBooks)
            }
        }

        // 章节目录（先于其他表，保证外键与缓存匹配）
        if (plan.has("bookChapter.json")) {
            progress("bookChapter.json")
            restoreBookChapters(plan.dir.path, sensitiveSnapshot, replace = plan.shouldReplace("bookChapter.json"))
        }

        // 书签
        if (plan.has("bookmark.json")) {
            progress("bookmark.json")
            fileToListT<Bookmark>(plan.dir.path, "bookmark.json")?.let { list ->
                if (plan.shouldReplace("bookmark.json")) appDb.bookmarkDao.deleteAll()
                appDb.bookmarkDao.insert(*list.toTypedArray())
            }
        }

        // 书籍分组
        if (plan.has("bookGroup.json")) {
            progress("bookGroup.json")
            fileToListT<BookGroup>(plan.dir.path, "bookGroup.json")?.let { list ->
                if (plan.shouldReplace("bookGroup.json")) appDb.bookGroupDao.deleteAll()
                appDb.bookGroupDao.insert(*list.toTypedArray())
            }
        }

        // 书源（兼容旧版本格式）
        if (plan.has("bookSource.json")) {
            progress("bookSource.json")
            val sourceFile = File(plan.dir, "bookSource.json")
            val list = try {
                fileToListT<BookSource>(plan.dir.path, "bookSource.json")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // 旧转换器若也失败，让错误退出事务；成功时不再进入现代格式分支。
                ImportOldData.importOldSource(sourceFile.readText())
                null
            }
            if (list != null) {
                if (plan.shouldReplace("bookSource.json")) appDb.bookSourceDao.deleteAll()
                appDb.bookSourceDao.insert(*list.toTypedArray())
            }
        }

        // RSS 源
        if (plan.has("rssSources.json")) {
            progress("rssSources.json")
            fileToListT<RssSource>(plan.dir.path, "rssSources.json")?.let { list ->
                if (plan.shouldReplace("rssSources.json")) appDb.rssSourceDao.deleteAll()
                appDb.rssSourceDao.insert(*list.toTypedArray())
            }
        }

        // RSS 收藏
        if (plan.has("rssStar.json")) {
            progress("rssStar.json")
            fileToListT<RssStar>(plan.dir.path, "rssStar.json")?.let { list ->
                if (plan.shouldReplace("rssStar.json")) appDb.rssStarDao.deleteAll()
                appDb.rssStarDao.insert(*list.toTypedArray())
            }
        }

        // 源订阅
        if (plan.has("sourceSub.json")) {
            progress("sourceSub.json")
            fileToListT<RuleSub>(plan.dir.path, "sourceSub.json")?.let { list ->
                if (plan.shouldReplace("sourceSub.json")) appDb.ruleSubDao.deleteAll()
                appDb.ruleSubDao.insert(*list.toTypedArray())
            }
        }

        // 搜索引擎规则（以文件形式存储，直接覆盖）
        if (plan.has("webSearchEngines.json")) {
            progress("webSearchEngines.json")
            File(plan.dir, "webSearchEngines.json").takeIf { it.exists() }?.runRestoreCatching {
                GSON.fromJsonArray<SearchEngine>(readText()).getOrThrow()?.let { engines ->
                    SearchEngineHelper.saveSearchEngines(appCtx, engines)
                }
            }?.onFailure {
                AppLog.put("恢复搜索引擎规则出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 首页模块
        if (plan.has("homepage.json")) {
            progress("homepage.json")
            File(plan.dir, "homepage.json").takeIf { it.exists() }?.runRestoreCatching {
                val obj = GSON.fromJsonObject<Map<String, JsonElement>>(readText()).getOrThrow()
                if (obj != null) {
                    if (plan.shouldReplace("homepage.json")) {
                        appDb.homepageModuleDao.deleteAll()
                        appDb.homepageCustomSetDao.deleteAll()
                    }
                    (obj["modules"] as? JsonArray)?.let { array ->
                        GSON.fromJsonArray<HomepageModule>(array.toString()).getOrThrow()
                            ?.let { appDb.homepageModuleDao.upsertAll(it) }
                    }
                    (obj["customSets"] as? JsonArray)?.let { array ->
                        GSON.fromJsonArray<HomepageCustomSet>(array.toString()).getOrThrow()
                            ?.forEach { appDb.homepageCustomSetDao.upsert(it) }
                    }
                }
            }?.onFailure {
                AppLog.put("恢复首页数据出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 替换规则
        if (plan.has("replaceRule.json")) {
            progress("replaceRule.json")
            fileToListT<ReplaceRule>(plan.dir.path, "replaceRule.json")?.let { list ->
                if (plan.shouldReplace("replaceRule.json")) appDb.replaceRuleDao.deleteAll()
                appDb.replaceRuleDao.insert(*list.toTypedArray())
            }
        }

        // 高亮规则
        if (plan.has(HighlightRuleStore.backupFileName)) {
            progress(HighlightRuleStore.backupFileName)
            File(plan.dir, HighlightRuleStore.backupFileName).takeIf { it.exists() }?.runRestoreCatching {
                GSON.fromJsonObject<HighlightRuleStore.BackupData>(readText()).getOrThrow()?.let {
                    HighlightRuleStore.restoreBackupData(appCtx, it, plan.dir.path)
                }
            }?.onFailure {
                AppLog.put("恢复高亮规则出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 搜索历史
        if (plan.has("searchHistory.json")) {
            progress("searchHistory.json")
            fileToListT<SearchKeyword>(plan.dir.path, "searchHistory.json")?.let { list ->
                if (plan.shouldReplace("searchHistory.json")) appDb.searchKeywordDao.deleteAll()
                appDb.searchKeywordDao.insert(*list.toTypedArray())
            }
        }

        // TXT 目录规则
        if (plan.has("txtTocRule.json")) {
            progress("txtTocRule.json")
            fileToListT<TxtTocRule>(plan.dir.path, "txtTocRule.json")?.let { list ->
                if (plan.shouldReplace("txtTocRule.json")) appDb.txtTocRuleDao.deleteAll()
                appDb.txtTocRuleDao.insert(*list.toTypedArray())
            }
        }

        // HTTP TTS
        if (plan.has("httpTTS.json")) {
            progress("httpTTS.json")
            fileToListT<HttpTTS>(plan.dir.path, "httpTTS.json")?.let { list ->
                if (plan.shouldReplace("httpTTS.json")) appDb.httpTTSDao.deleteAll()
                appDb.httpTTSDao.insert(*list.toTypedArray())
            }
        }

        // 词典规则
        if (plan.has("dictRule.json")) {
            progress("dictRule.json")
            fileToListT<DictRule>(plan.dir.path, "dictRule.json")?.let { list ->
                if (plan.shouldReplace("dictRule.json")) appDb.dictRuleDao.deleteAll()
                appDb.dictRuleDao.insert(*list.toTypedArray())
            }
        }

        // 键盘辅助
        if (plan.has("keyboardAssists.json")) {
            progress("keyboardAssists.json")
            fileToListT<KeyboardAssist>(plan.dir.path, "keyboardAssists.json")?.let { list ->
                if (plan.shouldReplace("keyboardAssists.json")) appDb.keyboardAssistsDao.deleteAll()
                appDb.keyboardAssistsDao.insert(*list.toTypedArray())
            }
        }

        // 封面图集
        if (plan.has(CoverGalleryRepository.backupDirName)) {
            progress(CoverGalleryRepository.backupDirName)
            restoreCoverGallery(plan.dir.path, replace = plan.shouldReplace(CoverGalleryRepository.backupDirName))
        }

        // 阅读记录：合并时直接导入（主键 REPLACE），覆盖时先清空
        if (plan.hasAny("readRecord.json", "readRecordDetail.json", "readRecordSession.json")) {
            progress("readRecord.json")
            val readRecords = if (plan.has("readRecord.json")) {
                fileToListT<ReadRecord>(plan.dir.path, "readRecord.json").orEmpty()
            } else {
                emptyList()
            }
            val readRecordDetails = if (plan.has("readRecordDetail.json")) {
                fileToListT<ReadRecordDetail>(plan.dir.path, "readRecordDetail.json").orEmpty()
            } else {
                emptyList()
            }
            val readRecordSessions = if (plan.has("readRecordSession.json")) {
                fileToListT<ReadRecordSession>(plan.dir.path, "readRecordSession.json").orEmpty()
            } else {
                emptyList()
            }
            if (readRecords.isNotEmpty() || readRecordDetails.isNotEmpty() || readRecordSessions.isNotEmpty()) {
                val bookAuthorMap = appDb.bookDao.all
                    .mapNotNull { book -> book.author.trim().ifBlank { null }?.let { book.name to it } }
                    .toMap()
                val replaceRecords = plan.policy == RestorePolicy.Replace &&
                    plan.hasAny("readRecord.json", "readRecordDetail.json", "readRecordSession.json")
                appDb.withTransaction {
                    if (replaceRecords) {
                        appDb.readRecordDao.clear()
                        appDb.readRecordDao.clearDetails()
                        appDb.readRecordDao.clearSessions()
                    }
                    ReadRecordRepository(appDb.readRecordDao).apply {
                        importRecords(readRecords, readRecordDetails, readRecordSessions)
                        repairRecords { bookName -> bookAuthorMap[bookName] }
                    }
                }
                appCtx.putPrefInt(
                    PreferKey.readRecordRepairVersion,
                    ReadRecordRepository.CURRENT_REPAIR_VERSION,
                )
            }
        }

        // 服务器配置（需要解密）
        if (plan.has("servers.json")) {
            progress("servers.json")
            File(plan.dir, "servers.json").takeIf { it.exists() }?.runRestoreCatching {
                var json = readText()
                if (!json.isJsonArray()) {
                    json = aes.decryptStr(json)
                }
                GSON.fromJsonArray<Server>(json).getOrThrow()?.let { list ->
                    val localServers = appDb.serverDao.all.associateBy { it.id to it.type }
                    val restored = list.map { incoming ->
                        BackupSensitiveData.mergeServerForRestore(
                            incoming, localServers[incoming.id to incoming.type], plan.manifest,
                        )
                    }
                    if (plan.shouldReplace("servers.json")) appDb.serverDao.deleteAll()
                    appDb.serverDao.insert(*restored.toTypedArray())
                }
            }?.onFailure {
                AppLog.put("恢复服务器配置出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 直链上传配置
        if (plan.has(DirectLinkUpload.ruleFileName)) {
            progress(DirectLinkUpload.ruleFileName)
            File(plan.dir, DirectLinkUpload.ruleFileName).takeIf { it.exists() }?.runRestoreCatching {
                if (plan.shouldReplace(DirectLinkUpload.ruleFileName)) {
                    DirectLinkUpload.delConfig()
                }
                ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, readText())
            }?.onFailure {
                AppLog.put("恢复直链上传出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 主题配置
        if (plan.has(ThemeConfig.configFileName)) {
            progress(ThemeConfig.configFileName)
            File(plan.dir, ThemeConfig.configFileName).takeIf { it.exists() }?.runRestoreCatching {
                val configs = GSON.fromJsonArray<ThemeConfig.Config>(readText()).getOrThrow()
                if (configs != null) {
                    FileUtils.delete(ThemeConfig.configFilePath)
                    copyTo(File(ThemeConfig.configFilePath))
                    ThemeConfig.replaceConfigs(configs)
                }
            }?.onFailure {
                AppLog.put("恢复主题出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 封面规则
        if (plan.has(BookCover.configFileName)) {
            progress(BookCover.configFileName)
            File(plan.dir, BookCover.configFileName).takeIf { it.exists() }?.runRestoreCatching {
                if (plan.shouldReplace(BookCover.configFileName)) {
                    BookCover.delCoverRule()
                }
                BookCover.saveCoverRule(readText())
                CoverImageView.clearAllCache()
            }?.onFailure {
                AppLog.put("恢复封面规则出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 运行时书源缓存
        if (plan.has(runtimeSourceCacheFileName)) {
            progress(runtimeSourceCacheFileName)
            restoreRuntimeSourceCaches(plan, replace = plan.shouldReplace(runtimeSourceCacheFileName))
        }
    }

    /**
     * 恢复配置与文件（数据库事务之外）。
     */
    private suspend fun restoreConfigAndFiles(
        plan: RestorePlan,
        sensitiveSnapshot: RestoreSensitiveSnapshot,
        detailTemplates: DetailPageTemplateConfig.Loaded?,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val aes = BackupAES()
        fun progress(fileName: String) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(fileName))
        }

        if (detailTemplates != null && plan.has(DetailPageTemplateConfig.configFileName)) {
            progress(DetailPageTemplateConfig.configFileName)
            DetailPageTemplateConfig.restoreBackup(
                detailTemplates,
                replace = plan.shouldReplace(DetailPageTemplateConfig.configFileName),
            )
        }

        // 阅读界面配置与背景图
        if (!BackupConfig.ignoreReadConfig &&
            plan.hasAny(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName)
        ) {
            progress("backgroundImages")
            restoreReadConfigBackgrounds(
                plan.dir.path,
                clearExisting = plan.shouldReplace(ReadBookConfig.configFileName) ||
                    plan.shouldReplace(ReadBookConfig.shareConfigFileName),
            )
            if (plan.has(ReadBookConfig.configFileName)) {
                progress(ReadBookConfig.configFileName)
                File(plan.dir, ReadBookConfig.configFileName).takeIf { it.exists() }?.runRestoreCatching {
                    FileUtils.delete(ReadBookConfig.configFilePath)
                    copyTo(File(ReadBookConfig.configFilePath))
                    ReadBookConfig.initConfigs()
                }?.onFailure {
                    AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
                    throw it
                }
            }
            if (plan.has(ReadBookConfig.shareConfigFileName)) {
                progress(ReadBookConfig.shareConfigFileName)
                File(plan.dir, ReadBookConfig.shareConfigFileName).takeIf { it.exists() }?.runRestoreCatching {
                    FileUtils.delete(ReadBookConfig.shareConfigFilePath)
                    copyTo(File(ReadBookConfig.shareConfigFilePath))
                    ReadBookConfig.initShareConfig()
                }?.onFailure {
                    AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
                    throw it
                }
            }
        }

        fixReadConfigBackgroundPaths()

        // 应用主配置
        if (plan.has("config.xml")) {
            progress("config.xml")
            val allowHighlightKeys = !File(plan.dir, HighlightRuleStore.backupFileName).exists()
            readBackupPrefs(plan.dir.path, "config")?.let { map ->
                val replacePrefs = plan.shouldReplace("config.xml")
                if (replacePrefs) {
                    clearThemeRestorePrefs()
                }
                val edit = appCtx.defaultSharedPreferences.edit()
                map.forEach { (key, value) ->
                    if (BackupSensitiveData.shouldRestorePreference(key, plan.manifest) &&
                        (BackupConfig.keyIsNotIgnore(key, allowHighlightKeys) || key in themeRestorePrefKeys)
                    ) {
                        when (key) {
                            PreferKey.webDavPassword -> {
                                runRestoreCatching { aes.decryptStr(value.toString()) }.getOrNull()?.let {
                                    edit.putString(key, it)
                                } ?: run {
                                    if (appCtx.getPrefString(PreferKey.webDavPassword).isNullOrBlank()) {
                                        edit.putString(key, value.toString())
                                    }
                                }
                            }

                            else -> when (value) {
                                is Int -> edit.putInt(key, value)
                                is Boolean -> edit.putBoolean(key, value)
                                is Long -> edit.putLong(key, value)
                                is Float -> edit.putFloat(key, value)
                                is String -> edit.putString(key, value)
                            }
                        }
                    }
                }
                edit.apply()
            }
            if (allowHighlightKeys) {
                HighlightRuleStore.clearCache()
            }
        }

        // 主题背景
        progress("themeBackgroundImages")
        restoreThemeBackgrounds(
            plan.dir.path,
            clearExisting = plan.shouldReplace("config.xml") ||
                plan.shouldReplace(ThemeConfig.configFileName),
        )
        fixThemeBackgroundPaths()
        fixThemeConfigBackgroundPaths()

        // 顶栏配置包、底栏图标、气泡包、分享模板、应用主题
        // 放在 config.xml 之后：改名并存时要改写刚恢复出来的设置值
        restoreAppearancePackages(plan) { progress(it) }

        // 底栏自定义图标路径修正：备份里存的是绝对路径，跨包名恢复后仍指向原包名的
        // 外部目录（当前进程读是 EACCES），主界面 resume 时加载图标会崩，这里收敛
        // 到当前应用目录。**必须排在 restoreAppearancePackages 之后**：图标 PNG 是
        // 它解压出来的，排前面时所有路径都读不到（详见 repairIconPaths 注释）。
        // rebuildFromDisk 顺带挽救已经被清空过 icons 的老备份。
        if (plan.has("config.xml")) {
            runRestoreCatching {
                NavigationBarConfig.repairIconPaths(appCtx, rebuildFromDisk = true)
            }.onFailure {
                AppLog.put("修正底栏图标路径出错\n${it.localizedMessage}", it)
                throw it
            }
        }

        // 视频播放配置
        if (plan.has("videoConfig.xml")) {
            progress("videoConfig.xml")
            readBackupPrefs(plan.dir.path, "videoConfig")?.let { map ->
                val edit = appCtx.getSharedPreferences(VIDEO_PREF_NAME, Context.MODE_PRIVATE).edit()
                if (plan.shouldReplace("videoConfig.xml")) {
                    edit.clear()
                }
                map.forEach { (key, value) ->
                    when (value) {
                        is Int -> edit.putInt(key, value)
                        is Boolean -> edit.putBoolean(key, value)
                        is Long -> edit.putLong(key, value)
                        is Float -> edit.putFloat(key, value)
                        is String -> edit.putString(key, value)
                    }
                }
                edit.apply()
            }
        }

        // 书籍缓存与章节目录
        if (plan.hasAny(bookCacheFolderName, bookCacheIndexFileName, bookCacheBooksFileName, "bookChapterCache.json")) {
            progress(bookCacheFolderName)
            restoreBookCache(plan.dir.path, sensitiveSnapshot)
        }
    }

    /**
     * 逐条 upsert 书籍。
     *
     * 不能用 `BookDao.insert`（ON CONFLICT REPLACE）：SQLite 的 REPLACE 会先删除旧行，
     * 触发 `BookChapter` 的 ON DELETE CASCADE，把章节目录一起删掉。
     */
    private suspend fun upsertBooks(books: List<Book>) {
        val restoreContext = currentCoroutineContext()
        if (books.isEmpty()) return
        val existing = appDb.bookDao.all.associateBy { it.bookUrl }
        books.forEach { book ->
            restoreContext.ensureActive()
            if (existing.containsKey(book.bookUrl)) {
                appDb.bookDao.update(book)
            } else {
                appDb.bookDao.insert(book)
            }
        }
    }

    /**
     * 恢复 bookChapter.json（只包含有缓存目录的书籍）。
     */
    private suspend fun restoreBookChapters(path: String, sensitiveSnapshot: RestoreSensitiveSnapshot, replace: Boolean) {
        val restoreContext = currentCoroutineContext()
        val chapters = fileToListT<BookChapter>(path, "bookChapter.json").orEmpty()
            .map { sensitiveSnapshot.chapter(it) }
        if (chapters.isEmpty()) return
        chapters.groupBy { it.bookUrl }.forEach { (bookUrl, list) ->
            restoreContext.ensureActive()
            if (appDb.bookDao.getBook(bookUrl) == null) {
                LogUtils.d(TAG, "章节目录跳过不存在的书籍: $bookUrl")
                return@forEach
            }
            if (replace) {
                appDb.bookChapterDao.delByBook(bookUrl)
            }
            appDb.bookChapterDao.insert(*list.toTypedArray())
        }
    }

    private suspend fun snapshotChapters(): Map<String, List<BookChapter>> {
        val restoreContext = currentCoroutineContext()
        return appDb.bookDao.all.associate { book ->
            restoreContext.ensureActive()
            book.bookUrl to appDb.bookChapterDao.getChapterList(book.bookUrl)
        }.filterValues { it.isNotEmpty() }
    }

    /**
     * 覆盖恢复后，为包内没有目录的书籍回填恢复前的章节。
     */
    private suspend fun refillChapters(plan: RestorePlan, snapshot: Map<String, List<BookChapter>>) {
        val restoreContext = currentCoroutineContext()
        val covered = if (plan.has("bookChapter.json")) {
            fileToListT<BookChapter>(plan.dir.path, "bookChapter.json")
                .orEmpty()
                .mapTo(hashSetOf()) { it.bookUrl }
        } else {
            emptySet()
        }
        snapshot.forEach { (bookUrl, chapters) ->
            restoreContext.ensureActive()
            if (bookUrl in covered) return@forEach
            if (appDb.bookDao.getBook(bookUrl) == null) return@forEach
            if (appDb.bookChapterDao.getChapterCount(bookUrl) > 0) return@forEach
            appDb.bookChapterDao.insert(*chapters.toTypedArray())
            LogUtils.d(TAG, "回填章节目录: $bookUrl, ${chapters.size} 章")
        }
    }

    /**
     * 从JSON文件读取列表数据
     *
     * @param T 数据类型
     * @param path 备份目录路径
     * @param fileName JSON文件名
     * @return 解析后的列表；缺少文件返回 null，已存在但损坏时抛错并终止恢复
     */
    private inline fun <reified T> fileToListT(path: String, fileName: String): List<T>? {
        try {
            val file = File(path, fileName)
            if (file.exists()) {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
                FileInputStream(file).use {
                    return GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                        LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                    }
                }
            } else {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // 不把含登录或变量片段的解析异常文本带入日志与界面。
            AppLog.put("读取备份文件失败：$fileName")
            throw NoStackTraceException("备份文件 $fileName 读取或格式解析失败")
        }
        return null
    }

    private fun restoreRuntimeSourceCaches(plan: RestorePlan, replace: Boolean) {
        val caches = fileToListT<Cache>(plan.dir.path, runtimeSourceCacheFileName)
            ?.filter { BackupSensitiveData.shouldRestoreRuntimeCache(it.key, plan.manifest) }
            ?: return
        if (replace) {
            val prefixes = BackupSensitiveData.runtimeCachePrefixesForRestore(plan.manifest)
            prefixes.forEach { appDb.cacheDao.deleteRuntimeSourceCachesByPrefix(it) }
            AppCacheManager.clearSourceVariables(prefixes)
        }
        caches.forEach { CacheManager.deleteMemory(it.key) }
        if (caches.isNotEmpty()) appDb.cacheDao.insert(*caches.toTypedArray())
    }

    private suspend fun restoreCoverGallery(path: String, replace: Boolean) {
        val restoreContext = currentCoroutineContext()
        val galleryDir = File(path, CoverGalleryRepository.backupDirName)
        if (!galleryDir.exists() || !galleryDir.isDirectory) return
        val oldGroupIds = appDb.coverGalleryDao.allGroups.map { it.id }

        if (replace) {
            appDb.coverGalleryDao.deleteAllImages()
            appDb.coverGalleryDao.deleteAllGroups()
            appDb.cacheDao.deleteRuntimeSourceCachesByPrefix(CoverGalleryRepository.randomSeedKeyPrefix)
            oldGroupIds.forEach {
                CacheManager.deleteMemory(CoverGalleryRepository.randomSeedKeyPrefix + it)
            }
        }

        val existingGroups = if (replace) emptyList() else appDb.coverGalleryDao.allGroups
        val existingPaths = if (replace) {
            hashSetOf()
        } else {
            appDb.coverGalleryDao.allImages.mapTo(hashSetOf()) { it.path }
        }

        val targetDir = appCtx.externalFiles.getFile("covers").createFolderIfNotExist()
        val usedImageNames = hashSetOf<String>()
        galleryDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            ?.forEachIndexed { groupIndex, groupDir ->
                restoreContext.ensureActive()
                val groupId = existingGroups.firstOrNull { it.name == groupDir.name }?.id
                    ?: appDb.coverGalleryDao.insertGroup(
                        CoverGalleryGroup(
                            name = groupDir.name,
                            order = groupIndex,
                        ),
                    )
                val images = groupDir.listFiles()
                    ?.filter { it.isFile && it.isCoverGalleryImageFile() }
                    ?.sortedBy { it.name }
                    ?.mapIndexed { imageIndex, imageFile ->
                        restoreContext.ensureActive()
                        val targetName = if (replace) {
                            uniqueCoverGalleryImageName(imageFile.name, usedImageNames)
                        } else {
                            imageFile.name
                        }
                        val targetFile = File(targetDir, targetName)
                        if (!replace && !existingPaths.add(targetFile.absolutePath)) {
                            return@mapIndexed null
                        }
                        imageFile.copyTo(targetFile, overwrite = true)
                        CoverGalleryImage(
                            groupId = groupId,
                            path = targetFile.absolutePath,
                            order = imageIndex,
                        )
                    }
                    ?.filterNotNull()
                    .orEmpty()
                if (images.isNotEmpty()) {
                    appDb.coverGalleryDao.insertImages(*images.toTypedArray())
                }
            }

        BookCover.upDefaultCover()
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    private fun File.isCoverGalleryImageFile(): Boolean = extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

    private fun uniqueCoverGalleryImageName(
        fileName: String,
        usedImageNames: MutableSet<String>,
    ): String {
        val nameWithoutExtension = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "")
        var candidate = fileName
        var suffix = 2
        while (!usedImageNames.add(candidate)) {
            candidate = if (extension.isBlank()) {
                "$nameWithoutExtension-$suffix"
            } else {
                "$nameWithoutExtension-$suffix.$extension"
            }
            suffix++
        }
        return candidate
    }

    /**
     * 恢复外观类目录：顶栏配置包、底栏图标、气泡包、摘录分享模板、应用主题。
     *
     * 覆盖模式清空本机后以备份为准；合并模式下同名且内容一致则跳过，
     * 不一致则备份那份改名为 `原名_N` 并存，再按映射改写引用它的设置值。
     * 应用主题依赖顶栏改名映射，放在最后。
     */
    private suspend fun restoreAppearancePackages(plan: RestorePlan, progress: (String) -> Unit) {
        var topBarDayMap: Map<String, String> = emptyMap()
        var topBarNightMap: Map<String, String> = emptyMap()

        if (plan.has(Backup.TOP_BAR_DIR)) {
            progress(Backup.TOP_BAR_DIR)
            runRestoreCatching {
                val replace = plan.shouldReplace(Backup.TOP_BAR_DIR)
                val srcRoot = File(plan.dir, Backup.TOP_BAR_DIR)
                val dstRoot = appCtx.externalFiles.getFile(Backup.TOP_BAR_DIR)
                val excludes = setOf("_active", "temp")
                listOf(false, true).forEach { isNight ->
                    val sub = if (isNight) "night" else "day"
                    val src = File(srcRoot, sub)
                    if (!src.isDirectory) return@forEach
                    val dst = File(dstRoot, sub)
                    val mapping = restorePackageDir(src, dst, replace, excludes)
                    // 壁纸等绝对路径改写到本机包目录
                    src.listFiles()?.filter { it.isDirectory && it.name !in excludes }?.forEach { pkg ->
                        val newName = mapping[pkg.name] ?: pkg.name
                        rewriteTopBarJson(File(dst, newName), mapping.containsKey(pkg.name))
                    }
                    rewritePrefDir(PreferKey.topBarPackageDay.takeIf { !isNight } ?: PreferKey.topBarPackageNight, mapping)
                    if (isNight) topBarNightMap = mapping else topBarDayMap = mapping
                    TopBarConfig.loadEntries(appCtx, isNight)
                        .firstOrNull { it.dirName == TopBarConfig.activeDirName(isNight) }
                        ?.let { TopBarConfig.apply(it) }
                    postEvent(EventBus.TOP_BAR_CHANGED, isNight)
                }
            }.onFailure { AppLog.put("恢复顶栏配置包出错\n${it.localizedMessage}", it); throw it }
        }

        if (plan.has(Backup.NAV_ICON_DIR)) {
            progress(Backup.NAV_ICON_DIR)
            runRestoreCatching {
                val replace = plan.shouldReplace(Backup.NAV_ICON_DIR)
                val src = File(plan.dir, Backup.NAV_ICON_DIR)
                val dst = appCtx.externalFiles.getFile(Backup.NAV_ICON_DIR)
                val mapping = restorePackageDir(src, dst, replace, emptySet())
                // 图标存的是绝对路径，改写为本机路径（同时套用改名映射）
                val marker = "/${Backup.NAV_ICON_DIR}/"
                val configs = NavigationBarConfig.loadConfigs(appCtx)
                val rewritten = configs.map { config ->
                    val icons = config.icons.mapValues { (_, path) ->
                        val idx = path.indexOf(marker)
                        if (idx < 0) return@mapValues path
                        val rel = path.substring(idx + marker.length)
                        val dirName = rel.substringBefore('/')
                        val rest = rel.substringAfter('/', "")
                        val newDir = mapping[dirName] ?: dirName
                        File(File(dst, newDir), rest).absolutePath
                    }
                    if (icons == config.icons) config else config.copy(icons = icons)
                }
                NavigationBarConfig.saveConfigs(appCtx, rewritten)
                NavigationBarConfig.clearIconCache()
                postEvent(EventBus.NAVIGATION_BAR_CHANGED, false)
                postEvent(EventBus.NAVIGATION_BAR_CHANGED, true)
            }.onFailure { AppLog.put("恢复底栏图标出错\n${it.localizedMessage}", it); throw it }
        }

        if (plan.has(Backup.BUBBLE_DIR)) {
            progress(Backup.BUBBLE_DIR)
            runRestoreCatching {
                val replace = plan.shouldReplace(Backup.BUBBLE_DIR)
                val src = File(plan.dir, Backup.BUBBLE_DIR)
                val excludes = setOf("temp", "remote_cache", BubblePackageManager.BUILTIN_DIR_NAME)
                val mapping = restorePackageDir(src, BubblePackageManager.rootDir, replace, excludes)
                mapping.values.forEach { appendJsonName(File(BubblePackageManager.rootDir, "$it/bubble.json")) }
                rewritePrefDir(PreferKey.paragraphBubblePackage, mapping)
                BubblePackageManager.invalidateCurrentEntry()
                ImageProvider.clear()
                postEvent(EventBus.UP_CONFIG, arrayListOf(5))
            }.onFailure { AppLog.put("恢复气泡包出错\n${it.localizedMessage}", it); throw it }
        }

        if (plan.has(Backup.SHARE_TEMPLATE_DIR)) {
            progress(Backup.SHARE_TEMPLATE_DIR)
            runRestoreCatching {
                val replace = plan.shouldReplace(Backup.SHARE_TEMPLATE_DIR)
                val src = File(plan.dir, Backup.SHARE_TEMPLATE_DIR)
                val dst = appCtx.externalFiles.getFile(Backup.SHARE_TEMPLATE_DIR)
                val excludes = setOf("temp", ".preview", ShareNoteTemplateManager.BUILTIN_DIR_NAME)
                val mapping = restorePackageDir(src, dst, replace, excludes)
                // 分享模板不改显示名，只改写引用
                rewritePrefDir("shareNoteTemplateActive", mapping)
                rewritePrefDir("shareNoteTemplateLast", mapping)
                mapping.values.forEach { ShareNoteTemplateManager.clearPreview(it) }
            }.onFailure { AppLog.put("恢复摘录分享模板出错\n${it.localizedMessage}", it); throw it }
        }

        // 开屏管理：内置「默认」不落盘，备份里只有用户自建的开屏
        var welcomeDayMap: Map<String, String> = emptyMap()
        var welcomeNightMap: Map<String, String> = emptyMap()
        if (plan.has(Backup.WELCOME_DIR)) {
            progress(Backup.WELCOME_DIR)
            runRestoreCatching {
                val replace = plan.shouldReplace(Backup.WELCOME_DIR)
                val srcRoot = File(plan.dir, Backup.WELCOME_DIR)
                listOf(false, true).forEach { isNight ->
                    val sub = if (isNight) "night" else "day"
                    val src = File(srcRoot, sub)
                    if (!src.isDirectory) return@forEach
                    val dst = File(WelcomePackageConfig.rootDir, sub)
                    val mapping = restorePackageDir(src, dst, replace, emptySet())
                    mapping.values.forEach { appendJsonName(File(dst, "$it/welcome.json")) }
                    rewritePrefDir(
                        if (isNight) PreferKey.welcomePackageNight else PreferKey.welcomePackageDay,
                        mapping
                    )
                    if (isNight) welcomeNightMap = mapping else welcomeDayMap = mapping
                }
                // 图片绝对路径随本机目录更新
                WelcomePackageConfig.reapplyActive()
            }.onFailure { AppLog.put("恢复开屏管理出错\n${it.localizedMessage}", it); throw it }
        }

        if (plan.has(Backup.APP_THEME_DIR)) {
            progress(Backup.APP_THEME_DIR)
            runRestoreCatching {
                restoreApplicationThemes(plan, topBarDayMap, topBarNightMap, welcomeDayMap, welcomeNightMap)
            }.onFailure { AppLog.put("恢复应用主题出错\n${it.localizedMessage}", it); throw it }
        }
    }

    private fun restoreApplicationThemes(
        plan: RestorePlan,
        topBarDayMap: Map<String, String>,
        topBarNightMap: Map<String, String>,
        welcomeDayMap: Map<String, String>,
        welcomeNightMap: Map<String, String>
    ) {
        val srcRoot = File(plan.dir, Backup.APP_THEME_DIR)
        val json = File(srcRoot, Backup.APP_THEME_FILE_NAME).takeIf { it.isFile }?.readText() ?: return
        val list = GSON.fromJsonArray<ApplicationThemeManager.Config>(json).getOrThrow() ?: return
        // 封面组：旧 ID → 目录名 → 本机新 ID（组名即目录名）
        val oldIdToName: Map<String, String> =
            File(srcRoot, Backup.APP_THEME_COVER_GROUPS_FILE_NAME).takeIf { it.isFile }
                ?.let { GSON.fromJsonObject<Map<String, String>>(it.readText()).getOrThrow() }
                ?: emptyMap()
        val nameToNewId = appDb.coverGalleryDao.allGroups.associate { it.name to it.id }
        fun mapGroup(old: Long?): Long? {
            old ?: return null
            val name = oldIdToName[old.toString()] ?: return old
            return nameToNewId[name] ?: old
        }
        // 背景图：备份里放在 applicationThemes/<prefKey>/文件名
        val bgKeys = listOf(PreferKey.bgImage, PreferKey.bgImageN)
        fun restoreBg(theme: ThemeConfig.Config?): ThemeConfig.Config? {
            theme ?: return null
            val path = theme.backgroundImgPath
            if (path.isNullOrBlank()) return theme
            // 与 Backup.resolveThemeBackgroundFile 一致：网络图按 URL 换算的本地文件名暂存
            val fileName = if (path.startsWith("http")) ThemeConfig.getUrlToFile(path) else File(path).name
            for (key in bgKeys) {
                val staged = File(File(srcRoot, key), fileName)
                if (!staged.isFile) continue
                val target = File(appCtx.externalFiles.getFile(key).apply { mkdirs() }, fileName)
                staged.copyTo(target, overwrite = true)
                return theme.copy(backgroundImgPath = target.absolutePath)
            }
            return theme
        }
        val restored = list.map { config ->
            config.copy(
                dayTheme = restoreBg(config.dayTheme),
                nightTheme = restoreBg(config.nightTheme),
                dayWelcomeDir = config.dayWelcomeDir?.let { welcomeDayMap[it] ?: it },
                nightWelcomeDir = config.nightWelcomeDir?.let { welcomeNightMap[it] ?: it },
                dayTopBarDir = topBarDayMap[config.dayTopBarDir] ?: config.dayTopBarDir,
                nightTopBarDir = topBarNightMap[config.nightTopBarDir] ?: config.nightTopBarDir,
                dayCoverGroupId = mapGroup(config.dayCoverGroupId),
                nightCoverGroupId = mapGroup(config.nightCoverGroupId)
            )
        }
        ApplicationThemeManager.mergeRestored(restored, plan.shouldReplace(Backup.APP_THEME_DIR))
    }

    /**
     * 把备份目录 [source] 下的各个包目录恢复到 [target]。
     * @return 改名映射（备份原名 → 本机新名），仅包含因冲突而改名的项
     */
    private fun restorePackageDir(
        source: File,
        target: File,
        replace: Boolean,
        excludes: Set<String>
    ): Map<String, String> {
        val mapping = linkedMapOf<String, String>()
        if (!source.isDirectory) return mapping
        target.mkdirs()
        if (replace) {
            target.listFiles()?.filter { it.name !in excludes }?.forEach {
                FileUtils.delete(it, deleteRootDir = true)
            }
        }
        source.listFiles()?.filter { it.name !in excludes }?.forEach { child ->
            val dest = File(target, child.name)
            when {
                !dest.exists() -> child.copyRecursively(dest, overwrite = true)
                child.isFile -> Unit // 合并模式下根目录同名文件保留本机
                sameDirContent(child, dest, excludes) -> Unit
                else -> {
                    var n = 1
                    var newName = "${child.name}_$n"
                    while (File(target, newName).exists()) newName = "${child.name}_${++n}"
                    child.copyRecursively(File(target, newName), overwrite = true)
                    mapping[child.name] = newName
                }
            }
        }
        return mapping
    }

    /** 相对路径、大小、MD5 全部一致才视为相同（排除临时目录） */
    private fun sameDirContent(a: File, b: File, excludes: Set<String>): Boolean {
        if (!b.isDirectory) return false
        return dirDigest(a, excludes) == dirDigest(b, excludes)
    }

    private fun dirDigest(dir: File, excludes: Set<String>): Map<String, String> {
        return dir.walkTopDown()
            .onEnter { it == dir || it.name !in excludes }
            .filter { it.isFile }
            .associate { file ->
                val md = MessageDigest.getInstance("MD5")
                FileInputStream(file).use { input ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val len = input.read(buf)
                        if (len <= 0) break
                        md.update(buf, 0, len)
                    }
                }
                val hex = md.digest().joinToString("") { "%02x".format(it) }
                file.relativeTo(dir).invariantSeparatorsPath to "${file.length()}:$hex"
            }
    }

    /** 设置值引用了被改名的目录时，改写为新名 */
    private fun rewritePrefDir(key: String, mapping: Map<String, String>) {
        if (mapping.isEmpty()) return
        val old = appCtx.getPrefString(key) ?: return
        mapping[old]?.let { appCtx.putPrefString(key, it) }
    }

    /** 改名并存的包在显示名后加「(备份)」 */
    private fun appendJsonName(file: File) {
        if (!file.isFile) return
        runRestoreCatching {
            val root = JsonParser.parseString(file.readText())
            if (!root.isJsonObject) return
            val obj = root.asJsonObject
            val name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return
            if (name.endsWith("(备份)")) return
            obj.add("name", JsonPrimitive("$name(备份)"))
            file.writeText(GSON.toJson(obj))
        }.onFailure { AppLog.put("改写 ${file.path} 名称出错", it); throw it }
    }

    /** 顶栏包内的绝对路径（壁纸等）指向原设备目录，改写到本机包目录 */
    private fun rewriteTopBarJson(pkgDir: File, renamed: Boolean) {
        val file = File(pkgDir, "top_bar.json")
        if (!file.isFile) return
        runRestoreCatching {
            val regex = Regex("""[^"]*?/${Backup.TOP_BAR_DIR}/(day|night)/[^/"]+/""")
            val localPrefix = pkgDir.absolutePath.replace("\\", "/").trimEnd('/') + "/"
            // Kotlin 的 transform 结果按字面量拼接，无需转义
            val text = file.readText().replace(regex) { localPrefix }
            file.writeText(text)
            if (renamed) appendJsonName(file)
        }.onFailure { AppLog.put("改写顶栏配置路径出错 ${pkgDir.name}", it); throw it }
    }

    private fun readBackupPrefs(path: String, fileName: String): Map<String, Any>? {
        val file = File(path, "$fileName.xml")
        if (!file.exists()) return null
        return runRestoreCatching {
            val map = linkedMapOf<String, Any>()
            file.inputStream().use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, "utf-8")
                var event = parser.eventType
                while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        val name = parser.getAttributeValue(null, "name")
                        if (!name.isNullOrBlank()) {
                            when (parser.name) {
                                "string" -> map[name] = parser.nextText()
                                "int" -> parser.getAttributeValue(null, "value")?.toIntOrNull()
                                    ?.let { map[name] = it }
                                "long" -> parser.getAttributeValue(null, "value")?.toLongOrNull()
                                    ?.let { map[name] = it }
                                "float" -> parser.getAttributeValue(null, "value")?.toFloatOrNull()
                                    ?.let { map[name] = it }
                                "boolean" -> parser.getAttributeValue(null, "value")?.toBooleanStrictOrNull()
                                    ?.let { map[name] = it }
                            }
                        }
                    }
                    event = parser.next()
                }
            }
            map
        }.onFailure {
            AppLog.put("$fileName.xml\n读取配置出错\n${it.localizedMessage}", it)
            throw it
        }.getOrNull()
    }

    private fun restoreReadConfigBackgrounds(path: String, clearExisting: Boolean) {
        val bgNames = linkedSetOf<String>()
        File(path, ReadBookConfig.configFileName).takeIf { it.exists() }?.runRestoreCatching {
            GSON.fromJsonArray<ReadBookConfig.Config>(readText()).getOrThrow()
        }?.getOrThrow()?.forEach { config ->
            collectBgNames(config, bgNames)
        }
        File(path, ReadBookConfig.shareConfigFileName).takeIf { it.exists() }?.runRestoreCatching {
            GSON.fromJsonObject<ReadBookConfig.Config>(readText()).getOrThrow()
        }?.getOrThrow()?.let { config ->
            collectBgNames(config, bgNames)
        }
        if (clearExisting) {
            clearReadConfigBackgrounds()
        }
        if (bgNames.isEmpty()) return
        val bgDir = appCtx.externalFiles.getFile("bg")
        if (!bgDir.exists()) {
            bgDir.mkdirs()
        }
        bgNames.forEach { bgName ->
            val backupFile = File(path, "bg${File.separator}$bgName")
                .takeIf { it.exists() && it.isFile }
                ?: File(path, bgName).takeIf { it.exists() && it.isFile }
            backupFile?.copyTo(
                File(bgDir, bgName),
                overwrite = true,
            )
        }
    }

    private fun collectBgNames(
        config: ReadBookConfig.Config,
        bgNames: MutableSet<String>,
    ) {
        if (config.bgType == 2) {
            bgNames.add(File(config.bgStr).name)
        }
        if (config.bgTypeNight == 2) {
            bgNames.add(File(config.bgStrNight).name)
        }
    }

    private fun clearReadConfigBackgrounds() {
        val bgDir = appCtx.externalFiles.getFile("bg")
        FileUtils.delete(bgDir)
        bgDir.mkdirs()
    }

    private fun clearThemeBackgrounds() {
        listOf(PreferKey.bgImage, PreferKey.bgImageN).forEach { prefKey ->
            val bgDir = appCtx.externalFiles.getFile(prefKey)
            // 应用主题自带的背景图（application_theme_ 前缀）归应用主题管理，这里不清理
            bgDir.listFiles()?.forEach { file ->
                if (!file.name.startsWith(ThemeConfig.APP_THEME_BG_PREFIX)) {
                    if (file.isDirectory) file.deleteRecursively() else file.delete()
                }
            }
            bgDir.mkdirs()
        }
    }

    private fun fixReadConfigBackgroundPaths() {
        var updated = false
        ReadBookConfig.configList.forEach { config ->
            if (fixReadConfigBackgroundPath(config)) {
                updated = true
            }
        }
        runRestoreCatching { ReadBookConfig.shareConfig }.getOrNull()?.let { shareConfig ->
            if (fixReadConfigBackgroundPath(shareConfig)) {
                updated = true
            }
        }
        if (updated) {
            ReadBookConfig.save()
        }
    }

    private fun fixReadConfigBackgroundPath(config: ReadBookConfig.Config): Boolean {
        var updated = false
        if (config.bgType == 2) {
            val fixedPath = fixReadBgPath(config.bgStr)
            if (fixedPath != config.bgStr) {
                config.bgStr = fixedPath
                updated = true
            }
        }
        if (config.bgTypeNight == 2) {
            val fixedPath = fixReadBgPath(config.bgStrNight)
            if (fixedPath != config.bgStrNight) {
                config.bgStrNight = fixedPath
                updated = true
            }
        }
        return updated
    }

    private fun fixReadBgPath(bgPath: String): String {
        if (bgPath.isBlank()) return bgPath
        val bgName = File(bgPath).name
        val localFile = appCtx.externalFiles.getFile("bg", bgName)
        return if (localFile.exists()) {
            localFile.absolutePath
        } else {
            bgPath
        }
    }

    private fun restoreThemeBackgrounds(backupPath: String, clearExisting: Boolean) {
        if (clearExisting) {
            clearThemeBackgrounds()
        }
        // 从 config.xml 中读取主题背景图片路径
        val configPrefs = readBackupPrefs(backupPath, "config")

        // 恢复白天主题背景
        (configPrefs?.get(PreferKey.bgImage) as? String)?.let { bgPath ->
            restoreThemeBgFile(backupPath, bgPath, PreferKey.bgImage)
        }

        // 恢复夜间主题背景
        (configPrefs?.get(PreferKey.bgImageN) as? String)?.let { bgPath ->
            restoreThemeBgFile(backupPath, bgPath, PreferKey.bgImageN)
        }
        File(backupPath, ThemeConfig.configFileName).takeIf { it.exists() }?.runRestoreCatching {
            GSON.fromJsonArray<ThemeConfig.Config>(readText()).getOrThrow()
        }?.getOrThrow()?.forEach { config ->
            val bgPath = config.backgroundImgPath ?: return@forEach
            val prefKey = if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage
            restoreThemeBgFile(backupPath, bgPath, prefKey)
        }
    }

    private fun restoreThemeBgFile(backupPath: String, bgPath: String, prefKey: String) {
        if (bgPath.isBlank()) return

        val bgFile = if (bgPath.startsWith("http")) {
            // 在线图片，文件名从 URL 计算
            val name = ThemeConfig.getUrlToFile(bgPath)
            appCtx.externalFiles.getFile(prefKey, name)
        } else if (bgPath.contains(File.separator)) {
            // 本地路径，提取文件名
            val name = File(bgPath).name
            appCtx.externalFiles.getFile(prefKey, name)
        } else {
            // 已经是文件名
            appCtx.externalFiles.getFile(prefKey, bgPath)
        }

        // 从备份目录复制文件
        val bgName = if (bgPath.startsWith("http")) {
            ThemeConfig.getUrlToFile(bgPath)
        } else {
            File(bgPath).name
        }
        val backupFile = File(backupPath, "$prefKey${File.separator}$bgName")
            .takeIf { it.exists() && it.isFile }
            ?: File(backupPath, bgName).takeIf { it.exists() && it.isFile }
        if (backupFile != null) {
            val targetDir = appCtx.externalFiles.getFile(prefKey)
            if (!targetDir.exists()) {
                targetDir.mkdirs()
            }
            backupFile.copyTo(File(targetDir, bgName), overwrite = true)
            LogUtils.d(TAG, "恢复主题背景: $bgName -> ${bgFile.absolutePath}")
        }
    }

    private fun clearThemeRestorePrefs() {
        appCtx.defaultSharedPreferences.edit {
            themeRestorePrefKeys.forEach(::remove)
        }
    }

    private fun fixThemeBackgroundPaths() {
        // 修正白天主题背景路径
        appCtx.getPrefString(PreferKey.bgImage)?.let { bgPath ->
            val fixedPath = fixThemeBgPath(bgPath, PreferKey.bgImage)
            if (fixedPath != bgPath) {
                appCtx.putPrefString(PreferKey.bgImage, fixedPath)
                LogUtils.d(TAG, "修正白天主题背景路径: $bgPath -> $fixedPath")
            }
        }

        // 修正夜间主题背景路径
        appCtx.getPrefString(PreferKey.bgImageN)?.let { bgPath ->
            val fixedPath = fixThemeBgPath(bgPath, PreferKey.bgImageN)
            if (fixedPath != bgPath) {
                appCtx.putPrefString(PreferKey.bgImageN, fixedPath)
                LogUtils.d(TAG, "修正夜间主题背景路径: $bgPath -> $fixedPath")
            }
        }
    }

    private suspend fun fixThemeConfigBackgroundPaths() {
        var updated = false
        ThemeConfig.configList.forEachIndexed { index, config ->
            val bgPath = config.backgroundImgPath ?: return@forEachIndexed
            val prefKey = if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage
            val fixedPath = fixThemeBgPath(bgPath, prefKey)
            if (fixedPath != bgPath) {
                ThemeConfig.configList[index] = config.copy(backgroundImgPath = fixedPath)
                updated = true
                LogUtils.d(TAG, "修正主题配置背景路径: $bgPath -> $fixedPath")
            }
        }
        if (updated) {
            ThemeConfig.save()
        }
    }

    private fun fixThemeBgPath(bgPath: String, prefKey: String): String {
        if (bgPath.isBlank()) return bgPath
        // 在线图片路径不需要修正
        if (bgPath.startsWith("http")) return bgPath
        // 已经是文件名，不需要修正
        if (!bgPath.contains(File.separator)) return bgPath

        // 提取文件名，拼接新设备路径
        val bgName = File(bgPath).name
        val newFile = appCtx.externalFiles.getFile(prefKey, bgName)
        if (newFile.exists()) {
            return newFile.absolutePath
        }
        // 如果新路径不存在，返回文件名（ThemeConfig.getBgImage 会自动处理）
        return bgName
    }

    /**
     * 恢复书籍缓存
     *
     * 流程：
     * 1. 恢复章节目录（如果有）
     * 2. 读取缓存索引文件
     * 3. 遍历索引，匹配当前设备上的书籍
     * 4. 获取当前书籍的章节列表
     * 5. 根据章节标题匹配，重命名章节文件
     * 6. 复制缓存文件到对应位置
     *
     * 匹配策略：
     * 1. 优先按章节序号精确匹配
     * 2. 其次按章节标题匹配
     */
    private suspend fun restoreBookCache(path: String, sensitiveSnapshot: RestoreSensitiveSnapshot) {
        val restoreContext = currentCoroutineContext()
        LogUtils.d(TAG, "开始恢复书籍缓存，路径: $path")

        if (BackupConfig.ignoreBookCache) {
            LogUtils.d(TAG, "忽略书籍缓存恢复（配置项已禁用）")
            AppLog.put("书籍缓存恢复被忽略，请在恢复配置中启用")
            return
        }

        // 先恢复章节目录
        val indexFile = File(path, bookCacheIndexFileName)
        if (!indexFile.exists()) {
            LogUtils.d(TAG, "书籍缓存索引文件不存在: ${indexFile.absolutePath}")
            AppLog.put("书籍缓存索引文件不存在，无法恢复书籍缓存")

            // 尝试从 bookCacheBooks.json 直接恢复书籍信息
            val booksFile = File(path, bookCacheBooksFileName)
            if (booksFile.exists()) {
                LogUtils.d(TAG, "尝试从 bookCacheBooks.json 直接恢复书籍信息")
                try {
                    ensureDefaultBookGroups()
                    val books = fileToListT<Book>(path, bookCacheBooksFileName)
                        .orEmpty()
                        .mapNotNull { it.sanitizeForCacheRestore() }
                        .map(sensitiveSnapshot::book)

                    if (books.isNotEmpty()) {
                        LogUtils.d(TAG, "从 bookCacheBooks.json 读取到 ${books.size} 本书")

                        val localBooks = appDb.bookDao.all
                        LogUtils.d(TAG, "当前数据库中有 ${localBooks.size} 本书")

                        val missingBooks = books.filter { book ->
                            val exists = localBooks.any { it.bookUrl == book.bookUrl || it.name == book.name }
                            LogUtils.d(TAG, "书籍《${book.name}》${if (exists) "已存在" else "不存在"}")
                            !exists
                        }.map { book ->
                            book.copy(
                                group = 0,
                                type = book.type and BookType.notShelf.inv(),
                            )
                        }

                        if (missingBooks.isNotEmpty()) {
                            appDb.bookDao.insert(*missingBooks.toTypedArray())
                            LogUtils.d(TAG, "从 bookCacheBooks.json 恢复书籍: ${missingBooks.size}")
                            AppLog.put("从书籍缓存恢复 ${missingBooks.size} 本书到书架")

                            // 发送书架刷新事件
                            postEvent(EventBus.BOOKSHELF_REFRESH, "")
                        } else {
                            LogUtils.d(TAG, "所有书籍已存在，无需恢复")
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    LogUtils.d(TAG, "从 bookCacheBooks.json 恢复失败: ${e.message}")
                    AppLog.put("从 bookCacheBooks.json 恢复失败\n${e.localizedMessage}", e)
                    throw e
                }
            }
            return
        }

        LogUtils.d(TAG, "找到书籍缓存索引文件: ${indexFile.absolutePath}, 大小: ${indexFile.length()}")

        val cacheIndexList = runRestoreCatching {
            val json = indexFile.readText()
            LogUtils.d(TAG, "索引文件内容长度: ${json.length}")
            parseBookCacheIndexList(json)
        }.getOrThrow() ?: throw NoStackTraceException("书籍缓存索引文件解析失败")

        if (cacheIndexList.isEmpty()) {
            LogUtils.d(TAG, "书籍缓存索引为空")
            AppLog.put("书籍缓存索引为空")
            return
        }

        LogUtils.d(TAG, "解析到 ${cacheIndexList.size} 个书籍缓存索引")
        cacheIndexList.forEach { index ->
            LogUtils.d(TAG, "  - 《${index.bookName}》作者: ${index.author}, 目录: ${index.folderName}, 章节数: ${index.chapters.size}")
        }

        restoreBookCacheBooks(path, cacheIndexList, sensitiveSnapshot)
        // 新包已带 bookChapter.json（DB 阶段统一恢复），避免重复 delByBook + insert
        if (!File(path, "bookChapter.json").exists()) {
            restoreBookChapterCache(path, sensitiveSnapshot)
        }

        val backupCacheDir = resolveBackupCacheDir(path, cacheIndexList)
        if (backupCacheDir == null) {
            LogUtils.d(TAG, "备份缓存目录不存在")
            return
        }

        val targetCacheDir = File(BookHelp.cachePath)
        if (!targetCacheDir.exists()) {
            targetCacheDir.mkdirs()
        }

        val allBooks = appDb.bookDao.all
        var restoredCount = 0
        var chapterRestoredCount = 0

        cacheIndexList.forEach { cacheIndex ->
            restoreContext.ensureActive()
            val matchedBook = findMatchingBook(cacheIndex, allBooks)
            if (matchedBook == null) {
                LogUtils.d(TAG, "未找到匹配书籍: ${cacheIndex.bookName}")
                return@forEach
            }

            val sourceCacheDir = File(backupCacheDir, cacheIndex.folderName)
            if (!sourceCacheDir.exists()) {
                LogUtils.d(TAG, "备份缓存目录不存在: ${cacheIndex.folderName}")
                return@forEach
            }

            val targetFolderName = matchedBook.getFolderName()
            val targetBookDir = File(targetCacheDir, targetFolderName)
            if (!targetBookDir.exists()) {
                targetBookDir.mkdirs()
            }

            // 获取当前书籍的章节列表
            val currentChapters = appDb.bookChapterDao.getChapterList(matchedBook.bookUrl)
            val currentChapterByIndex = currentChapters.associateBy { it.index }
            val currentChapterByTitle = currentChapters.associateBy { it.title }

            // 恢复章节文件，根据需要重命名
            val copiedSourceNames = hashSetOf<String>()
            cacheIndex.chapters.forEach { chapterInfo ->
                restoreContext.ensureActive()
                val sourceFile = File(sourceCacheDir, chapterInfo.fileName)
                if (!sourceFile.exists()) {
                    return@forEach
                }

                // 查找匹配的当前章节
                val targetChapter = currentChapterByIndex[chapterInfo.index]
                    ?: currentChapterByTitle[chapterInfo.title]

                if (targetChapter == null) {
                    LogUtils.d(TAG, "未找到匹配章节: ${chapterInfo.title}")
                    return@forEach
                }

                // 计算目标文件名
                val targetFileName = targetChapter.getFileName()
                val targetFile = File(targetBookDir, targetFileName)

                // 复制文件（如果文件名不同则重命名）
                sourceFile.copyTo(targetFile, overwrite = true)
                copiedSourceNames.add(sourceFile.name)
                chapterRestoredCount++
            }
            sourceCacheDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".nb") && it.name !in copiedSourceNames }
                ?.forEach { sourceFile ->
                    restoreContext.ensureActive()
                    sourceFile.copyTo(File(targetBookDir, sourceFile.name), overwrite = true)
                    chapterRestoredCount++
                }

            // 复制图片文件夹（如果有）
            val sourceImageDir = File(sourceCacheDir, "images")
            if (sourceImageDir.exists()) {
                val targetImageDir = File(targetBookDir, "images")
                copyRestoreImages(sourceImageDir, targetImageDir)
            }

            restoredCount++
            LogUtils.d(TAG, "恢复书籍缓存: ${matchedBook.name} -> $targetFolderName")
        }

        LogUtils.d(TAG, "书籍缓存恢复完成，共恢复 $restoredCount 本书，$chapterRestoredCount 个章节")
    }

    /** 图片目录可能含大量文件；逐文件检查取消，保留原有覆盖复制策略。 */
    private suspend fun copyRestoreImages(source: File, target: File) {
        val restoreContext = currentCoroutineContext()
        source.walkTopDown().onFail { _, error -> throw error }.forEach { file ->
            restoreContext.ensureActive()
            val destination = file.relativeTo(source).path.let { relative ->
                if (relative.isEmpty()) target else File(target, relative)
            }
            if (file.isDirectory) {
                if (!destination.isDirectory) file.copyTo(destination, overwrite = true)
            } else {
                // 沿用标准库覆盖语义，包括目标恰好是目录的历史边界。
                file.copyRecursively(destination, overwrite = true)
            }
        }
    }

    /** 从缓存备份补充缺失书籍，继续保留本地已存在书籍。 */
    private suspend fun restoreBookCacheBooks(path: String, cacheIndexList: List<BookCacheIndex>, sensitiveSnapshot: RestoreSensitiveSnapshot) {
        val restoreContext = currentCoroutineContext()
        LogUtils.d(TAG, "开始恢复书籍缓存书架信息")

        ensureDefaultBookGroups()
        LogUtils.d(TAG, "已确保默认书籍分组存在")

        val backupBooks = fileToListT<Book>(path, bookCacheBooksFileName)
            .orEmpty()
            .mapNotNull { it.sanitizeForCacheRestore() }
            .map(sensitiveSnapshot::book)

        LogUtils.d(TAG, "从 $bookCacheBooksFileName 读取到 ${backupBooks.size} 本书")

        val books = backupBooks.ifEmpty {
            LogUtils.d(TAG, "使用缓存索引生成最小书籍记录")
            cacheIndexList.map {
                Book(
                    bookUrl = it.bookUrl,
                    name = it.bookName,
                    author = it.author,
                    originName = it.bookName,
                )
            }
        }

        if (books.isEmpty()) {
            LogUtils.d(TAG, "没有需要恢复的书籍")
            return
        }

        val localBooks = appDb.bookDao.all
        LogUtils.d(TAG, "当前数据库中有 ${localBooks.size} 本书")

        val missingBooks = books
            .filter { book ->
                restoreContext.ensureActive()
                val matched = findMatchingBook(
                    BookCacheIndex(
                        bookUrl = book.bookUrl,
                        bookName = book.name,
                        author = book.author,
                        folderName = book.getFolderName(),
                    ),
                    localBooks,
                )
                val exists = matched != null
                LogUtils.d(TAG, "书籍《${book.name}》${if (exists) "已存在 (匹配: ${matched?.name})" else "不存在，将恢复"}")
                !exists
            }
            .map { book ->
                book.copy(
                    group = 0,
                    type = book.type and BookType.notShelf.inv(),
                )
            }

        if (missingBooks.isNotEmpty()) {
            LogUtils.d(TAG, "准备插入 ${missingBooks.size} 本缺失书籍")
            missingBooks.forEach { book ->
                LogUtils.d(TAG, "  - 《${book.name}》作者: ${book.author}, bookUrl: ${book.bookUrl}, type: ${book.type}, group: ${book.group}")
            }

            appDb.bookDao.insert(*missingBooks.toTypedArray())
            LogUtils.d(TAG, "恢复书籍缓存书架信息: ${missingBooks.size}")
            AppLog.put("从书籍缓存恢复 ${missingBooks.size} 本书到书架")

            // 发送书架刷新事件
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        } else {
            LogUtils.d(TAG, "所有书籍已存在，无需恢复")
        }
    }

    private fun ensureDefaultBookGroups() {
        val defaults = arrayOf(
            BookGroup(BookGroup.IdAll, appCtx.getString(R.string.all), order = -10, show = true),
            BookGroup(
                BookGroup.IdLocal,
                appCtx.getString(R.string.local),
                order = -9,
                enableRefresh = false,
                show = true,
            ),
            BookGroup(BookGroup.IdAudio, appCtx.getString(R.string.audio), order = -8, show = true),
            BookGroup(
                BookGroup.IdNetNone,
                appCtx.getString(R.string.net_no_group),
                order = -7,
                show = true,
            ),
            BookGroup(
                BookGroup.IdLocalNone,
                appCtx.getString(R.string.local_no_group),
                order = -6,
                show = false,
            ),
            BookGroup(BookGroup.IdVideo, appCtx.getString(R.string.video), order = -5, show = true),
            BookGroup(
                BookGroup.IdError,
                appCtx.getString(R.string.update_book_fail),
                order = -1,
                show = true,
            ),
        ).filter { appDb.bookGroupDao.getByID(it.groupId) == null }

        if (defaults.isNotEmpty()) {
            appDb.bookGroupDao.insert(*defaults.toTypedArray())
        }
    }

    private fun resolveBackupCacheDir(path: String, cacheIndexList: List<BookCacheIndex>): File? {
        val cacheDir = File(path, bookCacheFolderName)
        if (cacheDir.exists()) {
            return cacheDir
        }
        return File(path).takeIf { rootDir ->
            cacheIndexList.any { File(rootDir, it.folderName).exists() }
        }
    }

    private suspend fun restoreBookChapterCache(path: String, sensitiveSnapshot: RestoreSensitiveSnapshot) {
        val restoreContext = currentCoroutineContext()
        val chapterFile = File(path, "bookChapterCache.json")
        if (!chapterFile.exists()) {
            LogUtils.d(TAG, "章节目录文件不存在")
            return
        }

        val chapters = fileToListT<BookChapter>(path, "bookChapterCache.json")
        if (chapters.isNullOrEmpty()) {
            LogUtils.d(TAG, "章节目录为空")
            return
        }

        // 按 bookUrl 分组
        val chaptersByBook = chapters.groupBy { it.bookUrl }
        var restoredBookCount = 0
        var restoredChapterCount = 0

        chaptersByBook.forEach { (bookUrl, chapterList) ->
            restoreContext.ensureActive()
            // 检查书籍是否存在
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                // 尝试通过缓存索引中的书名匹配
                val cacheIndexFile = File(path, bookCacheIndexFileName)
                if (cacheIndexFile.exists()) {
                    val cacheIndexList = runRestoreCatching {
                        parseBookCacheIndexList(cacheIndexFile.readText())
                    }.getOrThrow()

                    val cacheIndex = cacheIndexList?.find { it.bookUrl == bookUrl }
                    if (cacheIndex != null) {
                        val matchedBook = appDb.bookDao.all.find { it.name == cacheIndex.bookName }
                        if (matchedBook != null) {
                            // 更新章节的 bookUrl
                            val updatedChapters = chapterList.map { chapter ->
                                sensitiveSnapshot.chapter(chapter.copy(bookUrl = matchedBook.bookUrl))
                            }
                            // 按主键 (bookUrl, url) REPLACE，不删除本地已有章节
                            appDb.bookChapterDao.insert(*updatedChapters.toTypedArray())
                            restoredBookCount++
                            restoredChapterCount += updatedChapters.size
                            LogUtils.d(TAG, "恢复章节目录: ${matchedBook.name}, ${updatedChapters.size} 章")
                        }
                    }
                }
            } else {
                // 书籍存在：按主键 REPLACE，保留本地已有的其他章节
                appDb.bookChapterDao.insert(*chapterList.map { sensitiveSnapshot.chapter(it) }.toTypedArray())
                restoredBookCount++
                restoredChapterCount += chapterList.size
                LogUtils.d(TAG, "恢复章节目录: ${book.name}, ${chapterList.size} 章")
            }
        }

        LogUtils.d(TAG, "章节目录恢复完成，共 $restoredBookCount 本书，$restoredChapterCount 章")
    }

    /**
     * 查找匹配的书籍
     *
     * @param cacheIndex 缓存索引信息
     * @param allBooks 所有书籍列表
     * @return 匹配的书籍，未找到返回null
     */
    private fun findMatchingBook(
        cacheIndex: BookCacheIndex,
        allBooks: List<Book>,
    ): Book? {
        // 优先按 bookUrl 精确匹配
        allBooks.find { it.bookUrl == cacheIndex.bookUrl }?.let { return it }

        // 其次按 书名+作者 匹配
        val normalizedAuthor = cacheIndex.author.trim()
        allBooks.filter {
            it.name == cacheIndex.bookName &&
                (it.author?.trim() ?: "") == normalizedAuthor
        }.firstOrNull()?.let { return it }

        // 最后按书名模糊匹配（作者可能为空或不一致）
        allBooks.filter { it.name == cacheIndex.bookName }.firstOrNull()?.let { return it }

        return null
    }

    private fun parseBookCacheIndexList(json: String): List<BookCacheIndex>? {
        return runRestoreCatching {
            val root = JsonParser.parseString(json)
            if (!root.isJsonArray) {
                throw NoStackTraceException("书籍缓存索引不是列表")
            }
            root.asJsonArray.mapNotNull { element ->
                val obj = element.asJsonObjectOrNull() ?: return@mapNotNull null
                val bookUrl = obj.stringOrBlank("bookUrl")
                val bookName = obj.stringOrBlank("bookName")
                val folderName = obj.stringOrBlank("folderName")
                if (folderName.isBlank() || (bookUrl.isBlank() && bookName.isBlank())) {
                    return@mapNotNull null
                }
                BookCacheIndex(
                    bookUrl = bookUrl,
                    bookName = bookName,
                    author = obj.stringOrBlank("author"),
                    folderName = folderName,
                    chapters = obj.arrayOrEmpty("chapters").mapNotNull { chapterElement ->
                        val chapter = chapterElement.asJsonObjectOrNull() ?: return@mapNotNull null
                        val fileName = chapter.stringOrBlank("fileName")
                        if (fileName.isBlank()) {
                            return@mapNotNull null
                        }
                        ChapterCacheInfo(
                            index = chapter.intOrZero("index"),
                            title = chapter.stringOrBlank("title"),
                            titleMD5 = chapter.stringOrBlank("titleMD5"),
                            fileName = fileName,
                        )
                    },
                )
            }.sanitizeBookCacheIndexes()
        }.onFailure {
            AppLog.put("$bookCacheIndexFileName\n读取解析出错\n${it.localizedMessage}", it)
            throw it
        }.getOrNull()
    }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.stringOrBlank(name: String): String {
        val element = get(name) ?: return ""
        return runRestoreCatching {
            if (element.isJsonNull) "" else element.asString ?: ""
        }.getOrDefault("")
    }

    private fun JsonObject.intOrZero(name: String): Int {
        val element = get(name) ?: return 0
        return runRestoreCatching {
            if (element.isJsonNull) 0 else element.asInt
        }.getOrDefault(0)
    }

    private fun JsonObject.arrayOrEmpty(name: String): List<JsonElement> {
        val element = get(name) ?: return emptyList()
        return if (element.isJsonArray) element.asJsonArray.toList() else emptyList()
    }

    private fun List<BookCacheIndex>.sanitizeBookCacheIndexes(): List<BookCacheIndex> {
        LogUtils.d(TAG, "开始清理书籍缓存索引，原始数量: ${this.size}")

        return mapNotNull { cacheIndex ->
            @Suppress("USELESS_CAST")
            val bookUrl = (cacheIndex.bookUrl as String?) ?: ""

            @Suppress("USELESS_CAST")
            val bookName = (cacheIndex.bookName as String?) ?: ""

            @Suppress("USELESS_CAST")
            val folderName = (cacheIndex.folderName as String?) ?: ""

            LogUtils.d(TAG, "处理索引: bookUrl='$bookUrl', bookName='$bookName', folderName='$folderName'")

            if (folderName.isBlank() || (bookUrl.isBlank() && bookName.isBlank())) {
                LogUtils.d(TAG, "跳过无效书籍缓存索引: bookUrl=$bookUrl, bookName=$bookName, folderName=$folderName")
                return@mapNotNull null
            }
            @Suppress("USELESS_CAST")
            val chapters = (cacheIndex.chapters as List<ChapterCacheInfo>?)
                .orEmpty()
                .mapNotNull { chapterInfo ->
                    @Suppress("USELESS_CAST")
                    val fileName = (chapterInfo.fileName as String?) ?: ""
                    if (fileName.isBlank()) {
                        return@mapNotNull null
                    }
                    @Suppress("USELESS_CAST")
                    val title = (chapterInfo.title as String?) ?: ""

                    @Suppress("USELESS_CAST")
                    val titleMD5 = (chapterInfo.titleMD5 as String?) ?: ""
                    chapterInfo.copy(
                        title = title,
                        titleMD5 = titleMD5,
                        fileName = fileName,
                    )
                }
            @Suppress("USELESS_CAST")
            cacheIndex.copy(
                bookUrl = bookUrl,
                bookName = bookName,
                author = (cacheIndex.author as String?) ?: "",
                folderName = folderName,
                chapters = chapters,
            )
        }
    }

    private fun Book.sanitizeForCacheRestore(): Book? {
        @Suppress("USELESS_CAST")
        bookUrl = (bookUrl as String?) ?: ""
        @Suppress("USELESS_CAST")
        name = (name as String?) ?: ""
        @Suppress("USELESS_CAST")
        author = (author as String?) ?: ""
        @Suppress("USELESS_CAST")
        originName = (originName as String?) ?: name
        if (bookUrl.isBlank() && name.isBlank()) {
            LogUtils.d(TAG, "跳过无效缓存书籍信息")
            return null
        }
        return this
    }
}
