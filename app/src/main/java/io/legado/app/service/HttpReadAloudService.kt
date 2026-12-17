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
import io.legado.app.help.ai.TtsCastAttributionStore
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastPlaybackPlanner
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.exoplayer.InputStreamDataSource
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsCacheStore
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

    override fun onCreate() {
        super.onCreate()
        exoPlayer.addListener(this)
        observeSharedPreferences { _, key ->
            // A roster merge writes the same pref as a manual edit. Resolve its revision on IO
            // before deciding whether the separately owned analysis has become obsolete.
            val bookUrl = currentSessionBook?.bookUrl
            val castKey = bookUrl?.let { PreferKey.ttsCastPrefix + it.hashCode() }
            val attributionChanged = castQueue?.snapshot?.identity?.let { identity ->
                TtsCastAttributionStore.isRecordKey(key, identity)
            } == true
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
        val task = execute(start = CoroutineStart.LAZY) {
            HttpReadAloudCastPreparation.loadCastSnapshot(request, cursor).withBookVoice()
        }.onSuccess { snapshot ->
            if (!castState.accepts(token) || !isCurrentRequest(request)) return@onSuccess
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
            val analyzing = castAnalysisSnapshot
            if (analyzing != null && !analyzing.isAnalysisCompatible(snapshot)) cancelCastAnalysis()
            startCastAnalysis(token, snapshot)
        }.onError {
            if (castState.accepts(token) && isCurrentRequest(request)) {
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
        castAnalysisTask?.cancel()
        castAnalysisTask = null
        castAnalysisSnapshot = null
    }

    /** One model attempt per input/revision in a session; no automatic retry after partial failure. */
    private fun startCastAnalysis(
        token: HttpReadAloudCastState.Token,
        snapshot: HttpReadAloudCastPreparation,
    ) {
        if (!snapshot.analysisReady || !castState.accepts(token)) return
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
    ) {
        if (!castState.accepts(token) || !isCurrentRequest(snapshot.request)) return
        // Invalidate old producer/callback identities before stop/clear can dispatch player events.
        val queue = HttpReadAloudCastQueue(token, castState.newQueue(), snapshot, cursor)
        castQueue = queue
        downloadTask?.cancel()
        streamSessionJob?.cancel()
        streamSessionJob = null
        playIndexJob?.cancel()
        lastActiveMediaId = null
        lastCompletedMediaId = null
        pendingCastSnapshot = null
        pendingCastToken = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.setPlaybackSpeed(snapshot.playbackSpeed)
        nowSpeak = cursor.paragraphIndex
        paragraphStartPos = cursor.characterOffset
        readAloudNumber = snapshot.request.chapter.getParagraphs(snapshot.request.readAloudByPage)
            .getOrNull(nowSpeak)?.chapterPosition ?: readAloudNumber
        if (snapshot.streamAudio) downloadAndPlayAudiosStream(queue) else downloadAndPlayAudios(queue)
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
        lastCompletedMediaId = mediaId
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
        } else {
            // Includes the chapter-timer/stopSelf case where Base does not change chapter at all.
            playStop()
            nextChapter()
        }
    }

    /** Explicit mode changes retain the existing restart-from-current-paragraph interaction. */
    override fun onTtsCastModeChanged(enabled: Boolean) {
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

    private fun downloadAndPlayAudios(queue: HttpReadAloudCastQueue) {
        val snapshot = queue.snapshot
        val task = execute(start = CoroutineStart.LAZY) {
            downloadTaskActiveLock.withLock {
                currentCoroutineContext().ensureActive()
                if (!snapshot.plan.isEmpty) {
                    appendCastMediaItems(queue)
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
                    }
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

    /** The planner has already clipped raw coordinates and applied the speech filter exactly once. */
    private suspend fun appendCastMediaItems(queue: HttpReadAloudCastQueue) {
        val snapshot = queue.snapshot
        snapshot.plan.units.forEach { unit ->
            currentCoroutineContext().ensureActive()
            val speakText = unit.speakText
            val voiceId = TtsCastPlaybackPlanner.voiceFor(unit, snapshot.config)
            val fileName = md5CastSpeakFileName(snapshot, unit.mediaId, voiceId, speakText)
            if (speakText.isEmpty()) {
                createSilentSound(fileName)
            } else if (!hasSpeakFile(fileName)) {
                createSpeakFile(fileName, getSpeakStream(snapshot, speakText, voiceId))
            }
            val mediaItem = MediaItem.Builder().setUri(Uri.fromFile(getSpeakFileAsMd5(fileName)))
                .setMediaId(queue.mediaId(unit.mediaId)).build()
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
    ): InputStream {
        currentCoroutineContext().ensureActive()
        val key = snapshot.frozenSynthesis().unitKey(chapter, speakText, speakVoice)
        val cached = TtsCacheStore.unitFile(snapshot.request.book, key)
        if (cached.isFile && cached.length() > 0L) return cached.inputStream()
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
    private fun pauseAfterPlaybackError(queue: HttpReadAloudCastQueue, reason: String) {
        if (!isCurrentQueue(queue)) return
        pageChanged = true
        pauseReadAloud()
        playStop()
        AppLog.put("AppTag.HttpReadAloudService: $reason")
        toastOnUi(R.string.tts_playback_failed)
    }

    override fun pauseReadAloud(abandonFocus: Boolean) {
        super.pauseReadAloud(abandonFocus)
        playIndexJob?.cancel()
        exoPlayer.pause()
    }

    override fun resumeReadAloud() {
        super.resumeReadAloud()
        if (pageChanged) {
            play()
        } else if (castBoundaryTask?.isCompleted != false) {
            exoPlayer.play()
            upPlayPos()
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
        if (isPlaying) upPlayPos() else playIndexJob?.cancel()
    }

    private fun upNumberOnly(target: Int, chapter: TextChapter) {
        while (pageIndex + 1 < chapter.pageSize && target > chapter.getReadLength(pageIndex + 1)) {
            pageIndex++
            ReadBook.moveToNextPage()
        }
        upTtsProgress(target)
    }

    override fun upSpeechRate(reset: Boolean) {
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
                if (nextCursor == null) {
                    playStop()
                    return
                }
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
        if (!isCurrentQueue(queue) || queue.originalId(mediaItem?.mediaId) == null) return
        val previousId = lastActiveMediaId
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            completeMediaItem(queue, previousId)
        }
        // Final-item completion may synchronously change chapter or stop at a chapter timer.
        if (!castState.acceptsQueue(queue.token.session, queue.generation) || !isCurrentQueue(queue)) return
        val paragraphIndex = queue.paragraph(mediaItem?.mediaId) ?: return
        if (paragraphIndex !in queue.snapshot.request.paragraphs.indices) return
        val nextCursor = queue.cursorFor(mediaItem?.mediaId) ?: return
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
        upPlayPos()
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        val queue = castQueue ?: return
        if (!isCurrentQueue(queue) || queue.originalId(exoPlayer.currentMediaItem?.mediaId) == null) return
        AppLog.put("AppTag.HttpReadAloudService: 朗读错误，代码=${error.errorCode}")
        deleteCurrentSpeakFile()
        pauseAfterPlaybackError(queue, "player error code:${error.errorCode}")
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
