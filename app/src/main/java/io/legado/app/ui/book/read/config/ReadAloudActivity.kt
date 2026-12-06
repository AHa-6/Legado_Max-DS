package io.legado.app.ui.book.read.config

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.BookType
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.ReadAloudPlayerRepository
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
    SpeakEngineDialog.CallBack {

    override val binding by viewBinding(ActivityReadAloudBinding::inflate)
    private var playerState by mutableStateOf(ReadAloudPlayerState())
    private var currentBook: Book? = null
    private var sessionJob: Job? = null
    private var textJob: Job? = null
    private var sessionKey: Pair<String, Int>? = null
    private var textKey: Pair<String, Int>? = null
    private var tocBookUrl: String? = null
    private var ready = false
    private val settings by lazy { ReadAloudPlayerSettings(this) { refreshSession(forceSettings = true) } }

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
            textJob?.cancel()
        }
        if (bookUrl.isBlank()) {
            currentBook = null
            sessionJob?.cancel()
            return
        }
        if (changed || forceSettings) {
            sessionJob?.cancel()
            sessionJob = lifecycleScope.launch {
                try {
                    val session = readAloudPlayerSession(
                        playerGateway, bookUrl, fallback?.toReadAloudHint(),
                    ) ?: return@launch
                    if (sessionKey != key) return@launch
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
                    updateCurrentParagraph()
                    if (playerState.page == ReadAloudPlayerPage.TEXT) loadChapterText()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    AppLog.put("AppTag.ReadAloudPlayer: load session failed", error)
                    toastOnUi(R.string.read_aloud_player_load_failed)
                }
            }
        } else if (playerState.page == ReadAloudPlayerPage.TEXT) loadChapterText()
    }

    private fun loadChapterText(force: Boolean = false) {
        val book = currentBook?.takeIf { it.bookUrl == playerState.bookUrl } ?: return
        val chapterIndex = playerState.chapterIndex.takeIf { it >= 0 } ?: return
        val key = book.bookUrl to chapterIndex
        if (!force && textKey == key) return
        textKey = key
        textJob?.cancel()
        playerState = playerState.copy(textLoading = true, textFailed = false)
        textJob = lifecycleScope.launch {
            try {
                val paragraphs = readAloudPlayerParagraphs(
                    playerGateway, book.bookUrl, chapterIndex, book.toReadAloudHint(),
                )
                if (sessionKey != key) return@launch
                playerState = playerState.copy(paragraphs = paragraphs, textLoading = false)
                updateCurrentParagraph()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudPlayer: load chapter text failed", error)
                if (sessionKey == key) playerState = playerState.copy(textLoading = false, textFailed = true)
            }
        }
    }

    private fun updateCurrentParagraph() {
        val progress = playerState.progress
        val paragraphs = playerState.paragraphs
        val preview = playerState.previewText
        val index = when {
            paragraphs.isEmpty() -> -1
            // 多人服务发布的也是原段落下标；角色子单元保留 paragraphIndex。
            progress?.kind == ReadAloudProgress.Kind.PARAGRAPH && progress.total == paragraphs.size -> progress.position
            preview.isNotBlank() -> paragraphs.filter { it.text.contains(preview) }.singleOrNull()?.id ?: -1
            else -> -1
        }
        playerState = playerState.copy(currentParagraph = index)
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
                Command.TIMER -> settings.showTimer(playerState.chapterIndex, playerState.chapterCount)
                Command.SPEED -> settings.showSpeed()
                Command.ENGINE -> currentBook?.let { showDialogFragment(TtsEnginePickerDialog(it)) }
                Command.VOICE -> if (playerState.multiVoice) showCast() else currentBook?.let { showDialogFragment(TtsEnginePickerDialog(it)) }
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

    private fun showCast() {
        currentBook?.let { showDialogFragment(TtsCastConfigDialog(it, playerState.chapterIndex.coerceAtLeast(0))) }
    }

    /**
     * 单音色 / 多角色切换。
     *
     * 行为与旧版首屏的模式卡一致：先校验「当前引擎是否支持多角色」（系统 TTS 不支持），
     * 再写 Store + 通知服务切模式。这里只是把入口从首屏挪进菜单，逻辑本身不动，
     * 免得摘掉入口时把 `changeMode` 的兼容处理也一起丢了。
     */
    private fun showModeSelector() {
        val single = getString(R.string.tts_cast_single_mode)
        val multi = getString(R.string.tts_cast_multi_mode)
        // 当前模式用前缀勾选：AndroidSelectors 没有单选态重载，前缀是仓库里既有的做法
        // （TtsEnginePickerScreen 的作用范围选择也是同样写法）。
        val items = arrayListOf(
            (if (!playerState.multiVoice) "✓ " else "") + single,
            (if (playerState.multiVoice) "✓ " else "") + multi,
        )
        selector(getString(R.string.tts_cast_mode), items) { _, index ->
            val target = index == 1
            if (target == playerState.multiVoice) return@selector
            if (target && !playerState.multiVoiceSupported) {
                toastOnUi(R.string.tts_picker_cast_system_hint)
                return@selector
            }
            changeMode(target)
        }
    }

    private fun openChapterList() {
        val book = currentBook ?: return
        tocBookUrl = book.bookUrl
        tocActivity.launch(book.bookUrl)
    }

    private fun showMore() {
        selector(getString(R.string.setting), listOf(
            getString(R.string.setting), getString(R.string.read_aloud_player_manage_engines),
            getString(R.string.stop), getString(R.string.to_backstage),
        )) { _, index ->
            when (index) {
                0 -> showDialogFragment<ReadAloudConfigDialog>()
                1 -> showDialogFragment(SpeakEngineDialog())
                2 -> onPlayerAction(Command.STOP)
                3 -> finish()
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