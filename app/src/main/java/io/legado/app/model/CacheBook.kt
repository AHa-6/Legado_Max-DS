package io.legado.app.model

import android.content.Context
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.ConcurrentException
import io.legado.app.help.ConcurrentRateLimiter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityScanner
import io.legado.app.help.book.CacheQualityStore
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.globalExecutor
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.debug.ToastContext
import io.legado.app.model.debug.ToastSourceType
import io.legado.app.model.debug.ToastRuleType
import io.legado.app.service.CacheBookService
import io.legado.app.service.ExportBookService
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import io.legado.app.utils.startService
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * 每本书单独跟踪批量任务。调用方持有书籍模型的锁，完成通知也在同一把锁下结算。
 * cancel 只请求取消，阻塞中的正文写入可能还在继续；不能用取消回调或清空队列替代完成通知。
 */
internal class CacheBatch(private val owner: Any) {
    private val tasks = mutableSetOf<Coroutine<*>>()
    val hasTasks get() = tasks.isNotEmpty()
    @Volatile
    var draining = false
        private set
    var checkPending = false
        private set
    @Volatile
    var stopped = false
        private set

    fun enqueue() {
        stopped = false
        checkPending = true
    }

    /** 服务随后销毁时不得撤销用户停止已保留的检查。 */
    fun stop(byUser: Boolean) {
        if (stopped) return
        stopped = true
        if (!byUser) checkPending = false
        draining = hasTasks
        tasks.toList().forEach { it.cancel() }
    }

    /** 仅注册尚未启动的任务。快速重开时，旧任务仍按停止结算，不恢复旧重试。 */
    fun start(task: Coroutine<*>, onFinished: (stopped: Boolean) -> Unit) {
        check(!draining && !stopped)
        tasks.add(task)
        task.invokeOnCompletion {
            synchronized(owner) {
                val wasStopped = draining
                tasks.remove(task)
                if (!hasTasks) draining = false
                onFinished(wasStopped)
            }
        }
        task.start()
    }

    fun takeCheck(stoppedDuringPreparation: Boolean = false): Boolean {
        if (hasTasks || (!checkPending && !stoppedDuringPreparation)) return false
        checkPending = false
        return true
    }
}

object CacheBook {

    val cacheBookMap = ConcurrentHashMap<String, CacheBookModel>()

    // 同一本书可同时收到多个不连续的下载范围，查库和加载目录期间也属于排队中。
    private val preparing = ConcurrentHashMap<Coroutine<*>, String>()
    // 查库前还没有模型。按书保留停止意图，合并同书的多个准备任务和已入队范围。
    private val stoppedPreparations = ConcurrentHashMap.newKeySet<String>()
    internal val hasPendingStarts get() = preparing.keys.any { !it.isCancelled }
    private val workingState = MutableStateFlow(true)
    private val mutex = Mutex()

    private val downloadingBySource = ConcurrentHashMap<String, String>()

    /**
     * 根据书籍URL获取或创建缓存模型
     * @param bookUrl 书籍URL
     * @return 缓存书籍模型，如果书籍或书源不存在则返回null
     */
    @Synchronized
    fun getOrCreate(bookUrl: String): CacheBookModel? {
        val book = appDb.bookDao.getBook(bookUrl) ?: return null
        val bookSource = appDb.bookSourceDao.getBookSource(book.origin) ?: return null
        updateBookSource(bookSource)
        var cacheBook = cacheBookMap[bookUrl]
        if (cacheBook != null) {
            //存在时更新,书源可能会变化,必须更新
            cacheBook.bookSource = bookSource
            cacheBook.book = book
            return cacheBook
        }
        cacheBook = CacheBookModel(bookSource, book)
        cacheBookMap[bookUrl] = cacheBook
        return cacheBook
    }

    /**
     * 根据书源和书籍获取或创建缓存模型
     * @param bookSource 书源
     * @param book 书籍
     * @return 缓存书籍模型
     */
    @Synchronized
    fun getOrCreate(bookSource: BookSource, book: Book): CacheBookModel {
        updateBookSource(bookSource)
        var cacheBook = cacheBookMap[book.bookUrl]
        if (cacheBook != null) {
            //存在时更新,书源可能会变化,必须更新
            cacheBook.bookSource = bookSource
            cacheBook.book = book
            return cacheBook
        }
        cacheBook = CacheBookModel(bookSource, book)
        cacheBookMap[book.bookUrl] = cacheBook
        return cacheBook
    }

