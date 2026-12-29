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
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.ai.castAiPermissionKey
import io.legado.app.help.ai.castAiPermissions
import io.legado.app.help.ai.TtsCastAttributionStore
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastPlayUnit
import io.legado.app.help.ai.TtsCastPlaybackPlanner
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.exoplayer.InputStreamDataSource
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.tts.TtsCacheManager
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsCacheStore
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsScriptEngineClient
import io.legado.app.help.tts.TtsSynthesisParams
import io.legado.app.help.tts.TtsSynthesisSnapshot
import io.legado.app.help.tts.TtsVoice
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.observeSharedPreferences
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.withContext
import okhttp3.Response
import org.htmlunit.corejs.javascript.WrappedException
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicReference

/**
 * HTTP/script audio playback. Main owns session/queue generations; IO prepares immutable chapter
 * inputs and synthesizes audio. Model results enter this chapter only at a natural media boundary.
 */
@SuppressLint("UnsafeOptInUsageError")
class HttpReadAloudService : BaseReadAloudService(), Player.Listener {
    private val exoPlayer: ExoPlayer by lazy { ExoPlayer.Builder(this).build() }
    private val ttsFolderPath: String by lazy {
        cacheDir.absolutePath + File.separator + "httpTTS" + File.separator
    }
    private val cache by lazy {
        SimpleCache(
            File(cacheDir, "httpTTS_cache"),
            LeastRecentlyUsedCacheEvictor(128 * 1024 * 1024),
            StandaloneDatabaseProvider(appCtx),
        )
    }
    private val cacheDataSinkFactory by lazy { CacheDataSink.Factory().setCache(cache) }
    private val loadErrorHandlingPolicy by lazy { CustomLoadErrorHandlingPolicy() }
    private var downloadTask: Coroutine<*>? = null
    private var playIndexJob: Job? = null
    private var streamSessionJob: Job? = null
    private var downloadErrorNo = 0
    private val BUILTIN_ENGINE_RETRY = 2
    private val downloadTaskActiveLock = Mutex()

    private val castState = HttpReadAloudCastState()
    private var castPreparationTask: Coroutine<*>? = null
    private var castPermissionTask: Coroutine<*>? = null
    private var castAnalysisTask: Coroutine<*>? = null
    private var castBoundaryTask: Coroutine<*>? = null
    private var castQueue: HttpReadAloudCastQueue? = null
    private var pendingCastSnapshot: HttpReadAloudCastPreparation? = null
    private var pendingCastToken: HttpReadAloudCastState.Token? = null
    private data class AnalysisAttempt(val identity: TtsCastChapterIdentity, val manualRevision: Long)
    private var analysisAttempt: AnalysisAttempt? = null
    private var castAnalysisSnapshot: HttpReadAloudCastPreparation? = null
    private var lastActiveMediaId: String? = null
    private var lastCompletedMediaId: String? = null
    private data class PreparedOpening(
        val token: HttpReadAloudCastState.Token,
        val catalogue: Long,
        val snapshot: HttpReadAloudCastPreparation,
        val file: File?,
    )
    private var opening: HttpReadAloudOpening<PreparedOpening>? = null
    private var openingTask: Coroutine<*>? = null
    private val rejectedFile = HttpReadAloudRejectedFile()
    private var openingMediaId: String? = null

    override fun onCreate() {
        super.onCreate()
        exoPlayer.addListener(this)
        observeSharedPreferences { _, key ->
            // A roster merge writes the same pref as a manual edit. Resolve its revision on IO
            // before deciding whether the separately owned analysis has become obsolete.
            val bookUrl = currentSessionBook?.bookUrl
            // 单独改权限不重建音频队列、丢弃已备首句或解除暂停。
            if (bookUrl != null && key?.startsWith(PreferKey.ttsCastAiPermissionPrefix) == true &&
                key == castAiPermissionKey(bookUrl)
            ) {
                (pendingCastSnapshot ?: castQueue?.snapshot)?.let { startCastAnalysis(castState.currentToken(), it) }
                return@observeSharedPreferences
            }
            val castKey = bookUrl?.let { PreferKey.ttsCastPrefix + it.hashCode() }
            val attributionChanged = castQueue?.snapshot?.identity?.let { identity ->
                TtsCastAttributionStore.isRecordKey(key, identity)
            } == true
            val queue = castQueue
            val slot = opening
            if (queue != null && slot != null && (key == PreferKey.readAloudByPage ||
                    key == PreferKey.ttsCacheAutoPreload || key == PreferKey.ttsCachePreloadChapterCount ||
                    TtsCastAttributionStore.isRecordKey(key, queue.snapshot.identity.copy(chapterIndex = slot.target)))
            ) {
                replaceOpening(queue)
            }
            if (key == null || key == castKey || attributionChanged || key in setOf(
                    PreferKey.aiProviders, PreferKey.aiCastingModel, PreferKey.ttsEngine,
                    PreferKey.ttsSpeechRate, PreferKey.ttsFollowSys, PreferKey.streamReadAloudAudio,
                    PreferKey.ttsImportedScripts, PreferKey.ttsCacheKeySpeed, PreferKey.ttsCacheKeyVoice,
                ) || key.startsWith("ttsEngineSelectedVoice_") || key.startsWith("ttsEngineEnabled_")
            ) {
                refreshCastSnapshot(cancelAnalysis = key != castKey && !attributionChanged)
            }
        }
    }

    override fun onDestroy() {
        playStop()
        exoPlayer.removeListener(this)
        super.onDestroy()
        exoPlayer.release()
        cache.release()
        Coroutine.async { removeCacheFile() }
    }

    override fun play() {
        playStop()
        if (!requestFocus()) return
        if (contentList.isEmpty()) {
            AppLog.putDebug("朗读列表为空")
            ReadBook.readAloud()
            return
        }
        val request = captureCastRequest() ?: return
        pageChanged = false
        super.play()
        val token = castState.begin()
        prepareCastSnapshot(token, request, currentCastCursor())
    }

    private fun captureCastRequest(): HttpReadAloudCastRequest? {
        val book = currentSessionBook ?: return null
        val chapter = textChapter ?: return null
        return HttpReadAloudCastRequest(
            book = book.copy(readConfig = book.readConfig?.copy()),
            chapter = chapter,
            paragraphs = contentList,
            sourceIdentity = book.origin,
            httpTts = ReadAloud.httpTTS?.copy(),
            readAloudByPage = readAloudByPage,
            nextChapter = getPreparedNextTextChapter(),
            traceSession = traceSession,
        )
    }

    private fun currentCastCursor() = HttpReadAloudCastCursor(nowSpeak, paragraphStartPos)

    private fun isCurrentRequest(request: HttpReadAloudCastRequest): Boolean =
        currentSessionBook?.bookUrl == request.book.bookUrl &&
            currentSessionBook?.origin == request.sourceIdentity && textChapter === request.chapter &&
            contentList === request.paragraphs && readAloudByPage == request.readAloudByPage

    private fun isCurrentQueue(queue: HttpReadAloudCastQueue): Boolean =
        castState.acceptsQueue(queue.token.session, queue.generation) && castQueue === queue &&
            isCurrentRequest(queue.snapshot.request)

    /** A settings refresh preserves the sounding queue, but rejects late preparation callbacks. */
    private fun refreshCastSnapshot(cancelAnalysis: Boolean) {
        val token = castState.settingsChanged() ?: return
        castQueue?.let { replaceOpening(it) }
        if (chapterAlreadyFinished) return
        val request = captureCastRequest() ?: return
        castPreparationTask?.cancel()
        castBoundaryTask?.cancel()
        castBoundaryTask = null
        pendingCastSnapshot = null
        pendingCastToken = null
        if (cancelAnalysis) cancelCastAnalysis()
        // A superseded boundary preparation must not leave the old queue internally paused.
        if (!pause && castQueue?.let(::isCurrentQueue) == true) exoPlayer.play()
        prepareCastSnapshot(token, request, if (castQueue == null) currentCastCursor() else HttpReadAloudCastCursor(0, 0))
    }

