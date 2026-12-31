package io.legado.app.ui.book.read.config

// 手动 DI：沿用现有 Repository/Gateway 与 Fragment Factory，不在宿主新增 DAO 查询。

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.ReadAloudPlayerRepository
import io.legado.app.data.repository.TtsPickerRepository
import io.legado.app.domain.model.TtsPickerBook
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.model.BookCover
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.ReadAloudProgress
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.observeEvent
import io.legado.app.utils.sendToClip
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 单个真实窗口承载听书快捷页与引擎管理，兼容旧的 Book 构造和摘要回调。 */
open class TtsEnginePickerDialog() : BaseComposeDialogFragment() {
    constructor(book: Book) : this(book, ReadAloudDrawerPage.ENGINES)

    constructor(book: Book, initialPage: ReadAloudDrawerPage, chapterIndex: Int? = null) : this() {
        arguments = Bundle().apply {
            putParcelable(ARG_BOOK, book)
            putString(ARG_PAGE, initialPage.name)
            chapterIndex?.let { putInt(ARG_CHAPTER, it) }
        }
    }

    protected open val defaultInitialPage: ReadAloudDrawerPage get() = ReadAloudDrawerPage.ENGINES
    override val rendersInOwnWindow = true
    private var targetBook by mutableStateOf<Book?>(null)
    private var drawer by mutableStateOf<ReadAloudDrawerState?>(null)
    private var chapterHint: Int? = null
    private var engineDraftGeneration by mutableStateOf(0)
    private var pendingEngineNavigation by mutableStateOf<ReadAloudDrawerState?>(null)
    private var engineApplying by mutableStateOf(false)
    private var engineNestedBack: (() -> Unit)? = null
    private val repository by lazy {
        val database = appDb
        TtsPickerRepository(database.bookDao, database.bookChapterDao, database.httpTTSDao,
            database, targetBook ?: argumentBook())
    }
    private val management get() = repository
    private val viewModel by viewModels<TtsEnginePickerViewModel> { TtsEnginePickerViewModelFactory(repository) }
    private val castViewModel by viewModels<TtsEnginePickerCastViewModel> { TtsEnginePickerCastViewModelFactory(repository) }
    private val parameterBridge by lazy {
        val database = appDb
        ReadAloudDrawerParameterBridge(requireContext().applicationContext,
            ReadAloudPlayerRepository(requireContext().applicationContext,
                database.bookDao, database.bookChapterDao, database.httpTTSDao),
            repository, { targetBook }, { chapterHint })
    }
    private val parameterHost by lazy { ReadAloudDrawerParameterHost(parameterBridge::read, parameterBridge::write) }
    private var parameterRefreshJob: Job? = null
    private var parameterSubmitJob: Job? = null
    private var parameterRefreshPending = false
    private var observedServiceOwner: Pair<Boolean, String?>? = null
    private val importDocument = registerForActivityResult(io.legado.app.ui.file.HandleFileContract()) { result ->
        result.uri?.let { uri -> importEngines(uri.toString()) }
    }
    private val exportDocument = registerForActivityResult(io.legado.app.ui.file.HandleFileContract()) { result ->
        io.legado.app.help.ExportResultHandler.handleExportResult(
            requireActivity() as androidx.appcompat.app.AppCompatActivity, result,
            { text -> requireContext().sendToClip(text) }, io.legado.app.utils.StringUtils.TTS_RULE)
    }
    private var editor by mutableStateOf<TtsScriptEditorState?>(null)
    private var managerError by mutableStateOf<String?>(null)
    private var managerBusy by mutableStateOf(false)

