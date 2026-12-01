package io.legado.app.help.tts

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.HttpTTS
import io.legado.app.help.config.AppConfig
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Response
import java.io.File

/**
 * 批量预缓存执行器。
 *
 * 取自 legadoC 的 `TtsCacheManager`，但砍掉了插件/脚本引擎分支——
 * 蝶书只有系统 TTS 与 HTTP TTS，而系统 TTS 的 `synthesizeToFile` 需要单独
 * 一套异步回调桥接，先把 HTTP 这条（也是多数人用的）打通。
 *
 * 关键设计：
 * 1. **并发但限流**：TTS 服务通常有 QPS 限制，默认 3 并发。开太大容易被封。
 * 2. **先查缓存再请求**：`TtsCacheStore.has()` 命中就跳过，重复任务不会浪费配额。
 * 3. **原子写入**：先写 `.tmp` 再 rename，播放端不会读到半截文件。
 * 4. **可取消**：每合成一个单元就检查协程是否存活，用户停止时可立刻退出。
 */
object TtsCacheManager {

    /** 并发上限。TTS 接口多为 3~5 QPS，3 是个保守值。 */
    private const val MAX_CONCURRENCY = 3

    /** 单章超过这个数量就打印一次进度，避免刷屏。 */
    private const val PROGRESS_LOG_STEP = 20