    private fun prepareCastSnapshot(
        token: HttpReadAloudCastState.Token,
        request: HttpReadAloudCastRequest,
        cursor: HttpReadAloudCastCursor,
    ) {
        castPreparationTask?.cancel()
        traceReadAloud(
            ReadAloudTraceEvent.QUEUE_SNAPSHOT_START,
            chapterIndex = request.chapter.chapter.index,
            paragraphIndex = cursor.paragraphIndex,
            characterOffset = cursor.characterOffset,
        )
        val task = execute(start = CoroutineStart.LAZY) {
            HttpReadAloudCastPreparation.loadCastSnapshot(request, cursor).withBookVoice()
        }.onSuccess { snapshot ->
            if (!castState.accepts(token) || !isCurrentRequest(request)) return@onSuccess
            traceReadAloud(
                ReadAloudTraceEvent.QUEUE_SNAPSHOT_READY,
                chapterIndex = request.chapter.chapter.index,
                paragraphIndex = cursor.paragraphIndex,
                characterOffset = cursor.characterOffset,
                itemCount = snapshot.plan.units.size,
            )
            castPreparationTask = null
            val queue = castQueue
            if (queue == null) {
                startPreparedQueue(token, snapshot, cursor)
            } else {
                if (!queue.snapshot.hasSameInputs(snapshot) || queue.snapshot.config != snapshot.config ||
                    queue.snapshot.attribution != snapshot.attribution
                ) {
                    pendingCastSnapshot = snapshot
                    pendingCastToken = token
                }
            }
            startCastAnalysis(token, snapshot)
        }.onError {
            if (castState.accepts(token) && isCurrentRequest(request)) {
                traceReadAloud(
                    ReadAloudTraceEvent.QUEUE_SNAPSHOT_FAILED,
                    chapterIndex = request.chapter.chapter.index,
                    paragraphIndex = cursor.paragraphIndex,
                    characterOffset = cursor.characterOffset,
                )
                castPreparationTask = null
                AppLog.put("AppTag.HttpReadAloudService: 朗读配置准备失败")
                if (castQueue == null) {
                    pageChanged = true
                    pauseReadAloud()
                }
            }
        }
        castPreparationTask = task
        task.start()
    }

    private fun cancelCastAnalysis() {
        castPermissionTask?.cancel()
        castPermissionTask = null
        castAnalysisTask?.cancel()
        castAnalysisTask = null
        castAnalysisSnapshot = null
    }

    /** 正式接管后才读取当前授权，预热期间的旧选择不能决定新章能否请求。 */
    private fun startCastAnalysis(
        token: HttpReadAloudCastState.Token,
        snapshot: HttpReadAloudCastPreparation,
    ) {
        val request = snapshot.request
        if (!castState.accepts(token) || !isCurrentRequest(request) || chapterAlreadyFinished) return
        if (!snapshot.config.enabled) {
            cancelCastAnalysis()
            return
        }
        castPermissionTask?.cancel()
        val task = execute(start = CoroutineStart.LAZY) {
            val permission = castAiPermissions.snapshot(request.book.bookUrl)
            if (permission.allows(automatic = true, enabled = snapshot.config.enabled)) {
                snapshot.copy(aiPermission = permission)
            } else null
        }.onSuccess { current ->
            if (!castState.accepts(token) || !isCurrentRequest(request) || chapterAlreadyFinished) return@onSuccess
            castPermissionTask = null
            if (current == null) {
                cancelCastAnalysis()
                return@onSuccess
            }
            if (castAnalysisSnapshot?.isAnalysisCompatible(current) == false) cancelCastAnalysis()
            runCastAnalysis(token, current)
        }.onError {
            if (castState.accepts(token) && isCurrentRequest(request)) cancelCastAnalysis()
        }
        castPermissionTask = task
        task.start()
    }