    /**
     * 更新书源
     * @param newBookSource 新的书源
     */
    private fun updateBookSource(newBookSource: BookSource) {
        // 如果缓存服务正在运行，保留已注入的缓存并发率
        val userRate = if (CacheBookService.isRun) AppConfig.cacheConcurrentRate else null
        cacheBookMap.forEach {
            val model = it.value
            if (model.bookSource.bookSourceUrl == newBookSource.bookSourceUrl) {
                model.bookSource = newBookSource
                // 如果有有效的缓存并发率，重新注入
                if (userRate != null) {
                    val effectiveRate = ConcurrentRateLimiter.effectiveRate(
                        userRate,
                        newBookSource.concurrentRate
                    )
                    if (effectiveRate != null && effectiveRate != newBookSource.concurrentRate) {
                        model.bookSource.concurrentRate = effectiveRate
                        ConcurrentRateLimiter.updateConcurrentRate(newBookSource.bookSourceUrl, effectiveRate)
                    }
                }
            }
        }
    }

    /**
     * 启动缓存书籍服务
     * @param context 上下文
     * @param book 书籍
     * @param start 起始章节索引
     * @param end 结束章节索引
     */
    fun start(context: Context, book: Book, start: Int, end: Int) {
        if (!book.isLocal) {
            context.startService<CacheBookService> {
                action = IntentAction.start
                putExtra("bookUrl", book.bookUrl)
                putExtra("start", start)
                putExtra("end", end)
            }
        }
    }

    /**
     * 移除缓存书籍
     * @param context 上下文
     * @param bookUrl 书籍URL
     */
    fun remove(context: Context, bookUrl: String) {
        if (!CacheBookService.isRun) {
            // 书架预缓存可能由 MainViewModel 调度，不启动一个新服务去停止它。
            cacheBookMap[bookUrl]?.stop(byUser = true)
            return
        }
        context.startService<CacheBookService> {
            action = IntentAction.remove
            putExtra("bookUrl", bookUrl)
        }
    }

    /**
     * 停止缓存书籍服务
     * @param context 上下文
     */
    fun stop(context: Context) {
        if (CacheBookService.isRun) {
            context.startService<CacheBookService> {
                action = IntentAction.stop
            }
        } else {
            close(byUser = true)
        }
    }

    /** 先登记再启动，停止时连尚未生成章节队列的请求也一起取消。 */
    internal fun prepare(bookUrl: String, task: Coroutine<*>) {
        synchronized(preparing) { preparing[task] = bookUrl }
        task.invokeOnCompletion {
            val model = synchronized(preparing) {
                preparing.remove(task)
                val current = cacheBookMap[bookUrl]
                if (current == null && !preparing.containsValue(bookUrl) &&
                    stoppedPreparations.remove(bookUrl)
                ) {
                    checkCachedText(bookUrl)
                }
                current
            }
            // 不在准备表锁内获取模型锁。已有模型还要等同书的下载、重试和阅读请求。
            model?.finishBook()
        }
        task.start()
    }

    /** bookUrl 为空表示全部。取消可能同步触发完成通知，所以先登记，再在锁外取消。 */
    internal fun cancelPreparation(bookUrl: String?, byUser: Boolean) {
        val tasks = synchronized(preparing) {
            val selected = preparing.filterValues { bookUrl == null || it == bookUrl }
            if (byUser) stoppedPreparations.addAll(selected.values)
            selected.keys
        }
        tasks.forEach { it.cancel() }
    }

    /** 查库期间书籍模型可能还没创建，清理前也要检查这部分排队任务。 */
    internal fun isBusy(url: String): Boolean =
        preparing.containsValue(url) || cacheBookMap[url]?.isRun() == true

    /** 仅用户明确停止时保留批量检查。模型由各自最后一个任务移除，不能提前清空。 */
    fun close(byUser: Boolean = false) {
        cancelPreparation(null, byUser)
        cacheBookMap.values.forEach { it.stop(byUser) }
        if (cacheBookMap.isEmpty()) setWorkingState(true)
        downloadingBySource.clear()
        successDownloadSet.clear()
        errorDownloadMap.clear()
    }

    /**
     * 设置工作状态
     * @param value 工作状态值
     */
    fun setWorkingState(value: Boolean) {
        workingState.value = value
    }

