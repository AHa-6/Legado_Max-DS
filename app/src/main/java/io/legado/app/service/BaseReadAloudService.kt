@file:Suppress("DEPRECATION")

package io.legado.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.annotation.CallSuper
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.MediaHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.tts.TtsCacheManager
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.receiver.MediaButtonReceiver
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.utils.LogUtils
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.broadcastPendingIntent
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeSharedPreferences
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import splitties.init.appCtx
import splitties.systemservices.audioManager
import splitties.systemservices.notificationManager
import splitties.systemservices.powerManager
import splitties.systemservices.telephonyManager
import splitties.systemservices.wifiManager

/**
 * 朗读服务
 */
abstract class BaseReadAloudService : BaseService(),
    AudioManager.OnAudioFocusChangeListener {

    companion object {
        @JvmStatic
        var isRun = false
            private set

        @JvmStatic
        var pause = true
            private set

        @JvmStatic
        var timeMinute: Int = 0
            private set

        @JvmStatic
        var chapterCount: Int = 0
            private set

        /**
         * 供子类同步暂停标记。
         *
         * `pause` 的 setter 是 private（只允许基类内部改），
         * 但 http 听书在「续读后再次暂停」时需要把它置回 true，
         * 因此开放一个语义明确的方法，而不是放宽 setter 可见性。
         */
        @JvmStatic
        fun setPaused(paused: Boolean) {
            pause = paused
        }

        @Volatile
        @JvmStatic
        var lastTtsProgress: Int = 0
            private set

        @Volatile
        @JvmStatic
        var lastTtsChapterIndex: Int = -1
            private set

        //多线程变量可见性，Kotlin1.9+支持
        @Volatile
        @JvmStatic
        var activeChapterIndex: Int = -1
            private set

        @Volatile
        @JvmStatic
        var activeChapterSize: Int = 0
            private set

        @Volatile
        @JvmStatic
        var activeBookUrl: String? = null
            private set

        @Volatile
        @JvmStatic
        var activeBookName: String? = null
            private set

        @Volatile
        @JvmStatic
        var activeBookAuthor: String? = null
            private set

        @Volatile
        @JvmStatic
        var activeBookCover: String? = null
            private set

        @Volatile
        @JvmStatic
        var activeChapterTitle: String? = null
            private set

        @Volatile
        @JvmStatic
        var activePreviewText: String? = null
            private set
        @Volatile
        @JvmStatic
        var pendingChapterSwitchIndex: Int? = null
            private set

        /**
         * 引擎当前朗读进度快照。只有引擎自己能发布（[publishReadAloudProgress]），
         * 面板/沉浸页只读。null 表示尚未产生有效进度（未开始朗读或刚切引擎）。
         */
        @Volatile
        @JvmStatic
        var readAloudProgress: ReadAloudProgress? = null
            private set

        private var lastProgressDispatchTime = 0L

        /** 保存每次真实光标；段落变化立即广播，段内连续值最多每 200ms 广播一次。 */
        fun publishReadAloudProgress(progress: ReadAloudProgress, force: Boolean = false) {
            val previous = readAloudProgress
            readAloudProgress = progress
            val now = SystemClock.elapsedRealtime()
            if (force || previous == null || previous.chapterIndex != progress.chapterIndex ||
                previous.kind != progress.kind || previous.total != progress.total ||
                (progress.kind == ReadAloudProgress.Kind.PARAGRAPH &&
                    previous.position != progress.position) ||
                (previous != progress && now - lastProgressDispatchTime >= 200L)
            ) {
                lastProgressDispatchTime = now
                postEvent(EventBus.READ_ALOUD_PROGRESS, progress)
            }
        }


        fun isPlay(): Boolean {
            return isRun && !pause
        }

        fun isActiveBook(bookUrl: String?): Boolean {
            return isRun && !bookUrl.isNullOrEmpty() && activeBookUrl == bookUrl
        }

        fun markPendingChapterSwitch(chapterIndex: Int) {
            if (isRun) {
                pendingChapterSwitchIndex = chapterIndex
            }
        }

        fun hasPendingChapterSwitch(): Boolean {
            return pendingChapterSwitchIndex != null
        }

        fun shouldIgnoreProgressSync(currentChapterIndex: Int, ttsChapterIndex: Int): Boolean {
            val pendingIndex = pendingChapterSwitchIndex ?: return false
            return when {
                ttsChapterIndex == pendingIndex -> {
                    pendingChapterSwitchIndex = null
                    false
                }

                currentChapterIndex == pendingIndex -> true

                else -> {
                    pendingChapterSwitchIndex = null
                    false
                }
            }
        }

        private const val TAG = "BaseReadAloudService"

    }

    private fun captureSessionFromForeground(
        book: Book,
        source: BookSource?,
        chapter: TextChapter,
        chapterSize: Int
    ) {
        sessionBook = book.copy()
        sessionBookSource = source
        sessionChapterSize = chapterSize
        activeBookUrl = book.bookUrl
        activeBookName = book.name
        activeBookAuthor = book.author
        activeBookCover = BookCover.getDisplayCover(book)
        activeChapterTitle = chapter.title
        activeChapterIndex = chapter.chapter.index
        activeChapterSize = chapterSize
        activePreviewText = null
    }

    private fun persistSessionProgress() {
        val book = sessionBook ?: return
        book.durChapterTime = System.currentTimeMillis()
        activeChapterTitle?.let { book.durChapterTitle = it }
        val snapshot = book.copy()
        // 使用 Room 自己的串行执行器，既不阻塞主线程，也不会在 service 销毁时丢掉最终进度。
        appDb.transactionExecutor.execute {
            kotlin.runCatching {
                appDb.runInTransaction {
                    // 引擎/角色等设置可能已由配置页更新，只合回本会话的阅读进度。
                    appDb.bookDao.getBook(snapshot.bookUrl)?.let { latest ->
                        latest.durChapterIndex = snapshot.durChapterIndex
                        latest.durChapterPos = snapshot.durChapterPos
                        latest.durChapterTime = snapshot.durChapterTime
                        latest.durChapterTitle = snapshot.durChapterTitle
                        latest.update()
                    }
                }
            }.onFailure {
                AppLog.put("保存朗读进度失败\n${it.localizedMessage}", it)
            }
        }
    }

    private fun loadActiveCover() {
        execute {
            ImageLoader.loadBitmap(this@BaseReadAloudService, activeBookCover).submit().get()
        }.onSuccess {
            if (it.width > 16 && it.height > 16) {
                cover = it
                upReadAloudNotification()
            }
        }
    }

    private fun updateActivePreviewText() {
        activePreviewText = contentList.getOrNull(nowSpeak)
            ?.replace("\n", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: activeChapterTitle
    }

    private fun nextChapterUrl(book: Book, chapter: BookChapter): String? {
        return appDb.bookChapterDao.getChapter(book.bookUrl, chapter.index + 1)?.url
    }

    private fun getCachedNextSessionTextChapter(chapterIndex: Int): TextChapter? {
        return if (cachedNextTextChapterIndex == chapterIndex) {
            cachedNextTextChapter
        } else {
            null
        }
    }

    private fun cacheNextSessionTextChapter(chapterIndex: Int, textChapter: TextChapter?) {
        cachedNextTextChapterIndex = if (textChapter != null) chapterIndex else null
        cachedNextTextChapter = textChapter
    }

    private fun clearCachedNextSessionTextChapter() {
        cachedNextTextChapterIndex = null
        cachedNextTextChapter = null
    }

    private fun getForegroundCachedTextChapter(chapterIndex: Int): TextChapter? {
        val foreground = ReadBook.book ?: return null
        if (!isActiveBook(foreground.bookUrl) || foreground.origin != sessionBook?.origin) return null
        val candidates = listOf(
            ReadBook.curTextChapter,
            ReadBook.nextTextChapter,
            ReadBook.prevTextChapter
        )
        return candidates.firstOrNull {
            it?.chapter?.index == chapterIndex && it.chapter.bookUrl == foreground.bookUrl && it.isCompleted
        }
    }

    protected fun getPreparedNextTextChapter(): TextChapter? {
        val nextChapterIndex = (textChapter?.chapter?.index ?: return null) + 1
        return getForegroundCachedTextChapter(nextChapterIndex)
            ?: getCachedNextSessionTextChapter(nextChapterIndex)
    }

    private suspend fun buildSessionTextChapter(
        chapterIndex: Int,
        book: Book,
        source: BookSource?,
        chapterSize: Int
    ): TextChapter? {
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex) ?: return null
        val rawContent = if (book.isLocal) {
            LocalBook.getContent(book, chapter)
        } else {
            BookHelp.getContent(book, chapter) ?: run {
                val bookSource = source ?: return null
                WebBook.getContentAwait(bookSource, book, chapter, nextChapterUrl(book, chapter), true)
            }
        } ?: return null
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val displayTitle = chapter.getDisplayTitle(
            contentProcessor.getTitleReplaceRules(),
            book.getUseReplaceRule(),
            replaceBook = book.toReplaceBook()
        )
        val contents = contentProcessor.getContent(book, chapter, rawContent, includeTitle = false)
        currentCoroutineContext().ensureActive()
        val textChapter = ChapterProvider.getTextChapterAsync(
            kotlinx.coroutines.CoroutineScope(currentCoroutineContext()),
            book,
            chapter,
            displayTitle,
            contents,
            chapterSize
        )
        for (page in textChapter.layoutChannel) {
            currentCoroutineContext().ensureActive()
        }
        return textChapter
    }

    private suspend fun loadSessionTextChapter(chapterIndex: Int): TextChapter? {
        getCachedNextSessionTextChapter(chapterIndex)?.let { return it }
        getForegroundCachedTextChapter(chapterIndex)?.let { return it }
        val book = sessionBook ?: return null
        val source = sessionBookSource
        val chapterSize = sessionChapterSize
        return buildSessionTextChapter(chapterIndex, book, source, chapterSize)
    }

    protected open fun onNextTextChapterLoaded(ready: Boolean) = Unit

    /** Join a late preload; only retry when it has already failed. */
    protected fun requestNextTextChapter() {
        if (preloadNextTextChapterJob?.isActive == true) return
        preloadNextSessionTextChapter(textChapter?.chapter?.index ?: return)
    }

    private fun preloadNextSessionTextChapter(currentChapterIndex: Int) {
        preloadNextTextChapterJob?.cancel()
        preloadNextTextChapterJob = null
        val nextChapterIndex = currentChapterIndex + 1
        if (nextChapterIndex !in 0 until sessionChapterSize) {
            clearCachedNextSessionTextChapter()
            return
        }
        getForegroundCachedTextChapter(nextChapterIndex)?.let { cachedChapter ->
            cacheNextSessionTextChapter(nextChapterIndex, cachedChapter)
            traceReadAloud(ReadAloudTraceEvent.NEXT_CHAPTER_PREPARE_READY, chapterIndex = nextChapterIndex)
            return
        }
        if (cachedNextTextChapterIndex == nextChapterIndex && cachedNextTextChapter?.isCompleted == true) {
            traceReadAloud(ReadAloudTraceEvent.NEXT_CHAPTER_PREPARE_READY, chapterIndex = nextChapterIndex)
            return
        }
        val book = sessionBook ?: return
        val source = sessionBookSource
        val chapterSize = sessionChapterSize
        clearCachedNextSessionTextChapter()
        traceReadAloud(ReadAloudTraceEvent.NEXT_CHAPTER_PREPARE_START, chapterIndex = nextChapterIndex)
        fun complete(next: TextChapter?) {
            if (sessionBook !== book || textChapter?.chapter?.index != currentChapterIndex) return
            preloadNextTextChapterJob = null
            val ready = next?.isCompleted == true && next.chapter.index == nextChapterIndex &&
                next.chapter.bookUrl == book.bookUrl
            if (ready) cacheNextSessionTextChapter(nextChapterIndex, next)
            traceReadAloud(
                if (ready) ReadAloudTraceEvent.NEXT_CHAPTER_PREPARE_READY
                else ReadAloudTraceEvent.NEXT_CHAPTER_PREPARE_FAILED,
                chapterIndex = nextChapterIndex,
            )
            onNextTextChapterLoaded(ready)
        }
        preloadNextTextChapterJob = execute(start = CoroutineStart.LAZY) {
            buildSessionTextChapter(nextChapterIndex, book, source, chapterSize)
        }.onSuccess { complete(it) }.onError { complete(null) }
        preloadNextTextChapterJob?.start()
    }

    private fun updateSessionProgress(progress: Int) {
        val chapterIndex = textChapter?.chapter?.index ?: sessionBook?.durChapterIndex ?: -1
        sessionBook?.let { book ->
            book.durChapterIndex = chapterIndex
            book.durChapterPos = progress
            book.durChapterTime = System.currentTimeMillis()
            activeChapterTitle = textChapter?.title ?: activeChapterTitle ?: book.durChapterTitle
            activeChapterTitle?.let { book.durChapterTitle = it }
            activeChapterIndex = chapterIndex
            activeChapterSize = sessionChapterSize
            lastTtsChapterIndex = chapterIndex
        } ?: run {
            activeChapterIndex = -1
            activeChapterSize = 0
            lastTtsChapterIndex = -1
        }
        updateActivePreviewText()
        lastTtsProgress = progress
        val now = System.currentTimeMillis()
        val shouldDispatch = chapterIndex != lastDispatchTtsChapterIndex ||
            now - lastDispatchTtsProgressTime >= 50L ||
            kotlin.math.abs(progress - lastDispatchTtsProgress) >= 6
        if (shouldDispatch) {
            lastDispatchTtsChapterIndex = chapterIndex
            lastDispatchTtsProgress = progress
            lastDispatchTtsProgressTime = now
            postEvent(EventBus.TTS_PROGRESS, progress)
        }
    }

    private fun prepareReadAloud(play: Boolean, pageIndex: Int, startPos: Int) {
        this.pageIndex = pageIndex
        val textChapter = textChapter ?: return
        if (!textChapter.isCompleted) {
            return
        }
        if (textChapter.chapter.index == pendingChapterSwitchIndex) {
            pendingChapterSwitchIndex = null
        }
        activeChapterIndex = textChapter.chapter.index
        activeChapterSize = sessionChapterSize
        activeChapterTitle = textChapter.title
        readAloudNumber = textChapter.getReadLength(pageIndex) + startPos
        readAloudByPage = getPrefBoolean(PreferKey.readAloudByPage)
        contentList = readAloudParagraphs(textChapter, readAloudByPage)
        var pos = startPos
        val page = textChapter.getPage(pageIndex) ?: return
        if (pos > 0) {
            for (paragraph in page.paragraphs) {
                val tmp = pos - paragraph.length - 1
                if (tmp < 0) break
                pos = tmp
            }
        }
        nowSpeak = textChapter.getParagraphNum(readAloudNumber + 1, readAloudByPage) - 1
        val paragraphs = textChapter.getParagraphs(readAloudByPage)
        if (nowSpeak !in contentList.indices || nowSpeak !in paragraphs.indices) {
            stopReadAloudOnInvalidPosition("朗读起点与章节段落映射不一致")
            return
        }
        if (!readAloudByPage && startPos == 0 && !toLast) {
            pos = page.chapterPosition - paragraphs[nowSpeak].chapterPosition
        }
        if (toLast) {
            toLast = false
            nowSpeak = contentList.lastIndex
            val paragraph = paragraphs.getOrNull(nowSpeak) ?: run {
                stopReadAloudOnInvalidPosition("朗读末段映射缺失")
                return
            }
            readAloudNumber = paragraph.chapterPosition
            this.pageIndex = textChapter.getPageIndexByCharIndex(readAloudNumber)
            pos = 0
        }
        if (pos !in 0..contentList[nowSpeak].length) {
            stopReadAloudOnInvalidPosition("朗读段内起点越界：$pos")
            return
        }
        paragraphStartPos = pos
        publishPreparedChapter(textChapter)
        if (play) play() else pageChanged = true
    }

    protected fun readAloudParagraphs(chapter: TextChapter, byPage: Boolean): List<String> =
        chapter.getNeedReadAloud(0, byPage, 0).split("\n").filter { it.isNotEmpty() }

    private fun publishPreparedChapter(chapter: TextChapter) {
        traceReadAloud(
            ReadAloudTraceEvent.CHAPTER_READY, chapter.chapter.index, nowSpeak, paragraphStartPos,
            textLength = contentList.sumOf(String::length), itemCount = contentList.size,
        )
        updateSessionProgress(readAloudNumber + 1)
        publishParagraphProgress()
        if (chapterCount != 1) preloadNextSessionTextChapter(chapter.chapter.index)
        sessionBook?.let { TtsCacheManager.autoPreload(it, chapter.chapter.index, chapterCount) }
    }

    /** Natural handoff only: publish B once, with exactly the paragraphs used to plan B1. */
    protected fun adoptNextChapter(chapter: TextChapter, paragraphs: List<String>, byPage: Boolean): Boolean {
        val book = sessionBook ?: return false
        val target = (textChapter?.chapter?.index ?: return false) + 1
        if (pause || target !in 0 until sessionChapterSize || chapter.chapter.index != target ||
            chapter.chapter.bookUrl != book.bookUrl || chapter !== getPreparedNextTextChapter() ||
            !chapter.isCompleted || chapter.getPage(0) == null || paragraphs.isEmpty()
        ) return false
        val first = chapter.getParagraphs(byPage).firstOrNull() ?: return false
        persistSessionProgress()
        clearCachedNextSessionTextChapter()
        if (pendingChapterSwitchIndex == target) pendingChapterSwitchIndex = null
        textChapter = chapter
        contentList = paragraphs
        readAloudByPage = byPage
        readAloudNumber = first.chapterPosition
        pageIndex = 0
        nowSpeak = 0
        paragraphStartPos = 0
        toLast = false
        pageChanged = false
        traceReadAloud(ReadAloudTraceEvent.CHAPTER_HANDOFF, target, 0, 0)
        publishPreparedChapter(chapter)
        return true
    }

    /** Resolve a displayed paragraph id into the service's page-local character coordinate. */
    private fun readAloudLocationStart(chapter: TextChapter, position: Int): Pair<Int, Int>? {
        val byPage = getPrefBoolean(PreferKey.readAloudByPage)
        val paragraph = chapter.getParagraphs(byPage).getOrNull(position) ?: return null
        val pageIndex = chapter.getPageIndexByCharIndex(paragraph.chapterPosition)
        if (pageIndex !in 0 until chapter.pageSize) return null
        val startPos = paragraph.chapterPosition - chapter.getReadLength(pageIndex)
        if (startPos < 0) return null
        val readAloudIndex = chapter.getParagraphNum(paragraph.chapterPosition + 1, byPage) - 1
        if (readAloudIndex != position || position !in readAloudParagraphs(chapter, byPage).indices) return null
        return pageIndex to startPos
    }

    /** A viewed paragraph is only a playback target after the user explicitly selects it. */
    private fun seekToReadAloudLocation(bookUrl: String, chapterIndex: Int, position: Int) {
        val book = sessionBook ?: return
        if (!isRun || book.bookUrl != bookUrl || chapterIndex !in 0 until sessionChapterSize || position < 0) return
        if (textChapter?.chapter?.index == chapterIndex) {
            if (position !in contentList.indices) {
                toastOnUi(R.string.read_aloud_player_start_failed)
                return
            }
            chapterSwitchGeneration++
            chapterLoadJob?.cancel()
            seekToReadAloudProgress(chapterIndex, position)
            return
        }

        val generation = ++chapterSwitchGeneration
        chapterLoadJob?.cancel()
        chapterLoadJob = execute(start = CoroutineStart.LAZY) {
            loadSessionTextChapter(chapterIndex)
        }.onSuccess { targetChapter ->
            if (sessionBook !== book || generation != chapterSwitchGeneration || !isActiveBook(bookUrl)) {
                return@onSuccess
            }
            if (targetChapter == null || targetChapter.chapter.bookUrl != bookUrl ||
                targetChapter.chapter.index != chapterIndex || !targetChapter.isCompleted
            ) {
                toastOnUi(R.string.read_aloud_player_start_failed)
                return@onSuccess
            }
            val start = readAloudLocationStart(targetChapter, position) ?: run {
                AppLog.putDebug("忽略失效的听书正文定位：章节=$chapterIndex, 段落=$position")
                toastOnUi(R.string.read_aloud_player_start_failed)
                return@onSuccess
            }
            val targetParagraph = targetChapter
                .getParagraphs(getPrefBoolean(PreferKey.readAloudByPage))
                .getOrNull(position) ?: run {
                    toastOnUi(R.string.read_aloud_player_start_failed)
                    return@onSuccess
                }

            preloadNextTextChapterJob?.cancel()
            playStop()
            pageChanged = false
            persistSessionProgress()
            clearCachedNextSessionTextChapter()
            pendingChapterSwitchIndex = null
            book.durChapterIndex = chapterIndex
            book.durChapterPos = targetParagraph.chapterPosition
            book.durChapterTitle = targetChapter.title
            textChapter = targetChapter
            toLast = false
            prepareReadAloud(play = !pause, pageIndex = start.first, startPos = start.second)
        }.onError { error ->
            if (sessionBook === book && generation == chapterSwitchGeneration) {
                AppLog.put("AppTag.BaseReadAloudService: 听书正文定位失败", error)
                toastOnUi(R.string.read_aloud_player_start_failed)
            }
        }
        chapterLoadJob?.start()
    }

    private fun changeChapter(chapterIndex: Int, toLastParagraph: Boolean = false) {
        val generation = ++chapterSwitchGeneration
        playStop()
        pageChanged = false
        preloadNextTextChapterJob?.cancel()
        traceReadAloud(ReadAloudTraceEvent.CHAPTER_SWITCH_START, chapterIndex = chapterIndex)
        chapterLoadJob?.cancel()
        val book = sessionBook ?: return
        persistSessionProgress()
        chapterLoadJob = execute(start = CoroutineStart.LAZY) {
            if (chapterIndex !in 0 until sessionChapterSize) return@execute null
            loadSessionTextChapter(chapterIndex)
        }.onSuccess { nextTextChapter ->
            if (sessionBook !== book || generation != chapterSwitchGeneration) return@onSuccess
            if (nextTextChapter == null) {
                traceReadAloud(ReadAloudTraceEvent.CHAPTER_SWITCH_FAILED, chapterIndex = chapterIndex)
                stopSelf()
                return@onSuccess
            }
            clearCachedNextSessionTextChapter()
            book.durChapterIndex = chapterIndex
            book.durChapterPos = if (toLastParagraph) Int.MAX_VALUE else 0
            book.durChapterTitle = nextTextChapter.title
            textChapter = nextTextChapter
            val nextPageIndex = if (toLastParagraph) {
                (nextTextChapter.pageSize - 1).coerceAtLeast(0)
            } else {
                0
            }
            toLast = toLastParagraph
            prepareReadAloud(play = !pause, pageIndex = nextPageIndex, startPos = 0)
        }.onError { error ->
            if (sessionBook === book && generation == chapterSwitchGeneration) {
                traceReadAloud(ReadAloudTraceEvent.CHAPTER_SWITCH_FAILED, chapterIndex = chapterIndex)
                AppLog.put("AppTag.BaseReadAloudService: 切换朗读章节失败", error)
                stopSelf()
            }
        }
        chapterLoadJob?.start()
    }

    private val useWakeLock = appCtx.getPrefBoolean(PreferKey.readAloudWakeLock, false)
    private val wakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legado:ReadAloudService")
            .apply {
                this.setReferenceCounted(false)
            }
    }
    private val wifiLock by lazy {
        @Suppress("DEPRECATION")
        wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "legado:AudioPlayService")
            ?.apply {
                setReferenceCounted(false)
            }
    }
    private val mFocusRequest: AudioFocusRequestCompat by lazy {
        MediaHelp.buildAudioFocusRequestCompat(this)
    }
    private val mediaSessionCompat by lazy {
        MediaSessionCompat(this, "readAloud")
    }
    private val phoneStateListener by lazy {
        ReadAloudPhoneStateListener()
    }
    internal var contentList = emptyList<String>()
    internal var nowSpeak: Int = 0

    /**
     * 当前朗读会话的书。
     *
     * 子类需要它来查「这本书的分角色配置」（配置按 bookUrl 存）。
     * 原本是 private，改成 protected 而不是新增字段，避免两份 book 状态不同步：
     * 切章时 [sessionBook] 会被 `apply { durChapterIndex = ... }` 改写，
     * 另存一份副本的话切章后拿到的还是旧章节信息。
     */
    protected val currentSessionBook: Book? get() = sessionBook
    internal var readAloudNumber: Int = 0
    internal var textChapter: TextChapter? = null
    internal var pageIndex = 0
    private var sessionBook: Book? = null
    private var sessionBookSource: BookSource? = null
    private var sessionChapterSize = 0
    private val playbackDiagnostic = ReadAloudDiagnostic()

    private fun logTrace(line: String) {
        AppLog.putDebug("AppTag.BaseReadAloudService: $line")
    }

    /** Main and IO trace calls share one per-session numeric clock. */
    internal val traceSession: Long get() = playbackDiagnostic.sessionId

    internal fun traceReadAloud(
        event: ReadAloudTraceEvent,
        chapterIndex: Int? = null,
        paragraphIndex: Int? = null,
        characterOffset: Int? = null,
        textLength: Int? = null,
        itemCount: Int? = null,
        byteCount: Long? = null,
        expectedSession: Long? = null,
        engineCode: Int? = null,
        voiceRef: Int? = null,
    ) {
        playbackDiagnostic.record(
            event, chapterIndex, paragraphIndex, characterOffset, textLength, itemCount, byteCount,
            expectedSession, engineCode, voiceRef,
        )?.let(::logTrace)
    }

    private fun finishReadAloudDiagnostic() {
        playbackDiagnostic.finish(activeChapterIndex.takeIf { it >= 0 })?.let(::logTrace)
    }
    private var needResumeOnAudioFocusGain = false
    private var needResumeOnCallStateIdle = false
    private var registeredPhoneStateListener = false
    private var dsJob: Job? = null
    private var chapterLoadJob: Coroutine<*>? = null
    private var chapterSwitchGeneration = 0L
    private var preloadNextTextChapterJob: Coroutine<*>? = null
    private var upNotificationJob: Coroutine<*>? = null
    private var cachedNextTextChapterIndex: Int? = null
    private var cachedNextTextChapter: TextChapter? = null
    private var lastDispatchTtsProgressTime = 0L
    private var lastDispatchTtsProgress = -1
    private var lastDispatchTtsChapterIndex = -1
    private var cover: Bitmap =
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.icon_read_book)
    var pageChanged = false
    private var toLast = false
    var paragraphStartPos = 0
    var readAloudByPage = false
        private set

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY == intent.action) {
                pauseReadAloud()
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        isRun = true
        pause = false
        observeLiveBus()
        initMediaSession()
        initBroadcastReceiver()
        initPhoneStateListener()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        setTimer(AppConfig.ttsTimer)
        if (AppConfig.ttsTimer > 0) {
            toastOnUi("朗读定时 ${AppConfig.ttsTimer} 分钟")
        }
        loadActiveCover()
    }

    fun observeLiveBus() {
        observeEvent<Bundle>(EventBus.READ_ALOUD_PLAY) {
            val play = it.getBoolean("play")
            val pageIndex = it.getInt("pageIndex")
            val startPos = it.getInt("startPos")
            newReadAloud(play, pageIndex, startPos)
        }
        observeSharedPreferences { _, key ->
            when (key) {
                PreferKey.ignoreAudioFocus,
                PreferKey.pauseReadAloudWhilePhoneCalls -> {
                    initPhoneStateListener()
                }
            }
        }
    }

    override fun onDestroy() {
        finishReadAloudDiagnostic()
        super.onDestroy()
        preloadNextTextChapterJob?.cancel()
        // 朗读服务结束就别再偷偷占 TTS 配额了
        TtsCacheManager.stopAutoPreload()
        if (useWakeLock) {
            if (wakeLock.isHeld) wakeLock.release()
            wifiLock?.takeIf { it.isHeld }?.release()
        }
        isRun = false
        pause = true
        readAloudProgress = null
        lastTtsProgress = 0
        lastTtsChapterIndex = -1
        activeChapterIndex = -1
        activeChapterSize = 0
        timeMinute = 0
        chapterCount = 0
        persistSessionProgress()
        activeBookUrl = null
        activeBookName = null
        activeBookAuthor = null
        activeBookCover = null
        activeChapterTitle = null
        pendingChapterSwitchIndex = null
        clearCachedNextSessionTextChapter()
        lastDispatchTtsProgressTime = 0L
        lastDispatchTtsProgress = -1
        lastDispatchTtsChapterIndex = -1
        abandonFocus()
        unregisterReceiver(broadcastReceiver)
        postEvent(EventBus.ALOUD_STATE, Status.STOP)
        notificationManager.cancel(NotificationId.ReadAloudService)
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED)
        mediaSessionCompat.release()
        unregisterPhoneStateListener(phoneStateListener)
        upNotificationJob?.invokeOnCompletion {
            notificationManager.cancel(NotificationId.ReadAloudService)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.play -> newReadAloud(
                intent.getBooleanExtra("play", true),
                intent.getIntExtra("pageIndex", ReadBook.durPageIndex),
                intent.getIntExtra("startPos", 0)
            )

            IntentAction.pause -> pauseReadAloud()
            IntentAction.resume -> resumeReadAloud()
            IntentAction.upTtsSpeechRate -> upSpeechRate(true)
            IntentAction.prevParagraph -> prevP()
            IntentAction.nextParagraph -> nextP()
            IntentAction.seekReadAloudProgress -> seekToReadAloudProgress(
                intent.getIntExtra("chapterIndex", -1),
                intent.getIntExtra("position", -1),
                intent.getBooleanExtra("syncView", false)
            )
            IntentAction.seekReadAloudLocation -> seekToReadAloudLocation(
                intent.getStringExtra("bookUrl").orEmpty(),
                intent.getIntExtra("chapterIndex", -1),
                intent.getIntExtra("position", -1),
            )

            IntentAction.setTtsCastMode -> {
                val bookUrl = intent.getStringExtra("bookUrl")
                if (sessionBook?.bookUrl == bookUrl && textChapter != null) {
                    onTtsCastModeChanged(intent.getBooleanExtra("enabled", false))
                }
            }
            IntentAction.prev -> prevChapter()
            IntentAction.next -> skipToNextChapter()
            IntentAction.addTimer -> addTimer()
            IntentAction.setTimer -> setTimer(intent.getIntExtra("minute", 0))
            IntentAction.setTimerByChapter -> setTimerByChapter(intent.getIntExtra("chapter", 0))
            IntentAction.stop -> stopReadAloud()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    protected fun stopReadAloud() {
        chapterSwitchGeneration++
        pause = true
        finishReadAloudDiagnostic()
        needResumeOnAudioFocusGain = false
        needResumeOnCallStateIdle = false
        lastTtsProgress = 0
        lastTtsChapterIndex = -1
        activeChapterIndex = -1
        activeChapterSize = 0
        pendingChapterSwitchIndex = null
        chapterLoadJob?.cancel()
        preloadNextTextChapterJob?.cancel()
        TtsCacheManager.stopAutoPreload()
        playStop()
        postEvent(EventBus.ALOUD_STATE, Status.STOP)
        stopSelf()
    }

    private fun newReadAloud(play: Boolean, pageIndex: Int, startPos: Int) {
        chapterSwitchGeneration++
        finishReadAloudDiagnostic()
        playStop()
        pause = !play
        chapterLoadJob?.cancel()
        preloadNextTextChapterJob?.cancel()
        TtsCacheManager.stopAutoPreload()
        clearCachedNextSessionTextChapter()
        val book = ReadBook.book?.copy() ?: return
        val source = ReadBook.bookSource
        val chapter = ReadBook.curTextChapter
            ?: textChapter?.takeIf { isActiveBook(book.bookUrl) }
            ?: return
        playbackDiagnostic.start(chapter.chapter.index).let(::logTrace)
        traceReadAloud(ReadAloudTraceEvent.PLAY_REQUEST, chapterIndex = chapter.chapter.index)
        chapterLoadJob = execute(start = CoroutineStart.LAZY) {
            if (book.readSimulating()) {
                book.simulatedTotalChapterNum()
            } else {
                appDb.bookChapterDao.getChapterCount(book.bookUrl)
            }
        }.onSuccess { chapterSize ->
            captureSessionFromForeground(book, source, chapter, chapterSize)
            textChapter = chapter
            loadActiveCover()
            prepareReadAloud(play = !pause, pageIndex = pageIndex, startPos = startPos)
        }.onError {
            traceReadAloud(ReadAloudTraceEvent.CHAPTER_SWITCH_FAILED, chapterIndex = chapter.chapter.index)
            AppLog.put("AppTag.BaseReadAloudService: 启动朗读出错")
            finishReadAloudDiagnostic()
        }
        chapterLoadJob?.start()
    }

    @SuppressLint("WakelockTimeout")
    open fun play() {
        traceReadAloud(
            ReadAloudTraceEvent.PLAY_STATE_ACTIVE,
            chapterIndex = textChapter?.chapter?.index,
            paragraphIndex = nowSpeak,
            characterOffset = paragraphStartPos,
        )
        if (useWakeLock && !wakeLock.isHeld) {
            wakeLock.acquire()
            wifiLock?.acquire()
        }
        isRun = true
        pause = false
        needResumeOnAudioFocusGain = false
        needResumeOnCallStateIdle = false
        upReadAloudNotification()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        postEvent(EventBus.ALOUD_STATE, Status.PLAY)
    }

    abstract fun playStop()

    @CallSuper
    open fun pauseReadAloud(abandonFocus: Boolean = true) {
        traceReadAloud(
            ReadAloudTraceEvent.PAUSE,
            chapterIndex = textChapter?.chapter?.index,
            paragraphIndex = nowSpeak,
            characterOffset = paragraphStartPos,
        )
        if (useWakeLock) {
            if (wakeLock.isHeld) wakeLock.release()
            wifiLock?.takeIf { it.isHeld }?.release()
        }
        pause = true
        if (abandonFocus) {
            needResumeOnAudioFocusGain = false
            needResumeOnCallStateIdle = false
            abandonFocus()
        }
        upReadAloudNotification()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PAUSED)
        postEvent(EventBus.ALOUD_STATE, Status.PAUSE)
        persistSessionProgress()
        doDs()
    }

    @SuppressLint("WakelockTimeout")
    @CallSuper
    open fun resumeReadAloud() {
        resumeReadAloudInternal()
    }

    @SuppressLint("WakelockTimeout")
    private fun resumeReadAloudInternal() {
        traceReadAloud(
            ReadAloudTraceEvent.RESUME,
            chapterIndex = textChapter?.chapter?.index,
            paragraphIndex = nowSpeak,
            characterOffset = paragraphStartPos,
        )
        if (pause && useWakeLock && !wakeLock.isHeld) {
            wakeLock.acquire()
            wifiLock?.acquire()
        }
        pause = false
        needResumeOnAudioFocusGain = false
        needResumeOnCallStateIdle = false
        upReadAloudNotification()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        postEvent(EventBus.ALOUD_STATE, Status.PLAY)
    }

    abstract fun upSpeechRate(reset: Boolean = false)

    protected open fun onTtsCastModeChanged(enabled: Boolean) = Unit

    fun upTtsProgress(progress: Int, syncView: Boolean = false) {
        updateSessionProgress(progress)
        publishParagraphProgress(force = syncView)
        if (syncView) {
            postEvent(EventBus.READ_ALOUD_SEEK_SYNC, progress)
        }
    }

    /**
     * 发布当前段落进度快照。引擎推进光标（或换章/换段/传送）后必须调用，
     * 面板时间条只依赖这里广播的 [ReadAloudProgress]，不自己反推位置。
     */
    protected fun publishParagraphProgress(force: Boolean = false) {
        val chapter = textChapter ?: return
        if (contentList.isEmpty() || nowSpeak !in contentList.indices) return
        publishReadAloudProgress(
            ReadAloudProgress(
                chapterIndex = chapter.chapter.index,
                position = nowSpeak,
                total = contentList.size,
                kind = ReadAloudProgress.Kind.PARAGRAPH,
                characterPosition = lastTtsProgress.coerceIn(0, chapter.getContent().length),
                characterTotal = chapter.getContent().length,
            ),
            force = force,
        )
    }

    /**
     * 拖动进度条传送。引擎是位置权威：UI 只下发目标朗读单元下标，
     * 目标页与起始字符由引擎按自己的段落映射换算。
     *
     * @param chapterIndex 目标章节下标；与当前朗读章节不一致时视为陈旧拖动，忽略
     * @param position 目标朗读单元下标
     * @param syncView 是否为用户显式传送，true 时显示侧对齐到新位置
     */
    protected open fun seekToReadAloudProgress(
        chapterIndex: Int,
        position: Int,
        syncView: Boolean = false
    ) {
        val chapter = textChapter ?: run {
            stopReadAloudOnInvalidPosition("朗读传送失败：章节缺失")
            return
        }
        if (chapter.chapter.index != chapterIndex) {
            AppLog.putDebug(
                "忽略陈旧朗读传送：请求章节=$chapterIndex, 当前章节=${chapter.chapter.index}"
            )
            publishParagraphProgress()
            return
        }
        if (position !in contentList.indices) {
            stopReadAloudOnInvalidPosition(
                "朗读传送段落越界：段落=$position, 总数=${contentList.size}"
            )
            return
        }
        val paragraphs = chapter.getParagraphs(readAloudByPage)
        val paragraph = paragraphs.getOrNull(position) ?: run {
            stopReadAloudOnInvalidPosition(
                "朗读段落映射不一致：朗读单元=${contentList.size}, 排版段落=${paragraphs.size}, 目标=$position"
            )
            return
        }
        val targetPageIndex = chapter.getPageIndexByCharIndex(paragraph.chapterPosition)
        if (targetPageIndex !in 0 until chapter.pageSize) {
            stopReadAloudOnInvalidPosition(
                "朗读传送页码无效：页=$targetPageIndex, 段落=$position"
            )
            return
        }
        val resumeAfterSeek = !pause
        playStop()
        nowSpeak = position
        readAloudNumber = paragraph.chapterPosition
        paragraphStartPos = 0
        pageIndex = targetPageIndex
        AppLog.putDebug(
            "朗读传送：章节=$chapterIndex, 段落=$position, 章节位置=$readAloudNumber, 页=$pageIndex"
        )
        upTtsProgress(readAloudNumber + 1, syncView)
        updateActivePreviewText()
        pageChanged = true
        if (resumeAfterSeek) {
            play()
        }
    }

    /** 传送失败时停掉朗读服务，避免停在半初始化状态。 */
    protected fun stopReadAloudOnInvalidPosition(message: String) {
        AppLog.putDebug(message)
        lifecycleScope.launch(Main) {
            stopSelf()
        }
    }

    private fun prevP() {
        if (nowSpeak > 0) {
            if (chapterAlreadyFinished) {
                readAloudNumber = textChapter?.getParagraphs(readAloudByPage)
                    ?.getOrNull(nowSpeak)?.chapterPosition ?: readAloudNumber
            }
            playStop()
            do {
                nowSpeak--
                readAloudNumber -= contentList[nowSpeak].length + 1 + paragraphStartPos
                paragraphStartPos = 0
            } while (nowSpeak > 0 && contentList[nowSpeak].matches(AppPattern.notReadAloudRegex))
            textChapter?.let {
                if (readAloudByPage) {
                    val paragraphs = it.getParagraphs(true)
                    if (!paragraphs[nowSpeak].isParagraphEnd) readAloudNumber++
                }
                if (readAloudNumber < it.getReadLength(pageIndex)) {
                    pageIndex--
                }
            }
            upTtsProgress(readAloudNumber + 1)
            updateActivePreviewText()
            if (pause) pageChanged = true else play()
        } else {
            changeChapter((sessionBook?.durChapterIndex ?: return) - 1, toLastParagraph = true)
        }
    }

    private fun nextP() {
        if (nowSpeak < contentList.size - 1) {
            playStop()
            readAloudNumber += contentList[nowSpeak].length.plus(1) - paragraphStartPos
            paragraphStartPos = 0
            nowSpeak++
            textChapter?.let {
                if (readAloudByPage) {
                    val paragraphs = it.getParagraphs(true)
                    if (!paragraphs[nowSpeak].isParagraphEnd) readAloudNumber--
                }
                if (pageIndex + 1 < it.pageSize
                    && readAloudNumber >= it.getReadLength(pageIndex + 1)
                ) {
                    pageIndex++
                }
            }
            upTtsProgress(readAloudNumber + 1)
            updateActivePreviewText()
            if (pause) pageChanged = true else play()
        } else {
            skipToNextChapter()
        }
    }

    private fun setTimer(minute: Int) {
        timeMinute = minute
        chapterCount = 0 // 设置时间定时时清除章节定时
        onChapterTimerChanged()
        doDs()
    }

    private fun setTimerByChapter(chapter: Int) {
        chapterCount = chapter
        if (chapter > 0) TtsCacheManager.stopAutoPreload()
        if (chapter == 1 && !chapterAlreadyFinished) preloadNextTextChapterJob?.cancel()
        onChapterTimerChanged()
        timeMinute = 0 // 设置章节定时时清除时间定时
        doDs()
    }

    private fun addTimer() {
        if (timeMinute == 180) {
            timeMinute = 0
        } else {
            timeMinute += 10
            if (timeMinute > 180) timeMinute = 180
        }
        doDs()
    }

    /**
     * 定时
     */
    @Synchronized
    private fun doDs() {
        postEvent(EventBus.READ_ALOUD_DS, timeMinute)
        upReadAloudNotification()
        dsJob?.cancel()
        dsJob = lifecycleScope.launch {
            while (isActive) {
                delay(60000)
                if (!pause) {
                    // 时间定时处理
                    if (timeMinute > 0) {
                        timeMinute--
                        if (timeMinute == 0) {
                            ReadAloud.stop(this@BaseReadAloudService)
                            postEvent(EventBus.READ_ALOUD_DS, timeMinute)
                            break
                        }
                    }
                }
                postEvent(EventBus.READ_ALOUD_DS, timeMinute)
                upReadAloudNotification()
            }
        }
    }

    /**
     * 请求音频焦点
     * @return 音频焦点
     */
    fun requestFocus(): Boolean {
        if (AppConfig.ignoreAudioFocus) {
            return true
        }
        val requestFocus = MediaHelp.requestFocus(mFocusRequest)
        if (!requestFocus) {
            pauseReadAloud(false)
            toastOnUi("未获取到音频焦点")
        }
        return requestFocus
    }

    /**
     * 放弃音频焦点
     */
    private fun abandonFocus() {
        AudioManagerCompat.abandonAudioFocusRequest(audioManager, mFocusRequest)
    }

    /**
     * 更新媒体状态
     */
    private fun upMediaSessionPlaybackState(state: Int) {
        mediaSessionCompat.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(MediaHelp.MEDIA_SESSION_ACTIONS)
                .setState(state, nowSpeak.toLong(), 1f)
                // 为系统媒体控件添加定时按钮
                .addCustomAction(
                    "ACTION_ADD_TIMER",
                    getString(R.string.set_timer),
                    R.drawable.ic_time_add_24dp
                )
                .build()
        )
    }

    /**
     * 初始化MediaSession, 注册多媒体按钮
     */
    @SuppressLint("UnspecifiedImmutableFlag")
    private fun initMediaSession() {
        mediaSessionCompat.setFlags(
            MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        mediaSessionCompat.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() {
                resumeReadAloud()
            }

            override fun onPause() {
                pauseReadAloud()
            }

            override fun onSkipToNext() {
                if (getPrefBoolean("mediaButtonPerNext", false)) {
                    skipToNextChapter()
                } else {
                    nextP()
                }
            }

            override fun onSkipToPrevious() {
                if (getPrefBoolean("mediaButtonPerNext", false)) {
                    prevChapter()
                } else {
                    prevP()
                }
            }

            override fun onStop() {
                stopReadAloud()
            }

            override fun onCustomAction(action: String, extras: Bundle?) {
                if (action == "ACTION_ADD_TIMER") addTimer()
            }

            override fun onMediaButtonEvent(mediaButtonEvent: Intent): Boolean {
                return MediaButtonReceiver.handleIntent(
                    this@BaseReadAloudService, mediaButtonEvent
                )
            }
        })
        mediaSessionCompat.setMediaButtonReceiver(
            broadcastPendingIntent<MediaButtonReceiver>(Intent.ACTION_MEDIA_BUTTON)
        )
        mediaSessionCompat.isActive = true
    }

    private fun upMediaMetadata() {
        var nTitle: String = when {
            pause -> getString(R.string.read_aloud_pause)
            timeMinute > 0 -> getString(
                R.string.read_aloud_timer,
                timeMinute
            )
            chapterCount > 0 -> getString(
                R.string.read_aloud_timer_chapter,
                chapterCount
            )
            else -> getString(R.string.read_aloud_t)
        }
        nTitle += ": ${activeBookName ?: getString(R.string.read_aloud)}"
        val metadata = MediaMetadataCompat.Builder()
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, cover)
            .putText(MediaMetadataCompat.METADATA_KEY_TITLE, activeChapterTitle ?: "null")
            .putText(MediaMetadataCompat.METADATA_KEY_ARTIST, nTitle)
            .putText(MediaMetadataCompat.METADATA_KEY_ALBUM, activeBookAuthor ?: "null")