    /** One model attempt per input/revision in a session; no automatic retry after partial failure. */
    private fun runCastAnalysis(
        token: HttpReadAloudCastState.Token,
        snapshot: HttpReadAloudCastPreparation,
    ) {
        if (analysisAttempt == AnalysisAttempt(snapshot.identity, snapshot.manualRevision)) return
        cancelCastAnalysis()
        analysisAttempt = AnalysisAttempt(snapshot.identity, snapshot.manualRevision)
        castAnalysisSnapshot = snapshot
        val request = snapshot.request
        val task = execute(start = CoroutineStart.LAZY) {
            try {
                TtsCastAnalyzer.analyzeChapter(
                    bookUrl = request.book.bookUrl,
                    paragraphs = request.paragraphs,
                    chapterIndex = request.chapter.chapter.index,
                    chapterTitle = request.chapter.title,
                    ref = snapshot.modelRef,
                    permission = snapshot.aiPermission,
                    automatic = true,
                    sourceIdentity = request.sourceIdentity,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Recognition failure keeps the local plan. Never record model/network content.
                AppLog.put("AppTag.HttpReadAloudService: AI 角色识别失败，继续使用本地计划")
            }
            // Complete cache hits and partial successes both deserve a fresh local read.
            HttpReadAloudCastPreparation.loadCastSnapshot(request, HttpReadAloudCastCursor(0, 0)).withBookVoice()
                .copy(aiPermission = castAiPermissions.snapshot(request.book.bookUrl))
        }.onSuccess { fresh ->
            if (!castState.acceptsSession(token.session) || !isCurrentRequest(request) ||
                castAnalysisSnapshot !== snapshot) return@onSuccess
            castAnalysisTask = null
            castAnalysisSnapshot = null
            if (!snapshot.isAnalysisCompatible(fresh)) return@onSuccess
            // Read again with a new settings token, so an intervening manual/model change wins.
            refreshCastSnapshot(cancelAnalysis = false)
        }.onError {
            if (castState.acceptsSession(token.session) && castAnalysisSnapshot === snapshot) {
                castAnalysisTask = null
                castAnalysisSnapshot = null
                AppLog.put("AppTag.HttpReadAloudService: AI 归属刷新失败，继续使用本地计划")
            }
        }
        castAnalysisTask = task
        task.start()
    }

    private fun startPreparedQueue(
        token: HttpReadAloudCastState.Token,
        snapshot: HttpReadAloudCastPreparation,
        cursor: HttpReadAloudCastCursor,
        openingFile: File? = null,
    ) {
        if (!castState.accepts(token) || !isCurrentRequest(snapshot.request)) return
        discardOpening()
        // Invalidate old producer/callback identities before stop/clear can dispatch player events.
        val queue = HttpReadAloudCastQueue(token, castState.newQueue(), snapshot, cursor)
        castQueue = queue
        traceReadAloud(
            ReadAloudTraceEvent.QUEUE_REBUILT,
            chapterIndex = snapshot.request.chapter.chapter.index,
            paragraphIndex = cursor.paragraphIndex,
            characterOffset = cursor.characterOffset,
            itemCount = snapshot.plan.units.size,
        )
        downloadTask?.cancel()
        streamSessionJob?.cancel()
        streamSessionJob = null
        playIndexJob?.cancel()
        lastActiveMediaId = null
        lastCompletedMediaId = null
        pendingCastSnapshot = null
        pendingCastToken = null
        if (openingFile == null) {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        }
        exoPlayer.setPlaybackSpeed(snapshot.playbackSpeed)
        nowSpeak = cursor.paragraphIndex
        paragraphStartPos = cursor.characterOffset
        readAloudNumber = snapshot.request.chapter.getParagraphs(snapshot.request.readAloudByPage)
            .getOrNull(nowSpeak)?.chapterPosition ?: readAloudNumber
        openingMediaId = null
        if (openingFile != null) {
            try {
                enqueueOpening(queue, openingFile)
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalStateException) {
                pauseAfterPlaybackError(queue, "opening enqueue failed", first = true)
                return
            }
        }
        if (!isCurrentQueue(queue)) return
        if (snapshot.streamAudio) downloadAndPlayAudiosStream(queue)
        else downloadAndPlayAudios(queue, skipOpening = openingFile != null)
    }

    /** Pause only at the next item's raw start, then replace the remaining queue on IO readiness. */
    private fun applyPendingCastAtBoundary(
        queue: HttpReadAloudCastQueue,
        cursor: HttpReadAloudCastCursor,
    ): Boolean {
        val pending = pendingCastSnapshot ?: return false
        val token = pendingCastToken ?: return false
        if (!castState.accepts(token) || !isCurrentQueue(queue) || pause) return false
        pendingCastSnapshot = null
        pendingCastToken = null
        exoPlayer.pause()
        val task = execute(start = CoroutineStart.LAZY) {
            val fresh = HttpReadAloudCastPreparation.loadCastSnapshot(pending.request, cursor).withBookVoice()
            fresh.takeIf { pending.hasSameInputs(it) }
        }.onSuccess { fresh ->
            if (!castState.accepts(token) || !isCurrentQueue(queue)) return@onSuccess
            castBoundaryTask = null
            if (fresh != null) startPreparedQueue(token, fresh, cursor)
            else if (!pause) exoPlayer.play()
        }.onError {
            if (castState.accepts(token) && isCurrentQueue(queue)) {
                castBoundaryTask = null
                if (!pause) exoPlayer.play()
                AppLog.put("AppTag.HttpReadAloudService: 本章角色计划刷新失败，保留当前队列")
            }
        }
        castBoundaryTask = task
        task.start()
        return true
    }

    override fun playStop() {
        castState.stop()
        discardOpening()
        openingMediaId = null
        showOpeningNotice(null)
        castPreparationTask?.cancel()
        castPreparationTask = null
        cancelCastAnalysis()
        castBoundaryTask?.cancel()
        castBoundaryTask = null
        pendingCastSnapshot = null
        pendingCastToken = null
        analysisAttempt = null
        castQueue = null
        downloadTask?.cancel()
        downloadTask = null
        streamSessionJob?.cancel()
        streamSessionJob = null
        playIndexJob?.cancel()
        playIndexJob = null
        lastActiveMediaId = null
        lastCompletedMediaId = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
    }

    private fun cursorAfterMediaItem(queue: HttpReadAloudCastQueue, mediaId: String?): HttpReadAloudCastCursor? {
        val index = queue.paragraph(mediaId) ?: return null
        val unit = queue.unit(mediaId)
        return HttpReadAloudCastCursor.after(
            index, unit?.charStartInParagraph ?: 0,
            unit?.textLength ?: queue.snapshot.paragraphLengths.getOrNull(index) ?: return null,
            unit?.paragraphEnd ?: true, queue.snapshot.paragraphLengths,
        )
    }

    /** Completion can synchronously change chapter and invalidate this queue. Callers must recheck. */
    private fun completeMediaItem(queue: HttpReadAloudCastQueue, mediaId: String?) {
        if (!isCurrentQueue(queue) || mediaId == null || queue.originalId(mediaId) == null ||
            lastCompletedMediaId == mediaId) return
        traceReadAloud(
            ReadAloudTraceEvent.MEDIA_COMPLETED,
            chapterIndex = queue.snapshot.request.chapter.chapter.index,
            paragraphIndex = queue.paragraph(mediaId),
            characterOffset = queue.cursorFor(mediaId)?.characterOffset,
            textLength = queue.unit(mediaId)?.textLength,
        )
        lastCompletedMediaId = mediaId
        if (openingMediaId == mediaId) openingMediaId = null
        updateNextPos(queue, mediaId)
    }

    private fun updateNextPos(queue: HttpReadAloudCastQueue, mediaId: String) {
        val index = queue.paragraph(mediaId) ?: return
        val unit = queue.unit(mediaId)
        val currentText = queue.snapshot.request.paragraphs.getOrNull(index) ?: return
        nowSpeak = index
        val paragraphBase = queue.snapshot.request.chapter.getParagraphs(queue.snapshot.request.readAloudByPage)
            .getOrNull(index)?.chapterPosition ?: (readAloudNumber - paragraphStartPos)
        readAloudNumber = paragraphBase
        if (unit != null && !unit.paragraphEnd) {
            paragraphStartPos = (unit.charStartInParagraph + unit.textLength).coerceAtMost(currentText.length)
            upTtsProgress(paragraphBase + paragraphStartPos + 1)
            return
        }
        readAloudNumber = paragraphBase + currentText.length + 1
        paragraphStartPos = 0
        upTtsProgress(readAloudNumber)
        if (index < queue.snapshot.request.paragraphs.lastIndex) {
            nowSpeak = index + 1
        } else if (unit != null && !queue.snapshot.streamAudio) {
            if (isCurrentQueue(queue) && unit === queue.snapshot.plan.units.last()) finishCastChapter(queue)
        } else {
            nextChapter()
        }
    }

    /** Only the final, actually selected file can arm the next opening. Nothing is queued yet. */
    private fun armOpening(queue: HttpReadAloudCastQueue, mediaId: String) {
        val snapshot = queue.snapshot
        if (snapshot.streamAudio || snapshot.plan.isEmpty || !isCurrentQueue(queue) ||
            queue.originalId(mediaId) != snapshot.plan.units.last().mediaId || opening != null
        ) return
        val target = snapshot.identity.chapterIndex + 1
        if (target >= activeChapterSize || chapterCount == 1) return
        opening = HttpReadAloudOpening(target)
        driveOpening(queue)
    }

    protected override val chapterAlreadyFinished: Boolean get() = opening?.finished == true

    private fun discardOpening() {
        opening?.cancel()
        opening = null
        openingTask?.cancel()
        openingTask = null
    }

    /** Changing the voice or B's attribution cannot un-finish A or charge its timer again. */
    private fun replaceOpening(queue: HttpReadAloudCastQueue) {
        val previous = opening ?: return
        discardOpening()
        if (!isCurrentQueue(queue) || (!previous.finished && chapterCount == 1)) return
        opening = HttpReadAloudOpening<PreparedOpening>(previous.target).also {
            if (previous.finished) it.finish(previous.target)
        }
        driveOpening(queue)
    }

    override fun onChapterTimerChanged() {
        val queue = castQueue ?: return
        if (chapterAlreadyFinished) return
        if (chapterCount == 1) discardOpening()
        else lastActiveMediaId?.let { armOpening(queue, it) }
    }

    override fun onNextTextChapterLoaded(ready: Boolean) {
        val queue = castQueue ?: return
        if (opening == null || !isCurrentQueue(queue)) return
        if (ready || getPreparedNextTextChapter() != null) driveOpening(queue)
        else if (chapterAlreadyFinished) failOpening(queue)
    }

    private fun finishCastChapter(queue: HttpReadAloudCastQueue) {
        val target = queue.snapshot.identity.chapterIndex + 1
        val slot = opening ?: HttpReadAloudOpening<PreparedOpening>(target).also { opening = it }
        if (!slot.finish(target) || !consumeChapterTimer()) return
        if (target >= activeChapterSize) {
            stopReadAloud()
            return
        }
        castPreparationTask?.cancel()
        castPreparationTask = null
        castBoundaryTask?.cancel()
        castBoundaryTask = null
        cancelCastAnalysis()
        pendingCastSnapshot = null
        pendingCastToken = null
        traceReadAloud(ReadAloudTraceEvent.CHAPTER_SWITCH_START, target)
        driveOpening(queue)
    }

    private fun waitForOpening(target: Int, event: ReadAloudTraceEvent, notice: Int) {
        traceReadAloud(event, target, 0, 0)
        showOpeningNotice(notice)
    }

    /** Main owns the slot. Only an actual failure after the end of A can pause playback. */
    private fun failOpening(queue: HttpReadAloudCastQueue) {
        val slot = opening ?: return
        if (!isCurrentQueue(queue)) return
        traceReadAloud(ReadAloudTraceEvent.OPENING_FAILED, slot.target, 0, 0)
        if (!slot.finished) return
        if (!pause) pauseReadAloud()
        showOpeningNotice(R.string.tts_opening_retry)
        toastOnUi(R.string.tts_opening_retry)
    }

    private fun driveOpening(queue: HttpReadAloudCastQueue) {
        val slot = opening ?: return
        if (pause || !isCurrentQueue(queue) || (!slot.finished && chapterCount == 1)) return
        if (slot.ready) {
            val prepared = slot.take(paused = pause) ?: return
            val request = prepared.snapshot.request
            if (!castState.accepts(prepared.token) || prepared.catalogue != TtsEngineStore.catalogueGeneration ||
                request.book.bookUrl != currentSessionBook?.bookUrl || request.sourceIdentity != currentSessionBook?.origin ||
                request.chapter !== getPreparedNextTextChapter() || request.httpTts != ReadAloud.httpTTS ||
                request.readAloudByPage != getPrefBoolean(PreferKey.readAloudByPage)
            ) {
                replaceOpening(queue)
                return
            }
            if (!adoptNextChapter(request.chapter, request.paragraphs, request.readAloudByPage)) {
                discardOpening()
                opening = HttpReadAloudOpening<PreparedOpening>(slot.target).also { it.finish(slot.target) }
                failOpening(queue)
                return
            }
            opening = null
            waitForOpening(slot.target, ReadAloudTraceEvent.WAIT_PLAYER, R.string.tts_opening_player)
            startPreparedQueue(prepared.token, prepared.snapshot, HttpReadAloudCastCursor(0, 0), prepared.file)
            startCastAnalysis(prepared.token, prepared.snapshot)
            return
        }
        val chapter = getPreparedNextTextChapter()
        if (chapter == null) {
            if (slot.finished) waitForOpening(slot.target, ReadAloudTraceEvent.WAIT_TEXT, R.string.tts_opening_text)
            requestNextTextChapter()
            return
        }
        if (slot.finished) waitForOpening(slot.target, ReadAloudTraceEvent.WAIT_AUDIO, R.string.tts_opening_audio)
        if (openingTask != null) return
        val book = currentSessionBook ?: return
        if (chapter.chapter.bookUrl != book.bookUrl || chapter.chapter.index != slot.target || !chapter.isCompleted) {
            failOpening(queue)
            return
        }
        val token = castState.currentToken()
        val catalogue = TtsEngineStore.catalogueGeneration
        val byPage = getPrefBoolean(PreferKey.readAloudByPage)
        val nextBook = book.copy(
            durChapterIndex = slot.target, durChapterPos = 0, durChapterTitle = chapter.title,
            readConfig = book.readConfig?.copy(),
        )
        val http = ReadAloud.httpTTS?.copy()
        val session = traceSession
        fun current() = opening === slot && castState.accepts(token) && isCurrentQueue(queue)
        traceReadAloud(ReadAloudTraceEvent.QUEUE_SNAPSHOT_START, slot.target, 0, 0)
        val task = execute(start = CoroutineStart.LAZY) {
            val paragraphs = readAloudParagraphs(chapter, byPage)
            if (paragraphs.isEmpty() || chapter.getPage(0) == null || chapter.getParagraphs(byPage).isEmpty()) {
                throw IOException("下一章无可用朗读位置")
            }
            val request = HttpReadAloudCastRequest(
                book = nextBook, chapter = chapter, paragraphs = paragraphs, sourceIdentity = nextBook.origin,
                httpTts = http, readAloudByPage = byPage, nextChapter = null, traceSession = session,
            )
            val snapshot = HttpReadAloudCastPreparation.loadCastSnapshot(request, HttpReadAloudCastCursor(0, 0))
                .withBookVoice()
            val unit = snapshot.plan.units.firstOrNull()
            traceReadAloud(ReadAloudTraceEvent.QUEUE_SNAPSHOT_READY, slot.target, 0, 0,
                itemCount = snapshot.plan.units.size, expectedSession = session)
            // Mode changes during the wait still enter B at zero, through the normal producer.
            if (snapshot.streamAudio || unit == null) return@execute PreparedOpening(token, catalogue, snapshot, null)
            val file = downloadTaskActiveLock.withLock {
                prepareCastFile(snapshot, unit) {
                    withContext(Main) {
                        if (!current()) throw CancellationException("朗读交接已作废")
                        !pause && slot.maySynthesize(
                            AppConfig.ttsCacheAutoPreload && AppConfig.ttsCachePreloadChapterCount > 1,
                            TtsCacheManager.cacheBusy,
                        )
                    }
                }
            } ?: return@execute null
            PreparedOpening(token, catalogue, snapshot, file)
        }.onSuccess { prepared ->
            if (!current()) return@onSuccess
            openingTask = null
            if (prepared == null) {
                // A cache-only miss can race the completion of A. Retry as foreground work once.
                if (slot.finished) driveOpening(queue)
                return@onSuccess
            }
            if (slot.offer(prepared.snapshot.identity.chapterIndex, prepared)) {
                if (prepared.file != null) traceReadAloud(ReadAloudTraceEvent.OPENING_PREPARED, slot.target, 0, 0)
                driveOpening(queue)
            }
        }.onError {
            if (!current()) return@onError
            openingTask = null
            failOpening(queue)
        }
        openingTask = task
        task.start()
    }

    /** Append only after A's end. Seek once, then drop played history without stopping Media3. */
    private fun enqueueOpening(queue: HttpReadAloudCastQueue, file: File) {
        val first = queue.snapshot.plan.units.first()
        val index = exoPlayer.mediaItemCount
        openingMediaId = queue.mediaId(first.mediaId)
        exoPlayer.addMediaItem(castMediaItem(queue, first, file))
        exoPlayer.seekTo(index, 0L)
        if (index > 0) exoPlayer.removeMediaItems(0, index)
        if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED) {
            exoPlayer.prepare()
        }
        if (!pause && isCurrentQueue(queue)) exoPlayer.play()
    }