    /** 缓存任务的运行状态，供 UI 展示。 */
    data class State(
        val running: Boolean = false,
        val bookName: String = "",
        val chapterIndex: Int = 0,
        val chapterTotal: Int = 0,
        val doneUnits: Int = 0,
        val totalUnits: Int = 0,
        val message: String = "",
    ) {
        val chapterProgress: Float
            get() = if (chapterTotal <= 0) 0f else chapterIndex.toFloat() / chapterTotal

        val unitProgress: Float
            get() = if (totalUnits <= 0) 0f else doneUnits.toFloat() / totalUnits
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * 任务自身的应用级作用域。
     *
     * 预缓存是「用户点了就走开」的长时间任务，不能挂在弹窗或 Activity 的生命周期上——
     * 界面一关缓存就断在半路，用户下次还得从头点。这里用应用级作用域，只受 [stop] 控制。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /**
     * 自动预取任务。
     *
     * 与手动任务分开持有，因为两者语义不同：手动任务要驱动 UI 状态，
     * 自动任务只在后台悄悄跑，关掉朗读就该停掉它。
     */
    private var autoJob: Job? = null

    val isRunning: Boolean get() = job?.isActive == true

    /**
     * 开始批量缓存。
     *
     * @param startChapter 起始章节下标
     * @param chapterCount 要缓存的章节数
     */
    fun start(
        book: Book,
        startChapter: Int,
        chapterCount: Int,
    ): Boolean {
        if (isRunning) return false
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        if (chapters.isEmpty()) return false
        val from = startChapter.coerceIn(0, chapters.lastIndex)
        val to = (from + chapterCount - 1).coerceAtMost(chapters.lastIndex)
        val targets = chapters.subList(from, to + 1)
        if (targets.isEmpty()) return false

        job = scope.launch {
            try {
                run(book, targets)
            } catch (e: CancellationException) {
                // 取消是用户主动行为，不算失败，向上抛出让协程正常结束
                throw e
            } catch (e: Throwable) {
                AppLog.put("批量预缓存失败\n${e.localizedMessage}", e, true)
                _state.value = _state.value.copy(
                    running = false,
                    message = "失败：${e.localizedMessage}"
                )
            } finally {
                _state.value = _state.value.copy(running = false)
            }
        }
        return true
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.value = _state.value.copy(running = false, message = "已停止")
    }

    /**
     * 朗读过程中的自动预取。
     *
     * 与 [start] 的区别是「悄悄做」：不覆盖 UI 状态、不弹进度，
     * 只在用户开了 [AppConfig.ttsCacheAutoPreload] 时把接下来几章慢慢合成。
     *
     * 为什么不用 [start]：那个入口会把 [state] 刷成「正在预缓存」，
     * 用户只是翻了一章就冒出进度面板，体验不对。这里另起一个轻量任务，
     * 与手动任务互不干扰——手动任务在跑时直接返回，避免两条链路同时抢配额。
     */
    fun autoPreload(book: Book, startChapter: Int) {
        if (!AppConfig.ttsCacheAutoPreload) return
        if (isRunning || autoJob?.isActive == true) return
        val count = AppConfig.ttsCachePreloadChapterCount.coerceAtLeast(1)
        autoJob = scope.launch {
            try {
                val total = appDb.bookChapterDao.getChapterCount(book.bookUrl)
                if (total <= 0) return@launch
                val from = startChapter.coerceIn(0, total - 1)
                val to = (from + count - 1).coerceAtMost(total - 1)
                val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl, from, to)
                val httpTts = resolveHttpTts(book) ?: return@launch
                val innerScope = CoroutineScope(currentCoroutineContext())
                chapters.forEach { chapter ->
                    currentCoroutineContext().ensureActive()
                    // 手动任务一开工就让路，优先级更高
                    if (isRunning) return@launch
                    val units = when (val result = TtsChapterUnits.of(book, chapter, innerScope)) {
                        is TtsChapterUnits.Result.Ok -> result.units
                        else -> return@forEach
                    }
                    val readable = units.filter {
                        it.replace(AppPattern.notReadAloudRegex, "").isNotBlank()
                    }
                    if (readable.isEmpty()) return@forEach
                    synthesizeChapter(book, chapter, httpTts, readable) { }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 自动预取失败不该打扰用户，只记日志
                AppLog.put("自动预取朗读缓存失败\n${e.localizedMessage}", e)
            }
        }
    }

    /** 停止自动预取（用户关掉开关或结束朗读时调用）。 */
    fun stopAutoPreload() {
        autoJob?.cancel()
        autoJob = null
    }

    private suspend fun run(book: Book, chapters: List<BookChapter>) {
        val httpTts = resolveHttpTts(book)
        if (httpTts == null) {
            _state.value = State(message = "当前引擎不是在线 TTS，暂不支持批量缓存")
            return
        }
        val scope = CoroutineScope(currentCoroutineContext())
        _state.value = State(
            running = true,
            bookName = book.name,
            chapterIndex = 0,
            chapterTotal = chapters.size,
            message = "准备中"
        )
        var totalDone = 0
        var totalCount = 0
        chapters.forEachIndexed { offset, chapter ->
            currentCoroutineContext().ensureActive()
            val units = when (val result = TtsChapterUnits.of(book, chapter, scope)) {
                is TtsChapterUnits.Result.Ok -> result.units
                TtsChapterUnits.Result.ContentUnavailable -> {
                    _state.value = _state.value.copy(
                        message = "第${chapter.index + 1}章正文未缓存，跳过"
                    )
                    return@forEachIndexed
                }
                TtsChapterUnits.Result.LayoutFailed -> {
                    _state.value = _state.value.copy(
                        message = "第${chapter.index + 1}章排版失败，跳过"
                    )
                    return@forEachIndexed
                }
            }
            // 与播放端一致：去掉朗读排除内容后为空的行不送合成
            val readable = units.filter { it.replace(AppPattern.notReadAloudRegex, "").isNotBlank() }
            if (readable.isEmpty()) return@forEachIndexed
            totalCount += readable.size
            _state.value = _state.value.copy(
                chapterIndex = offset,
                message = "第${chapter.index + 1}章 共${readable.size}段",
                totalUnits = totalCount,
                doneUnits = totalDone
            )
            val done = synthesizeChapter(book, chapter, httpTts, readable) { finished ->
                _state.value = _state.value.copy(doneUnits = totalDone + finished)
            }
            totalDone += done
        }
        _state.value = _state.value.copy(
            chapterIndex = chapters.size,
            totalUnits = totalCount,
            doneUnits = totalDone,
            message = "完成：共缓存 $totalDone/$totalCount 段"
        )
    }

    /**
     * 合成一章，返回成功数量。
     *
     * 用信号量而不是 `Channel` + 固定 worker：章节内单元数量波动很大
     * （短章十几段、长章上百段），固定 worker 在短章上启动开销占比过高。
     */
    private suspend fun synthesizeChapter(
        book: Book,
        chapter: BookChapter,
        httpTts: HttpTTS,
        units: List<String>,
        onProgress: (Int) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(MAX_CONCURRENCY)
        val counter = java.util.concurrent.atomic.AtomicInteger(0)
        units.mapIndexed { index, raw ->
            async {
                semaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val ok = synthesizeUnit(book, chapter, httpTts, raw, index)
                    if (ok) {
                        val finished = counter.incrementAndGet()
                        if (finished % PROGRESS_LOG_STEP == 0) {
                            onProgress(finished)
                        }
                    }
                    ok
                }
            }
        }.awaitAll().count { it }
    }