//            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, nowSpeak.toLong())
            .build()
        mediaSessionCompat.setMetadata(metadata)
    }

    /**
     * 注册多媒体按钮监听
     */
    private fun initBroadcastReceiver() {
        val intentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        registerReceiver(broadcastReceiver, intentFilter)
    }

    /**
     * 音频焦点变化
     */
    override fun onAudioFocusChange(focusChange: Int) {
        if (AppConfig.ignoreAudioFocus) {
            AppLog.put("忽略音频焦点处理(TTS)")
            return
        }
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (needResumeOnAudioFocusGain) {
                    AppLog.put("音频焦点获得,继续朗读")
                    resumeReadAloud()
                } else {
                    AppLog.put("音频焦点获得")
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                AppLog.put("音频焦点丢失,暂停朗读")
                pauseReadAloud()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                AppLog.put("音频焦点暂时丢失并会很快再次获得,暂停朗读")
                if (!pause) {
                    needResumeOnAudioFocusGain = true
                    pauseReadAloud(false)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 短暂丢失焦点，这种情况是被其他应用申请了短暂的焦点希望其他声音能压低音量（或者关闭声音）凸显这个声音（比如短信提示音），
                AppLog.put("音频焦点短暂丢失,不做处理")
            }
        }
    }

    @Volatile
    private var openingNotice: Int? = null

    protected fun showOpeningNotice(message: Int?) {
        if (openingNotice == message) return
        openingNotice = message
        upReadAloudNotification()
    }

    private fun upReadAloudNotification() {
        upNotificationJob = execute {
            try {
                upMediaMetadata()
                val notification = createNotification()
                notificationManager.notify(NotificationId.ReadAloudService, notification.build())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("创建朗读通知出错,${e.localizedMessage}", e, true)
            }
        }
    }

    private fun createNotification(): NotificationCompat.Builder {
        var nTitle: String = when {
            pause -> getString(R.string.read_aloud_pause)
            timeMinute > 0 -> getString(
                R.string.read_aloud_timer,
                timeMinute
            )
            chapterCount > 0 -> getString(
                R.string.read_aloud_timer_chapter,
                chapterCount
            )
            else -> getString(R.string.read_aloud_t)
        }
        nTitle += ": ${activeBookName ?: getString(R.string.read_aloud)}"
        var nSubtitle = openingNotice?.let { getString(it) } ?: activeChapterTitle
        if (nSubtitle.isNullOrBlank())
            nSubtitle = getString(R.string.read_aloud_s)
        val builder = NotificationCompat
            .Builder(this, AppConst.channelIdReadAloud)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setSmallIcon(R.drawable.ic_volume_up)
            .setSubText(getString(R.string.read_aloud))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(nTitle)
            .setContentText(nSubtitle)
            .setContentIntent(
                activityPendingIntent<ReadBookActivity>("activity") {
                    activeBookUrl?.let { putExtra("bookUrl", it) }
                }
            )
            .setVibrate(null)
            .setSound(null)
            .setLights(0, 0, 0)
        builder.setLargeIcon(cover)
        // 按钮定义：上一章、播放、停止、下一章、定时
        builder.addAction(
            R.drawable.ic_skip_previous,
            getString(R.string.previous_chapter),
            aloudServicePendingIntent(IntentAction.prev)
        )
        if (pause) {
            builder.addAction(
                R.drawable.ic_play_24dp,
                getString(R.string.resume),
                aloudServicePendingIntent(IntentAction.resume)
            )
        } else {
            builder.addAction(
                R.drawable.ic_pause_24dp,
                getString(R.string.pause),
                aloudServicePendingIntent(IntentAction.pause)
            )
        }
        builder.addAction(
            R.drawable.ic_skip_next,
            getString(R.string.next_chapter),
            aloudServicePendingIntent(IntentAction.next)
        )
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.stop),
            aloudServicePendingIntent(IntentAction.stop)
        )
        builder.addAction(
            R.drawable.ic_time_add_24dp,
            getString(R.string.set_timer),
            aloudServicePendingIntent(IntentAction.addTimer)
        )
        builder.setStyle(androidx.media.app.NotificationCompat.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
            .setMediaSession(mediaSessionCompat.sessionToken)
        )
        return builder
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        execute {
            try {
                upMediaMetadata()
                val notification = createNotification()
                startForeground(NotificationId.ReadAloudService, notification.build())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("创建朗读通知出错,${e.localizedMessage}", e, true)
                //创建通知出错不结束服务就会崩溃,服务必须绑定通知
                stopSelf()
            }
        }
    }

    abstract fun aloudServicePendingIntent(actionStr: String): PendingIntent?

    protected open fun onChapterTimerChanged() = Unit

    /** The active queue may have settled its last unit while waiting for the next chapter. */
    protected open val chapterAlreadyFinished: Boolean get() = false

    protected fun consumeChapterTimer(): Boolean {
        if (chapterCount <= 0) return true
        chapterCount--
        postEvent(EventBus.READ_ALOUD_DS, timeMinute)
        upReadAloudNotification()
        if (chapterCount > 0) return true
        traceReadAloud(ReadAloudTraceEvent.CHAPTER_TIMER_STOP, activeChapterIndex)
        stopReadAloud()
        return false
    }

    open fun prevChapter() {
        changeChapter((sessionBook?.durChapterIndex ?: return) - 1)
    }

    /** System TTS and ordinary Media3 completion; a user skip is not a completed chapter. */
    open fun nextChapter() {
        if (consumeChapterTimer()) skipToNextChapter()
    }

    private fun skipToNextChapter() {
        changeChapter((sessionBook?.durChapterIndex ?: return) + 1)
    }

    private fun initPhoneStateListener() {
        val needRegister = AppConfig.ignoreAudioFocus && AppConfig.pauseReadAloudWhilePhoneCalls
        if (needRegister && registeredPhoneStateListener) {
            return
        }
        if (needRegister) {
            registerPhoneStateListener(phoneStateListener)
        } else {
            unregisterPhoneStateListener(phoneStateListener)
        }
    }

    private fun unregisterPhoneStateListener(l: PhoneStateListener) {
        if (registeredPhoneStateListener) {
            withReadPhoneStatePermission {
                telephonyManager.listen(l, PhoneStateListener.LISTEN_NONE)
                registeredPhoneStateListener = false
            }
        }
    }

    private fun registerPhoneStateListener(l: PhoneStateListener) {
        withReadPhoneStatePermission {
            telephonyManager.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
            registeredPhoneStateListener = true
        }
    }

    private fun withReadPhoneStatePermission(block: () -> Unit) {
        try {
            block.invoke()
        } catch (_: SecurityException) {
            PermissionsCompat.Builder()
                .addPermissions(Permissions.READ_PHONE_STATE)
                .rationale(R.string.read_aloud_read_phone_state_permission_rationale)
                .onGranted {
                    try {
                        block.invoke()
                    } catch (_: SecurityException) {
                        LogUtils.d(TAG, "Grant read phone state permission fail.")
                    }
                }
                .request()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    inner class ReadAloudPhoneStateListener : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            super.onCallStateChanged(state, phoneNumber)
            when (state) {
                TelephonyManager.CALL_STATE_IDLE -> {
                    if (needResumeOnCallStateIdle) {
                        AppLog.put("来电结束,继续朗读")
                        resumeReadAloud()
                    } else {
                        AppLog.put("来电结束")
                    }
                }

                TelephonyManager.CALL_STATE_RINGING -> {
                    if (!pause) {
                        AppLog.put("来电响铃,暂停朗读")
                        pauseReadAloud()
                        needResumeOnCallStateIdle = true
                    } else {
                        AppLog.put("来电响铃")
                    }
                }

                TelephonyManager.CALL_STATE_OFFHOOK -> {
                    AppLog.put("来电接听,不做处理")
                }
            }
        }
    }

}