    /** Explicit mode changes retain the existing restart-from-current-paragraph interaction. */
    override fun onTtsCastModeChanged(enabled: Boolean) {
        if (chapterAlreadyFinished) {
            castQueue?.let { replaceOpening(it) }
            return
        }
        val chapter = textChapter ?: return
        if (contentList.isEmpty()) return
        val wasPaused = pause
        playStop()
        paragraphStartPos = 0
        readAloudNumber = chapter.getParagraphs(readAloudByPage)
            .getOrNull(nowSpeak)?.chapterPosition ?: readAloudNumber
        upTtsProgress(readAloudNumber + 1, syncView = true)
        pageChanged = true
        if (!wasPaused) play()
    }

    /** All producer appends cross Main and check the exact queue that requested the audio. */
    private suspend fun appendToCurrentQueue(queue: HttpReadAloudCastQueue, append: () -> Unit) {
        withContext(Main) {
            if (!castState.acceptsQueue(queue.token.session, queue.generation) || !isCurrentQueue(queue)) {
                throw CancellationException("朗读媒体队列已替换")
            }
            val endedMediaId = exoPlayer.currentMediaItem?.mediaId?.takeIf {
                exoPlayer.playbackState == Player.STATE_ENDED && it == lastCompletedMediaId
            }
            append()
            if (endedMediaId != null && isCurrentQueue(queue) &&
                exoPlayer.currentMediaItem?.mediaId == endedMediaId && exoPlayer.hasNextMediaItem()
            ) {
                val nextId = exoPlayer.getMediaItemAt(exoPlayer.nextMediaItemIndex).mediaId
                val cursor = queue.cursorFor(nextId)
                if (cursor == null || !applyPendingCastAtBoundary(queue, cursor)) {
                    exoPlayer.seekToNextMediaItem()
                    exoPlayer.prepare()
                }
            }
        }
    }