    /**
     * 启动处理任务
     * @param context 协程上下文
     */
    suspend fun startProcessJob(context: CoroutineContext) = mutex.withLock {
        flow {
            while (currentCoroutineContext().isActive && (cacheBookMap.isNotEmpty() || preparing.isNotEmpty())) {
                var emitted = false

                cacheBookMap.forEach { (_, model) ->
                    workingState.first { it }
                    if (model.reserveSource()) {
                        emit(model)
                        emitted = true
                    }
                }

                if (!emitted) {
                    delay(1000)
                }
            }
        }.onStart {
            postEvent(EventBus.UP_DOWNLOAD_STATE, "")
        }.onEachParallel(AppConfig.threadCount) {
            coroutineScope {
                it.download(this, context)
            }
        }.onCompletion {
            postEvent(EventBus.UP_DOWNLOAD_STATE, "")
        }.collect()
    }


    val downloadSummary: String
        get() {
            return "正在下载:${onDownloadCount}|等待中:${waitCount}|失败:${errorDownloadMap.count()}|成功:${successDownloadSet.size}"
        }

    val isRun: Boolean
        get() {
            if (preparing.isNotEmpty()) return true
            cacheBookMap.forEach {
                if (it.value.isRun()) {
                    return true
                }
            }
            return false
        }

    private val waitCount: Int
        get() {
            var count = 0
            cacheBookMap.forEach {
                count += it.value.waitCount
            }
            return count
        }

    val onDownloadCount: Int
        get() {
            var count = 0
            cacheBookMap.forEach {
                count += it.value.onDownloadCount
            }
            return count
        }

    val successDownloadSet: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val errorDownloadMap = ConcurrentHashMap<String, Int>()

    /** 尚未创建模型就停止时只查本地书籍和清单，不为清理发起详情、目录或正文请求。 */
    private fun checkCachedText(url: String, snapshot: Book? = null) {
        globalExecutor.execute {
            runCatching {
                val finishedBook = snapshot ?: appDb.bookDao.getBook(url) ?: return@execute
                if (!finishedBook.isOnLineTxt) return@execute
                val manifest = CacheManifestHelper.read(finishedBook)?.takeIf { it.bookUrl == url }
                val chapters = appDb.bookChapterDao.getChapterList(url).ifEmpty {
                    manifest?.let { CacheManifestHelper.toChapters(it) }.orEmpty()
                }
                // 后台排队期间也可能启动新的缓存或导出，删除前逐章复核。
                val cleared = CacheQualityScanner.check(
                    finishedBook, chapters, manifest,
                    canAutoClear = {
                        if (isBusy(url)) {
                            // 排队后又有阅读/下载开始时，把复核交给该请求的真实完成通知。
                            cacheBookMap[url]?.requestReadingCheck()
                            false
                        } else {
                            !ExportBookService.exportProgress.containsKey(url)
                        }
                    },
                )
                if (cleared == 0) CacheManifestHelper.refresh(finishedBook)
            }.onFailure { AppLog.put("AppTag.CacheBook: automatic check failed", it) }
            postEvent(EventBus.UP_DOWNLOAD, url)
        }
    }

    /** 阅读命中已有异常缓存时只请求本地复核；不创建下载任务或重新请求书源。 */
    internal fun checkReadingCache(book: Book) {
        if (cacheBookMap[book.bookUrl]?.requestReadingCheck() == true) return
        checkCachedText(book.bookUrl, book.copy())
    }

    class CacheBookModel(var bookSource: BookSource, var book: Book) {

        private val waitDownloadSet = linkedSetOf<Int>()
        // 挂起阅读可能与批量下载同一章。按请求实例结算，不能让先返回的一方提前放行清理。
        private val onDownloadSet = Collections.newSetFromMap(IdentityHashMap<BookChapter, Boolean>())
        private val batch = CacheBatch(this)
        // 成功/失败回调可以早于实际 job 结束，取消请求也不能提前释放忙状态。
        private val readingTasks = mutableSetOf<Coroutine<*>>()
        private var readingCheckPending = false
        private val waitingRetrySet = Collections.newSetFromMap(IdentityHashMap<BookChapter, Boolean>())

        val waitCount get() = waitDownloadSet.size
        val onDownloadCount get() = onDownloadSet.size

        init {
            postEvent(EventBus.UP_DOWNLOAD, book.bookUrl)
        }

