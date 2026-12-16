package io.legado.app.ui.book.read.config

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.snackbar.Snackbar
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.BookType
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.ReadAloudPlayerRepository
import io.legado.app.data.repository.TtsPickerRepository
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.gateway.ReadAloudPlayerGateway
import io.legado.app.databinding.ActivityReadAloudBinding
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsCacheManager
import io.legado.app.lib.dialogs.selector
import io.legado.app.model.BookCover
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.ReadAloudProgress
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.observeEvent
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 播放器的 ViewBinding/服务桥：Compose 只展示快照，所有播放意图仍交给既有服务。 */
class ReadAloudActivity : BaseActivity<ActivityReadAloudBinding>(imageBg = false),
    SpeakEngineDialog.CallBack, ReadAloudSingleVoiceChangeCallback {

    override val binding by viewBinding(ActivityReadAloudBinding::inflate)
    private var playerState by mutableStateOf(ReadAloudPlayerState())
    private var currentBook: Book? = null
    private var sessionJob: Job? = null
    private var textJob: Job? = null
    private var sessionKey: Pair<String, Int>? = null
    private var textKey: Pair<String, Int>? = null
    private var textGeneration = 0L
    private var sessionGeneration = 0L
    private var tocBookUrl: String? = null
    private var ready = false
    private val voiceUndo = ReadAloudPlayerVoiceUndo()
    private var voiceUndoSnackbar: Snackbar? = null
    private val voiceGateway: TtsPickerCastGateway by lazy {
        TtsPickerRepository(appDb.bookDao, appDb.bookChapterDao, appDb.httpTTSDao, appDb, currentBook)
    }

    /** 兼容组装边界：DAO 注入 Repository，页面本身不再直接查询数据库。 */
    private val playerGateway: ReadAloudPlayerGateway by lazy {
        ReadAloudPlayerRepository(applicationContext, appDb.bookDao,
            appDb.bookChapterDao, appDb.httpTTSDao)
    }
    private val tocActivity = registerForActivityResult(TocActivityResult()) { result ->
        result ?: return@registerForActivityResult
        val bookUrl = tocBookUrl
        val readerBook = ReadBook.book
        if (bookUrl == null || readerBook?.bookUrl != bookUrl) {
            toastOnUi(R.string.read_aloud_player_book_changed)
            return@registerForActivityResult
        }
        val chapterIndex = result[0] as Int
        if (chapterIndex !in 0 until ReadBook.chapterSize) return@registerForActivityResult
        val active = BaseReadAloudService.isActiveBook(bookUrl)
        if (active) BaseReadAloudService.markPendingChapterSwitch(chapterIndex)
        // 浮窗不跟随阅读页自动切章；显式选择目录时仍需把新章节交给服务。
        // fromReadAloudSync 抑制阅读页重复启动，实际切换只在正文完成后发送一次。
        ReadBook.openChapter(chapterIndex, result[1] as Int, fromReadAloudSync = active) {
            if (active && BaseReadAloudService.isActiveBook(bookUrl) &&
                ReadBook.book?.bookUrl == bookUrl && ReadBook.curTextChapter?.chapter?.index == chapterIndex) {
                ReadBook.readAloud(play = !BaseReadAloudService.pause)
            }
        }
        refreshSession()
    }

    override fun showReadAloudMiniBar(): Boolean = false

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        val page = savedInstanceState?.getString("readAloudPlayerPage")
        tocBookUrl = savedInstanceState?.getString("readAloudPlayerTocBook")
        playerState = playerState.copy(page = ReadAloudPlayerPage.entries.firstOrNull { it.name == page }
            ?: ReadAloudPlayerPage.COVER)
        ready = true
        binding.composePlayer.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        binding.composePlayer.setContent {
            LegadoTheme { ReadAloudPlayerScreen(playerState = playerState, onAction = ::onPlayerAction) }
        }
        refreshSession(forceSettings = true)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TtsCacheManager.state.collect { cache ->
                    playerState = playerState.copy(
                        cacheRunning = cache.running, cacheBookName = cache.bookName,
                        cachedUnits = cache.doneUnits, cacheTotalUnits = cache.totalUnits,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (ready) refreshSession(forceSettings = true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 角色配置、语速、引擎管理是既有 DialogFragment，返回时从原 Store 回填。
        if (hasFocus && ready && !isFinishing) refreshSession(forceSettings = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("readAloudPlayerPage", playerState.page.name)
        outState.putString("readAloudPlayerTocBook", tocBookUrl)
        super.onSaveInstanceState(outState)
    }

    private fun refreshSession(forceSettings: Boolean = false) {
        val readerBook = ReadBook.book
        val active = BaseReadAloudService.isRun && !BaseReadAloudService.activeBookUrl.isNullOrBlank()
        val bookUrl = if (active) BaseReadAloudService.activeBookUrl.orEmpty() else readerBook?.bookUrl.orEmpty()
        val chapterIndex = if (active) BaseReadAloudService.activeChapterIndex else readerBook?.durChapterIndex ?: -1
        val key = bookUrl to chapterIndex
        val changed = sessionKey != key
        voiceUndo.bindBook(bookUrl)
        if (voiceUndo.receipt == null) dismissVoiceUndoSnackbar()
        val fallback = readerBook?.takeIf { it.bookUrl == bookUrl }
        val knownBook = currentBook?.takeIf { it.bookUrl == bookUrl } ?: fallback
        val snapshot = if (active) BaseReadAloudService.readAloudProgress else ReadAloud.progressForSelectedEngine()
        val matchingProgress = snapshot?.takeIf { it.chapterIndex == chapterIndex }
        val preview = if (active) BaseReadAloudService.activePreviewText.orEmpty() else {
            ReadBook.curTextChapter?.getParagraphs(false)
                ?.firstOrNull { ReadBook.durChapterPos in it.chapterIndices }?.text.orEmpty()
        }
        playerState = playerState.copy(
            bookUrl = bookUrl,
            bookName = if (active) BaseReadAloudService.activeBookName.orEmpty() else knownBook?.name.orEmpty(),
            bookAuthor = if (active) BaseReadAloudService.activeBookAuthor.orEmpty() else knownBook?.author.orEmpty(),
            coverPath = if (active) BaseReadAloudService.activeBookCover else knownBook?.let { BookCover.getDisplayCover(it) },
            sourceOrigin = knownBook?.origin,
            chapterIndex = chapterIndex,
            chapterCount = if (active && BaseReadAloudService.activeChapterSize > 0) BaseReadAloudService.activeChapterSize
                else if (changed) 0 else playerState.chapterCount,
            chapterTitle = if (active) BaseReadAloudService.activeChapterTitle.orEmpty() else knownBook?.durChapterTitle.orEmpty(),
            previewText = preview.trim(),
            progress = matchingProgress,
            canSeek = active && !playerState.modeChanging && matchingProgress != null &&
                BaseReadAloudService.pendingChapterSwitchIndex == null,
            playing = active && !BaseReadAloudService.pause,
            preparing = active && (matchingProgress == null || BaseReadAloudService.pendingChapterSwitchIndex != null),
            skipByChapter = getPrefBoolean("mediaButtonPerNext", false),
            speed = (AppConfig.speechRatePlay + 5) / 10f,
            followsSystemSpeed = AppConfig.ttsFlowSys,
            timerMinutes = BaseReadAloudService.timeMinute.coerceAtLeast(0),
            timerChapters = BaseReadAloudService.chapterCount.coerceAtLeast(0),
            paragraphs = if (changed) emptyList() else playerState.paragraphs,
            textLoading = if (changed) false else playerState.textLoading,
            textFailed = if (changed) false else playerState.textFailed,
        )
        updateCurrentParagraph()
        if (changed) {
            currentBook = knownBook
            sessionKey = key
            textKey = null
            textGeneration++
            textJob?.cancel()
        }
        if (bookUrl.isBlank()) {
            currentBook = null
            sessionJob?.cancel()
            return
        }
        if (changed || forceSettings) {
            sessionJob?.cancel()
            val sessionGeneration = ++this.sessionGeneration
            sessionJob = lifecycleScope.launch {
                try {
                    val session = readAloudPlayerSession(
                        playerGateway, bookUrl, fallback?.toReadAloudHint(),
                    ) ?: return@launch
                    if (sessionKey != key || this@ReadAloudActivity.sessionGeneration != sessionGeneration) return@launch
                    // 旧弹窗仍以 Book 为参数；未入架书用快照字段构造游离实体，页面不查库。
                    currentBook = fallback?.takeIf { it.bookUrl == session.book.bookUrl }
                        ?: Book(
                            bookUrl = session.book.bookUrl,
                            name = session.book.name,
                            author = session.book.author,
                            // Book.origin 是非空列（默认 loc_book）；快照里可为空，这里补齐。
                            origin = session.book.origin ?: BookType.localTag,
                        )
                    playerState = playerState.copy(
                        chapterCount = BaseReadAloudService.activeChapterSize.takeIf { active && it > 0 } ?: session.chapterCount,
                        sourceOrigin = session.book.origin,
                        engineKey = session.engineKey, engineLabel = session.engineLabel,
                        voiceLabel = session.voiceLabel, multiVoice = session.multiVoice,
                        multiVoiceSupported = session.multiVoiceSupported, speakerCount = session.speakerCount,
                    )
                    voiceUndo.observe(bookUrl, session.selectionEngineKey, session.engineKey)
                    if (voiceUndo.receipt == null) dismissVoiceUndoSnackbar()
                    updateCurrentParagraph()
                    // 封面页也需要当前段的相邻段落；正文页复用同一份章节读取结果。
                    loadChapterText()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    AppLog.put("AppTag.ReadAloudPlayer: load session failed", error)
                    toastOnUi(R.string.read_aloud_player_load_failed)
                }
            }
        } else if (!playerState.textFailed) loadChapterText()
    }

    private fun loadChapterText(force: Boolean = false) {
        val book = currentBook?.takeIf { it.bookUrl == playerState.bookUrl } ?: return
        val chapterIndex = playerState.chapterIndex.takeIf { it >= 0 } ?: return
        val key = book.bookUrl to chapterIndex
        if (!force && textKey == key) return
        textKey = key
        val generation = ++textGeneration
        textJob?.cancel()
        playerState = playerState.copy(textLoading = true, textFailed = false)
        textJob = lifecycleScope.launch {
            try {
                val paragraphs = readAloudPlayerParagraphs(
                    playerGateway, book.bookUrl, chapterIndex, book.toReadAloudHint(),
                )
                if (sessionKey != key || textGeneration != generation) return@launch
                // 空正文允许手动重读，但不让每次进度通知都启动同一条失败查询。
                if (paragraphs.isEmpty()) textKey = null
                playerState = playerState.copy(
                    paragraphs = paragraphs,
                    textLoading = false,
                    textFailed = paragraphs.isEmpty(),
                )
                updateCurrentParagraph()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudPlayer: load chapter text failed", error)
                if (sessionKey == key && textGeneration == generation) {
                    textKey = null
                    playerState = playerState.copy(textLoading = false, textFailed = true)
                }
            }
        }
    }

    private fun updateCurrentParagraph() {
        playerState = playerState.copy(
            currentParagraph = readAloudPlayerCurrentParagraph(
                playerState.paragraphs, playerState.progress, playerState.previewText,
            ),
        )
    }

    private fun onPlayerAction(action: ReadAloudPlayerAction) {
        if (isFinishing || supportFragmentManager.isStateSaved) return
        when (action) {
            is ReadAloudPlayerAction.SelectPage -> {
                playerState = playerState.copy(page = action.page)
                if (action.page == ReadAloudPlayerPage.TEXT) loadChapterText()
            }
            is ReadAloudPlayerAction.SelectMode -> changeMode(action.multiVoice)
            is ReadAloudPlayerAction.Seek -> seek(action.target)
            is Command -> when (action) {
                Command.MINIMIZE -> finish()
                Command.MORE -> showMore()
                // 模式切换原本是播放器首屏的一张常驻卡片；播放器改成沉浸式后，
                // 它属于"设定当前怎么念"的低频入口，收进顶栏更多菜单，避免占用封面首屏。
                Command.MODE -> showModeSelector()
                Command.PLAY_PAUSE -> when {
                    !BaseReadAloudService.isRun -> lifecycleScope.launch(Dispatchers.IO) {
                        ReadAloud.play(applicationContext)
                    }
                    BaseReadAloudService.pause -> ReadAloud.resume(this)
                    else -> ReadAloud.pause(this)
                }
                Command.PREVIOUS -> if (playerState.skipByChapter) {
                    if (playerState.hasPreviousChapter) ReadAloud.prevChapter(this)
                } else ReadAloud.prevParagraph(this)
                Command.NEXT -> if (playerState.skipByChapter) {
                    if (playerState.hasNextChapter) ReadAloud.nextChapter(this)
                } else ReadAloud.nextParagraph(this)
                Command.PREVIOUS_CHAPTER -> if (playerState.hasPreviousChapter) ReadAloud.prevChapter(this)
                Command.NEXT_CHAPTER -> if (playerState.hasNextChapter) ReadAloud.nextChapter(this)
                Command.CATALOG -> openChapterList()
                Command.TIMER -> showDrawer(ReadAloudDrawerPage.TIMER)
                Command.SPEED -> showDrawer(ReadAloudDrawerPage.SPEED)
                Command.ENGINE -> showDrawer(ReadAloudDrawerPage.ENGINES)
                Command.VOICE -> showDrawer(if (playerState.multiVoice) ReadAloudDrawerPage.CAST else ReadAloudDrawerPage.VOICE)
                Command.CAST -> showCast()
                Command.CACHE -> showCache()
                Command.STOP -> { ReadAloud.stop(this); finish() }
                Command.RETRY_TEXT -> if (currentBook == null) refreshSession(forceSettings = true) else loadChapterText(force = true)
            }
        }
    }

    private fun seek(target: ReadAloudPlayerSeek) {
        val latest = BaseReadAloudService.readAloudProgress ?: return
        if (!playerState.canSeek || target.bookUrl != BaseReadAloudService.activeBookUrl ||
            target.engineKey != playerState.engineKey || target.multiVoice != playerState.multiVoice ||
            target.snapshot.chapterIndex != latest.chapterIndex ||
            target.snapshot.kind != latest.kind || target.snapshot.total != latest.total ||
            BaseReadAloudService.pendingChapterSwitchIndex != null) return
        // 现有分发器按阅读页类型路由；跨书期间拒绝把文本坐标误发给另一有声书。
        if (target.snapshot.kind != ReadAloud.selectedProgressKind()) {
            toastOnUi(R.string.read_aloud_player_book_changed)
            return
        }
        ReadAloud.seekToProgress(this, target.snapshot.chapterIndex, target.position, syncView = true)
    }

    private fun changeMode(enabled: Boolean) {
        val book = currentBook ?: return
        if (enabled && !playerState.multiVoiceSupported) {
            toastOnUi(R.string.tts_picker_cast_system_hint)
            return
        }
        if (playerState.multiVoice == enabled || playerState.modeChanging) return
        val previousMode = playerState.multiVoice
        playerState = playerState.copy(multiVoice = enabled, modeChanging = true, canSeek = false)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { TtsCastStore.setEnabled(book.bookUrl, enabled) }
                ReadAloud.setTtsCastMode(this@ReadAloudActivity, book.bookUrl, enabled)
                refreshSession(forceSettings = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (playerState.bookUrl == book.bookUrl) playerState = playerState.copy(multiVoice = previousMode)
                AppLog.put("AppTag.ReadAloudPlayer: change mode failed", error)
                toastOnUi(R.string.read_aloud_player_load_failed)
            } finally {
                if (playerState.bookUrl == book.bookUrl) playerState = playerState.copy(modeChanging = false)
            }
        }
    }

    private fun showDrawer(page: ReadAloudDrawerPage) {
        val book = currentBook ?: return
        TtsEnginePickerDialog.show(supportFragmentManager, book, page, playerState.chapterIndex)
    }

    private fun showCast() = showDrawer(ReadAloudDrawerPage.CAST)

    private fun showModeSelector() = showDrawer(ReadAloudDrawerPage.MODE)

    private fun openChapterList() {
        val book = currentBook ?: return
        tocBookUrl = book.bookUrl
        tocActivity.launch(book.bookUrl)
    }

    private fun showMore() {
        selector(getString(R.string.setting), listOf(
            getString(R.string.setting), getString(R.string.stop),
        )) { _, index ->
            when (index) {
                0 -> showDialogFragment<ReadAloudConfigDialog>()
                1 -> onPlayerAction(Command.STOP)
            }
        }
    }

    private fun showCache() {
        val book = currentBook ?: return
        if (!TtsCacheProgressDialog.isSupported(book)) {
            toastOnUi(R.string.tts_cache_only_http)
            return
        }
        if (TtsCacheManager.isRunning) {
            showCacheProgress(book)
        } else {
            showDialogFragment(TtsCacheDialog(book, playerState.chapterIndex.coerceAtLeast(0) + 1) { start, count ->
                if (TtsCacheManager.start(book, start, count)) {
                    toastOnUi(R.string.tts_cache_started)
                    showCacheProgress(book)
                }
            })
        }
    }

    private fun showCacheProgress(book: Book) {
        showDialogFragment(TtsCacheProgressDialog(book) { showCache() })
    }

    /** 先接收原始凭据中的实际路由，不借用可能尚未刷新的播放器缓存键。 */
    override fun onSingleVoiceSaved(receipt: TtsPickerVoiceUndo) {
        if (!voiceUndo.offer(receipt, playerState.bookUrl)) return
        dismissVoiceUndoSnackbar()
        val snackbar = Snackbar.make(binding.root, R.string.tts_single_voice_saved, Snackbar.LENGTH_LONG)
            .setAction(R.string.tts_picker_voice_undo) { undoSingleVoice(receipt) }
        voiceUndoSnackbar = snackbar
        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                if (voiceUndoSnackbar === snackbar) {
                    voiceUndoSnackbar = null
                    voiceUndo.dismiss(receipt)
                }
            }
        })
        snackbar.show()
        refreshSession(forceSettings = true)
    }

    private fun dismissVoiceUndoSnackbar() {
        val snackbar = voiceUndoSnackbar
        voiceUndoSnackbar = null
        snackbar?.dismiss()
    }

    private fun clearVoiceUndo() {
        voiceUndo.clear()
        dismissVoiceUndoSnackbar()
    }

    private fun undoSingleVoice(receipt: TtsPickerVoiceUndo) {
        if (voiceUndo.receipt !== receipt) return
        val attempt = voiceUndo.consume(receipt) ?: return
        dismissVoiceUndoSnackbar()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    voiceGateway.changeCast(receipt.bookUrl, TtsPickerCastChange.UndoVoice(receipt))
                }
                if (canReportVoiceUndo(attempt)) {
                    refreshSession(forceSettings = true)
                    Snackbar.make(binding.root, R.string.tts_picker_voice_undone, Snackbar.LENGTH_SHORT).show()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudPlayer: undo voice failed", error)
                if (canReportVoiceUndo(attempt)) {
                    refreshSession(forceSettings = true)
                    toastOnUi(getString(R.string.tts_picker_error, error.localizedMessage ?: error.javaClass.simpleName))
                }
            } finally {
                if (voiceUndo.isCurrent(attempt)) voiceUndo.clear()
            }
        }
    }

    /** 写入结果必须仍属于同次操作和最新实际引擎；跨章不会使书级反馈失效。 */
    private suspend fun canReportVoiceUndo(attempt: ReadAloudPlayerVoiceUndo.Attempt): Boolean {
        if (!voiceUndo.isCurrent(attempt) || playerState.bookUrl != attempt.receipt.bookUrl) return false
        return try {
            val bookUrl = attempt.receipt.bookUrl
            val session = readAloudPlayerSession(playerGateway, bookUrl,
                currentBook?.takeIf { it.bookUrl == bookUrl }?.toReadAloudHint()) ?: return false
            !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                (!BaseReadAloudService.isRun || BaseReadAloudService.activeBookUrl == bookUrl) &&
                voiceUndo.matches(attempt, playerState.bookUrl, session.selectionEngineKey, session.engineKey)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            AppLog.put("AppTag.ReadAloudPlayer: reload undo identity failed", error)
            false
        }
    }

    override fun onDestroy() {
        clearVoiceUndo()
        super.onDestroy()
    }

    override fun upSpeakEngineSummary() {
        if (ready) refreshSession(forceSettings = true)
    }

    override fun observeLiveBus() {
        observeEvent<ReadAloudProgress>(EventBus.READ_ALOUD_PROGRESS) { snapshot ->
            if (snapshot == BaseReadAloudService.readAloudProgress &&
                BaseReadAloudService.activeBookUrl == playerState.bookUrl) refreshSession()
        }
        observeEvent<Int>(EventBus.ALOUD_STATE) { refreshSession() }
        observeEvent<Int>(EventBus.READ_ALOUD_DS) { refreshSession() }
        // 浮窗允许阅读页停在另一章，播放器仍按服务的活跃章节刷新。
        observeEvent<Int>(EventBus.TTS_PROGRESS) { refreshSession() }
    }
}