    private fun downloadAndPlayAudios(queue: HttpReadAloudCastQueue, skipOpening: Boolean) {
        val snapshot = queue.snapshot
        val task = execute(start = CoroutineStart.LAZY) {
            downloadTaskActiveLock.withLock {
                currentCoroutineContext().ensureActive()
                if (!snapshot.plan.isEmpty) {
                    appendCastMediaItems(queue, skipOpening)
                    return@withLock
                }
                snapshot.request.paragraphs.forEachIndexed { index, content ->
                    currentCoroutineContext().ensureActive()
                    if (index < queue.cursor.paragraphIndex) return@forEachIndexed
                    val offset = if (index == queue.cursor.paragraphIndex) queue.cursor.characterOffset else 0
                    val text = content.substring(offset.coerceIn(0, content.length))
                    val fileName = md5SpeakFileName(snapshot, text)
                    val speakText = text.replace(AppPattern.notReadAloudRegex, "")
                    if (speakText.isEmpty()) {
                        createSilentSound(fileName)
                    } else if (!hasSpeakFile(fileName)) {
                        createSpeakFile(fileName, getSpeakStream(snapshot, speakText))
                    } else {
                        traceAudio(ReadAloudTraceEvent.TEMP_CACHE_HIT, snapshot, snapshot.request.chapter.chapter,
                            speakText.length, null)
                    }
                    traceReadAloud(ReadAloudTraceEvent.AUDIO_READY, snapshot.identity.chapterIndex, index, offset,
                        speakText.length, byteCount = getSpeakFileAsMd5(fileName).length(),
                        expectedSession = snapshot.request.traceSession)
                    val mediaItem = MediaItem.Builder().setUri(Uri.fromFile(getSpeakFileAsMd5(fileName)))
                        .setMediaId(queue.mediaId("paragraph:$index")).build()
                    appendToCurrentQueue(queue) { exoPlayer.addMediaItem(mediaItem) }
                }
                preDownloadAudios(snapshot)
            }
        }.onError {
            pauseAfterPlaybackError(queue, "audio synthesis failed")
        }
        downloadTask = task
        task.start()
    }

    private fun traceAudio(
        event: ReadAloudTraceEvent,
        snapshot: HttpReadAloudCastPreparation,
        chapter: BookChapter,
        length: Int,
        voice: String?,
        unit: TtsCastPlayUnit? = null,
        bytes: Long? = null,
    ) {
        traceReadAloud(
            event, chapter.index, unit?.paragraphIndex, unit?.charStartInParagraph,
            textLength = length, byteCount = bytes, expectedSession = snapshot.request.traceSession,
            engineCode = snapshot.engineKind.ordinal,
            voiceRef = (voice?.takeIf { it.isNotBlank() } ?: snapshot.defaultVoice?.id).hashCode(),
        )
    }

    /** An opening uses the same filtering, voice and file key as normal cast playback. */
    private suspend fun prepareCastFile(
        snapshot: HttpReadAloudCastPreparation,
        unit: TtsCastPlayUnit,
        openingRequest: (suspend () -> Boolean)? = null,
    ): File? {
        currentCoroutineContext().ensureActive()
        val chapter = snapshot.request.chapter.chapter
        val text = unit.speakText
        val voice = TtsCastPlaybackPlanner.voiceFor(unit, snapshot.config)
        val name = md5CastSpeakFileName(snapshot, unit.mediaId, voice, text)
        val file = getSpeakFileAsMd5(name)
        val rejected = rejectedFile.matches(file.name)
        val synthesis = snapshot.frozenSynthesis()
        suspend fun fetch(): Boolean = TtsCacheManager.withSpeechPermit(TtsCacheManager.speechLimit(synthesis)) {
            if (openingRequest != null && !openingRequest()) return@withSpeechPermit false
            createSpeakFile(name, getSpeakStream(snapshot, text, voice, unit = unit, skipCache = rejected))
            true
        }
        if (text.isEmpty()) {
            createSilentSound(name)
        } else if (!rejected && hasSpeakFile(name)) {
            traceAudio(ReadAloudTraceEvent.TEMP_CACHE_HIT, snapshot, chapter, text.length, voice, unit)
            if (openingRequest != null && AppConfig.ttsCacheAutoPreload) {
                val key = synthesis.unitKey(chapter, text, voice)
                val cached = TtsCacheStore.unitFile(snapshot.request.book, key)
                TtsCacheManager.withOpeningFile(cached) { cacheOpeningIfEnabled(snapshot, file, cached, key) }
            }
        } else if (openingRequest != null) {
            val book = snapshot.request.book
            val key = synthesis.unitKey(chapter, text, voice)
            val cached = TtsCacheStore.unitFile(book, key)
            val prepared = TtsCacheManager.withOpeningFile(cached) {
                if (!rejected && cached.isFile && cached.length() > 0L) {
                    traceAudio(ReadAloudTraceEvent.SPEECH_CACHE_HIT, snapshot, chapter, text.length, voice,
                        unit, cached.length())
                    createSpeakFile(name, cached.inputStream())
                    return@withOpeningFile true
                }
                if (!openingRequest() || !fetch()) {
                    traceAudio(ReadAloudTraceEvent.SPEECH_CACHE_MISS, snapshot, chapter, text.length, voice, unit)
                    return@withOpeningFile false
                }
                cacheOpeningIfEnabled(snapshot, file, cached, key)
                true
            }
            if (!prepared) return null
        } else {
            fetch()
        }
        currentCoroutineContext().ensureActive()
        traceAudio(ReadAloudTraceEvent.AUDIO_READY, snapshot, chapter, text.length, voice, unit, file.length())
        return file
    }

    /** Avoid charging for B1 again when B becomes the current automatic batch. IO only. */
    private suspend fun cacheOpeningIfEnabled(
        snapshot: HttpReadAloudCastPreparation,
        file: File,
        cached: File,
        key: TtsCacheStore.UnitKey,
    ) {
        if (!AppConfig.ttsCacheAutoPreload || cached.exists()) return
        val temp = File(cached.parentFile, "${cached.name}.opening.tmp")
        try {
            currentCoroutineContext().ensureActive()
            file.copyTo(temp, overwrite = true)
            currentCoroutineContext().ensureActive()
            if (key.engineKey == TtsCacheParams.engineKey(snapshot.request.book)) TtsCacheStore.commit(temp, cached)
        } catch (_: IOException) {
            // Failure of the optional copy must not invalidate an already playable file.
        } finally {
            temp.delete()
        }
    }

    private fun castMediaItem(queue: HttpReadAloudCastQueue, unit: TtsCastPlayUnit, file: File): MediaItem =
        MediaItem.Builder().setUri(Uri.fromFile(file)).setMediaId(queue.mediaId(unit.mediaId)).build()

    private suspend fun appendCastMediaItems(queue: HttpReadAloudCastQueue, skipOpening: Boolean) {
        queue.snapshot.plan.units.forEachIndexed { index, unit ->
            if (skipOpening && index == 0) return@forEachIndexed
            val file = checkNotNull(prepareCastFile(queue.snapshot, unit))
            val mediaItem = castMediaItem(queue, unit, file)
            appendToCurrentQueue(queue) { exoPlayer.addMediaItem(mediaItem) }
        }
    }

    private fun md5CastSpeakFileName(
        snapshot: HttpReadAloudCastPreparation,
        mediaId: String,
        voiceId: String,
        speakText: String,
    ): String = MD5Utils.md5Encode16(snapshot.request.chapter.title) + "_" +
        MD5Utils.md5Encode16(
            "${snapshot.engineKey}-|-${snapshot.speechRate}-|-$voiceId-|-$mediaId-|-$speakText",
        )

    private suspend fun appendCastMediaSources(
        queue: HttpReadAloudCastQueue,
        owner: Job,
        downloaderChannel: Channel<Downloader>,
    ) {
        val snapshot = queue.snapshot
        snapshot.plan.units.forEach { unit ->
            currentCoroutineContext().ensureActive()
            val voiceId = TtsCastPlaybackPlanner.voiceFor(unit, snapshot.config)
            val fileName = md5CastSpeakFileName(snapshot, unit.mediaId, voiceId, unit.speakText)
            val factory = createDataSourceFactory(queue, owner, unit.speakText, voiceId)
            downloaderChannel.send(createDownloader(factory, fileName))
            val mediaSource = createMediaSource(factory, fileName, queue.mediaId(unit.mediaId))
            appendToCurrentQueue(queue) { exoPlayer.addMediaSource(mediaSource) }
        }
    }

