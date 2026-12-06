package io.legado.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.script.ScriptException
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.HttpTTS
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.help.ai.TtsCastPlayPlan
import io.legado.app.help.ai.TtsCastPlayUnit
import io.legado.app.help.ai.TtsCastPlaybackPlanner
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.tts.TtsScriptEngineClient
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsCacheStore
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsSynthesisParams
import io.legado.app.help.tts.TtsVoice
import kotlinx.coroutines.withContext
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.exoplayer.InputStreamDataSource
import io.legado.app.help.http.okHttpClient
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Response
import org.htmlunit.corejs.javascript.WrappedException
import splitties.init.appCtx
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.FutureTask
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicReference

/**
 * 在线朗读
 */
@SuppressLint("UnsafeOptInUsageError")
class HttpReadAloudService : BaseReadAloudService(),
    Player.Listener {
    private val exoPlayer: ExoPlayer by lazy {
        ExoPlayer.Builder(this).build()
    }
    private val ttsFolderPath: String by lazy {
        cacheDir.absolutePath + File.separator + "httpTTS" + File.separator
    }
    private val cache by lazy {
        SimpleCache(
            File(cacheDir, "httpTTS_cache"),
            LeastRecentlyUsedCacheEvictor(128 * 1024 * 1024),
            StandaloneDatabaseProvider(appCtx)
        )
    }
    private val cacheDataSinkFactory by lazy {
        CacheDataSink.Factory()
            .setCache(cache)
    }
    private val loadErrorHandlingPolicy by lazy {
        CustomLoadErrorHandlingPolicy()
    }
    private var speechRate: Int = AppConfig.speechRatePlay + 5
    private var downloadTask: Coroutine<*>? = null
    private var playIndexJob: Job? = null
    private var streamSessionJob: Job? = null
    private var downloadErrorNo: Int = 0
    private var playErrorNo = 0

    /** 内置脚本引擎的合成重试次数。比 httpTts 少：脚本内部通常已有自己的重试。 */
    private val BUILTIN_ENGINE_RETRY = 2
    private val downloadTaskActiveLock = Mutex()

    // ── 多角色朗读状态 ──────────────────────────────────────────────
    /**
     * 本章的多角色播放计划。空计划表示「未启用多角色」或「本章没有对白」，
     * 此时所有播放路径退化为旧的「一段一个媒体项」，行为与升级前完全一致。
     */
    private var castPlan: TtsCastPlayPlan = TtsCastPlayPlan.EMPTY

    /** 该计划对应的书 URL + 章节下标，用于判断计划是否过期。 */
    private var castPlanKey: String? = null

    /** 该计划对应的分角色配置快照（音色查询用，避免每次都读 SharedPreferences）。 */
    private var castConfig: TtsCastConfig = TtsCastConfig()

    /** 朗读计划同时绑定引擎与角色配置，音色修改后不能复用旧媒体队列。 */
    private var castPlanSignature: String? = null

    /** 正在播放的媒体项下标（在 castPlan.units 中的位置）。 */
    private var castUnitIndex: Int = 0

    /** mediaId → 计划单元下标。空计划时为空表，查不到即走旧逻辑。 */
    private var castIndexByMediaId: Map<String, Int> = emptyMap()

    /** 上一项转换前的单元快照；ExoPlayer 回调时 currentMediaItem 已经是新项。 */
    private var lastActiveCastUnit: TtsCastPlayUnit? = null

    override fun onCreate() {
        super.onCreate()
        exoPlayer.addListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        downloadTask?.cancel()
        exoPlayer.release()
        cache.release()
        Coroutine.async {
            removeCacheFile()
        }
    }

    override fun play() {
        pageChanged = false
        playStop()
        if (!requestFocus()) return
        if (contentList.isEmpty()) {
            AppLog.putDebug("朗读列表为空")
            ReadBook.readAloud()
            return
        }
        applyBuiltinPlaybackSpeed()
        refreshCastPlan()
        super.play()
        if (AppConfig.streamReadAloudAudio) {
            downloadAndPlayAudiosStream()
        } else {
            downloadAndPlayAudios()
        }
    }

    /**
     * 重建本章的多角色播放计划。
     *
     * 只在 [play] 入口做一次，而不是每次取文本时算：
     * 计划是「整章的切分结果」，逐段计算会丢掉跨段的说话人延续
     * （[TtsDialogueSplitter.splitChapter] 共享 `lastSpeaker`），
     * 连续几段同一人说话时归因会全错。
     *
     * 未启用多角色 / 没有书 / 没有章节时，计划置空 → 所有路径退回旧逻辑。
     */
    private fun refreshCastPlan() {
        val book = currentSessionBook
        val chapter = textChapter
        if (book == null || chapter == null || contentList.isEmpty()) {
            castPlan = TtsCastPlayPlan.EMPTY
            castPlanKey = null
            castPlanSignature = null
            castConfig = TtsCastConfig()
            castIndexByMediaId = emptyMap()
            lastActiveCastUnit = null
            return
        }
        val key = "${book.bookUrl}#${chapter.chapter.index}"
        val config = TtsCastStore.get(book.bookUrl)
        val signature = "$key|${TtsCacheParams.engineKey(book)}|$speechRate|$config"
        if (castPlanSignature == signature) return
        castConfig = config
        castPlanSignature = signature
        castPlanKey = key
        if (!config.enabled) {
            castPlan = TtsCastPlayPlan.EMPTY
            castIndexByMediaId = emptyMap()
            lastActiveCastUnit = null
            return
        }
        // 整章规划：从第 0 段开始，这样切分器能看到完整的说话人延续上下文。
        // 实际播放起点由 paragraphStartPos/nowSpeak 在取媒体项时筛选，不在这里裁。
        castPlan = TtsCastPlaybackPlanner.plan(
            paragraphs = contentList,
            config = config,
            startParagraph = 0,
            startOffset = 0,
            speakFilter = { it.replace(AppPattern.notReadAloudRegex, "") },
        )
        castIndexByMediaId = castPlan.units.withIndex()
            .associate { (index, unit) -> unit.mediaId to index }
        lastActiveCastUnit = null
        // 单句对白与纯旁白也可能有独立音色，不能仅按「是否拆段」退回普通队列。
        AppLog.putDebug(
            "多角色朗读计划：段落=${contentList.size}, 单元=${castPlan.units.size}, " +
                "拆分=${castPlan.hasSplit}"
        )
        // 已有名册也可能遇到新角色；是否有未知对白及本章是否已分析由分析器判断。
        //
        // 为什么放在这里而不是配置页：用户开多角色后直接听书是最常见的路径，
        // 要求他先去设置里手动点「分析」等于这个功能不存在。
        // `analyzeChapter` 内部有 `isChapterAnalyzed` 短路，重复调用只会空转一次本地切分；
        // 没有配 AI 模型时它抛错而不是返回 null，所以必须 catch 掉 —— 认不出角色只是
        // 退回兜底音色，绝不能因此中断朗读。
        //
        // 用独立协程而不是阻塞式 await：AI 请求通常几秒起步，本章的音频下载与播放
        // 不能被它拖住。分析结果落盘后，下一章重建计划时自然就会用上。
        if (TtsCastAnalyzer.isReady(book.bookUrl)) {
            val chapter = textChapter ?: return
            val paragraphs = contentList
            execute {
                try {
                    TtsCastAnalyzer.analyzeChapter(
                        bookUrl = book.bookUrl,
                        paragraphs = paragraphs,
                        chapterIndex = chapter.chapter.index,
                        chapterTitle = chapter.title,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.put("多角色：AI 角色识别失败，退回兜底音色", e)
                }
            }
        }
    }

    /**
     * 当前媒体项在播放计划中的单元；未启用多角色时为 null。
     *
     * 用 mediaId 反查而不是维护一个下标计数器：ExoPlayer 的
     * `seekToNextMediaItem` / 错误跳转 / 队列重排都会让计数器与实际播放项脱节，
     * 而 mediaId 是媒体项自带的，永远对得上。
     */
    private fun currentCastUnit(): TtsCastPlayUnit? {
        val mediaId = exoPlayer.currentMediaItem?.mediaId ?: return null
        if (mediaId.isEmpty()) return null
        val index = castIndexByMediaId[mediaId] ?: return null
        return castPlan.unitAt(index)
    }

    private fun activeCastUnit(): TtsCastPlayUnit? =
        currentCastUnit()?.also { lastActiveCastUnit = it } ?: lastActiveCastUnit

    override fun playStop() {
        downloadTask?.cancel()
        streamSessionJob?.cancel()
        streamSessionJob = null
        playIndexJob?.cancel()
        lastActiveCastUnit = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
    }

    private fun updateNextPos(unit: TtsCastPlayUnit? = activeCastUnit()) {
        if (!castPlan.isEmpty && unit == null) return
        if (unit != null && unit.paragraphIndex != nowSpeak) {
            nowSpeak = unit.paragraphIndex
            readAloudNumber = textChapter?.getParagraphs(readAloudByPage)
                ?.getOrNull(nowSpeak)?.chapterPosition ?: readAloudNumber
        }
        val currentText = contentList.getOrNull(nowSpeak) ?: return
        val paragraphBase = textChapter?.getParagraphs(readAloudByPage)
            ?.getOrNull(nowSpeak)?.chapterPosition ?: (readAloudNumber - paragraphStartPos)
        readAloudNumber = paragraphBase
        if (unit != null && !unit.paragraphEnd) {
            paragraphStartPos = (unit.charStartInParagraph + unit.textLength)
                .coerceAtMost(currentText.length)
            upTtsProgress(paragraphBase + paragraphStartPos + 1)
            return
        }
        readAloudNumber = paragraphBase + currentText.length + 1
        paragraphStartPos = 0
        upTtsProgress(readAloudNumber)
        lastActiveCastUnit = null
        if (nowSpeak < contentList.lastIndex) {
            nowSpeak++
        } else {
            nextChapter()
        }
    }

    /**
     * 切换「单一音色 / 多角色」并就地生效。
     *
     * ## 触发路径
     * 面板单选按钮 → `TtsCastStore.setEnabled`（落盘）→
     * `ReadAloud.setTtsCastMode`（服务指令）→ 这里。
     * 基类已在分发前校验「是同一本书、且本章文本已就绪」，因此这里只管执行。
     *
     * ## 为什么要重建计划再重播，而不是原地接着放
     * 两种模式的「媒体项切分粒度」不同：
     * - 单角色：一段 = 一个媒体项（`contentList` 下标即进度）；
     * - 多角色：一句/半句 = 一个媒体项（`castPlan.units`，带各自的音色缓存键）。
     * 已经在播的队列是按旧粒度排好的，无法在中间插入另一半的切分结果 ——
     * 混排会让 `castIndexByMediaId` 与新队列对不上，进度也会漂。
     * 因此必须清队列、按新模式重建、从**当前段落**续播。
     *
     * ## 从哪续
     * 用 `nowSpeak`（当前段落下标）而不是媒体项下标：它是两种模式共有的语义。
     * `paragraphStartPos` 清零 —— 段内偏移在切分后没有意义（多角色的一句可能就是
     * 旧段落的一半），保留它会把起点算到句子中间，听起来像跳词。
     *
     * ## 暂停时不自动开播
     * 用户可能只是想改配置。暂停态只更新计划并标记 pageChanged；恢复时再建队列，
     * 避免短暂播放、抢焦点或把通知/媒体会话刷成播放状态。
     */
    override fun onTtsCastModeChanged(enabled: Boolean) {
        val chapter = textChapter ?: return
        if (contentList.isEmpty()) return
        AppLog.putDebug("切换朗读模式：多角色=$enabled，从第 ${nowSpeak + 1} 段续播")
        val wasPaused = pause
        playStop()
        castPlanKey = null
        castPlanSignature = null
        castPlan = TtsCastPlayPlan.EMPTY
        castIndexByMediaId = emptyMap()
        paragraphStartPos = 0
        readAloudNumber = chapter.getParagraphs(readAloudByPage)
            .getOrNull(nowSpeak)?.chapterPosition ?: readAloudNumber
        upTtsProgress(readAloudNumber + 1, syncView = true)
        pageChanged = true
        if (wasPaused) {
            refreshCastPlan()
        } else {
            play()
        }
    }

    private fun downloadAndPlayAudios() {
        exoPlayer.clearMediaItems()
        downloadTask?.cancel()
        downloadTask = execute {
            downloadTaskActiveLock.withLock {
                currentCoroutineContext().ensureActive()
                // 内置脚本引擎启用时不需要 httpTTS：它的请求描述由脚本给出。
                // 只有走 httpTts 路径的地方才要求非空，见下方各自的 `httpTts!!`。
                val httpTts = ReadAloud.httpTTS
                // 多角色：按计划展开成「带音色的媒体项序列」。
                // 计划为空时 castPlan.units 也是空，下面的分支会走旧的按段落循环。
                val plannedUnits = if (castPlan.isEmpty) {
                    emptyList()
                } else {
                    castPlan.units.filter { it.paragraphIndex >= nowSpeak }
                }
                if (plannedUnits.isNotEmpty()) {
                    appendCastMediaItems(plannedUnits) { message ->
                        // 段内切换不该写 roundNumber，交给 updateNextPos 处理
                        AppLog.putDebug(message)
                    }
                    preDownloadAudios(httpTts)
                    return@withLock
                }
                contentList.forEachIndexed { index, content ->
                    currentCoroutineContext().ensureActive()
                    if (index < nowSpeak) return@forEachIndexed
                    var text = content
                    if (paragraphStartPos > 0 && index == nowSpeak) {
                        text = text.substring(paragraphStartPos)
                    }
                    val fileName = md5SpeakFileName(text)
                    val speakText = text.replace(AppPattern.notReadAloudRegex, "")
                    if (speakText.isEmpty()) {
                        AppLog.put("阅读段落内容为空，使用无声音频代替。\n朗读文本：$text")
                        createSilentSound(fileName)
                    } else if (!hasSpeakFile(fileName)) {
                        runCatching {
                            val inputStream = getSpeakStream(httpTts, speakText)
                            if (inputStream != null) {
                                createSpeakFile(fileName, inputStream)
                            } else {
                                createSilentSound(fileName)
                            }
                        }.onFailure {
                            if (it is CancellationException) throw it
                            withContext(Main) { pauseReadAloud() }
                            throw it
                        }
                    }
                    val file = getSpeakFileAsMd5(fileName)
                    val mediaItem = MediaItem.Builder().setUri(Uri.fromFile(file))
                        .setMediaId("paragraph:$index").build()
                    withContext(Main) { exoPlayer.addMediaItem(mediaItem) }
                }
                preDownloadAudios(httpTts)
            }
        }.onError {
            AppLog.put("朗读下载出错\n${it.localizedMessage}", it, true)
        }
    }

    /**
     * 按多角色计划依次合成并加入媒体项。
     *
     * 与旧路径的关键差异：
     * 1. 文件名里带音色（[md5CastSpeakFileName]），否则不同角色念同一句话会命中同一份音频，
     *    听到的全是第一个角色的声音；
     * 2. mediaId 用 [TtsCastPlayUnit.mediaId]，播放时据此反查「属于哪一段的哪一块」；
     * 3. 请求时把音色传给 [getSpeakStream]，由引擎按 `{{speakVoice}}` 消费。
     */
    private suspend fun appendCastMediaItems(
        units: List<TtsCastPlayUnit>,
        log: (String) -> Unit,
    ) {
        val httpTts = ReadAloud.httpTTS
        units.forEach { unit ->
            currentCoroutineContext().ensureActive()
            // 续读：跳过当前段落起点之前已经念过的块
            if (unit.paragraphIndex == nowSpeak && paragraphStartPos > 0) {
                val unitEnd = unit.charStartInParagraph + unit.textLength
                if (unitEnd <= paragraphStartPos) return@forEach
            }
            var speakText = unit.speakText
            if (unit.paragraphIndex == nowSpeak && paragraphStartPos > unit.charStartInParagraph) {
                // 起点落在本块中间：从偏移处截断
                val cut = paragraphStartPos - unit.charStartInParagraph
                if (cut in 1 until unit.textLength) {
                    speakText = unit.speakText.drop(cut).replace(AppPattern.notReadAloudRegex, "")
                }
            }
            val voiceId = TtsCastPlaybackPlanner.voiceFor(unit, castConfig)
            val fileName = md5CastSpeakFileName(unit.mediaId, voiceId, speakText)
            if (speakText.isEmpty()) {
                createSilentSound(fileName)
            } else if (!hasSpeakFile(fileName)) {
                val inputStream = try {
                    getSpeakStream(httpTts, speakText, voiceId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("多角色合成失败(${unit.speakerName ?: "旁白"}): ${e.localizedMessage}")
                    null
                }
                if (inputStream != null) {
                    createSpeakFile(fileName, inputStream)
                } else {
                    createSilentSound(fileName)
                }
            }
            val file = getSpeakFileAsMd5(fileName)
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(file))
                .setMediaId(unit.mediaId)
                .build()
            withContext(Main) { exoPlayer.addMediaItem(mediaItem) }
        }
    }

    /**
     * 多角色音频的缓存文件名。
     *
     * 必须包含音色：同一句「你好」由旁白和角色念出来是两个不同的音频，
     * 只用文本做 key 会让第二个角色直接命中第一个角色的文件。
     *
     * 用 mediaId（已含段落+偏移+文本指纹）而不是裸文本：
     * 长段落的 md5 计算量更小，且天然避开「同段重复句」的碰撞。
     */
    private fun md5CastSpeakFileName(mediaId: String, voiceId: String, speakText: String): String {
        return MD5Utils.md5Encode16(textChapter?.title ?: "") + "_" +
            MD5Utils.md5Encode16(
                "${synthesisEngineKey()}-|-$speechRate-|-$voiceId-|-$mediaId-|-$speakText"
            )
    }

    /**
     * 流式分支的多角色媒体源。
     *
     * 与 [appendCastMediaItems] 的差异：这里不落独立音频文件，
     * 而是把「合成请求」包成 [DataSource]，交给 ExoPlayer 边下边播，
     * 同时把同一份请求交给 [Downloader] 预取进 [cache]。
     * 因此缓存 key 必须由 fileName（含音色）唯一决定，否则两个角色会争用同一段缓存。
     */
    private suspend fun appendCastMediaSources(
        httpTts: HttpTTS?,
        units: List<TtsCastPlayUnit>,
        downloaderChannel: Channel<Downloader>,
    ) {
        units.forEach { unit ->
            currentCoroutineContext().ensureActive()
            if (unit.paragraphIndex == nowSpeak && paragraphStartPos > 0) {
                val unitEnd = unit.charStartInParagraph + unit.textLength
                if (unitEnd <= paragraphStartPos) return@forEach
            }
            var speakText = unit.speakText
            if (unit.paragraphIndex == nowSpeak && paragraphStartPos > unit.charStartInParagraph) {
                val cut = paragraphStartPos - unit.charStartInParagraph
                if (cut in 1 until unit.textLength) {
                    speakText = unit.speakText.drop(cut).replace(AppPattern.notReadAloudRegex, "")
                }
            }
            val voiceId = TtsCastPlaybackPlanner.voiceFor(unit, castConfig)
            val fileName = md5CastSpeakFileName(unit.mediaId, voiceId, speakText)
            val dataSourceFactory = createDataSourceFactory(
                httpTts = httpTts,
                speakText = speakText,
                speakVoice = voiceId,
            )
            val downloader = createDownloader(dataSourceFactory, fileName)
            downloaderChannel.send(downloader)
            val mediaSource = createMediaSource(dataSourceFactory, fileName, unit.mediaId)
            withContext(Main) { exoPlayer.addMediaSource(mediaSource) }
        }
    }

    private suspend fun preDownloadAudios(httpTts: HttpTTS?) {
        // 多角色模式下不做「下一章预取」：
        // 预取用的是段落级文件名（不含音色），而多角色播放用的是单元级文件名，
        // 两者永远对不上 —— 预取等于白下载一份没人会播的音频，还占缓存。
        // 真正的多角色预取需要先把下一章排版好再规划，代价远大于收益，留待后续。
        if (!castPlan.isEmpty) return
        val textChapter = getPreparedNextTextChapter() ?: return
        val contentList = textChapter.getNeedReadAloud(0, readAloudByPage, 0, 1)
            .splitToSequence("\n")
            .filter { it.isNotEmpty() }
            .take(10)
            .toList()
        contentList.forEach { content ->
            currentCoroutineContext().ensureActive()
            val fileName = md5SpeakFileName(content, textChapter)
            val speakText = content.replace(AppPattern.notReadAloudRegex, "")
            if (speakText.isEmpty()) {
                createSilentSound(fileName)
            } else if (!hasSpeakFile(fileName)) {
                runCatching {
                    val inputStream = getSpeakStream(httpTts, speakText, chapter = textChapter.chapter)
                    if (inputStream != null) {
                        createSpeakFile(fileName, inputStream)
                    } else {
                        createSilentSound(fileName)
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                }
            }
        }
    }

    private fun downloadAndPlayAudiosStream() {
        exoPlayer.clearMediaItems()
        downloadTask?.cancel()
        streamSessionJob?.cancel()
        streamSessionJob = Job(lifecycleScope.coroutineContext[Job])
        downloadTask = execute {
            downloadTaskActiveLock.withLock {
                currentCoroutineContext().ensureActive()
                // 内置脚本引擎启用时不需要 httpTTS：它的请求描述由脚本给出。
                // 只有走 httpTts 路径的地方才要求非空，见下方各自的 `httpTts!!`。
                val httpTts = ReadAloud.httpTTS
                val downloaderChannel = Channel<Downloader>()
                launch {
                    for (downloader in downloaderChannel) {
                        try {
                            runInterruptible(IO) { downloader.download(null) }
                        } finally {
                            downloader.cancel()
                        }
                    }
                }
                try {
                    // 多角色：流式分支同样按计划展开。
                    // 流式分支没有独立音频文件，缓存 key 就是 mediaId 派生的 fileName，
                    // 所以音色必须并入 fileName，否则不同角色会共用同一份缓存数据。
                    val plannedUnits = if (castPlan.isEmpty) {
                        emptyList()
                    } else {
                        castPlan.units.filter { it.paragraphIndex >= nowSpeak }
                    }
                    if (plannedUnits.isNotEmpty()) {
                        appendCastMediaSources(httpTts, plannedUnits, downloaderChannel)
                        return@withLock
                    }
                    contentList.forEachIndexed { index, content ->
                        currentCoroutineContext().ensureActive()
                        if (index < nowSpeak) return@forEachIndexed
                        var text = content
                        if (paragraphStartPos > 0 && index == nowSpeak) {
                            text = text.substring(paragraphStartPos)
                        }
                        val speakText = text.replace(AppPattern.notReadAloudRegex, "")
                        if (speakText.isEmpty()) {
                            AppLog.put("阅读段落内容为空，使用无声音频代替。\n朗读文本：$speakText")
                        }
                        val fileName = md5SpeakFileName(text)
                        val dataSourceFactory = createDataSourceFactory(httpTts, speakText)
                        val downloader = createDownloader(dataSourceFactory, fileName)
                        downloaderChannel.send(downloader)
                        val mediaSource = createMediaSource(dataSourceFactory, fileName, "paragraph:$index")
                        withContext(Main) { exoPlayer.addMediaSource(mediaSource) }
                    }
                    preDownloadAudiosStream(httpTts, downloaderChannel)
                } finally {
                    downloaderChannel.close()
                }
            }
        }.onError {
            AppLog.put("朗读下载出错\n${it.localizedMessage}", it, true)
        }
    }

    private suspend fun preDownloadAudiosStream(
        httpTts: HttpTTS?,
        downloaderChannel: Channel<Downloader>
    ) {
        // 同 preDownloadAudios：多角色模式的 key 维度不同，预取必然错配，直接跳过
        if (!castPlan.isEmpty) return
        val textChapter = getPreparedNextTextChapter() ?: return
        val contentList = textChapter.getNeedReadAloud(0, readAloudByPage, 0, 1)
            .splitToSequence("\n")
            .filter { it.isNotEmpty() }
            .take(10)
            .toList()
        contentList.forEach { content ->
            currentCoroutineContext().ensureActive()
            val fileName = md5SpeakFileName(content, textChapter)
            val speakText = content.replace(AppPattern.notReadAloudRegex, "")
            val dataSourceFactory = createDataSourceFactory(httpTts, speakText, chapter = textChapter.chapter)
            val downloader = createDownloader(dataSourceFactory, fileName)
            downloaderChannel.send(downloader)
        }
    }

    /** 完成值由 IO 协程写入；FutureTask 可在 minSdk 23 上直接使用。 */
    private class StreamResult : FutureTask<InputStream>({
        throw IllegalStateException("朗读结果由合成协程提供")
    }) {
        fun complete(stream: InputStream) = set(stream)
        fun fail(error: Throwable) = setException(error)
    }

    private fun createDataSourceFactory(
        httpTts: HttpTTS?,
        speakText: String,
        speakVoice: String? = null,
        chapter: BookChapter? = textChapter?.chapter,
    ): CacheDataSource.Factory {
        val owner = streamSessionJob ?: throw NoStackTraceException("流式朗读会话未就绪")
        val upstreamFactory = DataSource.Factory {
            val result = StreamResult()
            val streamRef = AtomicReference<InputStream?>()
            var requestJob: Job? = null
            val source = InputStreamDataSource {
                requestJob = CoroutineScope(lifecycleScope.coroutineContext + owner).launch(IO) {
                    var stream: InputStream? = null
                    try {
                        stream = if (speakText.isEmpty()) null else {
                            getSpeakStream(httpTts, speakText, speakVoice, chapter)
                        }
                        val ready = stream ?: resources.openRawResource(R.raw.silent_sound)
                        stream = ready
                        ensureActive()
                        streamRef.set(ready)
                        result.complete(ready)
                        if (result.isCancelled) {
                            streamRef.getAndSet(null)?.close()
                        }
                    } catch (e: Throwable) {
                        stream?.runCatching { close() }
                        result.fail(e)
                        if (e is CancellationException) throw e
                    }
                }.also { task ->
                    // A cancelled parent can prevent the coroutine body from starting.
                    task.invokeOnCompletion { error ->
                        if (error != null) result.fail(error)
                    }
                }
                try {
                    // Media3 calls this on its loading thread; synthesis stays in the IO scope.
                    result.get()
                } catch (e: InterruptedException) {
                    result.cancel(false)
                    requestJob?.cancel()
                    streamRef.getAndSet(null)?.runCatching { close() }
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("朗读合成已中断").apply { initCause(e) }
                } catch (e: ExecutionException) {
                    val cause = e.cause ?: e
                    if (cause !is CancellationException && cause !is InterruptedException) {
                        lifecycleScope.launch(Main) { pauseReadAloud() }
                    }
                    throw IOException("朗读合成失败", cause)
                } catch (e: CancellationException) {
                    throw IOException("朗读合成已取消", e)
                }
            }
            object : DataSource by source {
                override fun open(dataSpec: DataSpec): Long = try {
                    source.open(dataSpec)
                } catch (e: Exception) {
                    close()
                    throw e
                }

                override fun close() {
                    result.cancel(false)
                    requestJob?.cancel()
                    try {
                        source.close()
                    } finally {
                        streamRef.getAndSet(null)?.runCatching { close() }
                    }
                }
            }
        }
        val factory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(cacheDataSinkFactory)
        return factory
    }

    private fun createDownloader(factory: CacheDataSource.Factory, fileName: String): Downloader {
        val uri = fileName.toUri()
        val request = DownloadRequest.Builder(fileName, uri).build()
        return DefaultDownloaderFactory(factory, okHttpClient.dispatcher.executorService)
            .createDownloader(request)
    }

    private fun createMediaSource(
        factory: DataSource.Factory,
        fileName: String,
        mediaId: String = "",
    ): MediaSource {
        val mediaItem = MediaItem.Builder()
            .setUri(fileName)
            .apply { if (mediaId.isNotEmpty()) setMediaId(mediaId) }
            .build()
        return DefaultMediaSourceFactory(this)
            .setDataSourceFactory(factory)
            .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            .createMediaSource(mediaItem)
    }

    private suspend fun getSpeakStream(
        httpTts: HttpTTS?,
        speakText: String,
        speakVoice: String? = null,
        chapter: BookChapter? = textChapter?.chapter,
    ): InputStream? {
        val session = currentSessionBook
        if (session != null && chapter != null) {
            val effectiveVoice = speakVoice?.takeIf { it.isNotBlank() }
                ?: if (TtsCacheParams.kind(session) == TtsCacheParams.Kind.BUILTIN) {
                    TtsEngineStore.selectedVoice()?.id
                } else null
            val key = TtsCacheParams.playbackUnitKey(session, chapter, speakText, effectiveVoice)
            val cached = TtsCacheStore.unitFile(session, key)
            if (cached.isFile && cached.length() > 0L) return cached.inputStream()
        }
        val useBuiltin = session?.let { TtsCacheParams.kind(it) == TtsCacheParams.Kind.BUILTIN }
            ?: TtsEngineStore.isBuiltinEnabled()
        if (useBuiltin) {
            return getBuiltinEngineStream(speakText, speakVoice)
        }
        // 用户导入的脚本引擎：与内置引擎同一套重试，只是换成该书的脚本与其音色目录
        val useScript = session?.let { TtsCacheParams.kind(it) == TtsCacheParams.Kind.SCRIPT } == true
        if (useScript) {
            return getImportedEngineStream(speakText, speakVoice)
        }
        // 走到这里必然要用 httpTts（内置引擎已在上面返回）。非空断言比在调用方
        // 逐个判空更集中：这条路径的所有使用点都在本函数内。
        val resolvedHttpTts = httpTts
            ?: throw NoStackTraceException("未配置 HTTP TTS，且内置引擎未启用")
        while (true) {
            try {
                val analyzeUrl = AnalyzeUrl(
                    resolvedHttpTts.url,
                    speakText = speakText,
                    speakSpeed = speechRate,
                    speakVoice = speakVoice?.takeIf { it.isNotBlank() },
                    source = resolvedHttpTts,
                    readTimeout = 300 * 1000L,
                    coroutineContext = currentCoroutineContext()
                )
                val checkJs = resolvedHttpTts.loginCheckJs
                val response = kotlin.runCatching {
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
                                if (it.code == 500) {
                                    throw throwable
                                }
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
                try {
                    response.headers["Content-Type"]?.let { contentType ->
                        val contentType = contentType.substringBefore(";")
                        val ct = resolvedHttpTts.contentType
                        if (contentType == "application/json" || contentType.startsWith("text/")) {
                            throw NoStackTraceException(response.body.string())
                        } else if (ct?.isNotBlank() == true && !contentType.matches(ct.toRegex())) {
                            throw NoStackTraceException("TTS服务器返回错误：" + response.body.string())
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    val stream = response.body.byteStream()
                    downloadErrorNo = 0
                    // 成功时由 DataSource/缓存写入端关闭流；失败时仍由这里关闭响应。
                    return stream
                } catch (e: Throwable) {
                    response.close()
                    throw e
                }
            } catch (e: Exception) {
                when (e) {
                    is CancellationException -> throw e
                    is ScriptException, is WrappedException -> {
                        AppLog.put("js错误\n${e.localizedMessage}", e, true)
                        e.printOnDebug()
                        throw e
                    }

                    is SocketTimeoutException, is ConnectException -> {
                        downloadErrorNo++
                        if (downloadErrorNo > 5) {
                            val msg = "tts超时或连接错误超过5次\n${e.localizedMessage}"
                            AppLog.put(msg, e, true)
                            throw e
                        }
                    }

                    else -> {
                        downloadErrorNo++
                        val msg = "tts下载错误\n${e.localizedMessage}"
                        AppLog.put(msg, e)
                        e.printOnDebug()
                        if (downloadErrorNo > 5) {
                            val msg1 = "TTS服务器连续5次错误，已暂停阅读。"
                            AppLog.put(msg1, e, true)
                            throw e
                        } else {
                            AppLog.put("TTS下载音频出错，使用无声音频代替。\n朗读文本：$speakText")
                            break
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * 用内置脚本引擎合成一段音频。
     *
     * 失败语义与 httpTts 路径保持一致：重试几次后仍失败就抛出，
     * 由调用方决定「用无声音频代替」还是「暂停朗读」。这里不吞异常 ——
     * 吞掉会让用户听到一段静默却不知道为什么。
     */
    private suspend fun getBuiltinEngineStream(speakText: String, speakVoice: String?): InputStream? {
        val engine = TtsEngineStore.builtinEngine()
        if (engine.script.isBlank()) {
            throw NoStackTraceException("内置 TTS 引擎脚本为空，无法合成")
        }
        val voice = TtsCacheParams.builtinVoice(speakVoice)
        val params = TtsCacheParams.builtinSynthesisParams(speechRate)
        return synthesizeWithScriptEngine(engine, speakText, voice, params)
    }

    /**
     * 用**用户导入的脚本引擎**合成一段音频。
     *
     * 与内置引擎共用同一套重试与失败语义，只有「引擎从哪来」和「音色目录是谁的」不同。
     * 这条分支就是把「导入引擎」真正接进播放链路的关键：没有它，
     * 导入的引擎只能看不能用来读书。
     */
    private suspend fun getImportedEngineStream(speakText: String, speakVoice: String?): InputStream? {
        val engine = TtsCacheParams.scriptEngine(currentSessionBook)
            ?: throw NoStackTraceException("未找到该书的脚本引擎，可能已被删除")
        if (engine.script.isBlank()) {
            throw NoStackTraceException("脚本引擎「${engine.name}」内容为空，无法合成")
        }
        val voice = TtsCacheParams.scriptVoice(currentSessionBook, speakVoice)
        val params = TtsCacheParams.scriptSynthesisParams(speechRate)
        return synthesizeWithScriptEngine(engine, speakText, voice, params)
    }

    /** 脚本引擎合成的公共实现（内置 / 导入共用），只负责重试与错误上报。 */
    private suspend fun synthesizeWithScriptEngine(
        engine: TtsEngineSetting,
        speakText: String,
        voice: TtsVoice?,
        params: TtsSynthesisParams,
    ): InputStream? {
        var lastError: Throwable? = null
        repeat(BUILTIN_ENGINE_RETRY + 1) { attempt ->
            currentCoroutineContext().ensureActive()
            try {
                val (stream, _) = TtsScriptEngineClient.synthesize(
                    engine = engine,
                    text = speakText,
                    voice = voice,
                    params = params,
                )
                return stream
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                AppLog.put(
                    "脚本 TTS 合成失败（${engine.name}，第 ${attempt + 1} 次）：${e.localizedMessage}",
                    e
                )
                if (attempt < BUILTIN_ENGINE_RETRY) {
                    delay(400L * (attempt + 1))
                }
            }
        }
        throw lastError ?: NoStackTraceException("内置 TTS 合成失败")
    }

    private fun applyBuiltinPlaybackSpeed() {
        val useBuiltin = currentSessionBook?.let {
            TtsCacheParams.kind(it) == TtsCacheParams.Kind.BUILTIN
        } ?: TtsEngineStore.isBuiltinEnabled()
        exoPlayer.setPlaybackSpeed(
            if (useBuiltin) TtsCacheParams.builtinPlaybackSpeed(speechRate) else 1f
        )
    }

    private fun synthesisEngineKey(): String {
        val book = currentSessionBook
        return if (book?.let { TtsCacheParams.kind(it) == TtsCacheParams.Kind.BUILTIN }
            ?: TtsEngineStore.isBuiltinEnabled()
        ) {
            "${TtsCacheParams.builtinEngineKey()}:${TtsEngineStore.selectedVoiceId()}"
        } else ReadAloud.httpTTS?.url.orEmpty()
    }

    private fun md5SpeakFileName(content: String, textChapter: TextChapter? = this.textChapter): String {
        // 缓存键必须包含「实际用的引擎」：
        // 内置引擎与 httpTts 合成出的音频完全不同，键里只放 `httpTTS?.url` 时，
        // 内置引擎的音频会写进 httpTts 的键、或反过来命中上一份，表现为「换了引擎声音没变」。
        val engineKey = synthesisEngineKey()
        return MD5Utils.md5Encode16(textChapter?.title ?: "") + "_" +
                MD5Utils.md5Encode16("$engineKey-|-$speechRate-|-$content")
    }

    private fun createSilentSound(fileName: String) {
        val file = createSpeakFile(fileName)
        file.writeBytes(resources.openRawResource(R.raw.silent_sound).use { it.readBytes() })
    }

    private fun hasSpeakFile(name: String): Boolean {
        val file = getSpeakFileAsMd5(name)
        return file.isFile && file.length() > 0L
    }

    private fun getSpeakFileAsMd5(name: String): File {
        return File("${ttsFolderPath}$name.mp3")
    }

    private fun createSpeakFile(name: String): File {
        return FileUtils.createFileIfNotExist("${ttsFolderPath}$name.mp3")
    }

    private suspend fun createSpeakFile(name: String, inputStream: InputStream) {
        val target = getSpeakFileAsMd5(name)
        val temporary = File(target.parentFile, "${target.name}.tmp")
        try {
            inputStream.use { input ->
                temporary.parentFile?.mkdirs()
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) output.write(buffer, 0, count)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!temporary.renameTo(target)) throw IOException("提交朗读音频缓存失败")
        } finally {
            temporary.delete()
        }
    }

    /**
     * 移除缓存文件
     */
    private fun removeCacheFile() {
        val titleMd5 = MD5Utils.md5Encode16(textChapter?.title ?: "")
        FileUtils.listDirsAndFiles(ttsFolderPath)?.forEach {
            val isSilentSound = it.length() == 2160L
            if ((!it.name.startsWith(titleMd5)
                        && System.currentTimeMillis() - it.lastModified() > 600000)
                || isSilentSound
            ) {
                FileUtils.delete(it.absolutePath)
            }
        }
    }


    override fun pauseReadAloud(abandonFocus: Boolean) {
        super.pauseReadAloud(abandonFocus)
        kotlin.runCatching {
            playIndexJob?.cancel()
            exoPlayer.pause()
        }
    }

    override fun resumeReadAloud() {
        super.resumeReadAloud()
        kotlin.runCatching {
            if (pageChanged) {
                play()
            } else {
                exoPlayer.play()
                upPlayPos()
            }
        }
    }

    /** 由 isPlaying 回调启动，避免 STATE_READY 时播放器尚未开播导致循环直接退出。 */
    private fun upPlayPos() {
        playIndexJob?.cancel()
        if (!exoPlayer.isPlaying) return
        val chapter = textChapter ?: return
        val unit = activeCastUnit()
        val paragraphIndex = unit?.paragraphIndex ?: nowSpeak
        val paragraphBase = chapter.getParagraphs(readAloudByPage)
            .getOrNull(paragraphIndex)?.chapterPosition ?: return
        val offset = if (unit == null) paragraphStartPos else maxOf(
            paragraphStartPos, unit.charStartInParagraph,
        )
        val end = unit?.let { it.charStartInParagraph + it.textLength }
            ?: contentList.getOrNull(paragraphIndex)?.length ?: return
        val length = (end - offset).coerceAtLeast(0)
        playIndexJob = lifecycleScope.launch {
            while (exoPlayer.isPlaying) {
                val duration = exoPlayer.duration
                if (duration > 0L && length > 0) {
                    val elapsed = exoPlayer.currentPosition.coerceIn(0L, duration)
                    val advance = (length.toLong() * elapsed / duration).toInt()
                    upNumberOnly(paragraphBase + offset + advance + 1, chapter)
                }
                delay(200)
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) upPlayPos() else playIndexJob?.cancel()
    }

    /**
     * 多角色块内推进：只更新进度数字与翻页，不改 `readAloudNumber`。
     *
     * 与旧路径的区别：旧路径一次覆盖整段，这里一次只覆盖一个块，
     * 所以不能碰 `readAloudNumber`（那是段落级基准），否则块结束时会被重复累加。
     */
    private fun upNumberOnly(target: Int, textChapter: TextChapter) {
        val position = target
        while (pageIndex + 1 < textChapter.pageSize
            && position > textChapter.getReadLength(pageIndex + 1)
        ) {
            pageIndex++
            ReadBook.moveToNextPage()
        }
        upTtsProgress(position)
    }

    /**
     * 更新朗读速度
     */
    override fun upSpeechRate(reset: Boolean) {
        playStop()
        speechRate = AppConfig.speechRatePlay + 5
        applyBuiltinPlaybackSpeed()
        refreshCastPlan()
        if (AppConfig.streamReadAloudAudio) {
            downloadAndPlayAudiosStream()
        } else {
            downloadAndPlayAudios()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        super.onPlaybackStateChanged(playbackState)
        when (playbackState) {
            Player.STATE_IDLE -> {
                // 空闲
            }

            Player.STATE_BUFFERING -> {
                // 缓冲中
            }

            Player.STATE_READY -> {
                // 准备好
                if (pause) return
                exoPlayer.play()
                upPlayPos()
            }

            Player.STATE_ENDED -> {
                // 播放队列终止或当前媒体错误时的兜底：按最后快照结算一次。
                updateNextPos(lastActiveCastUnit ?: currentCastUnit())
                lastActiveCastUnit = null
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
            }
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        when (reason) {
            Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED -> {
                if (!timeline.isEmpty && exoPlayer.playbackState == Player.STATE_IDLE) {
                    exoPlayer.prepare()
                }
            }

            else -> {}
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            playErrorNo = 0
        }
        val previous = lastActiveCastUnit
        val next = mediaItem?.mediaId?.let(castIndexByMediaId::get)?.let(castPlan::unitAt)
        // AUTO 才结算上一项；SEEK/错误跳转直接消费下一媒体项的身份。
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) updateNextPos(previous)
        val paragraphIndex = next?.paragraphIndex ?: mediaItem?.mediaId
            ?.removePrefix("paragraph:")?.toIntOrNull()
        if (paragraphIndex != null && paragraphIndex in contentList.indices) {
            if (paragraphIndex != nowSpeak) paragraphStartPos = 0
            nowSpeak = paragraphIndex
            readAloudNumber = textChapter?.getParagraphs(readAloudByPage)
                ?.getOrNull(paragraphIndex)?.chapterPosition ?: readAloudNumber
        }
        lastActiveCastUnit = next
        if (paragraphIndex != null && paragraphIndex in contentList.indices) {
            upTtsProgress(readAloudNumber + maxOf(paragraphStartPos, next?.charStartInParagraph ?: 0) + 1)
        }
        upPlayPos()
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        AppLog.put("朗读错误\n${contentList.getOrNull(nowSpeak).orEmpty()}", error)
        deleteCurrentSpeakFile()
        playErrorNo++
        if (playErrorNo >= 5) {
            toastOnUi("朗读连续5次错误, 最后一次错误代码(${error.localizedMessage})")
            AppLog.put("朗读连续5次错误, 最后一次错误代码(${error.localizedMessage})", error)
            pauseReadAloud()
        } else {
            if (exoPlayer.hasNextMediaItem()) {
                // 错误项跳过不视为已读完；切换回调只绑定下一项，不结算错误项进度。
                lastActiveCastUnit = null
                exoPlayer.seekToNextMediaItem()
                exoPlayer.prepare()
            } else {
                exoPlayer.clearMediaItems()
                updateNextPos(lastActiveCastUnit ?: currentCastUnit())
                lastActiveCastUnit = null
            }
        }
    }

    private fun deleteCurrentSpeakFile() {
        if (AppConfig.streamReadAloudAudio) {
            return
        }
        val mediaItem = exoPlayer.currentMediaItem ?: return
        val filePath = mediaItem.localConfiguration!!.uri.path!!
        File(filePath).delete()
    }

    override fun aloudServicePendingIntent(actionStr: String): PendingIntent? {
        return servicePendingIntent<HttpReadAloudService>(actionStr)
    }

    class CustomLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(0) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            return C.TIME_UNSET
        }
    }

}