        /**
         * 判断是否正在运行
         * @return 是否正在运行
         */
        @Synchronized
        fun isRun(): Boolean {
            return waitDownloadSet.isNotEmpty() || onDownloadSet.isNotEmpty() ||
                waitingRetrySet.isNotEmpty() || batch.hasTasks || readingTasks.isNotEmpty() ||
                preparing.containsValue(book.bookUrl) ||
                (batch.checkPending && !batch.stopped && !workingState.value)
        }

        /**
         * 判断是否已停止
         * @return 是否已停止
         */
        @Synchronized
        fun isStop(): Boolean {
            return batch.stopped || !isRun()
        }

        /** 与停止释放书源使用同一把锁，防止旧模型迟到后重新占住同源的其他书。 */
        @Synchronized
        internal fun reserveSource(): Boolean {
            if (isLoading() || cacheBookMap[book.bookUrl] !== this) return false
            val current = downloadingBySource.putIfAbsent(bookSource.bookSourceUrl, book.bookUrl)
            return current == null || current == book.bookUrl
        }

        private fun isLoading(): Boolean {
            return batch.stopped || batch.draining || preparing.containsValue(book.bookUrl)
        }

        /** 只取消批量任务。阅读请求继续运行，最后一个请求结束后再检查。 */
        @Synchronized
        fun stop(byUser: Boolean = false) {
            waitDownloadSet.clear()
            batch.stop(byUser)
            downloadingBySource.remove(bookSource.bookSourceUrl, book.bookUrl)
            finishBook()
            postEvent(EventBus.UP_DOWNLOAD, book.bookUrl)
        }

        /**
         * 添加下载任务
         * @param start 起始章节索引
         * @param end 结束章节索引
         */
        @Synchronized
        fun addDownload(start: Int, end: Int) {
            batch.enqueue()
            for (i in start..end) {
                if (batch.draining || onDownloadSet.none { it.index == i }) {
                    waitDownloadSet.add(i)
                }
            }
            cacheBookMap[book.bookUrl] = this
            postEvent(EventBus.UP_DOWNLOAD, book.bookUrl)
        }

        /** 被拦截或待批后清理的正文都不计为成功，不清除旧失败记录，也不进入请求重试。 */
        @Synchronized
        private fun onSuccess(chapter: BookChapter, requested: Boolean = true): Boolean {
            onDownloadSet.remove(chapter)
            if (chapter.cacheQualityExcluded) {
                successDownloadSet.remove(chapter.primaryStr())
                ReadBook.skipAutoDownload(book.bookUrl, chapter.index)
                return false
            }
            successDownloadSet.add(chapter.primaryStr())
            errorDownloadMap.remove(chapter.primaryStr())
            if (book.isOnLineTxt && requested) {
                runCatching { CacheQualityStore.clearFailure(book.bookUrl, chapter.url) }
                    .onFailure { AppLog.put("AppTag.CacheBook: clear failure record", it) }
            }
            AppLog.putReaderDebug("✅《${book.name}》章节《${chapter.title}》缓存成功")
            return true
        }

        /**
         * 下载错误预处理
         * @param chapter 书籍章节
         * @param error 错误信息
         */
        @Synchronized
        private fun onPreError(chapter: BookChapter, error: Throwable) {
            waitingRetrySet.add(chapter)
            if (error !is ConcurrentException) {
                errorDownloadMap[chapter.primaryStr()] =
                    (errorDownloadMap[chapter.primaryStr()] ?: 0) + 1
            }
            onDownloadSet.remove(chapter)
        }

        /**
         * 下载错误后处理
         * @param chapter 书籍章节
         * @param error 错误信息
         */
        @Synchronized
        private fun onPostError(
            chapter: BookChapter,
            error: Throwable,
            requested: Boolean = true,
            retryInBatch: Boolean = true,
        ) {
            if (!waitingRetrySet.remove(chapter) || batch.stopped || batch.draining) return
            //重试3次
            if ((errorDownloadMap[chapter.primaryStr()] ?: 0) < 3) {
                if (!retryInBatch) return
                waitDownloadSet.add(chapter.index)
                AppLog.putReaderDebug("《${book.name}》章节《${chapter.title}》缓存失败，准备重试\n${error.localizedMessage}")
            } else {
                AppLog.put(
                    "❌《${book.name}》章节《${chapter.title}》缓存失败\n${error.localizedMessage}",
                    error
                )
                if (requested && book.isOnLineTxt && error !is CancellationException &&
                    error !is ConcurrentException) {
                    runCatching {
                        CacheQualityStore.recordFailure(CacheQualityFailure(
                            bookUrl = book.bookUrl,
                            bookName = book.name,
                            chapterUrl = chapter.url,
                            chapterIndex = chapter.index,
                            chapterTitle = chapter.title,
                            attempts = errorDownloadMap[chapter.primaryStr()] ?: 0,
                            message = error.localizedMessage ?: error.javaClass.simpleName,
                            failedAt = System.currentTimeMillis(),
                        ))
                    }.onFailure { AppLog.put("AppTag.CacheBook: save failure record", it) }
                }
            }
        }