    private suspend fun preDownloadAudios(snapshot: HttpReadAloudCastPreparation) {
        if (!snapshot.plan.isEmpty) return
        val chapter = snapshot.request.nextChapter ?: return
        val paragraphs = chapter.getNeedReadAloud(0, snapshot.request.readAloudByPage, 0, 1)
            .splitToSequence("\n").filter { it.isNotEmpty() }.take(10).toList()
        paragraphs.forEach { content ->
            currentCoroutineContext().ensureActive()
            val fileName = md5SpeakFileName(snapshot, content, chapter)
            val speakText = content.replace(AppPattern.notReadAloudRegex, "")
            if (speakText.isEmpty()) {
                createSilentSound(fileName)
            } else if (!hasSpeakFile(fileName)) {
                try {
                    createSpeakFile(fileName, getSpeakStream(snapshot, speakText, chapter = chapter.chapter))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Optional next-chapter warmup must not interrupt the active chapter.
                }
            }
        }
    }

    private fun downloadAndPlayAudiosStream(queue: HttpReadAloudCastQueue) {
        val owner = Job(lifecycleScope.coroutineContext[Job])
        streamSessionJob = owner
        val snapshot = queue.snapshot
        val task = execute(start = CoroutineStart.LAZY) {
            downloadTaskActiveLock.withLock {
                currentCoroutineContext().ensureActive()
                val downloaderChannel = Channel<Downloader>()
                launch {
                    for (downloader in downloaderChannel) {
                        try {
                            runInterruptible(IO) { downloader.download(null) }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // Background warmup must not stop playback; the player retries its own load.
                            AppLog.put("AppTag.HttpReadAloudService: 音频预下载失败，播放时重新获取")
                        } finally {
                            downloader.cancel()
                        }
                    }
                }
                try {
                    if (!snapshot.plan.isEmpty) {
                        appendCastMediaSources(queue, owner, downloaderChannel)
                        return@withLock
                    }
                    snapshot.request.paragraphs.forEachIndexed { index, content ->
                        currentCoroutineContext().ensureActive()
                        if (index < queue.cursor.paragraphIndex) return@forEachIndexed
                        val offset = if (index == queue.cursor.paragraphIndex) queue.cursor.characterOffset else 0
                        val text = content.substring(offset.coerceIn(0, content.length))
                        val speakText = text.replace(AppPattern.notReadAloudRegex, "")
                        val fileName = md5SpeakFileName(snapshot, text)
                        val factory = createDataSourceFactory(queue, owner, speakText)
                        downloaderChannel.send(createDownloader(factory, fileName))
                        val source = createMediaSource(factory, fileName, queue.mediaId("paragraph:$index"))
                        appendToCurrentQueue(queue) { exoPlayer.addMediaSource(source) }
                    }
                    preDownloadAudiosStream(queue, owner, downloaderChannel)
                } finally {
                    downloaderChannel.close()
                }
            }
        }.onError {
            pauseAfterPlaybackError(queue, "stream queue preparation failed")
        }
        downloadTask = task
        task.start()
    }

    private suspend fun preDownloadAudiosStream(
        queue: HttpReadAloudCastQueue,
        owner: Job,
        downloaderChannel: Channel<Downloader>,
    ) {
        val snapshot = queue.snapshot
        if (!snapshot.plan.isEmpty) return
        val chapter = snapshot.request.nextChapter ?: return
        chapter.getNeedReadAloud(0, snapshot.request.readAloudByPage, 0, 1)
            .splitToSequence("\n").filter { it.isNotEmpty() }.take(10).forEach { content ->
                currentCoroutineContext().ensureActive()
                val fileName = md5SpeakFileName(snapshot, content, chapter)
                val speakText = content.replace(AppPattern.notReadAloudRegex, "")
                val factory = createDataSourceFactory(queue, owner, speakText, chapter = chapter.chapter)
                downloaderChannel.send(createDownloader(factory, fileName))
            }
    }

    /** Complete from IO; Media3 alone waits on its loading thread, never on Main. */
    private class StreamResult : FutureTask<InputStream>({
        throw IllegalStateException("朗读结果由合成协程提供")
    }) {
        fun complete(stream: InputStream) = set(stream)
        fun fail(error: Throwable) = setException(error)
    }

