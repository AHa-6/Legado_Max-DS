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
import io.legado.app.help.ai.TtsCastAttributionStore
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastManualAttributionUndo
import io.legado.app.help.ai.TtsCastManualChapterIdentity
import io.legado.app.help.ai.TtsCastManualKind
import io.legado.app.help.ai.TtsCastManualOverride
import io.legado.app.help.ai.TtsCastSegmentKey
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 播放器的 ViewBinding/服务桥：Compose 只展示快照，所有播放意图仍交给既有服务。 */
class ReadAloudActivity : BaseActivity<ActivityReadAloudBinding>(imageBg = false),
    SpeakEngineDialog.CallBack, ReadAloudSingleVoiceChangeCallback {

    private data class PlayerTranscriptSnapshot(
        val paragraphs: List<ReadAloudPlayerParagraph>,
        val manualIdentity: TtsCastManualChapterIdentity?,
        val speakers: List<io.legado.app.data.entities.ai.TtsCastSpeaker>,
    )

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
    private var restoredTextBookUrl: String? = null
    private var ready = false
    private val voiceUndo = ReadAloudPlayerVoiceUndo()
    private var voiceUndoSnackbar: Snackbar? = null
    private var manualCorrectionUndo: TtsCastManualAttributionUndo? = null
    private var manualCorrectionSnackbar: Snackbar? = null
    private val manualCorrectionMutex = Mutex()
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
        val restoredTextChapter = savedInstanceState?.getInt("readAloudPlayerTextChapter", -1) ?: -1
        val followsPlayback = savedInstanceState?.getBoolean("readAloudPlayerTextFollows", true) ?: true
        tocBookUrl = savedInstanceState?.getString("readAloudPlayerTocBook")
        restoredTextBookUrl = savedInstanceState?.getString("readAloudPlayerTextBook")
        playerState = playerState.copy(
            page = ReadAloudPlayerPage.entries.firstOrNull { it.name == page } ?: ReadAloudPlayerPage.COVER,
            textView = ReadAloudPlayerTextViewState(restoredTextChapter, followsPlayback),
        )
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
        outState.putString("readAloudPlayerTextBook", playerState.bookUrl)
        outState.putInt("readAloudPlayerTextChapter", playerState.textView.chapterIndex)
        outState.putBoolean("readAloudPlayerTextFollows", playerState.textView.followsPlayback)
        super.onSaveInstanceState(outState)
    }

    private fun refreshSession(forceSettings: Boolean = false) {
        val readerBook = ReadBook.book
        val active = BaseReadAloudService.isRun && !BaseReadAloudService.activeBookUrl.isNullOrBlank()
        val bookUrl = if (active) BaseReadAloudService.activeBookUrl.orEmpty() else readerBook?.bookUrl.orEmpty()
        val chapterIndex = if (active) BaseReadAloudService.activeChapterIndex else readerBook?.durChapterIndex ?: -1
        val key = bookUrl to chapterIndex
        val changed = sessionKey != key
        val bookChanged = playerState.bookUrl != bookUrl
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
        // 重建只恢复同书的浏览状态；真实换书仍使用当前播放章。
        val restoreTextView = bookUrl.isNotBlank() && restoredTextBookUrl == bookUrl &&
            playerState.textView.chapterIndex >= 0
        if (bookUrl.isNotBlank()) restoredTextBookUrl = null
        val textView = when {
            bookChanged && !restoreTextView -> ReadAloudPlayerTextViewState(chapterIndex = chapterIndex)
            playerState.textView.followsPlayback -> playerState.textView.onPlaybackChapterChanged(chapterIndex)
            playerState.textView.chapterIndex < 0 -> ReadAloudPlayerTextViewState(chapterIndex = chapterIndex)
            else -> playerState.textView
        }
        val textTargetChanged = bookChanged || textView.chapterIndex != playerState.textView.chapterIndex
        if (textTargetChanged) {
            clearManualCorrectionUndo()
            textKey = null
            textGeneration++
            textJob?.cancel()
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
            hasActiveSession = active,
            textView = textView,
            textChapterTitle = if (textTargetChanged) {
                if (textView.chapterIndex == chapterIndex) {
                    if (active) BaseReadAloudService.activeChapterTitle.orEmpty() else knownBook?.durChapterTitle.orEmpty()
                } else ""
            } else playerState.textChapterTitle,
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
            paragraphs = if (textTargetChanged) emptyList() else playerState.paragraphs,
            currentSegmentKey = if (textTargetChanged) null else playerState.currentSegmentKey,
            manualAttributionIdentity = if (textTargetChanged) null else playerState.manualAttributionIdentity,
            castSpeakers = if (textTargetChanged) emptyList() else playerState.castSpeakers,
            textLoading = if (textTargetChanged) false else playerState.textLoading,
            textFailed = if (textTargetChanged) false else playerState.textFailed,
        )
        updateCurrentParagraph()
        if (changed) {
            currentBook = knownBook
            sessionKey = key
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
                    // 封面页也需要当前段的相邻段落；正文页返回时同步回填角色名册与纠正。
                    loadChapterText(force = forceSettings && playerState.page == ReadAloudPlayerPage.TEXT)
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
        val chapterIndex = playerState.textView.chapterIndex.takeIf { it >= 0 } ?: return
        val key = book.bookUrl to chapterIndex
        if (!force && textKey == key) return
        textKey = key
        val generation = ++textGeneration
        textJob?.cancel()
        playerState = playerState.copy(textLoading = true, textFailed = false)
        textJob = lifecycleScope.launch {
            try {
                val chapter = readAloudPlayerTextChapter(
                    playerGateway, book.bookUrl, chapterIndex, book.toReadAloudHint(),
                )
                if (playerState.bookUrl != key.first || playerState.textView.chapterIndex != key.second ||
                    textGeneration != generation
                ) return@launch
                val transcript = withContext(Dispatchers.IO) {
                    val sourceParagraphs = chapter?.paragraphs.orEmpty()
                    if (chapter == null) {
                        PlayerTranscriptSnapshot(emptyList(), null, emptyList())
                    } else {
                        val config = TtsCastStore.get(book.bookUrl)
                        val sourceIdentity = book.origin
                        val automaticIdentity = TtsCastChapterIdentity.create(
                            book.bookUrl, chapterIndex, sourceParagraphs.map { it.text },
                            sourceIdentity, TtsCastAnalyzer.modelFingerprint(), config.attributionRevision,
                        )
                        val manualIdentity = TtsCastManualChapterIdentity.create(
                            book.bookUrl, chapterIndex, sourceParagraphs.map { it.text }, sourceIdentity,
                        )
                        val automatic = if (config.enabled) TtsCastAttributionStore.read(automaticIdentity) else null
                        val manual = if (config.enabled) TtsCastAttributionStore.readManual(manualIdentity) else null
                        PlayerTranscriptSnapshot(
                            readAloudPlayerTranscript(
                                sourceParagraphs, config, automatic, automaticIdentity, manual, manualIdentity,
                                playerState.voiceLabel,
                            ),
                            manualIdentity,
                            config.speakers,
                        )
                    }
                }
                if (playerState.bookUrl != key.first || playerState.textView.chapterIndex != key.second ||
                    textGeneration != generation
                ) return@launch
                if (manualCorrectionUndo?.identity != transcript.manualIdentity) clearManualCorrectionUndo()
                // Empty text may be retried; avoid repeating the same failed query on each progress event.
                if (transcript.paragraphs.isEmpty()) textKey = null
                playerState = playerState.copy(
                    textChapterTitle = chapter?.title?.takeIf { it.isNotBlank() }
                        ?: playerState.chapterTitle.takeIf { playerState.textView.chapterIndex == playerState.chapterIndex }.orEmpty(),
                    paragraphs = transcript.paragraphs,
                    manualAttributionIdentity = transcript.manualIdentity,
                    castSpeakers = transcript.speakers,
                    textLoading = false,
                    textFailed = transcript.paragraphs.isEmpty(),
                )
                updateCurrentParagraph()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudPlayer: load chapter text failed", error)
                if (playerState.bookUrl == key.first && playerState.textView.chapterIndex == key.second &&
                    textGeneration == generation
                ) {
                    textKey = null
                    playerState = playerState.copy(textLoading = false, textFailed = true)
                }
            }
        }
    }

    private fun updateCurrentParagraph() {
        playerState = playerState.copy(
            currentParagraph = readAloudPlayerCurrentParagraph(
                playerState.paragraphs,
                playerState.progress,
                playerState.previewText,
                playerState.textView.chapterIndex,
            ),
            currentSegmentKey = readAloudPlayerCurrentSegment(
                playerState.paragraphs,
                playerState.progress,
                playerState.textView.chapterIndex,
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
            is ReadAloudPlayerAction.BrowseTextChapter -> browseTextChapter(action.chapterIndex)
            ReadAloudPlayerAction.StopFollowingText -> {
                playerState = playerState.copy(
                    textView = playerState.textView.copy(followsPlayback = false),
                )
            }
            ReadAloudPlayerAction.ReturnToPlaybackText -> returnTextToPlayback()
            is ReadAloudPlayerAction.PlayFromTextParagraph -> {
                if (action.chapterIndex == playerState.textView.chapterIndex &&
                    playerState.paragraphs.any { it.id == action.paragraphIndex } &&
                    !ReadAloud.startFromLocation(
                        this, playerState.bookUrl, action.chapterIndex, action.paragraphIndex,
                    )
                ) {
                    toastOnUi(R.string.read_aloud_player_book_changed)
                }
            }
            is ReadAloudPlayerAction.CorrectDialogueAttribution -> correctDialogueAttribution(action)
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

    private fun browseTextChapter(chapterIndex: Int) {
        if (chapterIndex !in 0 until playerState.chapterCount || chapterIndex == playerState.textView.chapterIndex) return
        clearManualCorrectionUndo()
        playerState = playerState.copy(
            textView = playerState.textView.browseTo(chapterIndex),
            textChapterTitle = "",
            paragraphs = emptyList(),
            currentParagraph = -1,
            currentSegmentKey = null,
            manualAttributionIdentity = null,
            castSpeakers = emptyList(),
            textLoading = false,
            textFailed = false,
        )
        loadChapterText(force = true)
    }

    private fun returnTextToPlayback() {
        val chapterIndex = playerState.chapterIndex.takeIf { it >= 0 } ?: return
        val changed = playerState.textView.chapterIndex != chapterIndex
        if (changed) clearManualCorrectionUndo()
        playerState = playerState.copy(
            textView = playerState.textView.returnToPlayback(chapterIndex),
            textChapterTitle = playerState.chapterTitle,
            paragraphs = if (changed) emptyList() else playerState.paragraphs,
            currentSegmentKey = if (changed) null else playerState.currentSegmentKey,
            manualAttributionIdentity = if (changed) null else playerState.manualAttributionIdentity,
            castSpeakers = if (changed) emptyList() else playerState.castSpeakers,
            textLoading = if (changed) false else playerState.textLoading,
            textFailed = if (changed) false else playerState.textFailed,
        )
        updateCurrentParagraph()
        if (changed) loadChapterText(force = true)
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

    private fun correctDialogueAttribution(action: ReadAloudPlayerAction.CorrectDialogueAttribution) {
        val bookUrl = playerState.bookUrl
        if (bookUrl.isBlank() || currentBook?.bookUrl != bookUrl ||
            action.identity != playerState.manualAttributionIdentity ||
            action.identity.chapterIndex != playerState.textView.chapterIndex ||
            playerState.paragraphs.none { paragraph -> paragraph.segments.any { it.key == action.key && it.key.dialogueIndex >= 0 } }
        ) return
        val current = playerState.paragraphs.asSequence().flatMap { it.segments.asSequence() }
            .singleOrNull { it.key == action.key } ?: return
        if ((action.override == null && current.manualKind == null) ||
            (action.override != null && current.manualKind == action.override.kind &&
                (action.override.kind != TtsCastManualKind.SPEAKER || current.speakerName == action.override.speakerName))
        ) return
        lifecycleScope.launch {
            manualCorrectionMutex.withLock {
                if (bookUrl != playerState.bookUrl || action.identity != playerState.manualAttributionIdentity) return@withLock
                try {
                    val receipt = withContext(Dispatchers.IO) {
                        val override = action.override
                        if (action.createSpeaker) {
                            val name = override?.speakerName?.trim()
                                ?: throw IllegalArgumentException("角色名称不能为空")
                            require(override.kind == TtsCastManualKind.SPEAKER &&
                                name.length in 1..80 && name.none(Char::isISOControl)) { "角色名称无效" }
                            val config = TtsCastStore.get(bookUrl)
                            if (config.speakers.none { it.name == name }) {
                                TtsCastStore.editSpeaker(bookUrl, null, name, emptyList())
                            }
                        }
                        TtsCastAttributionStore.updateManual(action.identity, action.key, override)
                    }
                    if (receipt != null && bookUrl == playerState.bookUrl &&
                        action.identity == playerState.manualAttributionIdentity && !isFinishing
                    ) {
                        showManualCorrectionUndo(receipt)
                        loadChapterText(force = true)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    AppLog.put("AppTag.ReadAloudPlayer: save sentence correction failed", error)
                    if (bookUrl == playerState.bookUrl && action.identity == playerState.manualAttributionIdentity) {
                        toastOnUi(R.string.read_aloud_player_speaker_save_failed)
                    }
                }
            }
        }
    }

    private fun showManualCorrectionUndo(receipt: TtsCastManualAttributionUndo) {
        clearManualCorrectionUndo()
        manualCorrectionUndo = receipt
        val snackbar = Snackbar.make(binding.root, R.string.read_aloud_player_speaker_saved, Snackbar.LENGTH_LONG)
            .setAction(R.string.tts_picker_voice_undo) { undoManualCorrection(receipt) }
        manualCorrectionSnackbar = snackbar
        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                if (manualCorrectionSnackbar === snackbar) {
                    manualCorrectionSnackbar = null
                    if (manualCorrectionUndo === receipt) manualCorrectionUndo = null
                }
            }
        })
        snackbar.show()
    }

    private fun dismissManualCorrectionSnackbar() {
        val snackbar = manualCorrectionSnackbar
        manualCorrectionSnackbar = null
        snackbar?.dismiss()
    }

    private fun clearManualCorrectionUndo() {
        manualCorrectionUndo = null
        dismissManualCorrectionSnackbar()
    }

    private fun undoManualCorrection(receipt: TtsCastManualAttributionUndo) {
        if (manualCorrectionUndo !== receipt) return
        manualCorrectionUndo = null
        dismissManualCorrectionSnackbar()
        lifecycleScope.launch {
            manualCorrectionMutex.withLock {
                try {
                    val undone = withContext(Dispatchers.IO) { TtsCastAttributionStore.undoManual(receipt) }
                    if (!undone) {
                        toastOnUi(R.string.read_aloud_player_speaker_undo_expired)
                    } else if (playerState.manualAttributionIdentity == receipt.identity && !isFinishing) {
                        loadChapterText(force = true)
                        Snackbar.make(binding.root, R.string.read_aloud_player_speaker_undone, Snackbar.LENGTH_SHORT).show()
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    AppLog.put("AppTag.ReadAloudPlayer: undo sentence correction failed", error)
                    toastOnUi(R.string.read_aloud_player_speaker_undo_expired)
                }
            }
        }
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
        clearManualCorrectionUndo()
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