        /**
         * 阅读失败只记账；阅读重试由阅读流程决定，不能留下无人消费的批量队列。
         * @param chapter 书籍章节
         * @param error 错误信息
         */
        @Synchronized
        private fun onReadingError(chapter: BookChapter, error: Throwable) {
            onPreError(chapter, error)
            onPostError(chapter, error, retryInBatch = false)
        }

        /**
         * 取消下载回调
         * @param chapter 本次请求的章节实例
         */
        @Synchronized
        private fun onCancel(chapter: BookChapter, retryInBatch: Boolean = true) {
            val waiting = waitingRetrySet.remove(chapter)
            val downloading = onDownloadSet.remove(chapter)
            if (retryInBatch && (waiting || downloading) && !chapter.cacheQualityExcluded &&
                !batch.stopped && !batch.draining) {
                waitDownloadSet.add(chapter.index)
            }
        }

        /**
         * 最终处理回调
         */
        @Synchronized
        private fun onFinally() {
            finishBook()
            postEvent(EventBus.UP_DOWNLOAD, book.bookUrl)
        }

        @Synchronized
        private fun onReadingFinished(chapter: BookChapter) {
            if (chapter.cacheQualityExcluded) readingCheckPending = true
            finishBook()
            postEvent(EventBus.UP_DOWNLOAD, book.bookUrl)
        }

        /** 可能与当前请求并行命中旧缓存；只保留检查意图，不提前结束任何写入。 */
        @Synchronized
        internal fun requestReadingCheck(): Boolean {
            if (cacheBookMap[book.bookUrl] !== this) return false
            readingCheckPending = true
            finishBook()
            return true
        }

        /** 队列、目录准备、重试和实际写入均已结束时，只有仍持有本书的模型能结算一次。 */
        @Synchronized
        internal fun finishBook() {
            if (isRun()) return
            // 与新准备任务登记互斥，避免把刚重开的批次当作上一次停止结算。
            val stoppedDuringPreparation = synchronized(preparing) {
                if (preparing.containsValue(book.bookUrl)) return
                if (!cacheBookMap.remove(book.bookUrl, this)) return
                stoppedPreparations.remove(book.bookUrl)
            }
            downloadingBySource.remove(bookSource.bookSourceUrl, book.bookUrl)
            if (cacheBookMap.isEmpty() && preparing.isEmpty()) setWorkingState(true)
            val needsCheck = batch.takeCheck(stoppedDuringPreparation) || readingCheckPending
            readingCheckPending = false
            if (!needsCheck || !book.isOnLineTxt) {
                if (!batch.stopped) CacheManifestHelper.refreshAsync(book)
                return
            }
            checkCachedText(book.bookUrl, book.copy())
        }

        private fun startBatchTask(chapter: BookChapter, task: Coroutine<*>) {
            batch.start(task) { stopped ->
                if (!stopped && task.isCancelled) {
                    onCancel(chapter)
                } else {
                    // 可能在任务开始前、写入中或重试延时中取消，三个位置都不会再有成功回调。
                    waitingRetrySet.remove(chapter)
                    onDownloadSet.remove(chapter)
                }
                onFinally()
            }
        }