    private fun createDataSourceFactory(
        queue: HttpReadAloudCastQueue,
        owner: Job,
        speakText: String,
        speakVoice: String? = null,
        chapter: BookChapter = queue.snapshot.request.chapter.chapter,
    ): CacheDataSource.Factory {
        val snapshot = queue.snapshot
        val upstreamFactory = DataSource.Factory {
            val result = StreamResult()
            val streamRef = AtomicReference<InputStream?>()
            var requestJob: Job? = null
            val source = InputStreamDataSource {
                requestJob = CoroutineScope(lifecycleScope.coroutineContext + owner).launch(IO) {
                    var stream: InputStream? = null
                    try {
                        val ready = if (speakText.isEmpty()) resources.openRawResource(R.raw.silent_sound)
                            else getSpeakStream(snapshot, speakText, speakVoice, chapter)
                        stream = ready
                        ensureActive()
                        streamRef.set(ready)
                        result.complete(ready)
                        if (result.isCancelled) streamRef.getAndSet(null)?.close()
                    } catch (error: Throwable) {
                        stream?.runCatching { close() }
                        result.fail(error)
                        if (error is CancellationException) throw error
                    }
                }.also { task ->
                    // A cancelled parent may prevent the body from starting at all.
                    task.invokeOnCompletion { error -> if (error != null) result.fail(error) }
                }
                try {
                    result.get()
                } catch (error: InterruptedException) {
                    result.cancel(false)
                    requestJob?.cancel()
                    streamRef.getAndSet(null)?.runCatching { close() }
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("朗读合成已中断").apply { initCause(error) }
                } catch (error: ExecutionException) {
                    // Playback failures reach onPlayerError. A background warmup has no authority
                    // to pause or complete the active media item.
                    throw IOException("朗读合成失败")
                } catch (error: CancellationException) {
                    throw IOException("朗读合成已取消", error)
                }
            }
            object : DataSource by source {
                override fun open(dataSpec: DataSpec): Long = try {
                    source.open(dataSpec)
                } catch (error: Exception) {
                    close()
                    throw error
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
        return CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(cacheDataSinkFactory)
            .setEventListener(object : CacheDataSource.EventListener {
                override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
                    if (cachedBytesRead > 0L) traceAudio(ReadAloudTraceEvent.MEDIA_CACHE_HIT, snapshot,
                        chapter, speakText.length, speakVoice, bytes = cachedBytesRead)
                }

                override fun onCacheIgnored(reason: Int) = Unit
            })
    }

    private fun createDownloader(factory: CacheDataSource.Factory, fileName: String): Downloader {
        val request = DownloadRequest.Builder(fileName, fileName.toUri()).build()
        return DefaultDownloaderFactory(factory, okHttpClient.dispatcher.executorService).createDownloader(request)
    }

    private fun createMediaSource(
        factory: DataSource.Factory,
        fileName: String,
        mediaId: String,
    ): MediaSource = DefaultMediaSourceFactory(this)
        .setDataSourceFactory(factory).setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        .createMediaSource(MediaItem.Builder().setUri(fileName).setMediaId(mediaId).build())

    private suspend fun getSpeakStream(
        snapshot: HttpReadAloudCastPreparation,
        speakText: String,
        speakVoice: String? = null,
        chapter: BookChapter = snapshot.request.chapter.chapter,
        unit: TtsCastPlayUnit? = null,
        skipCache: Boolean = false,
    ): InputStream {
        currentCoroutineContext().ensureActive()
        val key = snapshot.frozenSynthesis().unitKey(chapter, speakText, speakVoice)
        val cached = TtsCacheStore.unitFile(snapshot.request.book, key)
        if (!skipCache && cached.isFile && cached.length() > 0L) {
            traceAudio(ReadAloudTraceEvent.SPEECH_CACHE_HIT, snapshot, chapter, speakText.length, speakVoice,
                unit, cached.length())
            return cached.inputStream()
        }
        traceAudio(if (skipCache) ReadAloudTraceEvent.SPEECH_CACHE_BYPASS else ReadAloudTraceEvent.SPEECH_CACHE_MISS,
            snapshot, chapter, speakText.length, speakVoice, unit)
        traceAudio(ReadAloudTraceEvent.SYNTHESIS_START, snapshot, chapter, speakText.length, speakVoice, unit)
        when (snapshot.engineKind) {
            TtsCacheParams.Kind.BUILTIN -> return getBuiltinEngineStream(snapshot, speakText, speakVoice)
            TtsCacheParams.Kind.SCRIPT -> return getImportedEngineStream(snapshot, speakText, speakVoice)
            else -> Unit
        }
        // 走到这里必然要用 httpTts（内置引擎已在上面返回）。非空断言比在调用方
        // 逐个判空更集中：这条路径的所有使用点都在本函数内。
        val resolvedHttpTts = snapshot.request.httpTts
            ?: throw NoStackTraceException("未配置 HTTP TTS，且内置引擎未启用")
        while (true) {
            try {
                val analyzeUrl = AnalyzeUrl(
                    resolvedHttpTts.url,
                    speakText = speakText,
                    speakSpeed = snapshot.speechRate,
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
                            throw NoStackTraceException("TTS 服务器返回了非音频内容")
                        } else if (ct?.isNotBlank() == true && !contentType.matches(ct.toRegex())) {
                            throw NoStackTraceException("TTS 服务器返回的音频格式不匹配")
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
                        AppLog.put("AppTag.HttpReadAloudService: TTS 脚本执行失败")
                        throw e
                    }

                    is SocketTimeoutException, is ConnectException -> {
                        downloadErrorNo++
                        if (downloadErrorNo > 5) {
                            AppLog.put("AppTag.HttpReadAloudService: TTS 超时或连接错误超过5次")
                            throw e
                        }
                    }

                    else -> {
                        downloadErrorNo++
                        AppLog.put("AppTag.HttpReadAloudService: TTS 音频下载错误")
                        throw e
                    }
                }
            }
        }
    }

    private suspend fun getBuiltinEngineStream(
        snapshot: HttpReadAloudCastPreparation,
        speakText: String,
        speakVoice: String?,
    ): InputStream {
        val engine = snapshot.engine ?: throw NoStackTraceException("内置 TTS 引擎未就绪")
        if (engine.script.isBlank()) throw NoStackTraceException("内置 TTS 引擎脚本为空，无法合成")
        return synthesizeWithScriptEngine(engine, speakText, snapshot.frozenSynthesis().voice(speakVoice),
            TtsCacheParams.builtinSynthesisParams(snapshot.speechRate))
    }

    private suspend fun getImportedEngineStream(
        snapshot: HttpReadAloudCastPreparation,
        speakText: String,
        speakVoice: String?,
    ): InputStream {
        val engine = snapshot.engine ?: throw NoStackTraceException("未找到该书的脚本引擎")
        if (engine.script.isBlank()) throw NoStackTraceException("脚本引擎内容为空，无法合成")
        return synthesizeWithScriptEngine(engine, speakText, snapshot.frozenSynthesis().voice(speakVoice),
            TtsCacheParams.scriptSynthesisParams(snapshot.speechRate))
    }

    /** 脚本引擎合成的公共实现（内置 / 导入共用），只负责重试与错误上报。 */
    private suspend fun synthesizeWithScriptEngine(
        engine: TtsEngineSetting,
        speakText: String,
        voice: TtsVoice?,
        params: TtsSynthesisParams,
    ): InputStream {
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
                AppLog.put("AppTag.HttpReadAloudService: 脚本 TTS 合成失败，第 ${attempt + 1} 次")
                if (attempt < BUILTIN_ENGINE_RETRY) {
                    delay(400L * (attempt + 1))
                }
            }
        }
        throw lastError ?: NoStackTraceException("内置 TTS 合成失败")
    }

    private fun md5SpeakFileName(
        snapshot: HttpReadAloudCastPreparation,
        content: String,
        chapter: TextChapter = snapshot.request.chapter,
    ): String = MD5Utils.md5Encode16(chapter.title) + "_" +
        MD5Utils.md5Encode16("${snapshot.engineKey}-|-${snapshot.speechRate}-|-$content")

    private fun createSilentSound(fileName: String) {
        val file = createSpeakFile(fileName)
        file.writeBytes(resources.openRawResource(R.raw.silent_sound).use { it.readBytes() })
    }

    private fun hasSpeakFile(name: String): Boolean {
        val file = getSpeakFileAsMd5(name)
        if (!file.isFile || file.length() <= 0L) return false
        if (isSilentSound(file)) {
            file.delete()
            return false
        }
        return true
    }

    private fun isSilentSound(file: File): Boolean = file.length() == 2160L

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
            if (temporary.length() == 0L) throw IOException("朗读音频为空")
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
            if ((!it.name.startsWith(titleMd5)
                        && System.currentTimeMillis() - it.lastModified() > 600000)
                || isSilentSound(it)
            ) {
                FileUtils.delete(it.absolutePath)
            }
        }
    }

    /** Main-only: retain the unfinished raw cursor and invalidate every producer before retry. */
    private fun pauseAfterPlaybackError(queue: HttpReadAloudCastQueue, reason: String, first: Boolean = false) {
        if (!isCurrentQueue(queue)) return
        traceReadAloud(
            ReadAloudTraceEvent.PLAYBACK_FAILED,
            chapterIndex = queue.snapshot.request.chapter.chapter.index,
            paragraphIndex = nowSpeak,
            characterOffset = paragraphStartPos,
        )
        pageChanged = true
        pauseReadAloud()
        playStop()
        AppLog.put("AppTag.HttpReadAloudService: $reason")
        if (first) {
            showOpeningNotice(R.string.tts_opening_retry)
            toastOnUi(R.string.tts_opening_retry)
        } else {
            toastOnUi(R.string.tts_playback_failed)
        }
    }

    override fun pauseReadAloud(abandonFocus: Boolean) {
        super.pauseReadAloud(abandonFocus)
        playIndexJob?.cancel()
        exoPlayer.pause()
    }

    override fun resumeReadAloud() {
        super.resumeReadAloud()
        if ((opening != null || openingMediaId != null) && !requestFocus()) return
        if (chapterAlreadyFinished) {
            castQueue?.let { driveOpening(it) }
            return
        }
        if (pageChanged) {
            play()
        } else if (castBoundaryTask?.isCompleted != false) {
            exoPlayer.play()
            upPlayPos()
            castQueue?.let { driveOpening(it) }
        }
    }

    /** The ticker belongs to one media item, never a mutable next-chapter snapshot. */
    private fun upPlayPos() {
        playIndexJob?.cancel()
        if (!exoPlayer.isPlaying) return
        val queue = castQueue ?: return
        if (!isCurrentQueue(queue)) return
        val mediaId = exoPlayer.currentMediaItem?.mediaId ?: return
        val unit = queue.unit(mediaId)
        val index = queue.paragraph(mediaId) ?: return
        val chapter = queue.snapshot.request.chapter
        val paragraphBase = chapter.getParagraphs(queue.snapshot.request.readAloudByPage)
            .getOrNull(index)?.chapterPosition ?: return
        val offset = maxOf(paragraphStartPos, queue.cursorFor(mediaId)?.characterOffset ?: 0)
        val end = unit?.let { it.charStartInParagraph + it.textLength }
            ?: queue.snapshot.paragraphLengths.getOrNull(index) ?: return
        val length = (end - offset).coerceAtLeast(0)
        playIndexJob = lifecycleScope.launch {
            while (exoPlayer.isPlaying && isCurrentQueue(queue) && exoPlayer.currentMediaItem?.mediaId == mediaId) {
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
        if (isPlaying) {
            val queue = castQueue
            if (queue != null && isCurrentQueue(queue)) {
                val mediaId = exoPlayer.currentMediaItem?.mediaId
                if (queue.originalId(mediaId) == null || !exoPlayer.isPlaying || chapterAlreadyFinished) return
                exoPlayer.currentMediaItem?.localConfiguration?.uri?.lastPathSegment?.let(rejectedFile::started)
                showOpeningNotice(null)
                traceReadAloud(
                    ReadAloudTraceEvent.PLAYER_STARTED,
                    chapterIndex = queue.snapshot.request.chapter.chapter.index,
                    paragraphIndex = queue.paragraph(mediaId),
                    characterOffset = queue.cursorFor(mediaId)?.characterOffset,
                )
            }
            upPlayPos()
        } else playIndexJob?.cancel()
    }

    private fun upNumberOnly(target: Int, chapter: TextChapter) {
        while (pageIndex + 1 < chapter.pageSize && target > chapter.getReadLength(pageIndex + 1)) {
            pageIndex++
            ReadBook.moveToNextPage()
        }
        upTtsProgress(target)
    }

    override fun upSpeechRate(reset: Boolean) {
        if (chapterAlreadyFinished) {
            castQueue?.let { replaceOpening(it) }
            return
        }
        val wasPaused = pause
        playStop()
        pageChanged = true
        if (!wasPaused) play()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        super.onPlaybackStateChanged(playbackState)
        val queue = castQueue ?: return
        if (!isCurrentQueue(queue) || exoPlayer.playbackState != playbackState) return
        when (playbackState) {
            Player.STATE_READY -> {
                if (chapterAlreadyFinished || queue.originalId(exoPlayer.currentMediaItem?.mediaId) == null) return
                traceReadAloud(
                    ReadAloudTraceEvent.PLAYER_READY,
                    chapterIndex = queue.snapshot.request.chapter.chapter.index,
                    paragraphIndex = queue.paragraph(exoPlayer.currentMediaItem?.mediaId),
                )
                if (pause || castBoundaryTask?.isCompleted == false) return
                exoPlayer.play()
                upPlayPos()
            }
            Player.STATE_ENDED -> {
                val mediaId = exoPlayer.currentMediaItem?.mediaId ?: lastActiveMediaId ?: return
                if (queue.originalId(mediaId) == null) return
                val nextCursor = cursorAfterMediaItem(queue, mediaId)
                completeMediaItem(queue, mediaId)
                // Completion may call playStop/nextChapter; never stop or restart its new queue.
                if (!castState.acceptsQueue(queue.token.session, queue.generation) || !isCurrentQueue(queue)) return
                // A settled chapter keeps its player and retry slot until B is actually claimable.
                if (nextCursor == null) return
                // A growing download queue may temporarily end before its next item is added.
                // Retain the producer; a new timeline prepares it again. Pending AI may replace it.
                applyPendingCastAtBoundary(queue, nextCursor)
            }
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        val queue = castQueue ?: return
        if (!isCurrentQueue(queue)) return
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && !timeline.isEmpty &&
            exoPlayer.playbackState == Player.STATE_IDLE
        ) {
            exoPlayer.prepare()
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val queue = castQueue ?: return
        if (!isCurrentQueue(queue) || chapterAlreadyFinished || queue.originalId(mediaItem?.mediaId) == null) return
        val previousId = lastActiveMediaId
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            completeMediaItem(queue, previousId)
        }
        // Final-item completion may synchronously change chapter or stop at a chapter timer.
        if (!castState.acceptsQueue(queue.token.session, queue.generation) || !isCurrentQueue(queue)) return
        val paragraphIndex = queue.paragraph(mediaItem?.mediaId) ?: return
        if (paragraphIndex !in queue.snapshot.request.paragraphs.indices) return
        val nextCursor = queue.cursorFor(mediaItem?.mediaId) ?: return
        traceReadAloud(
            ReadAloudTraceEvent.MEDIA_TRANSITION,
            chapterIndex = queue.snapshot.request.chapter.chapter.index,
            paragraphIndex = paragraphIndex,
            characterOffset = nextCursor.characterOffset,
            textLength = queue.unit(mediaItem?.mediaId)?.textLength,
        )
        val continuingItem = mediaItem?.mediaId == previousId
        if (!continuingItem) paragraphStartPos = nextCursor.characterOffset
        nowSpeak = paragraphIndex
        readAloudNumber = queue.snapshot.request.chapter.getParagraphs(queue.snapshot.request.readAloudByPage)
            .getOrNull(paragraphIndex)?.chapterPosition ?: readAloudNumber
        lastActiveMediaId = mediaItem?.mediaId
        upTtsProgress(readAloudNumber + paragraphStartPos + 1)
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
            applyPendingCastAtBoundary(queue, nextCursor)
        ) return
        mediaItem?.mediaId?.let { armOpening(queue, it) }
        upPlayPos()
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        val queue = castQueue ?: return
        if (!isCurrentQueue(queue) || chapterAlreadyFinished ||
            queue.originalId(exoPlayer.currentMediaItem?.mediaId) == null
        ) return
        AppLog.put("AppTag.HttpReadAloudService: 朗读错误，代码=${error.errorCode}")
        val current = exoPlayer.currentMediaItem
        val first = openingMediaId != null && openingMediaId == current?.mediaId
        if (!queue.snapshot.streamAudio && queue.unit(current?.mediaId) != null) {
            current?.localConfiguration?.uri?.lastPathSegment?.let(rejectedFile::reject)
        } else {
            deleteCurrentSpeakFile()
        }
        pauseAfterPlaybackError(queue, "player error code:${error.errorCode}", first)
    }

    private fun deleteCurrentSpeakFile() {
        val queue = castQueue ?: return
        if (queue.snapshot.streamAudio) return
        val path = exoPlayer.currentMediaItem?.localConfiguration?.uri?.path ?: return
        File(path).delete()
    }

    override fun aloudServicePendingIntent(actionStr: String): PendingIntent? =
        servicePendingIntent<HttpReadAloudService>(actionStr)

    class CustomLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(0) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long = C.TIME_UNSET
    }
}

