package io.legado.app.help.tts

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.help.ai.TtsCastPlaybackPlanner
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.config.AppConfig
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * 批量预缓存执行器。
 *
 * 参考 legadoC 的 `TtsCacheManager`，支持 HTTP 与蝶书内置脚本引擎。
 * 系统 TTS 的 synthesizeToFile 尚未接入，界面必须明确提示不可用。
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
    @Volatile
    private var job: Job? = null

    /**
     * 自动预取任务。
     *
     * 与手动任务分开持有，因为两者语义不同：手动任务要驱动 UI 状态，
     * 自动任务只在后台悄悄跑，关掉朗读就该停掉它。
     */
    @Volatile
    private var autoJob: Job? = null

    val isRunning: Boolean get() = job?.isActive == true
    internal val cacheBusy: Boolean get() = isRunning || autoJob?.isActive == true

    /**
     * 开始批量缓存。
     *
     * @param startChapter 起始章节下标
     * @param chapterCount 要缓存的章节数
     */
    @Synchronized
    fun start(
        book: Book,
        startChapter: Int,
        chapterCount: Int,
    ): Boolean {
        if (isRunning || chapterCount <= 0) return false
        val previous = job
        val previousAuto = autoJob
        previousAuto?.cancel()
        job = scope.launch {
            previous?.join()
            previousAuto?.join()
            try {
                // DAO uses blocking accessors in this app; fetch only after entering the IO scope.
                val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
                if (chapters.isEmpty()) {
                    _state.value = State(message = "没有可缓存的章节")
                    return@launch
                }
                val from = startChapter.coerceIn(0, chapters.lastIndex)
                val to = (from + chapterCount - 1).coerceAtMost(chapters.lastIndex)
                val targets = chapters.subList(from, to + 1)
                if (targets.isEmpty()) {
                    _state.value = State(message = "没有可缓存的章节")
                    return@launch
                }
                run(book, targets)
            } catch (e: CancellationException) {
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

    @Synchronized
    fun stop() {
        job?.cancel()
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
    @Synchronized
    fun autoPreload(book: Book, startChapter: Int, remainingChapters: Int = 0) {
        if (!AppConfig.ttsCacheAutoPreload || cacheBusy) return
        val count = AppConfig.ttsCachePreloadChapterCount.coerceAtLeast(1)
            .coerceAtMost(remainingChapters.takeIf { it > 0 } ?: Int.MAX_VALUE)
        val previousAuto = autoJob
        autoJob = scope.launch {
            previousAuto?.join()
            try {
                val total = appDb.bookChapterDao.getChapterCount(book.bookUrl)
                if (total <= 0) return@launch
                val from = startChapter.coerceIn(0, total - 1)
                val to = (from + count - 1).coerceAtMost(total - 1)
                val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl, from, to)
                val httpTts = resolveHttpTts(book)
                // 内置脚本与导入脚本都能离线合成，HTTP 规则才需要 resolveHttpTts 非空
                if (httpTts == null && TtsCacheParams.kind(book) !in SCRIPT_KINDS) return@launch
                val innerScope = CoroutineScope(currentCoroutineContext())
                chapters.forEach { chapter ->
                    currentCoroutineContext().ensureActive()
                    // 手动任务一开工就让路，优先级更高
                    if (isRunning) return@launch
                    val units = when (val result = TtsChapterUnits.of(book, chapter, innerScope)) {
                        is TtsChapterUnits.Result.Ok -> result.units
                        else -> return@forEach
                    }
                    val config = TtsCastStore.get(book.bookUrl)
                    val synthesis = TtsCacheParams.freezeSynthesis(book, config, currentCoroutineContext())
                    val speechUnits = synthesisUnits(book, chapter, units, config)
                    if (speechUnits.isEmpty()) return@forEach
                    synthesizeChapter(book, chapter, httpTts, speechUnits, synthesis) { }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 自动预取失败不该打扰用户，只记日志
                AppLog.put("AppTag.TtsCacheManager: 自动预取朗读缓存失败")
            }
        }
    }

    /** 停止自动预取（用户关掉开关或结束朗读时调用）。 */
    @Synchronized
    fun stopAutoPreload() {
        // 保留被取消的任务句柄，下次启动先等待其流关闭/临时文件清理完毕。
        autoJob?.cancel()
    }

    private suspend fun run(book: Book, chapters: List<BookChapter>) {
        val httpTts = resolveHttpTts(book)
        if (httpTts == null && TtsCacheParams.kind(book) !in SCRIPT_KINDS) {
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
            val config = TtsCastStore.get(book.bookUrl)
            val synthesis = TtsCacheParams.freezeSynthesis(book, config, currentCoroutineContext())
            val speechUnits = synthesisUnits(book, chapter, units, config)
            if (speechUnits.isEmpty()) return@forEachIndexed
            totalCount += speechUnits.size
            _state.value = _state.value.copy(
                chapterIndex = offset,
                message = "第${chapter.index + 1}章 共${speechUnits.size}段",
                totalUnits = totalCount,
                doneUnits = totalDone
            )
            val done = synthesizeChapter(book, chapter, httpTts, speechUnits, synthesis) { finished ->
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
    private data class SpeechUnit(val text: String, val voiceName: String? = null)

    /** The playback queue and pre-cache share exactly the same multi-speaker split. */
    private suspend fun synthesisUnits(book: Book, chapter: BookChapter, paragraphs: List<String>,
        config: TtsCastConfig): List<SpeechUnit> {
        val identity = io.legado.app.help.ai.TtsCastChapterIdentity.create(book.bookUrl, chapter.index,
            paragraphs, book.origin, io.legado.app.help.ai.TtsCastAnalyzer.modelFingerprint(), config.attributionRevision)
        val manualIdentity = io.legado.app.help.ai.TtsCastManualChapterIdentity.create(
            book.bookUrl, chapter.index, paragraphs, book.origin,
        )
        val attribution = if (config.enabled) io.legado.app.help.ai.TtsCastAttributionStore.read(identity) else null
        val manualAttribution = if (config.enabled)
            io.legado.app.help.ai.TtsCastAttributionStore.readManual(manualIdentity) else null
        val plan = TtsCastPlaybackPlanner.plan(
            paragraphs = paragraphs,
            config = config,
            attribution = attribution,
            identity = identity,
            manualAttribution = manualAttribution,
            manualIdentity = manualIdentity,
            speakFilter = { it.replace(AppPattern.notReadAloudRegex, "") },
        )
        val units = if (!plan.isEmpty) {
            plan.units.map { unit ->
                SpeechUnit(
                    unit.speakText,
                    TtsCastPlaybackPlanner.voiceFor(unit, config).takeIf { it.isNotBlank() },
                )
            }
        } else {
            paragraphs.map { SpeechUnit(it) }
        }
        return units.filter { it.text.replace(AppPattern.notReadAloudRegex, "").isNotBlank() }
    }

    // The chapter-local limiter bounds waiting workers. A shared permit also accounts for
    // playback, so a one-slot script never receives an extra opening request alongside a batch.
    private val speechPermits = List(MAX_CONCURRENCY) { Semaphore(it + 1) }

    internal fun speechLimit(synthesis: TtsSynthesisSnapshot): Int = when (synthesis.kind) {
        TtsCacheParams.Kind.BUILTIN, TtsCacheParams.Kind.SCRIPT ->
            (synthesis.engine?.maxConcurrency ?: 1).coerceIn(1, MAX_CONCURRENCY)
        else -> MAX_CONCURRENCY
    }

    internal suspend fun <T> withSpeechPermit(limit: Int, block: suspend () -> T): T =
        speechPermits[limit - 1].withPermit { block() }

    private suspend fun synthesizeChapter(
        book: Book,
        chapter: BookChapter,
        httpTts: HttpTTS?,
        units: List<SpeechUnit>,
        synthesis: TtsSynthesisSnapshot,
        onProgress: (Int) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(speechLimit(synthesis))
        val counter = java.util.concurrent.atomic.AtomicInteger(0)
        units.mapIndexed { index, raw ->
            async {
                semaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val ok = synthesizeUnit(book, chapter, httpTts, raw, index, synthesis)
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

    // Only opening units compete with natural handoff. Wait for this exact file, never a chapter.
    private val openingWrites = ConcurrentHashMap<File, CompletableDeferred<Unit>>()

    internal suspend fun <T> withOpeningFile(target: File, block: suspend () -> T): T {
        val mine = CompletableDeferred<Unit>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val pending = openingWrites.putIfAbsent(target, mine) ?: break
            pending.await()
        }
        try {
            return block()
        } finally {
            openingWrites.remove(target, mine)
            mine.complete(Unit)
        }
    }

    private suspend fun synthesizeUnit(
        book: Book,
        chapter: BookChapter,
        httpTts: HttpTTS?,
        unit: SpeechUnit,
        index: Int,
        synthesis: TtsSynthesisSnapshot,
    ): Boolean {
        val speakText = unit.text.replace(AppPattern.notReadAloudRegex, "")
        if (speakText.isBlank()) return false
        val requestedEngine = synthesis.engineKey
        // 允许的三种引擎键：内置脚本（builtin:）、导入脚本（script:）、HTTP 规则（数字 id）
        if (!requestedEngine.startsWith("builtin:") &&
            !requestedEngine.startsWith("script:") &&
            requestedEngine != httpTts?.id?.toString()
        ) return false
        val key = synthesis.unitKey(chapter, speakText, unit.voiceName)
        val target = TtsCacheStore.unitFile(book, key)
        if (index == 0) {
            return withOpeningFile(target) {
                cacheUnit(book, chapter, httpTts, unit, index, synthesis, speakText, key, target)
            }
        }
        return cacheUnit(book, chapter, httpTts, unit, index, synthesis, speakText, key, target)
    }

    private suspend fun cacheUnit(
        book: Book,
        chapter: BookChapter,
        httpTts: HttpTTS?,
        unit: SpeechUnit,
        index: Int,
        synthesis: TtsSynthesisSnapshot,
        speakText: String,
        key: TtsCacheStore.UnitKey,
        target: File,
    ): Boolean {
        if (TtsCacheStore.has(book, key)) return true
        val tempFile = File(target.parentFile, "${target.name}.$index.tmp")
        return try {
            val bytes = withSpeechPermit(speechLimit(synthesis)) {
                requestAudio(httpTts, speakText, key, unit.voiceName, synthesis)
            }
            if (bytes == null || bytes.isEmpty()) {
                false
            } else {
                currentCoroutineContext().ensureActive()
                // key 与请求已经冻结；路由切走时仍丢弃，不能把新声音重新解释进旧 key。
                if (key.engineKey != TtsCacheParams.engineKey(book)) {
                    false
                } else {
                    tempFile.parentFile?.mkdirs()
                    tempFile.writeBytes(bytes)
                    currentCoroutineContext().ensureActive()
                    val committed = TtsCacheStore.commit(tempFile, target)
                    if (!committed) tempFile.delete()
                    committed
                }
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            AppLog.put("AppTag.TtsCacheManager: 缓存失败，章=${chapter.index}，单元=$index")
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
        httpTts: HttpTTS?,
        speakText: String,
        key: TtsCacheStore.UnitKey,
        speakVoice: String?,
        synthesis: TtsSynthesisSnapshot,
    ): ByteArray? {
        if (key.engineKey.startsWith("builtin:")) {
            val (stream, _) = TtsScriptEngineClient.synthesize(
                engine = synthesis.engine ?: return null,
                text = speakText,
                voice = synthesis.voice(speakVoice),
                params = TtsCacheParams.builtinSynthesisParams(synthesis.speechRate),
            )
            return readBytesCancellable(stream)
        }
        if (key.engineKey.startsWith("script:")) {
            // 导入脚本：引擎与音色目录都取自本书的选择，不能沿用内置那套
            val engine = synthesis.engine
            if (engine == null) {
                AppLog.put("预缓存：找不到脚本引擎 ${key.engineKey}，跳过该单元")
                return null
            }
            val (stream, _) = TtsScriptEngineClient.synthesize(
                engine = engine,
                text = speakText,
                voice = synthesis.voice(speakVoice),
                params = TtsCacheParams.scriptSynthesisParams(synthesis.speechRate),
            )
            return readBytesCancellable(stream)
        }
        val httpTts = httpTts ?: return null
        val analyzeUrl = AnalyzeUrl(
            httpTts.url,
            speakText = speakText,
            speakSpeed = synthesis.speechRate,
            speakVoice = speakVoice?.takeIf { it.isNotBlank() },
            source = httpTts,
            readTimeout = 300 * 1000L,
            coroutineContext = currentCoroutineContext()
        )
        val checkJs = httpTts.loginCheckJs
        val response = runCatching {
            analyzeUrl.getResponseAwait().let { original ->
                try {
                    currentCoroutineContext().ensureActive()
                    if (!checkJs.isNullOrBlank()) {
                        analyzeUrl.evalJS(checkJs, original) as Response
                    } else {
                        original
                    }
                } catch (e: Throwable) {
                    original.close()
                    throw e
                }
            }
        }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            currentCoroutineContext().ensureActive()
            if (!checkJs.isNullOrBlank()) {
                val errResponse = analyzeUrl.getErrResponse(throwable)
                try {
                    (analyzeUrl.evalJS(checkJs, errResponse) as Response).also {
                        if (it.code == 500) throw throwable
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    currentCoroutineContext().ensureActive()
                    throw throwable
                }
            } else {
                throw throwable
            }
        }
        return response.use {
            if (!it.isSuccessful) return@use null
            val contentType = it.header("Content-Type").orEmpty().substringBefore(';')
            if (contentType == "application/json" || contentType.startsWith("text/")) return@use null
            val expected = httpTts.contentType
            if (!expected.isNullOrBlank() && contentType.isNotBlank()
                && !contentType.matches(expected.toRegex())
            ) return@use null
            readBytesCancellable(it.body.byteStream())
        }
    }

    /** Read in bounded chunks so cancellation is observed between network/file reads. */
    private suspend fun readBytesCancellable(inputStream: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        inputStream.use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) output.write(buffer, 0, count)
            }
        }
        currentCoroutineContext().ensureActive()
        return output.toByteArray()
    }

    /** 解析本书当前生效的 HTTP TTS；不是数字 id 引擎则返回 null。 */
    private fun resolveHttpTts(book: Book): HttpTTS? {
        if (TtsCacheParams.kind(book) != TtsCacheParams.Kind.HTTP) return null
        val id = TtsCacheParams.engineSelection(book)?.toLongOrNull() ?: return null
        return appDb.httpTTSDao.get(id)
    }

    /** 能离线合成的脚本类引擎：内置脚本与用户导入脚本。 */
    private val SCRIPT_KINDS = setOf(
        TtsCacheParams.Kind.BUILTIN,
        TtsCacheParams.Kind.SCRIPT,
    )
}