        /**
         * 从待下载列表内取第一条下载
         */
        @Synchronized
        fun download(scope: CoroutineScope, context: CoroutineContext) {
            // 上游 flow 已发出的模型，可能到这里才遇到停止或目录更新。
            if (isLoading() || !workingState.value || cacheBookMap[book.bookUrl] !== this) return
            val chapterIndex = waitDownloadSet.firstOrNull()
            if (chapterIndex == null) {
                finishBook()
                return
            }
            if (onDownloadSet.any { it.index == chapterIndex }) {
                waitDownloadSet.remove(chapterIndex)
                return
            }
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex) ?: let {
                waitDownloadSet.remove(chapterIndex)
                return
            }
            if (chapter.isVolume) {
                /** 修正下载计数 */
                postEvent(EventBus.SAVE_CONTENT, Pair(book, chapter))
                waitDownloadSet.remove(chapterIndex)
                return
            }
            if (book.isVideo || book.isAudio) {
                // 音视频章节的离线内容是媒体文件，不落正文文本。
                // 注意：这里同样要完成待下载/下载中的记账，否则并发下载会重复进入
                val useVideoCache = book.isVideo
                waitDownloadSet.remove(chapterIndex)
                onDownloadSet.add(chapter)
                val cached = CacheManifestHelper.cachedMediaUrl(book, chapter) != null
                if (cached) {
                    onSuccess(chapter)
                    onFinally()
                } else {
                    downloadMedia(chapter, useVideoCache, scope, context)
                }
                return
            }
            if (bookSource.nextPageLazyLoad) {
                AppLog.putReaderDebug("书源「${bookSource.bookSourceName}」已开启下一页懒加载，仅支持通过阅读动作下载\n源URL: ${bookSource.bookSourceUrl}\n书名: ${book.name}")
                appCtx.toastOnUi(
                    "该书源已开启下一页懒加载，仅支持通过阅读动作下载",
                    ToastContext(
                        activityName = "CacheBook",
                        sourceName = bookSource.bookSourceName,
                        sourceType = ToastSourceType.BOOK,
                        ruleType = ToastRuleType.CONTENT
                    )
                )
                stop()
                return
            }
            if (BookHelp.hasImageContent(book, chapter)) {
                waitDownloadSet.remove(chapterIndex)
                return
            }
            waitDownloadSet.remove(chapterIndex)
            onDownloadSet.add(chapter)
            if (BookHelp.hasContent(book, chapter)) {
                val task = Coroutine.async(scope, context, start = CoroutineStart.LAZY, executeContext = context) {
                    BookHelp.getContent(book, chapter)?.let {
                        BookHelp.saveImages(bookSource, book, chapter, it, 1)
                    }
                }.onSuccess {
                    onSuccess(chapter, requested = false)
                }.onError {
                    onPreError(chapter, it)
                    //出现错误等待一秒后重新加入待下载列表
                    delay(1000)
                    onPostError(chapter, it, requested = false)
                }
                startBatchTask(chapter, task)
                return
            }
            // 只有批量调度器拿到的章节延后清理；阅读请求即便与批量缓存同书也不沿用此标记。
            chapter.deferCacheCleanup = batch.checkPending
            val task = WebBook.getContent(
                scope,
                bookSource,
                book,
                chapter,
                context = context,
                start = CoroutineStart.LAZY,
                executeContext = context
            ).onSuccess { content ->
                onSuccess(chapter)
                downloadFinish(chapter, content)
            }.onError {
                onPreError(chapter, it)
                //出现错误等待一秒后重新加入待下载列表
                delay(1000)
                onPostError(chapter, it)
                downloadFinish(chapter, "获取正文失败\n${it.localizedMessage}")
            }
            startBatchTask(chapter, task)
        }

        /**
         * 下载音视频章节的媒体文件
         *
         * 音视频书源的正文规则返回媒体地址（可能是地址数组），这里解析出地址与请求头后
         * 整章下载进书级媒体缓存目录（视频 video_media / 音频 audio_media），
         * 并把解析到的地址写回章节，供离线播放与缓存判定复用
         * @param chapter 书籍章节
         * @param useVideoCache true 缓存进视频目录，false 缓存进音频目录
         * @param scope 协程作用域
         * @param context 协程上下文
         */
        @Synchronized
        private fun downloadMedia(
            chapter: BookChapter,
            useVideoCache: Boolean,
            scope: CoroutineScope,
            context: CoroutineContext
        ) {
            val task = Coroutine.async(scope, context, start = CoroutineStart.LAZY, executeContext = context) {
                val request = ExoPlayerHelper.resolveMediaRequest(bookSource, book, chapter)
                if (chapter.resourceUrl != request.url) {
                    chapter.resourceUrl = request.url
                    appDb.bookChapterDao.upResourceUrl(chapter.bookUrl, chapter.url, request.url)
                }
                //进度回调很密集，节流后再刷新界面
                var lastPostTime = 0L
                ExoPlayerHelper.cacheMedia(
                    request = request,
                    useVideoCache = useVideoCache,
                    book = book,
                    progress = { _, _ ->
                        val now = System.currentTimeMillis()
                        if (now - lastPostTime > 500) {
                            lastPostTime = now
                            postEvent(EventBus.UP_DOWNLOAD_STATE, book.bookUrl)
                            //媒体缓存进度靠事件刷新（界面要重新扫缓存文件算占用）
                            postEvent(EventBus.UP_DOWNLOAD, book.bookUrl)
                        }
                    },
                    shouldCancel = { batch.stopped || batch.draining }
                )
            }.onSuccess {
                onSuccess(chapter)
            }.onError {
                onPreError(chapter, it)
                //出现错误等待一秒后重新加入待下载列表
                delay(1000)
                onPostError(chapter, it)
            }
            startBatchTask(chapter, task)
        }