/**
 * 仅适配本书声音，不修改角色归因/段落坐标。选择键来自已冻结的实际引擎，不能重读新路由。
 * 声音和缓存维度写回准备结果后，现有流式/文件/角色播放都消费同一个默认声音。
 */
internal fun HttpReadAloudCastPreparation.withBookVoice(selectionKey: String = when (engineKind) {
    TtsCacheParams.Kind.BUILTIN -> "builtin"
    TtsCacheParams.Kind.SCRIPT -> engine?.id?.let(TtsCacheParams::scriptSelection).orEmpty()
    else -> ""
}): HttpReadAloudCastPreparation {
    val resolved = TtsCacheParams.resolveBookVoice(config, selectionKey, voices, defaultVoice)
    val voiceEnabled = cacheVoiceEnabled || config.singleVoiceId(selectionKey).isNotBlank()
    // 脚本与目录已经捕获；不能让准备期间更新的全局版本进入旧请求的缓存 key。
    val capturedCacheKey = when (engineKind) {
        TtsCacheParams.Kind.BUILTIN -> TtsCacheParams.builtinEngineKey()
        TtsCacheParams.Kind.SCRIPT -> engine?.let {
            "${TtsCacheParams.scriptSelection(it.id)}:${it.version?.ifBlank { "0" } ?: "0"}"
        } ?: cacheEngineKey
        else -> cacheEngineKey
    }
    if (resolved == defaultVoice && voiceEnabled == cacheVoiceEnabled && capturedCacheKey == cacheEngineKey) return this
    return copy(
        defaultVoice = resolved,
        cacheVoiceEnabled = voiceEnabled,
        cacheEngineKey = capturedCacheKey,
        engineKey = MD5Utils.md5Encode("$engineKey|book-voice:${resolved?.id.orEmpty()}|$capturedCacheKey"),
    )
}

/** 无 pref/目录重读；两条消费链共享冻结的请求音色与缓存 key 计算。 */
internal fun HttpReadAloudCastPreparation.frozenSynthesis() = TtsSynthesisSnapshot(
    cacheEngineKey, engineKind, engine, voices, defaultVoice, speechRate, cacheSpeedKey, cacheVoiceEnabled,
)