    @Suppress("DEPRECATION")
    private fun argumentBook(): Book? = arguments?.getParcelable(ARG_BOOK)
    private fun initialPage(): ReadAloudDrawerPage = ReadAloudDrawerPage.entries
        .firstOrNull { it.name == arguments?.getString(ARG_PAGE) } ?: defaultInitialPage

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        val argument = savedInstanceState?.getParcelable<Book>(ARG_BOOK) ?: argumentBook()
        targetBook = argument?.let { ReadBook.book?.takeIf { current -> current.bookUrl == it.bookUrl } ?: it }
        chapterHint = when {
            savedInstanceState?.containsKey(ARG_CHAPTER) == true -> savedInstanceState.getInt(ARG_CHAPTER)
            arguments?.containsKey(ARG_CHAPTER) == true -> arguments?.getInt(ARG_CHAPTER)
            else -> null
        }
        drawer = savedInstanceState?.getStringArrayList(STATE_PAGES)?.let(ReadAloudDrawerState::fromNames)
            ?: ReadAloudDrawerState(listOf(initialPage()))
        pendingEngineNavigation = savedInstanceState?.getStringArrayList(STATE_ENGINE_SUBMISSION)
            ?.let(ReadAloudDrawerState::fromNames)
        // 进程重建后的新 VM 没有挂起请求；旧 Bundle 不能把抽屉永久锁住。
        if (!viewModel.saveInFlight && viewModel.pendingSave == null) pendingEngineNavigation = null
        bindModels()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.pendingSave?.let { completeEngineSave(it) }
                    viewModel.saved.collect { saved ->
                        if (viewModel.pendingSave == saved) completeEngineSave(saved)
                    }
                }
                launch {
                    viewModel.state.collect { state ->
                        if (!state.saving && state.error != null && viewModel.pendingSave == null) pendingEngineNavigation = null
                    }
                }
                launch {
                    castViewModel.engineChanges.collect {
                        refreshEngineRoute(global = false)
                        viewModel.load(targetBook?.bookUrl)
                        parameterHost.invalidate()
                        refreshParameters()
                        notifySaved(targetBook?.bookUrl)
                    }
                }
                launch {
                    castViewModel.castChanges.collect { change ->
                        if (change.bookUrl != targetBook?.bookUrl) return@collect
                        if (BaseReadAloudService.isActiveBook(change.bookUrl)) {
                            ReadAloud.setTtsCastMode(requireContext(), change.bookUrl, change.enabled)
                        }
                        notifyTtsEngineSummary()
                        refreshParameters()
                    }
                }
                launch {
                    castViewModel.singleVoiceChanges.collect { change ->
                        if (change.bookUrl != targetBook?.bookUrl ||
                            change.engineKey != castViewModel.state.value.engineKey) return@collect
                        notifyTtsEngineSummary()
                        refreshParameters()
                        // 播放器接管原始凭据后才关闭；其他旧宿主保留目录中的撤销入口。
                        val callback = activity as? ReadAloudSingleVoiceChangeCallback
                        val receipt = change.voiceUndo
                        if (drawer?.page == ReadAloudDrawerPage.VOICE && callback != null && receipt != null) {
                            callback.onSingleVoiceSaved(receipt)
                            dismiss()
                        }
                    }
                }
            }
        }
    }

    private suspend fun completeEngineSave(saved: TtsEnginePickerSaved) {
        if (saved.bookUrl != targetBook?.bookUrl) {
            viewModel.acknowledgeSaved(saved)
            pendingEngineNavigation = null
            return
        }
        val submittedFrom = pendingEngineNavigation ?: drawer
        var completed = false
        engineApplying = true
        try {
            refreshEngineRoute(saved.global)
            castViewModel.refresh()
            parameterHost.invalidate()
            refreshParameters()
            notifySaved(saved.bookUrl)
            engineDraftGeneration++
            val next = submittedFrom?.engineSaved()
            if (next == null) dismissAllowingStateLoss() else drawer = next
            completed = true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            io.legado.app.constant.AppLog.put("AppTag.ReadAloudDrawerHost", error)
            managerError = error.localizedMessage ?: error.javaClass.simpleName
            completed = true
        } finally {
            if (completed) {
                viewModel.acknowledgeSaved(saved)
                pendingEngineNavigation = null
            }
            engineApplying = false
        }
    }

    private fun bindModels() {
        if (!viewModel.saveInFlight && viewModel.pendingSave == null && pendingEngineNavigation == null) {
            viewModel.load(targetBook?.bookUrl)
        }
        targetBook?.let { castViewModel.bind(it.bookUrl, currentChapterIndex(it)) }
        refreshParameters()
    }

    private fun currentChapterIndex(book: Book): Int = if (BaseReadAloudService.isActiveBook(book.bookUrl)) {
        BaseReadAloudService.activeChapterIndex.coerceAtLeast(0)
    } else chapterHint ?: book.durChapterIndex

    override fun onSaveInstanceState(outState: Bundle) {
        targetBook?.let { outState.putParcelable(ARG_BOOK, it) }
        chapterHint?.let { outState.putInt(ARG_CHAPTER, it) }
        drawer?.let { outState.putStringArrayList(STATE_PAGES, ArrayList(it.pages.map { page -> page.name })) }
        pendingEngineNavigation?.let {
            outState.putStringArrayList(STATE_ENGINE_SUBMISSION, ArrayList(it.pages.map { page -> page.name }))
        }
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    override fun onResume() {
        super.onResume()
        syncCastTarget()
        castViewModel.refresh(keepVoiceUndo = true)
        refreshParameters()
    }

    override fun onDestroyView() {
        parameterRefreshJob?.cancel()
        parameterSubmitJob?.cancel()
        parameterRefreshJob = null
        parameterSubmitJob = null
        parameterRefreshPending = false
        engineNestedBack = null
        parameterHost.invalidate()
        super.onDestroyView()
    }

    override fun observeLiveBus() {
        observeEvent<Int>(EventBus.ALOUD_STATE) {
            // 暂停/继续（包括试听先暂停正文）不改目录，避免刷新立刻打断试听。
            refreshParameters()
        }
        observeEvent<Int>(EventBus.READ_ALOUD_DS) {
            // 倒计时也发送此事件；仅刷新参数，不重建正在试听的目录与引擎。
            refreshParameters()
        }
        observeEvent<ReadAloudProgress>(EventBus.READ_ALOUD_PROGRESS) {
            // 段落高频推进不反复加载声音目录；只有章节/会话变化影响参数上限。
            val snapshot = parameterHost.state.value.snapshot
            if (snapshot?.chapterIndex != BaseReadAloudService.activeChapterIndex ||
                snapshot?.activeBookUrl != BaseReadAloudService.activeBookUrl) refreshParameters()
        }
    }

    private fun syncCastTarget() {
        val book = targetBook ?: return
        // VM 区分书级保存与章节分析，宿主每次只上报当前章节。
        castViewModel.bind(book.bookUrl, currentChapterIndex(book))
    }

    private fun refreshParameters() {
        if (view == null || targetBook == null) return
        syncCastTarget()
        val owner = BaseReadAloudService.isRun to BaseReadAloudService.activeBookUrl
        if (observedServiceOwner != null && observedServiceOwner != owner) parameterHost.invalidate()
        observedServiceOwner = owner
        if (parameterRefreshJob?.isActive == true) {
            parameterRefreshPending = true
            return
        }
        parameterRefreshJob = viewLifecycleOwner.lifecycleScope.launch {
            do {
                parameterRefreshPending = false
                parameterHost.refresh()
            } while (parameterRefreshPending)
        }
    }

    private fun submitParameter(key: String, command: ReadAloudDrawerParameterCommand) {
        if (hostBusy() || parameterSubmitJob?.isActive == true) return
        parameterSubmitJob = viewLifecycleOwner.lifecycleScope.launch {
            val applied = parameterHost.submit(key, command)
            if (applied) {
                if (command is ReadAloudDrawerParameterCommand.Mode) castViewModel.refresh()
                notifyTtsEngineSummary()
            }
            // 写入期间服务归属失效也要在锁释放后补读，恢复可用的 sessionKey。
            parameterHost.refresh()
        }
    }

    private fun hostBusy(): Boolean = managerBusy || engineApplying || pendingEngineNavigation != null ||
        viewModel.saveInFlight || viewModel.pendingSave != null || castViewModel.state.value.busy || castViewModel.state.value.analyzing ||
        castViewModel.state.value.localAnalyzing ||
        parameterHost.state.value.submitting || parameterSubmitJob?.isActive == true

    private inline fun whenIdle(action: () -> Unit) {
        if (!hostBusy()) action()
    }

    private fun saveEngine(entry: io.legado.app.domain.model.TtsPickerEngine?, global: Boolean, voiceId: String) {
        if (hostBusy() || drawer?.page != ReadAloudDrawerPage.ENGINES) return
        // 在异步持久化前记录调用栈；完成时不读取可能已经改变的导航意图。
        pendingEngineNavigation = drawer
        if (!viewModel.trySave(entry, global, voiceId)) pendingEngineNavigation = null
    }

    private fun openPage(page: ReadAloudDrawerPage) {
        if (hostBusy()) return
        drawer = (drawer ?: ReadAloudDrawerState()).open(page)
        if (page == ReadAloudDrawerPage.ENGINES) viewModel.load(targetBook?.bookUrl)
        if (page == ReadAloudDrawerPage.VOICE || page == ReadAloudDrawerPage.CAST) {
            syncCastTarget()
            castViewModel.refresh(keepVoiceUndo = true)
        }
        refreshParameters()
    }

    private fun backWithinWindow() {
        if (hostBusy()) return
        if (editor != null) { editor = null; managerError = null; return }
        if (drawer?.page == ReadAloudDrawerPage.ENGINES) engineNestedBack?.let { it(); return }
        val cast = castViewModel.state.value
        if (drawer?.page == ReadAloudDrawerPage.CAST) {
            when {
                cast.voiceTarget != null -> { castViewModel.selectVoice(null); return }
                cast.speakerEditor != null -> { castViewModel.updateSpeakerEditor(null); return }
                cast.aiConfirmation != null -> { castViewModel.confirmAiMode(null); return }
                cast.clearConfirmation -> { castViewModel.confirmClear(false); return }
            }
        }
        val next = drawer?.back()
        if (next == null) dismiss() else {
            drawer = next
            if (next.page == ReadAloudDrawerPage.VOICE || next.page == ReadAloudDrawerPage.CAST) {
                syncCastTarget()
                castViewModel.refresh(keepVoiceUndo = true)
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    override fun DialogContent() {
        val navigation = drawer ?: return
        val currentBook = targetBook
        val pickerState by viewModel.state.collectAsStateWithLifecycle()
        val castState by castViewModel.state.collectAsStateWithLifecycle()
        val parameters by parameterHost.state.collectAsStateWithLifecycle()
        val busy = managerBusy || engineApplying || pendingEngineNavigation != null || pickerState.saving ||
            castState.busy || castState.analyzing || castState.localAnalyzing || parameters.submitting
        val pickerUiState = pickerState.copy(saving = busy)
        val castUiState = castState.copy(busy = busy,
            error = parameterError(parameters) ?: castState.error)
        SideEffect { isCancelable = !busy }
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        val imeVisible = WindowInsets.isImeVisible
        val requestBack: () -> Unit = {
            if (!hostBusy()) {
                keyboard?.hide()
                focus.clearFocus()
                if (!imeVisible) backWithinWindow()
            }
        }
        val coverPath = if (BaseReadAloudService.isActiveBook(currentBook?.bookUrl)) {
            BaseReadAloudService.activeBookCover ?: currentBook?.let(BookCover::getDisplayCover)
        } else currentBook?.let(BookCover::getDisplayCover)
        ReadAloudImmersiveTheme(coverPath, currentBook?.origin) {
            val themeContext = LocalReadAloudImmersiveContext.current
            SideEffect {
                currentBook?.let { themeContext?.bindBook(ReadAloudPlayerState(
                    bookUrl = it.bookUrl, bookName = it.name, bookAuthor = it.author,
                    coverPath = coverPath, sourceOrigin = it.origin)) }
            }
            BackHandler(onBack = requestBack)
            val holder = rememberSaveableStateHolder()
            val parameterTitle = when (navigation.page) {
                ReadAloudDrawerPage.MODE -> R.string.tts_parameters_v10_mode
                ReadAloudDrawerPage.SPEED -> R.string.tts_parameters_v10_speed
                ReadAloudDrawerPage.TIMER -> R.string.tts_parameters_v10_timer
                else -> null
            }
            val drawerHeight = (LocalConfiguration.current.screenHeightDp * 0.86f).dp
            // 长列表保留完整窗口，快捷参数只占内容所需的高度，超高时由表单滚动。
            val panelSize = if (parameterTitle == null) Modifier.height(drawerHeight)
            else Modifier.heightIn(max = drawerHeight)
            Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().then(panelSize)
                    .imePadding().navigationBarsPadding()
                    .padding(horizontal = AppDimens.panelHorizontalPadding, vertical = AppDimens.bookInfoSmallSpacing),
                    verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = requestBack, enabled = !busy,
                            modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack,
                                stringResource(R.string.tts_parameters_v10_back),
                                Modifier.size(AppDimens.panelRowIconSize))
                        }
                        Column(Modifier.weight(1f)) {
                            if (parameterTitle != null) Text(stringResource(parameterTitle),
                                style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = currentBook?.name ?: stringResource(R.string.speak_engine),
                                style = if (parameterTitle == null) MaterialTheme.typography.titleMedium
                                else MaterialTheme.typography.labelMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { whenIdle { dismiss() } }, enabled = !busy) { Text(stringResource(R.string.close)) }
                    }
                    managerError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (managerBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    holder.SaveableStateProvider("${currentBook?.bookUrl}:${navigation.page}:$engineDraftGeneration") {
                        Box(Modifier.weight(1f, fill = parameterTitle == null).fillMaxWidth()) {
                            val editing = editor
                            if (editing != null) {
                                TtsScriptEditorPanel(editing, managerBusy, managerError,
                                    onChange = { value -> whenIdle { editor = value } }, onBack = requestBack,
                                    onSave = { saveScript(editing) })
                            } else when (navigation.page) {
                                ReadAloudDrawerPage.ENGINES -> TtsEnginePickerScreen(pickerUiState,
                                    currentBook?.let { TtsPickerBook(it.bookUrl, it.name) }, TtsEnginePickerActions(
                                        onSave = ::saveEngine,
                                        onManage = ::showManagement,
                                        onLogin = { id -> whenIdle { startActivity<SourceLoginActivity> {
                                            putExtra("type", "httpTts"); putExtra("key", id.toString())
                                        } } },
                                        onRetry = { whenIdle { viewModel.load(targetBook?.bookUrl) } },
                                        onClose = { whenIdle { dismiss() } }, onVoices = viewModel::loadVoices,
                                        onBack = requestBack,
                                        onNestedBack = { engineNestedBack = it }), embedded = true)
                                ReadAloudDrawerPage.VOICE -> ReadAloudSingleVoicePanel(castUiState,
                                    onSelect = { id -> whenIdle { castViewModel.saveSingleVoice(id) } },
                                    onEngine = { openPage(ReadAloudDrawerPage.ENGINES) },
                                    onUndo = { whenIdle { castViewModel.undoVoice() } },
                                    onDismissUndo = { whenIdle { castViewModel.dismissVoiceUndo() } },
                                    onRetry = { whenIdle { syncCastTarget(); castViewModel.refresh(keepVoiceUndo = true) } })
                                ReadAloudDrawerPage.CAST -> TtsCastConfigScreen(castUiState,
                                    castActions(parameters.sessionKey), onBack = requestBack)
                                ReadAloudDrawerPage.MODE, ReadAloudDrawerPage.SPEED, ReadAloudDrawerPage.TIMER -> {
                                    val page = when (navigation.page) {
                                        ReadAloudDrawerPage.SPEED -> ReadAloudParameterPage.SPEED
                                        ReadAloudDrawerPage.TIMER -> ReadAloudParameterPage.TIMER
                                        else -> ReadAloudParameterPage.MODE
                                    }
                                    val snapshot = parameters.snapshot
                                    val key = parameters.sessionKey
                                    ReadAloudParameterPanel(state = ReadAloudParameterState(
                                        sessionKey = key, page = page,
                                        multiVoice = snapshot?.multiVoice ?: castState.cast.enabled,
                                        multiVoiceSupported = snapshot?.multiVoiceSupported == true,
                                        modeChanging = parameters.submitting,
                                        speedProgress = snapshot?.speedProgress ?: AppConfig.ttsSpeechRate,
                                        followsSystemSpeed = snapshot?.followsSystemSpeed ?: AppConfig.ttsFlowSys,
                                        systemSpeedProgress = AppConfig.defaultSpeechRate,
                                        timerMinutes = snapshot?.timerMinutes ?: 0,
                                        timerChapters = snapshot?.timerChapters ?: 0,
                                        defaultTimerMinutes = snapshot?.defaultTimerMinutes ?: AppConfig.ttsTimer,
                                        chapterIndex = snapshot?.chapterIndex ?: -1,
                                        chapterCount = snapshot?.chapterCount ?: 0,
                                        engineLabel = snapshot?.engineLabel.orEmpty(),
                                        canChooseEngine = !busy,
                                        submitting = busy || key.isEmpty() || snapshot?.controlsTarget != true,
                                        errorMessage = parameterError(parameters) ?: if (snapshot != null && !snapshot.controlsTarget)
                                            stringResource(R.string.tts_cast_apply_not_reading) else null),
                                        onMode = { submitParameter(key, ReadAloudDrawerParameterCommand.Mode(it)) },
                                        onSpeed = { follow, progress -> submitParameter(key, ReadAloudDrawerParameterCommand.Speed(follow, progress)) },
                                        onTimerMinutes = { submitParameter(key, ReadAloudDrawerParameterCommand.Minutes(it)) },
                                        onTimerChapters = { submitParameter(key, ReadAloudDrawerParameterCommand.Chapters(it)) },
                                        onSaveDefaultTimer = { submitParameter(key, ReadAloudDrawerParameterCommand.DefaultTimer(it)) },
                                        onBack = requestBack,
                                        onEngine = { openPage(ReadAloudDrawerPage.ENGINES) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun parameterError(state: ReadAloudDrawerParameterHostState): String? = when (state.issue) {
        ReadAloudDrawerParameterIssue.SESSION_CHANGED, ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION ->
            stringResource(R.string.tts_cast_apply_not_reading)
        ReadAloudDrawerParameterIssue.UNSUPPORTED_MODE -> stringResource(R.string.tts_parameters_v10_multi_unsupported)
        ReadAloudDrawerParameterIssue.SPEED_RANGE -> stringResource(R.string.tts_parameters_v10_speed_hint)
        ReadAloudDrawerParameterIssue.MINUTES_RANGE -> stringResource(R.string.tts_parameters_v10_minutes_error)
        ReadAloudDrawerParameterIssue.CHAPTERS_RANGE -> stringResource(R.string.tts_parameters_v10_chapters_error,
            ReadAloudParameterRules.remainingChapters(state.snapshot?.chapterIndex ?: -1, state.snapshot?.chapterCount ?: 0))
        null -> state.error
    }

    private fun castActions(key: String) = TtsEnginePickerCastActions(
        onEnabled = { submitParameter(key, ReadAloudDrawerParameterCommand.Mode(it)) },
        onBuiltin = { whenIdle { castViewModel.switchToBuiltin() } },
        onPicker = { openPage(ReadAloudDrawerPage.ENGINES) },
        onAiSettings = { whenIdle { startActivity<ConfigActivity> { putExtra("configTag", ConfigTag.AI_CONFIG) } } },
        onAiMode = { bookUrl, mode, shown ->
            // 此操作属于整本书。分析中只能收紧，具体范围由 VM 再核对。
            if (bookUrl == targetBook?.bookUrl && (!hostBusy() || castViewModel.state.value.analyzing)) {
                castViewModel.setAiMode(bookUrl, mode, shown)
            }
        },
        onConfirmAiMode = { dialog ->
            if (dialog == null || (dialog is TtsCastAiDialog.Confirm && dialog.bookUrl == targetBook?.bookUrl && !hostBusy())) {
                castViewModel.confirmAiMode(dialog)
            }
        },
        onAnalyze = { force -> whenIdle { syncCastTarget(); castViewModel.analyze(force) } },
        onAnalyzeLocal = { whenIdle { syncCastTarget(); castViewModel.analyzeLocal() } },
        onAssign = { whenIdle { castViewModel.assignVoices() } },
        onVoiceTarget = { target -> whenIdle { castViewModel.selectVoice(target) } },
        onSaveVoice = { id -> whenIdle { castViewModel.saveVoice(id) } },
        onExpand = { name -> whenIdle { castViewModel.expand(name) } },
        onKind = { name, kind -> whenIdle { castViewModel.setKind(name, kind) } },
        onRemove = { name -> whenIdle { castViewModel.remove(name) } },
        onClearConfirm = { confirm -> whenIdle { castViewModel.confirmClear(confirm) } },
        onClear = { whenIdle { castViewModel.clear() } },
        onApply = { whenIdle { applyCastNow() } },
        onRetry = { whenIdle { syncCastTarget(); castViewModel.refresh(keepVoiceUndo = true); refreshParameters() } },
        onEditSpeaker = { name -> whenIdle { castViewModel.editSpeaker(name) } },
        onSpeakerEditor = { value -> whenIdle { castViewModel.updateSpeakerEditor(value) } },
        onSaveSpeaker = { whenIdle { castViewModel.saveSpeaker() } },
        onSaveSingleVoice = { id -> whenIdle { castViewModel.saveSingleVoice(id) } },
        onUndoVoice = { whenIdle { castViewModel.undoVoice() } },
        onDismissVoiceUndo = { whenIdle { castViewModel.dismissVoiceUndo() } })

    private fun applyCastNow() {
        val book = targetBook ?: return
        val state = castViewModel.state.value
        if (!BaseReadAloudService.isActiveBook(book.bookUrl)) {
            activity?.toastOnUi(getString(R.string.tts_cast_apply_not_reading)); return
        }
        if (state.kind == TtsPickerEngineKind.SYSTEM) {
            activity?.toastOnUi(getString(R.string.tts_picker_cast_system_hint)); return
        }
        submitParameter(parameterHost.state.value.sessionKey, ReadAloudDrawerParameterCommand.Mode(state.cast.enabled))
    }

    private suspend fun refreshEngineRoute(global: Boolean) {
        val reader = ReadBook.book ?: return
        val affectsReader = reader.bookUrl == targetBook?.bookUrl || (global && reader.getTtsEngine() == null)
        // 已在另一书的服务不能被旧书管理页停止。
        if (affectsReader && (!BaseReadAloudService.isRun || BaseReadAloudService.isActiveBook(reader.bookUrl))) {
            withContext(Dispatchers.IO) { ReadAloud.upReadAloudClass() }
        }
    }

    private fun notifySaved(bookUrl: String?) {
        notifyTtsEngineSummary()
        parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply { putString("bookUrl", bookUrl) })
        activity?.toastOnUi(getString(R.string.tts_picker_saved))
    }

    /** 同书就地转页；不同书由 show 关闭旧宿主后创建带正确 fallback 的实例。 */
    private fun requestOpen(page: ReadAloudDrawerPage, chapterIndex: Int?) {
        if (hostBusy()) return
        if (chapterIndex != null) chapterHint = chapterIndex
        openPage(page)
    }

    private fun isFor(book: Book?): Boolean =
        (targetBook ?: argumentBook())?.bookUrl == book?.bookUrl

    /** 兼容旧 showDialogFragment 调用，新 Activity 使用 companion show。 */
    override fun show(manager: FragmentManager, tag: String?) {
        if (manager.isStateSaved || manager.isDestroyed) return
        val existing = findDrawer(manager)
        if (existing != null) {
            if (existing.isFor(argumentBook())) {
                existing.requestOpen(initialPage(), arguments?.takeIf { it.containsKey(ARG_CHAPTER) }?.getInt(ARG_CHAPTER))
                return
            }
            if (existing.hostBusy()) return
            existing.dismissNow()
        }
        showNow(manager, TAG)
    }

    private fun showManagement(entry: io.legado.app.domain.model.TtsPickerEngine?) {
        if (hostBusy()) return
        val items = if (entry == null) listOf(
            getString(R.string.tts_manager_import), getString(R.string.import_local),
            getString(R.string.tts_manager_add_http), getString(R.string.tts_manager_export_all),
            getString(R.string.tts_manager_defaults), getString(R.string.tts_manager_search),
            getString(R.string.tts_manager_clear_cache),
        ) else if (entry.kind == io.legado.app.domain.model.TtsPickerEngineKind.BUILTIN) {
            listOf(getString(R.string.tts_manager_copy_builtin), getString(R.string.export))
        } else buildList {
            add(getString(R.string.edit)); add(getString(R.string.export)); add(getString(R.string.delete))
            if (entry.kind == io.legado.app.domain.model.TtsPickerEngineKind.SCRIPT) {
                add(getString(if (entry.enabled) R.string.tts_manager_disable else R.string.tts_manager_enable))
            }
        }
        requireContext().selector(entry?.name ?: getString(R.string.speak_engine), items) { _, index ->
            if (hostBusy()) return@selector
            if (entry == null) when (index) {
                0 -> {
                    editor = TtsScriptEditorState(importing = true)
                    managerError = null
                }
                1 -> importDocument.launch {
                    mode = io.legado.app.ui.file.HandleFileContract.FILE
                    allowExtensions = arrayOf("js", "json", "txt")
                }
                2 -> showDialogFragment(HttpTtsEditDialog())
                3 -> exportEngines(null)
                4 -> manage { management.importDefaults(); viewModel.load(targetBook?.bookUrl) }
                5 -> showDialogFragment(SpeakEngineContentSearchDialog())
                6 -> manage {
                    management.clearAudioCache()
                    activity?.toastOnUi(getString(R.string.clear_cache_success))
                }
            } else when (index) {
                3 -> manage {
                    management.setScriptEnabled(entry)
                    viewModel.load(targetBook?.bookUrl)
                }
                0 -> if (entry.kind == io.legado.app.domain.model.TtsPickerEngineKind.HTTP) {
                    showDialogFragment(HttpTtsEditDialog(requireNotNull(entry.value).toLong()))
                } else manage {
                    editor = TtsScriptEditorState(key = entry.key, script = management.exportEngines(entry),
                        importing = entry.kind == io.legado.app.domain.model.TtsPickerEngineKind.BUILTIN)
                }
                1 -> exportEngines(entry)
                2 -> if (entry.key == viewModel.state.value.selectedKey || entry.key == "builtin") {
                    managerError = getString(R.string.tts_manager_remove_active)
                } else requireContext().alert(R.string.delete) {
                    setMessage(getString(R.string.sure_del) + "\n" + entry.name)
                    noButton()
                    yesButton { manage { management.removeEngine(entry); viewModel.load(targetBook?.bookUrl) } }
                }
            }
        }
    }

    private fun exportEngines(entry: io.legado.app.domain.model.TtsPickerEngine?) = manage {
        val text = management.exportEngines(entry)
        exportDocument.launch {
            mode = io.legado.app.ui.file.HandleFileContract.EXPORT
            val script = entry?.kind == io.legado.app.domain.model.TtsPickerEngineKind.SCRIPT ||
                entry?.kind == io.legado.app.domain.model.TtsPickerEngineKind.BUILTIN
            fileData = io.legado.app.ui.file.HandleFileContract.FileData(
                if (script) "tts_engine.js" else "tts_engines.json", text.toByteArray(),
                if (script) "text/javascript" else "application/json")
        }
    }

    private fun saveScript(draft: TtsScriptEditorState) {
        if (draft.importing) importEngines(draft.script, draft.overwrite)
        else manage {
            management.updateScript(draft.key, draft.script)
            editor = null
            viewModel.load(targetBook?.bookUrl)
            viewModel.loadVoices(draft.key, true)
        }
    }

    private fun importEngines(input: String, overwrite: Boolean = false) = manage {
        val text = withContext(Dispatchers.IO) {
            when {
                input.startsWith("content://") -> requireContext().contentResolver.openInputStream(android.net.Uri.parse(input))
                    ?.bufferedReader()?.use { reader ->
                        val text = reader.readTextLimited(2 * 1024 * 1024)
                        text
                    } ?: error("无法读取文件")
                input.startsWith("https://") || input.startsWith("http://") ->
                    io.legado.app.help.tts.resource.TtsResourceRepository.downloadImport(input)
                else -> input
            }
        }
        if (management.isHttpImport(text)) {
            // HTTP 保留原来的逐项预览、勾选与编辑；这只是专用导入操作，共用引擎管理列表。
            showDialogFragment(io.legado.app.ui.association.ImportHttpTtsDialog(text))
        } else management.importEngines(text, overwrite)
        editor = null
        viewModel.load(targetBook?.bookUrl)
    }

    private fun java.io.Reader.readTextLimited(limit: Int): String {
        val out = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            require(out.length + count <= limit) { "导入内容超过 2 MB" }
            out.append(buffer, 0, count)
        }
        return out.toString()
    }

    private fun manage(block: suspend () -> Unit) {
        if (hostBusy()) return
        managerBusy = true
        managerError = null
        viewLifecycleOwner.lifecycleScope.launch {
            try { block() }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) {
                io.legado.app.constant.AppLog.put("AppTag.TtsEngineManager", error)
                managerError = error.localizedMessage ?: error.javaClass.simpleName
            } finally {
                managerBusy = false
                // 导入、更新、启停及库操作共用出口，声音目录与试听都读取最新脚本。
                syncCastTarget()
                castViewModel.refresh(keepVoiceUndo = true)
                refreshParameters()
            }
        }
    }


    companion object {
        const val RESULT_KEY = "tts_engine_picker_saved"
        const val TAG = "read_aloud_unified_drawer"
        private const val ARG_BOOK = "book"
        private const val ARG_PAGE = "readAloudDrawerPage"
        private const val ARG_CHAPTER = "chapterIndex"
        private const val STATE_PAGES = "readAloudDrawerPages"
        private const val STATE_ENGINE_SUBMISSION = "readAloudEngineSubmissionPages"

        /**
         * Activity 的幂等入口，应传 supportFragmentManager；状态已保存时不提交丢状态事务。
         * showNow 使同一帧的第二次点击立即找到实例；旧角色桥也会被复用。
         */
        @JvmStatic
        @JvmOverloads
        fun show(manager: FragmentManager, book: Book,
            initialPage: ReadAloudDrawerPage = ReadAloudDrawerPage.ENGINES,
            chapterIndex: Int? = null): TtsEnginePickerDialog? {
            if (manager.isStateSaved || manager.isDestroyed) return null
            val existing = findDrawer(manager)
            if (existing != null) {
                if (existing.isFor(book)) {
                    existing.requestOpen(initialPage, chapterIndex)
                    return existing
                }
                if (existing.hostBusy()) return existing
                existing.dismissNow()
            }
            return TtsEnginePickerDialog(book, initialPage, chapterIndex).also { it.showNow(manager, TAG) }
        }

        private fun findDrawer(manager: FragmentManager): TtsEnginePickerDialog? {
            manager.fragments.filterIsInstance<TtsEnginePickerDialog>().firstOrNull { !it.isRemoving }?.let { return it }
            for (fragment in manager.fragments) {
                if (fragment.isAdded) findDrawer(fragment.childFragmentManager)?.let { return it }
            }
            return null
        }
    }
}

/** 逐级寻找原回调，兼容播放器位于父 Fragment 的情况。 */
internal fun Fragment.notifyTtsEngineSummary() {
    val callback = generateSequence(parentFragment) { it.parentFragment }
        .filterIsInstance<SpeakEngineDialog.CallBack>().firstOrNull()
        ?: activity as? SpeakEngineDialog.CallBack
    callback?.upSpeakEngineSummary()
}


/** 单人换声成功后，将数据层原始凭据交给播放器；失败不发送此回调。 */
internal interface ReadAloudSingleVoiceChangeCallback {
    fun onSingleVoiceSaved(receipt: io.legado.app.domain.model.TtsPickerVoiceUndo)
}