        /**
         * 下载章节内容
         * @param scope 协程作用域
         * @param chapter 书籍章节
         * @return 章节内容
         */
        suspend fun downloadAwait(chapter: BookChapter): String {
            synchronized(this) {
                onDownloadSet.add(chapter)
                waitDownloadSet.remove(chapter.index)
            }
            try {
                val content = WebBook.getContentAwait(bookSource, book, chapter)
                if (onSuccess(chapter)) {
                    ReadBook.downloadedChapters.add(chapter.index)
                    ReadBook.downloadFailChapters.remove(chapter.index)
                }
                return content
            } catch (e: CancellationException) {
                onCancel(chapter, retryInBatch = false)
                throw e
            } catch (e: Exception) {
                onReadingError(chapter, e)
                ReadBook.downloadFailChapters[chapter.index] =
                    (ReadBook.downloadFailChapters[chapter.index] ?: 0) + 1
                return "获取正文失败\n${e.localizedMessage}"
            } finally {
                synchronized(this) {
                    onDownloadSet.remove(chapter)
                    waitingRetrySet.remove(chapter)
                    onReadingFinished(chapter)
                }
            }
        }

        /**
         * 下载章节内容
         * @param scope 协程作用域
         * @param chapter 书籍章节
         * @param semaphore 信号量
         * @param resetPageOffset 是否重置页面偏移
         */
        @Synchronized
        fun download(
            scope: CoroutineScope,
            chapter: BookChapter,
            semaphore: Semaphore?,
            resetPageOffset: Boolean = false
        ) {
            if (onDownloadSet.any { it.index == chapter.index }) {
                return
            }
            onDownloadSet.add(chapter)
            waitDownloadSet.remove(chapter.index)
            val task = WebBook.getContent(
                scope,
                bookSource,
                book,
                chapter,
                start = CoroutineStart.LAZY,
                executeContext = IO,
                semaphore = semaphore
            ).onSuccess { content ->
                if (onSuccess(chapter)) {
                    ReadBook.downloadedChapters.add(chapter.index)
                    ReadBook.downloadFailChapters.remove(chapter.index)
                }
                downloadFinish(chapter, content, resetPageOffset)
            }.onError {
                onReadingError(chapter, it)
                ReadBook.downloadFailChapters[chapter.index] =
                    (ReadBook.downloadFailChapters[chapter.index] ?: 0) + 1
                downloadFinish(chapter, "获取正文失败\n${it.localizedMessage}", resetPageOffset)
            }
            readingTasks.add(task)
            task.invokeOnCompletion { cause ->
                synchronized(this) {
                    readingTasks.remove(task)
                    if (cause is CancellationException) {
                        onCancel(chapter, retryInBatch = false)
                    } else {
                        onDownloadSet.remove(chapter)
                        waitingRetrySet.remove(chapter)
                    }
                    onReadingFinished(chapter)
                }
                if (cause is CancellationException) {
                    downloadFinish(chapter, "download canceled", resetPageOffset, true)
                }
            }
            task.start()
        }

        /**
         * 下载完成处理
         * @param chapter 书籍章节
         * @param content 章节内容
         * @param resetPageOffset 是否重置页面偏移
         * @param canceled 是否被取消
         */
        private fun downloadFinish(
            chapter: BookChapter,
            content: String,
            resetPageOffset: Boolean = false,
            canceled: Boolean = false
        ) {
            if (ReadBook.book?.bookUrl == book.bookUrl) {
                ReadBook.contentLoadFinish(
                    book, chapter, content,
                    resetPageOffset = resetPageOffset,
                    canceled = canceled
                )
            }
        }

    }

}