    private suspend fun synthesizeUnit(
        book: Book,
        chapter: BookChapter,
        httpTts: HttpTTS,
        rawUnit: String,
        index: Int,
    ): Boolean {
        val speakText = rawUnit.replace(AppPattern.notReadAloudRegex, "")
        if (speakText.isBlank()) return false
        val key = TtsCacheParams.playbackUnitKey(book, chapter, speakText)
        val target = TtsCacheStore.unitFile(book, key)
        if (TtsCacheStore.has(book, key)) return true
        val tempFile = File(target.parentFile, "${target.name}.$index.tmp")
        return try {
            val bytes = requestAudio(httpTts, speakText, key)
            if (bytes == null || bytes.isEmpty()) {
                false
            } else {
                tempFile.parentFile?.mkdirs()
                tempFile.writeBytes(bytes)
                val committed = TtsCacheStore.commit(tempFile, target)
                if (!committed) tempFile.delete()
                committed
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            AppLog.put("第${chapter.index + 1}章 段${index + 1} 缓存失败\n${e.localizedMessage}")
            false
        }
    }

    /**
     * 在线 TTS 请求。
     *
     * 与 [io.legado.app.service.HttpReadAloudService.getSpeakStream] **同源**：
     * 同一个 URL 模板、同一个 `loginCheckJs` 校验、同一个语速换算。
     * 任何一处漂移都会让批量缓存的文件与播放时的 key 对不上。
     *
     * 区别：批量缓存不做静音兜底（那是播放端的职责），失败就是失败。
     */
    private suspend fun requestAudio(
        httpTts: HttpTTS,
        speakText: String,
        key: TtsCacheStore.UnitKey,
    ): ByteArray? {
        val analyzeUrl = AnalyzeUrl(
            httpTts.url,
            speakText = speakText,
            speakSpeed = AppConfig.speechRatePlay + 5,
            speakVoice = key.voiceKey?.takeIf { it != TtsCacheStore.DEFAULT_VOICE_KEY },
            source = httpTts,
            readTimeout = 300 * 1000L,
            coroutineContext = currentCoroutineContext()
        )
        val checkJs = httpTts.loginCheckJs
        val response = runCatching {
            analyzeUrl.getResponseAwait().let {
                currentCoroutineContext().ensureActive()
                if (!checkJs.isNullOrBlank()) {
                    analyzeUrl.evalJS(checkJs, it) as Response
                } else {
                    it
                }
            }
        }.getOrElse { throwable ->
            currentCoroutineContext().ensureActive()
            if (!checkJs.isNullOrBlank()) {
                val errResponse = analyzeUrl.getErrResponse(throwable)
                try {
                    (analyzeUrl.evalJS(checkJs, errResponse) as Response).also {
                        if (it.code == 500) throw throwable
                    }
                } catch (_: Throwable) {
                    throw throwable
                }
            } else {
                throw throwable
            }
        }
        return response.use {
            if (!it.isSuccessful) return@use null
            it.body?.bytes()
        }
    }

    /** 解析本书当前生效的 HTTP TTS；不是数字 id 引擎则返回 null。 */
    private fun resolveHttpTts(book: Book): HttpTTS? {
        if (TtsCacheParams.kind(book) != TtsCacheParams.Kind.HTTP) return null
        val id = TtsCacheParams.engineSelection(book)?.toLongOrNull() ?: return null
        return appDb.httpTTSDao.get(id)
    }
}