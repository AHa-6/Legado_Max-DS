package io.legado.app.ui.book.read

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.get
import androidx.core.view.size
import androidx.lifecycle.lifecycleScope
import com.jaredrummler.android.colorpicker.ColorPickerDialogListener
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.IntentData
import io.legado.app.help.TTS
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.removeType
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadTipConfig
import io.legado.app.help.config.ShareNoteTemplateManager
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.review.ReviewAutoCache
import io.legado.app.help.review.ReviewSnapshot
import io.legado.app.help.review.ReviewSnapshotStore
import io.legado.app.help.source.getSourceType
import io.legado.app.help.storage.Backup
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.jsSource.JsSourceEngine
import io.legado.app.model.localBook.MobiFile
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.receiver.TimeBatteryReceiver
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.bookmark.BookmarkDialog
import io.legado.app.ui.book.changesource.ChangeBookSourceDialog
import io.legado.app.ui.book.changesource.ChangeChapterSourceDialog
import io.legado.app.ui.book.info.AiChapterPurifyDialog
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.book.read.config.AutoReadDialog
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.BG_COLOR
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.TEXT_ACCENT_COLOR
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.TEXT_COLOR
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.UNDERLINE_COLOR
import io.legado.app.ui.book.read.config.highlight.HighlightRuleConfigDialog
import io.legado.app.ui.book.read.config.MoreConfigDialog
import io.legado.app.ui.book.read.config.ReadAloudActivity
import io.legado.app.ui.book.read.config.ReadAloudDialog
import io.legado.app.ui.book.read.config.ReadStyleDialog
import io.legado.app.ui.book.read.config.ReviewCacheDialog
import io.legado.app.ui.ai.chat.AiChatActivity
import io.legado.app.ui.book.read.config.TipConfigDialog.Companion.TIP_COLOR
import io.legado.app.ui.book.read.config.TipConfigDialog.Companion.TIP_DIVIDER_COLOR
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.read.page.delegate.ScrollPageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.ui.book.searchContent.SearchContentActivity
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.toc.ReadCatalogDialog
import io.legado.app.ui.book.toc.ReadCatalogStyle
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.book.toc.rule.TxtTocRuleDialog
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.dict.DictDialog
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.replace.ReplaceRuleActivity
import io.legado.app.ui.replace.edit.ReplaceEditActivity
import io.legado.app.ui.widget.PopupAction
import io.legado.app.ui.widget.dialog.BottomWebViewDialog
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.ACache
import io.legado.app.utils.Debounce
import io.legado.app.utils.LogUtils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.applyOpenTint
import io.legado.app.utils.applyTint
import io.legado.app.utils.argbHexString
import io.legado.app.utils.buildMainHandler
import io.legado.app.utils.dismissDialogFragment
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.iconItemOnLongClick
import io.legado.app.utils.invisible
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isTrue
import io.legado.app.utils.launch
import io.legado.app.utils.navigationBarGravity
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.postEvent
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.sysBattery
import io.legado.app.utils.sysScreenOffTime
import io.legado.app.utils.throttle
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.visible
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import com.script.rhino.runScriptWithContext
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.login.SourceLoginJsExtensions
import java.text.DateFormat
import java.text.DecimalFormat
import java.util.Date
import kotlin.coroutines.CoroutineContext

/**
 * 阅读界面
 */
class ReadBookActivity :
    BaseReadBookActivity(),
    View.OnTouchListener,
    ReadView.CallBack,
    TextActionMenu.CallBack,
    ContentTextView.CallBack,
    PopupMenu.OnMenuItemClickListener,
    ReadMenu.CallBack,
    SearchMenu.CallBack,
    ReadAloudDialog.CallBack,
    ChangeBookSourceDialog.CallBack,
    ChangeChapterSourceDialog.CallBack,
    ReadBook.CallBack,
    AutoReadDialog.CallBack,
    TxtTocRuleDialog.CallBack,
    ColorPickerDialogListener,
    LayoutProgressListener {

    private val tocActivity =
        registerForActivityResult(TocActivityResult()) {
            it?.let {
                viewModel.openChapter(it[0] as Int, it[1] as Int)
            }
        }
    private val sourceEditActivity =
        registerForActivityResult(StartActivityContract(BookSourceEditActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                viewModel.upBookSource {
                    upMenuView()
                }
            }
        }
    private val replaceActivity =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                viewModel.replaceRuleChanged()
            }
        }
    private val searchContentActivity =
        registerForActivityResult(StartActivityContract(SearchContentActivity::class.java)) {
            val data = it.data ?: return@registerForActivityResult
            val key = data.getLongExtra("key", System.currentTimeMillis())
            val index = data.getIntExtra("index", 0)
            val searchResult = IntentData.get<SearchResult>("searchResult$key")
            val searchResultList = IntentData.get<List<SearchResult>>("searchResultList$key")
            if (searchResult != null && searchResultList != null) {
                viewModel.searchContentQuery = searchResult.query
                binding.searchMenu.upSearchResultList(searchResultList)
                isShowingSearchResult = true
                viewModel.searchResultIndex = index
                binding.searchMenu.updateSearchResultIndex(index)
                binding.searchMenu.selectedSearchResult?.let { currentResult ->
                    ReadBook.saveCurrentBookProgress() // 退出全文搜索恢复此时进度
                    skipToSearch(currentResult)
                    showActionMenu()
                }
            }
        }
    private val bookInfoActivity =
        registerForActivityResult(StartActivityContract(BookInfoActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                setResult(RESULT_DELETED)
                super.finish()
            } else {
                ReadBook.loadOrUpContent()
            }
        }
    private val selectImageDir = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ACache.get().put(AppConst.imagePathKey, uri.toString())
            viewModel.saveImage(it.value, uri)
        }
    }
    private var menu: Menu? = null
    private var backupJob: Job? = null
    private var tts: TTS? = null
    private var shareNotePreviewOverlay: ShareNotePreviewOverlay? = null
    val textActionMenu: TextActionMenu by lazy {
        TextActionMenu(this, this)
    }

    /**
     * 菜单当前正在操作的那条划线，null 表示处于普通的文字选择态。
     *
     * 由 [onClickBookmark] 设置、[onTextActionMenuClosed] 清除。唯一的用途是撑起
     * [selectedText]：点已有划线时选区已经被撤掉（蓝色高亮会盖住划线本身的颜色），
     * `readView.getSelectText()` 返回空串，第一层菜单上的复制 / 朗读 / 搜索 / 词典
     * 拿到的就是空文本——菜单项点下去没反应。挂上这一条后它们作用的对象是划线原文，
     * 也就是用户刚点的那段字，第一层在高亮态下才真正可用。
     */
    private var activeTextHighlight: Bookmark? = null
    private val popupAction: PopupAction by lazy {
        PopupAction(this)
    }
    override val isInitFinish: Boolean get() = viewModel.isInitFinish
    override val isScroll: Boolean get() = binding.readView.isScroll
    private val isAutoPage get() = binding.readView.isAutoPage
    override var isShowingSearchResult = false
    override var isSelectingSearchResult = false
        set(value) {
            field = value && isShowingSearchResult
        }

    // 两个选择手柄所在行的顶部，用于把放大镜对准手柄所指的文字
    private var cursorLeftLineTop = 0f
    private var cursorRightLineTop = 0f

    /**
     * DOWN 时手指落在手柄图形内的哪一个像素上（相对图形左上角）。
     *
     * 手柄锚点并不在图形中心：右手柄锚点是图形**左缘**（[upSelectedEnd] 里
     * `cursorRight.x = x`），左手柄锚点是图形**右缘**（`cursorLeft.x = x - width`），
     * 纵向两者都把锚点钉在**行底边**（`cursorLeft.y = lineBottom`）。
     *
     * 旧实现在 MOVE 里一律用 `rawX - width` / `rawY - height` 反推命中点，等于假设
     * 「手指永远压在图形的右下 / 左下角」。手指抓在图形上半部时，反推出来的 y 会恒定
     * 比手指实际所指的位置偏上一整行：手已经往下走了、框还停在上面那行 —— 用户反馈的
     * 第 6 条「框不跟手」就是这个（往下拖比往上拖明显，因为偏差与拖动方向相反）。
     *
     * 记下真实抓握偏移后，MOVE 用 `raw - grabOffset` 还原，命中点恒等于手指此刻
     * 指着的那一点；且 DOWN 那一刻恰好等于手柄原锚点，按下不会跳。
     */
    private var cursorGrabOffsetX = 0f
    private var cursorGrabOffsetY = 0f
    private val timeBatteryReceiver = TimeBatteryReceiver()
    private var screenTimeOut: Long = 0
    private var loadStates: Boolean = false
    override val pageFactory get() = binding.readView.pageFactory
    override val pageDelegate get() = binding.readView.pageDelegate
    override val headerHeight: Int get() = binding.readView.curPage.headerHeight
    override val imgBgPaddingStart: Int get() = binding.readView.curPage.imgBgPaddingStart
    private val nextPageDebounce by lazy { Debounce { keyPage(PageDirection.NEXT) } }
    private val prevPageDebounce by lazy { Debounce { keyPage(PageDirection.PREV) } }
    private var bookChanged = false
    private var pageChanged = false
    private val handler by lazy { buildMainHandler() }
    private val screenOffRunnable by lazy { Runnable { keepScreenOn(false) } }
    private val executor = ReadBook.executor
    private val upSeekBarThrottle = throttle(200) {
        runOnUiThread {
            upSeekBarProgress()
            binding.readMenu.upSeekBar()
        }
    }

    // 恢复跳转前进度对话框的交互结果
    private var confirmRestoreProcess: Boolean? = null
    private val networkChangedListener by lazy {
        NetworkChangedListener(this)
    }
    private var justInitData: Boolean = false
    private var syncDialog: AlertDialog? = null
    private var needSyncReadAloudOnResume: Boolean = false
    private var readAloudBackPressedOnce: Boolean = false // 朗读返回键计数
    private var autoShelfAccumMs = 0L
    private var autoShelfLastResume = 0L
    private var autoShelfJob: Job? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        binding.cursorLeft.setColorFilter(accentColor)
        binding.cursorRight.setColorFilter(accentColor)
        binding.cursorLeft.setOnTouchListener(this)
        binding.cursorRight.setOnTouchListener(this)
        // 选区放大镜由浮层自绘，接上阅读视图（浮层在手柄之上，布局里位于手柄后面）
        binding.selectionMagnifier.readView = binding.readView
        binding.readView.magnifierOverlay = binding.selectionMagnifier
        window.setBackgroundDrawable(null)
        upScreenTimeOut()
        ReadBook.register(this)
        onBackPressedDispatcher.addCallback(this) {
            if (binding.webSearchPanel.isShown) {
                if (binding.webSearchPanel.canGoBack()) {
                    binding.webSearchPanel.goBack()
                } else {
                    binding.webSearchPanel.close()
                }
                return@addCallback
            }
            if (isShowingSearchResult) {
                exitSearchMenu()
                restoreLastBookProcess()
                return@addCallback
            }
            if (ReadBook.lastBookProgress != null && confirmRestoreProcess != false) {
                restoreLastBookProcess()
                return@addCallback
            }
            if (isAutoPage) {
                autoPageStop()
                return@addCallback
            }
            // 朗读返回键处理：未启用朗读悬窗时，第一次暂停并提示，第二次停止并退出
            if (BaseReadAloudService.isRun && !AppConfig.readAloudFloatingUi) {
                if (!readAloudBackPressedOnce) {
                    readAloudBackPressedOnce = true
                    toastOnUi(R.string.read_aloud_pause)
                    ReadAloud.pause(this@ReadBookActivity)
                } else {
                    readAloudBackPressedOnce = false
                    ReadAloud.stop(this@ReadBookActivity)
                    finish()
                }
                return@addCallback
            }
            if (getPrefBoolean("disableReturnKey") && !menuLayoutIsVisible) {
                return@addCallback
            }
            finish()
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        viewModel.initReadBookConfig(intent)
        // 使用 handler.post 替代 IdleHandler 以确保在所有设备上可靠触发
        // 部分华为/荣耀 Android 10 设备上 Looper.IdleHandler 可能永不触发
        handler.post {
            viewModel.initData(intent)
        }
        justInitData = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        viewModel.initData(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        upSystemUiVisibility()
        if (hasFocus) {
            binding.readMenu.upBrightnessState()
        } else if (!menuLayoutIsVisible) {
            ReadBook.cancelPreDownloadTask()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        upSystemUiVisibility()
        binding.readView.upStatusBar()
        // 横竖屏切换时提前清除缓存的预加载章节，防止后续章节切换使用旧容器尺寸的排版数据
        // ReadView.onSizeChanged 也会触发相同逻辑，此处作为兜底保障时序更早执行
        ReadBook.prevTextChapter = null
        ReadBook.nextTextChapter = null
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        if (!isTopResumedActivity) {
            ReadBook.cancelPreDownloadTask()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onResume() {
        super.onResume()
        if (isCurrentBookReadAloudBook() && (BaseReadAloudService.isPlay() || needSyncReadAloudOnResume)) {
            syncReadAloudProgress(allowChapterMismatch = true)
            needSyncReadAloudOnResume = false
        }
        refreshReadAloudMiniBar()
        if (!BaseReadAloudService.isPlay()) {
            ReadBook.markReadStart()
        }
        if (bookChanged) {
            bookChanged = false
            autoShelfAccumMs = 0
            autoShelfLastResume = 0
            ReadBook.callBack = this
            viewModel.initData(intent)
            justInitData = true
        } else {
            // web端阅读时，app处于阅读界面，本地记录会覆盖web保存的进度，在此处恢复
            ReadBook.webBookProgress?.let {
                ReadBook.setProgress(it)
                ReadBook.webBookProgress = null
            }
            // 从其他界面（如设置）切换主题后回到阅读页，Activity 未重建但主题已变，
            // 需要清除旧排版使高亮规则按新主题重新匹配。
            if (ReadBook.clearTextChapterIfThemeChanged()) {
                ReadBook.loadOrUpContent()
            }
        }
        upSystemUiVisibility()
        registerReceiver(timeBatteryReceiver, timeBatteryReceiver.filter)
        binding.readView.upTime()
        // 粘性广播经 LiveEventBus 传递初始电量在部分机型上不可靠，直接查一次系统电量，
        // 保证进入/回到阅读界面时页眉页脚立刻显示真实电量而不是默认值
        binding.readView.upBattery(sysBattery)
        screenOffTimerStart()
        // 网络监听，当从无网切换到网络环境时同步进度（注意注册的同时就会收到监听，因此界面激活时无需重复执行同步操作）
        networkChangedListener.register()
        networkChangedListener.onNetworkChanged = {
            // 当网络是可用状态且无需初始化时同步进度（初始化中已有同步进度逻辑）
            if (AppConfig.syncBookProgressPlus && NetworkUtils.isAvailable() && !justInitData && ReadBook.inBookshelf) {
                ReadBook.syncProgress({ progress -> sureNewProgress(progress) })
            }
        }
        startAutoShelfTimer()
    }

    override fun onPause() {
        super.onPause()
        autoPageStop()
        backupJob?.cancel()
        needSyncReadAloudOnResume = BaseReadAloudService.isPlay() && isCurrentBookReadAloudBook()
        if (!BaseReadAloudService.isPlay()) {
            ReadBook.flushReadTime()
        }
        ReadBook.saveRead()
        ReadBook.cancelPreDownloadTask()
        unregisterReceiver(timeBatteryReceiver)
        upSystemUiVisibility()
        if (!BuildConfig.DEBUG && ReadBook.inBookshelf) {
            if (AppConfig.syncBookProgressPlus) {
                ReadBook.syncProgress()
            } else {
                ReadBook.uploadProgress()
            }
        }
        if (!BuildConfig.DEBUG) {
            Backup.autoBack(this)
        }
        justInitData = false
        networkChangedListener.unRegister()
        stopAutoShelfTimer()
    }

    /**
     * 启动“阅读时长达到设定值后自动加入书架”计时
     */
    private fun startAutoShelfTimer() {
        stopAutoShelfTimer()
        if (!AppConfig.autoAddShelfEnabled) return
        autoShelfLastResume = SystemClock.elapsedRealtime()
        autoShelfJob = lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                checkAutoShelf()
            }
        }
    }

    private fun stopAutoShelfTimer(accumulate: Boolean = true) {
        autoShelfJob?.cancel()
        autoShelfJob = null
        if (accumulate && autoShelfLastResume > 0) {
            autoShelfAccumMs += SystemClock.elapsedRealtime() - autoShelfLastResume
            autoShelfLastResume = 0
        }
    }

    private fun checkAutoShelf() {
        val book = ReadBook.book ?: return
        if (ReadBook.inBookshelf || book.isLocal) {
            stopAutoShelfTimer(accumulate = false)
            return
        }
        val targetMs = AppConfig.autoAddShelfMinMinutes * 60000L
        val elapsed = autoShelfAccumMs + (SystemClock.elapsedRealtime() - autoShelfLastResume)
        if (elapsed >= targetMs) {
            autoAddToShelf(book)
        }
    }

    private fun autoAddToShelf(book: Book) {
        book.removeType(BookType.notShelf)
        book.save()
        SourceCallBack.callBackBook(SourceCallBack.ADD_BOOK_SHELF, ReadBook.bookSource, book)
        ReadBook.inBookshelf = true
        setResult(RESULT_OK)
        stopAutoShelfTimer(accumulate = false)
        toastOnUi(R.string.auto_add_shelf_toast)
    }

    private fun syncReadAloudProgress(allowChapterMismatch: Boolean = false) {
        if (!isCurrentBookReadAloudBook()) return
        val ttsChapterIndex = BaseReadAloudService.lastTtsChapterIndex
        val ttsProgress = BaseReadAloudService.lastTtsProgress
        if (BaseReadAloudService.shouldIgnoreProgressSync(ReadBook.durChapterIndex, ttsChapterIndex)) {
            return
        }
        if (ttsProgress <= 0) return
        if (ttsChapterIndex != ReadBook.durChapterIndex) {
            if (ttsChapterIndex >= 0) {
                ReadBook.openChapter(
                    ttsChapterIndex,
                    ttsProgress,
                    upContent = true,
                    fromReadAloudSync = true,
                ) {
                    applyReadAloudProgress(ttsProgress)
                }
            } else if (allowChapterMismatch) {
                upContent()
            }
            return
        }
        applyReadAloudProgress(ttsProgress)
    }

    private fun applyReadAloudProgress(ttsProgress: Int) {
        ReadBook.curTextChapter?.let { textChapter ->
            if (!textChapter.isCompleted) return
            ReadBook.durChapterPos = ttsProgress
            val pageIndex = ReadBook.durPageIndex
            if (pageIndex >= 0) {
                val aloudSpanStart = ttsProgress - textChapter.getReadLength(pageIndex)
                textChapter.getPage(pageIndex)?.upPageAloudSpan(aloudSpanStart)
            }
            upContent()
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.book_read, menu)
        menu.iconItemOnLongClick(R.id.menu_change_source) {
            PopupMenu(this, it).apply {
                inflate(R.menu.book_read_change_source)
                this.menu.applyOpenTint(this@ReadBookActivity)
                setOnMenuItemClickListener(this@ReadBookActivity)
            }.show()
        }
        menu.iconItemOnLongClick(R.id.menu_refresh) {
            PopupMenu(this, it).apply {
                inflate(R.menu.book_read_refresh)
                this.menu.applyOpenTint(this@ReadBookActivity)
                setOnMenuItemClickListener(this@ReadBookActivity)
            }.show()
        }
        binding.readMenu.refreshMenuColorFilter()
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        this.menu = menu
        upMenu()
        // 阅读页顶栏是 skipTopBarConfig 的有意例外（书名/返回/更多由 ReadMenu 按主题主色上色），
        // 菜单项图标（换源、刷新、缓存、更多等）必须跟它同色，不能吃 BaseActivity 的顶栏统一取色
        menu.applyTint(this, tintColor = binding.readMenu.titleBarContentColor)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        menu.findItem(R.id.menu_same_title_removed)?.isChecked =
            ReadBook.curTextChapter?.sameTitleRemoved == true
        return super.onMenuOpened(featureId, menu)
    }

    /**
     * 更新菜单
     */
    private fun upMenu() {
        val menu = menu ?: return
        val book = ReadBook.book ?: return
        upMenuItems(menu, book)
        lifecycleScope.launch {
            val show = ReadBook.inBookshelf &&
                withContext(IO) {
                    AppWebDav.isOk
                }
            menu.findItem(R.id.menu_get_progress)?.isVisible = show
            menu.findItem(R.id.menu_cover_progress)?.isVisible = show
        }
    }

    // 分类只调整入口层级；所有子项仍按原书籍类型与偏好刷新。
    private fun upMenuItems(menu: Menu, book: Book) {
        val onLine = !book.isLocal
        for (i in 0 until menu.size) {
            val item = menu[i]
            when (item.groupId) {
                R.id.menu_group_on_line -> item.isVisible = onLine
                R.id.menu_group_local -> item.isVisible = !onLine
                R.id.menu_group_text -> item.isVisible = book.isLocalTxt
                R.id.menu_group_epub -> item.isVisible = book.isEpub
            }
            // 「组的可见性」和「单项的勾选状态」是两个维度，必须分成两遍 when。
            // 以前这两件事写在同一个 when 里（组分支 + else 分支），但组内的 item
            // 只会命中组分支、永远进不了 else，导致 menu_del_ruby_tag /
            // menu_del_h_tag（都在 menu_group_epub 里）的 isChecked 从来没被赋值：
            // 已经设过删除 ruby/HTML 标签的书，再打开菜单看不到勾。
            when (item.itemId) {
                R.id.menu_enable_replace -> item.isChecked = book.getUseReplaceRule()
                R.id.menu_re_segment -> item.isChecked = book.getReSegment()

                R.id.menu_reverse_content -> item.isVisible = onLine
                R.id.menu_del_ruby_tag -> item.isChecked = book.getDelTag(Book.rubyTag)
                R.id.menu_del_h_tag -> item.isChecked = book.getDelTag(Book.hTag)
                // 首次使用也能进入；规则与已存快照在管理页分别说明。
                R.id.menu_review_cache -> item.isVisible = true
            }
            item.subMenu?.let { upMenuItems(it, book) }
        }
    }

    /**
     * 菜单
     */
    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_change_source,
            R.id.menu_book_change_source,
            -> {
                binding.readMenu.runMenuOut()
                ReadBook.book?.let {
                    showDialogFragment(ChangeBookSourceDialog(it.name, it.author))
                }
            }

            R.id.menu_chapter_change_source -> lifecycleScope.launch {
                val book = ReadBook.book ?: return@launch
                val chapter =
                    appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                        ?: return@launch
                binding.readMenu.runMenuOut()
                showDialogFragment(
                    ChangeChapterSourceDialog(book.name, book.author, chapter.index, chapter.title),
                )
            }

            R.id.menu_refresh,
            R.id.menu_refresh_dur,
            -> {
                if (ReadBook.bookSource == null) {
                    upContent()
                } else {
                    ReadBook.book?.let {
                        ReadBook.curTextChapter = null
                        binding.readView.upContent()
                        viewModel.refreshContentDur(it)
                    }
                }
            }

            R.id.menu_refresh_after -> {
                if (ReadBook.bookSource == null) {
                    upContent()
                } else {
                    ReadBook.book?.let {
                        ReadBook.clearTextChapter()
                        binding.readView.upContent()
                        viewModel.refreshContentAfter(it)
                    }
                }
            }

            R.id.menu_refresh_all -> {
                if (ReadBook.bookSource == null) {
                    upContent()
                } else {
                    ReadBook.book?.let {
                        refreshContentAll(it)
                    }
                }
            }

            R.id.menu_download -> showDownloadDialog()
            R.id.menu_add_bookmark -> addBookmark()
            R.id.menu_simulated_reading -> showSimulatedReading()
            R.id.menu_edit_content -> showDialogFragment(ContentEditDialog())
            R.id.menu_update_toc -> ReadBook.book?.let {
                if (it.isEpub) {
                    BookHelp.clearCache(it)
                    EpubFile.clear()
                }
                if (it.isMobi) {
                    MobiFile.clear()
                }
                loadChapterList(it)
            }

            R.id.menu_enable_replace -> changeReplaceRuleState()
            R.id.menu_re_segment -> ReadBook.book?.let {
                it.setReSegment(!it.getReSegment())
                item.isChecked = it.getReSegment()
                ReadBook.loadContent(false)
            }
            R.id.menu_ai_chat -> ReadBook.book?.let { book ->
                binding.readMenu.runMenuOut()
                AiChatActivity.start(this, "当前书：《${book.name}》，作者：${book.author}")
            }
            R.id.menu_ai_purify -> ReadBook.book?.let { book ->
                binding.readMenu.runMenuOut()
                showDialogFragment(AiChapterPurifyDialog.newInstance(book, ReadBook.durChapterIndex))
            }
            R.id.menu_review_cache -> ReadBook.book?.let {
                binding.readMenu.runMenuOut()
                showDialogFragment(ReviewCacheDialog(it))
            }


            R.id.menu_del_ruby_tag -> ReadBook.book?.let {
                item.isChecked = !item.isChecked
                if (item.isChecked) {
                    it.addDelTag(Book.rubyTag)
                } else {
                    it.removeDelTag(Book.rubyTag)
                }
                refreshContentAll(it)
            }

            R.id.menu_del_h_tag -> ReadBook.book?.let {
                item.isChecked = !item.isChecked
                if (item.isChecked) {
                    it.addDelTag(Book.hTag)
                } else {
                    it.removeDelTag(Book.hTag)
                }
                refreshContentAll(it)
            }

            R.id.menu_page_anim -> showPageAnimConfig {
                binding.readView.upPageAnim()
                ReadBook.loadContent(false)
            }

            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_toc_regex -> showDialogFragment(
                TxtTocRuleDialog(ReadBook.book?.tocUrl),
            )

            R.id.menu_reverse_content -> ReadBook.book?.let {
                viewModel.reverseContent(it)
            }

            R.id.menu_set_charset -> showCharsetConfig()
            R.id.menu_image_style -> {
                val imgStyles =
                    arrayListOf(
                        Book.imgStyleDefault,
                        Book.imgStyleFull,
                        Book.imgStyleText,
                        Book.imgStyleSingle,
                    )
                selector(
                    R.string.image_style,
                    imgStyles,
                ) { _, index ->
                    val imageStyle = imgStyles[index]
                    ReadBook.book?.setImageStyle(imageStyle)
                    if (imageStyle == Book.imgStyleSingle) {
                        ReadBook.book?.setPageAnim(0) // 切换图片样式single后，自动切换为覆盖
                        binding.readView.upPageAnim()
                    }
                    ReadBook.loadContent(false)
                }
            }

            R.id.menu_get_progress -> ReadBook.book?.let {
                viewModel.syncBookProgress(it) { progress ->
                    sureSyncProgress(progress)
                }
            }

            R.id.menu_cover_progress -> ReadBook.book?.let {
                ReadBook.uploadProgress(true) { toastOnUi(R.string.upload_book_success) }
            }

            R.id.menu_same_title_removed -> {
                ReadBook.book?.let {
                    val textChapter = ReadBook.curTextChapter
                    if (textChapter != null &&
                        !textChapter.sameTitleRemoved &&
                        BookHelp.removeSameTitle(it, textChapter.chapter)
                    ) {
                        toastOnUi("未找到可移除的重复标题")
                    }
                }
                viewModel.reverseRemoveSameTitle()
            }

            R.id.menu_effective_replaces -> showDialogFragment<EffectiveReplacesDialog>()

            R.id.menu_highlight_rule_config -> {
                binding.readMenu.runMenuOut()
                showDialogFragment(HighlightRuleConfigDialog())
            }

            R.id.menu_help -> showHelp()
        }
        return super.onCompatOptionsItemSelected(item)
    }

    private fun refreshContentAll(book: Book) {
        ReadBook.clearTextChapter()
        binding.readView.upContent()
        viewModel.refreshContentAll(book)
    }

    override fun onMenuItemClick(item: MenuItem): Boolean = onCompatOptionsItemSelected(item)

    /**
     * 按键拦截,显示菜单
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val action = event.action
        val isDown = action == 0

        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (isDown && !binding.readMenu.canShowMenu) {
                binding.readMenu.runMenuIn()
                return true
            }
            if (!isDown && !binding.readMenu.canShowMenu) {
                binding.readMenu.canShowMenu = true
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 鼠标滚轮事件
     */
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (0 != (event.source and InputDevice.SOURCE_CLASS_POINTER)) {
            if (event.action == MotionEvent.ACTION_SCROLL) {
                val axisValue = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                LogUtils.d("onGenericMotionEvent", "axisValue = $axisValue")
                // 获得垂直坐标上的滚动方向
                if (axisValue < 0.0f) { // 滚轮向下滚
                    mouseWheelPage(PageDirection.NEXT, axisValue)
                } else { // 滚轮向上滚
                    mouseWheelPage(PageDirection.PREV, axisValue)
                }
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    /**
     * 按键事件
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuLayoutIsVisible) {
            return super.onKeyDown(keyCode, event)
        }
        val longPress = event.repeatCount > 0
        when {
            isPrevKey(keyCode) -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            isNextKey(keyCode) -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeyPage(PageDirection.PREV, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeyPage(PageDirection.NEXT, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_PAGE_UP -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            KeyEvent.KEYCODE_PAGE_DOWN -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }

            KeyEvent.KEYCODE_SPACE -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    /**
     * 松开按键事件
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (volumeKeyPage(PageDirection.NONE, false)) {
                    return true
                }
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * view触摸,文字选择
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean = binding.run {
        if (!binding.readView.isTextSelected) {
            return false
        }
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                textActionMenu.dismiss()
                // 记下抓握点：手指相对**手柄锚点**的偏移（带符号，可以左右任一侧）。
                // 手柄锚点并不在图形中心——右手柄锚点是图形**左缘**（见 upSelectedEnd 的
                // `cursorRight.x = x`），左手柄锚点是图形**右缘**（`cursorLeft.x = x - width`），
                // 纵向两者都把锚点钉在**行底边**（`cursorLeft.y = lineBottom`）。
                // 旧实现 MOVE 里一律用 `rawX - width` / `rawY - height` 反推，等于假设手指
                // 永远压在图形的右下/左下角，抓在上半部时命中点会恒定偏出一截 —— 第 6 条
                // 「框不跟手」就是这个（往下拖尤其明显，因为偏差方向与拖动方向相反）。
                //
                // 基准必须与 MOVE 完全一致（都用 PageView 坐标系的 pointerX/pointerY），
                // 否则按下时记的抓握点与移动时算的命中点会差一个偏移，按下就跳一格。
                val pageLocationDown = IntArray(2)
                readView.curPage.getLocationOnScreen(pageLocationDown)
                // 手柄自身也用屏幕坐标定位，再换算到 PageView 坐标系。
                // 不直接读 v.x / v.y：那两个值是**相对手柄父容器**的（这里恰好是根
                // FrameLayout，而 PageView 只是它的孙子且没有平移），一旦 ReadView 加了
                // padding、或手柄被挪进别的容器，这个隐含假设就会静默失配。
                val handleLocation = IntArray(2)
                v.getLocationOnScreen(handleLocation)
                val pointerXDown = event.rawX - pageLocationDown[0]
                val pointerYDown = event.rawY - pageLocationDown[1]
                // 手柄锚点在 PageView 坐标系里的位置：左手柄在图形**右缘**、右手柄在**左缘**，
                // 纵向两者都是图形顶边（= 行底边 lineBottom）。
                val anchorX = handleLocation[0] - pageLocationDown[0] +
                    if (v.id == R.id.cursor_left) v.width else 0
                val anchorY = handleLocation[1] - pageLocationDown[1]
                // 偏移必须是**带符号**的：左手柄锚点在图形右侧，手指抓在图形中部时
                // `pointerXDown - anchorX` 天然是负值。旧实现写 `coerceIn(0f, v.width)`，
                // 会把这个负值夹成 0，而 MOVE 又按 `pointerX + (v.width - offset)` 反解，
                // 命中点直接偏出整整 v.width —— 抓左手柄必现「框往右甩一大格」。
                // 上下界放开成 ±v.width 后，两个手柄共用同一条反解公式（见 MOVE 段）。
                cursorGrabOffsetX = (pointerXDown - anchorX)
                    .coerceIn(-v.width.toFloat(), v.width.toFloat())
                cursorGrabOffsetY = (pointerYDown - anchorY).coerceIn(0f, v.height.toFloat())
            }

            MotionEvent.ACTION_MOVE -> {
                val reverseStart = readView.curPage.getReverseStartCursor()
                val reverseEnd = readView.curPage.getReverseEndCursor()
                // 反向拖动时两个手柄角色互换，手指实际驱动的是另一个端点
                val byStartCursor = if (v.id == R.id.cursor_left) !reverseStart else reverseEnd
                // 先把手指的屏幕坐标换算到**当前页（PageView）坐标系**，再往下算。
                //
                // 为什么不能直接用 rawX/rawY：下面两个方法（selectStartMove /
                // selectEndMove）的入参是 PageView 坐标，它们会再减掉 imgBgPaddingStart
                // 与 headerHeight。若把 rawX/rawY 直接传进去，等于假设 PageView 贴在
                // 屏幕左上角——沉浸全屏时成立，分屏/小窗下会整体偏掉一个偏移量，
                // 手柄的命中点就系统性偏出（第 6 条「框不跟手」在多窗口下的成因）。
                val pageLocation = IntArray(2)
                readView.curPage.getLocationOnScreen(pageLocation)
                val pointerX = event.rawX - pageLocation[0]
                val pointerY = event.rawY - pageLocation[1]
                // 命中点 = 手指位置 - 抓握偏移，与手柄当前所在位置彻底解耦。
                // DOWN 那一刻它恰好等于手柄原来的锚点（代入即得），所以按下不会跳；
                // 之后手指移多少，命中点就移多少，这才是「跟手」。
                //
                // 末尾 -1f 不能省：锚点钉在**行底边**上，而 [TextLine.isTouchY] 用的是
                // 开区间（`y < lineBottom`），正好落在底边上会判不中本行、吸附到下一行 ——
                // 手指一动都没动，端点就先跳一行出去。减 1 把它压回本行最后一像素。
                val targetY = pointerY - cursorGrabOffsetY - 1f
                // 两个手柄共用同一条反解公式：锚点 = 手指 - 抓握偏移。
                // 偏移已在 DOWN 段按「手指 - 锚点」带符号算好，所以这里代入后
                // 按下瞬间 target 恰好等于锚点原位（不跳），之后移多少跟多少。
                // 不要再写成 `pointerX + (v.width - offset)` 之类的左右分支 —— 那套写法
                // 混用了「到图形左缘」和「到锚点」两种语义，左手柄会系统性地偏一个宽度。
                val targetX = pointerX - cursorGrabOffsetX
                when (v.id) {
                    R.id.cursor_left -> if (!reverseStart) {
                        readView.curPage.selectStartMove(targetX, targetY)
                    } else {
                        readView.curPage.selectEndMove(targetX, targetY)
                    }

                    R.id.cursor_right -> if (reverseEnd) {
                        readView.curPage.selectStartMove(targetX, targetY)
                    } else {
                        readView.curPage.selectEndMove(targetX, targetY)
                    }
                }
                showCursorMagnifier(byStartCursor)
                // 手柄拖到屏幕上下边缘时自动翻页，实现跨页选择。
                // 这里仍用手指自身的位置而不是换算后的 targetY：边缘判定关心的是「手指
                // 有没有贴到屏幕边」，与抓在手柄哪一段无关。
                // 走 AtScreen 入口，由 PageView 自己把屏幕坐标换成自己的坐标系，
                // 比较基准（visibleBottom / paddingTop）才和手指落在同一条坐标轴上。
                readView.curPage.checkSelectAutoPageAtScreen(event.rawX, event.rawY, byStartCursor)
            }

            MotionEvent.ACTION_UP -> {
                readView.dismissSelectionMagnifier()
                // 松手时取消排队中的跨页翻页，避免手指已经抬起还继续翻
                readView.curPage.cancelSelectAutoPage()
                readView.curPage.resetReverseCursor()
                showTextActionMenu()
            }

            MotionEvent.ACTION_CANCEL -> {
                readView.dismissSelectionMagnifier()
                readView.curPage.cancelSelectAutoPage()
            }
        }
        return true
    }

    /**
    * 拖动手柄时显示放大镜，放大镜对准手指正在移动的那个端点所指的文字
    *
    * @param byStartCursor true 对准选区起点手柄，false 对准终点手柄
    * @param refreshOnly true 表示「端点自己动了」（滚动模式的连续自动滚动、翻页模式跨页
    *   翻页后端点落到新行）。这条路径每帧都会被调用，只在放大镜已经显示时同步位置，
    *   不主动把它弹出来。
    */
    private fun showCursorMagnifier(
        byStartCursor: Boolean,
        refreshOnly: Boolean = false,
    ) = binding.run {
        val x: Float
        val centerY: Float
        if (byStartCursor) {
            x = cursorLeft.x + cursorLeft.width
            centerY = (cursorLeft.y + cursorLeftLineTop) / 2f
        } else {
            x = cursorRight.x
            centerY = (cursorRight.y + cursorRightLineTop) / 2f
        }
        if (refreshOnly) {
            readView.refreshSelectionMagnifier(x, centerY)
        } else {
            readView.showSelectionMagnifier(x, centerY)
        }
    }

    /**
     * 更新文字选择开始位置
     */
    override fun upSelectedStart(x: Float, y: Float, top: Float) = binding.run {
        cursorLeft.x = x - cursorLeft.width
        cursorLeft.y = y
        cursorLeft.visible(true)
        cursorLeftLineTop = top
        textMenuPosition.x = x
        // 锚点被翻页带到屏幕外时不要把菜单定位点也带出去，否则菜单会跑到屏幕外
        textMenuPosition.y = top.coerceAtLeast(headerHeight.toFloat())
        // 端点自己动了（自动滚动/跨页翻页）时同步放大镜，否则气泡停在按下时的旧端点
        this@ReadBookActivity.showCursorMagnifier(true, refreshOnly = true)
    }

    /**
     * 更新文字选择结束位置
     */
    override fun upSelectedEnd(x: Float, y: Float, top: Float) = binding.run {
        cursorRight.x = x
        cursorRight.y = y
        cursorRight.visible(true)
        cursorRightLineTop = top
        // 端点自己动了（自动滚动/跨页翻页）时同步放大镜，否则气泡停在按下时的旧端点
        this@ReadBookActivity.showCursorMagnifier(false, refreshOnly = true)
    }

    /**
     * 页窗口位移（跨页选择翻页）后同步选择锚点
     */
    override fun onSelectPageShift(offset: Int) {
        binding.readView.shiftSelectAnchor(offset)
    }

    /**
     * 取消文字选择
     */
    /**
     * 撤选区时不要关掉文本菜单。
     *
     * 划线操作全程在菜单里进行，而「创建划线」与「点已有划线」两条路都要先撤掉选区
     * （选择层那抹蓝色会盖住真正的划线颜色）。撤选区的调用链是
     * `ReadView.cancelSelect` → `PageView` → `ContentTextView.cancelSelect`
     * → [onCancelSelect]，最后一步默认会 dismiss 菜单——正是我们要保住的那个窗口。
     *
     * 所以在这两步之间临时把开关打开，调用完立刻关掉，避免影响正常的取消选择。
     */
    private var keepTextActionMenuOnCancelSelect = false

    override fun onCancelSelect() = binding.run {
        cursorLeft.invisible()
        cursorRight.invisible()
        if (!keepTextActionMenuOnCancelSelect) {
            textActionMenu.dismiss()
        }
    }

    override fun onLongScreenshotTouchEvent(event: MotionEvent): Boolean = binding.readView.onTouchEvent(event)

    /**
     * 显示文本操作菜单
     */
    override fun showTextActionMenu() {
        val navigationBarHeight =
            if (!ReadBookConfig.hideNavigationBar && navigationBarGravity == Gravity.BOTTOM) {
                binding.navigationBar.height
            } else {
                0
            }
        // 长按选字进来，与「点已有划线」是两种形态，这里必须把上一条划线清掉：
        // 否则 selectedText 会继续返回那段旧文字，复制出来的是上一次点的内容
        activeTextHighlight = null
        // 跨页选择时锚点手柄可能停在屏幕外，菜单定位点夹回屏幕内，避免菜单跑到屏幕外
        val menuTop = binding.cursorLeft.y.toInt().coerceIn(0, binding.root.height)
        val menuBottom = (binding.cursorRight.y.toInt() + binding.cursorRight.height)
            .coerceIn(0, binding.root.height)
        textActionMenu.show(
            binding.textMenuPosition,
            binding.root.height + navigationBarHeight,
            binding.textMenuPosition.x.toInt(),
            binding.textMenuPosition.y.toInt(),
            menuTop,
            binding.cursorRight.x.toInt(),
            menuBottom,
        )
    }

    /**
     * 当前选择的文本
     *
     * 高亮态优先返回划线原文，理由见 [activeTextHighlight]。
     */
    override val selectedText: String
        get() = activeTextHighlight?.bookText?.takeIf { it.isNotBlank() }
            ?: binding.readView.getSelectText()

    /**
     * 文本选择菜单操作
     */
    override fun onMenuItemSelected(itemId: Int): Boolean {
        when (itemId) {
            R.id.menu_aloud -> {
                // 「从选择的地方开始一直朗读」要读选区坐标，高亮态下选区已经撤掉，
                // 走这条路什么都不会发生；这时统一朗读这段划线本身
                val highlight = activeTextHighlight
                if (highlight != null || AppConfig.contentSelectSpeakMod == 0) {
                    speak(selectedText)
                } else {
                    lifecycleScope.launch {
                        binding.readView.aloudStartSelect()
                    }
                }
            }

            // R.id.menu_bookmark 不在这里处理：创建划线已经由 TextActionMenu 接管
            // （onEntryClick 直接调 onTextHighlightCreate 并原地转成划线面板），
            // 菜单不会再把这个 itemId 传下来。

            R.id.menu_replace -> {
                val scopes = arrayListOf<String>()
                ReadBook.book?.name?.let {
                    scopes.add(it)
                }
                ReadBook.bookSource?.bookSourceUrl?.let {
                    scopes.add(it)
                }
                val text = selectedText.lineSequence().joinToString("\n") { it.trim() }
                replaceActivity.launch(
                    ReplaceEditActivity.startIntent(
                        this,
                        pattern = text,
                        scope = scopes.joinToString(";"),
                    ),
                )
                return true
            }

            R.id.menu_search_content -> {
                viewModel.searchContentQuery = selectedText
                openSearchActivity(selectedText)
                return true
            }

            R.id.menu_web_search -> {
                binding.webSearchPanel.open(selectedText)
                return true
            }

            R.id.menu_text_menu_config -> {
                showDialogFragment(TextMenuConfigDialog())
                return true
            }

            R.id.menu_highlight_rule -> {
                showDialogFragment(HighlightRuleConfigDialog())
                return true
            }

            R.id.menu_dict -> {
                showDialogFragment(DictDialog(selectedText))
                return true
            }

            // 划词问 AI：把选中原文 + 书名作为上下文带进对话页。
            //
            // 为什么要带书名：同一个问题「他为什么这么做」在不同书里答案完全不同，
            // 只给一段原文时模型只能猜上下文。书名是成本最低、收益最直接的一条线索。
            // 原文用「」包住，避免模型把书名和正文混在一起理解。
            R.id.menu_ask_ai -> {
                val bookName = ReadBook.book?.name
                val contextText = buildString {
                    if (!bookName.isNullOrBlank()) {
                        append("当前书籍：《").append(bookName).append("》\n")
                    }
                    val text = selectedText.trim()
                    if (text.isNotEmpty()) {
                        append("用户选中的原文：\n「").append(text).append("」")
                    }
                }.trim()
                AiChatActivity.start(this, contextText.ifBlank { null })
                return true
            }

            R.id.menu_share_image -> {
                showShareNotePreviewOverlay(selectedText)
                return true
            }
        }
        return false
    }

    /**
     * 摘录分享：展示分享图片预览弹层
     */
    private fun showShareNotePreviewOverlay(selection: String) {
        val text = selection.trim()
        if (text.isBlank()) return
        lifecycleScope.launch {
            val payload = buildShareNotePayload(text)
            val entries = runCatching {
                withContext(IO) {
                    ShareNoteTemplateManager.loadEntries()
                }
            }.getOrElse {
                AppLog.put("摘录分享模板加载失败\n${it.localizedMessage}", it, true)
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
                return@launch
            }
            val entry = entries.firstOrNull { it.dirName == ShareNoteTemplateManager.lastDirName() }
                ?: entries.firstOrNull()
            if (entry == null) {
                toastOnUi(R.string.share_note_no_template)
                return@launch
            }
            shareNotePreviewOverlay?.dismiss()
            shareNotePreviewOverlay = ShareNotePreviewOverlay.show(
                activity = this@ReadBookActivity,
                parent = binding.root,
                entry = entry,
                payload = payload,
            )
        }
    }

    /**
     * 构建摘录分享图片所需的载荷数据
     */
    private suspend fun buildShareNotePayload(text: String): ShareNoteImageRenderer.Payload {
        val book = ReadBook.book
        val now = Date()
        val readTimeMs = book?.let { currentShareNoteReadTime(it, now.time) } ?: 0L
        val readTimeText = readTimeMs.takeIf { it > 0L }?.let(::formatShareNoteDuration).orEmpty()
        val progressText = currentShareNoteProgressText()
        val tags = book?.shareNoteTags().orEmpty()
        return ShareNoteImageRenderer.Payload(
            generatedAt = DateFormat.getDateTimeInstance().format(now),
            profile = ShareNoteImageRenderer.Profile(
                name = getString(R.string.share_note_reader),
                avatar = null,
            ),
            book = ShareNoteImageRenderer.Book(
                title = book?.name.orEmpty().ifBlank { getString(R.string.book_name) },
                author = book?.getRealAuthor().orEmpty(),
                description = book?.getDisplayIntro().orEmpty(),
                cover = book?.getDisplayCover()?.let(::normalizeShareNoteCoverUrl),
                type = tags,
                kind = tags,
                tags = tags,
                wordCountText = book?.wordCount.orEmpty(),
                readTimeText = readTimeText,
                readStatusText = readTimeText.takeIf { it.isNotBlank() }
                    ?.let { getString(R.string.share_note_read_prefix, it) }.orEmpty(),
                readProgressText = progressText,
                readProgressPercent = parseShareNoteProgressPercent(progressText),
                lastReadTime = book?.durChapterTime?.takeIf { it > 0L }?.let {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
                }.orEmpty(),
            ),
            note = ShareNoteImageRenderer.Note(
                createAt = DateFormat.getDateInstance().format(now),
                sectionName = currentShareNoteChapterTitle(),
                description = text,
            ),
        )
    }

    private suspend fun currentShareNoteReadTime(book: Book, now: Long): Long {
        val saved = appDb.readRecordDao.getReadTime(AppConst.androidId, book.name, book.getRealAuthor()) ?: 0L
        val live = if (AppConfig.enableReadRecord && ReadBook.book?.bookUrl == book.bookUrl) {
            (now - ReadBook.readStartTime).coerceAtLeast(0L)
        } else {
            0L
        }
        return saved + live
    }

    private fun formatShareNoteDuration(mss: Long): String {
        val days = mss / (1000 * 60 * 60 * 24)
        val hours = mss % (1000 * 60 * 60 * 24) / (1000 * 60 * 60)
        val minutes = mss % (1000 * 60 * 60) / (1000 * 60)
        val seconds = mss % (1000 * 60) / 1000
        val d = if (days > 0) getString(R.string.duration_day, days) else ""
        val h = if (hours > 0) getString(R.string.duration_hour, hours) else ""
        val m = if (minutes > 0) getString(R.string.duration_minute, minutes) else ""
        val s = if (seconds > 0 && days == 0L && hours == 0L) {
            getString(R.string.duration_second, seconds)
        } else {
            ""
        }
        return "$d$h$m$s".ifBlank { getString(R.string.duration_zero) }
    }

    private fun currentShareNoteProgressText(): String = runCatching {
        currentTextShareNoteProgressText()
    }.getOrDefault("")

    private fun currentTextShareNoteProgressText(): String {
        val chapterSize = currentShareNoteChapterSize()
        if (chapterSize <= 0) return ""
        val textChapter = ReadBook.curTextChapter
        val currentPage = runCatching { binding.readView.curPage.textPage }.getOrNull()
        val chapterIndex = firstValidChapterIndex(
            chapterSize,
            textChapter?.chapter?.index,
            ReadBook.durChapterIndex,
            ReadBook.book?.durChapterIndex,
            currentPage?.takeIf { it.chapterSize > 0 }?.chapterIndex,
        )
        val pageSize = textChapter?.pageSize?.takeIf { it > 0 }
            ?: currentPage?.pageSize?.takeIf { it > 0 }
            ?: 0
        val pageIndex = textChapter
            ?.getPageIndexByCharIndex(ReadBook.durChapterPos)
            ?.takeIf { it >= 0 }
            ?: currentPage?.index?.takeIf { it >= 0 }
            ?: 0
        return shareNoteProgressText(chapterIndex, chapterSize, pageIndex, pageSize)
    }

    private fun currentShareNoteChapterSize(): Int = ReadBook.simulatedChapterSize.takeIf { it > 0 }
        ?: ReadBook.chapterSize.takeIf { it > 0 }
        ?: ReadBook.book?.simulatedTotalChapterNum()?.takeIf { it > 0 }
        ?: ReadBook.book?.totalChapterNum?.takeIf { it > 0 }
        ?: 0

    private fun firstValidChapterIndex(chapterSize: Int, vararg candidates: Int?): Int = candidates.firstOrNull { it != null && it in 0 until chapterSize } ?: 0

    private fun parseShareNoteProgressPercent(progressText: String): Float? {
        val valueText = shareNoteProgressPercentRegex.find(progressText)
            ?.groupValues
            ?.getOrNull(1)
            ?: progressText.trim()
        return valueText.replace(',', '.')
            .toFloatOrNull()
            ?.div(100f)
            ?.coerceIn(0f, 1f)
    }

    private fun shareNoteProgressText(
        chapterIndex: Int,
        chapterSize: Int,
        pageIndex: Int,
        pageSize: Int,
    ): String {
        if (chapterSize <= 0) return ""
        val safeChapterIndex = chapterIndex.coerceIn(0, chapterSize - 1)
        val safePageSize = pageSize.coerceAtLeast(0)
        val safePageIndex = if (safePageSize > 0) {
            pageIndex.coerceIn(0, safePageSize - 1)
        } else {
            0
        }
        val progress = if (safePageSize <= 0) {
            (safeChapterIndex + 1.0) / chapterSize.toDouble()
        } else {
            safeChapterIndex.toDouble() / chapterSize.toDouble() +
                (safePageIndex + 1.0) / safePageSize.toDouble() / chapterSize.toDouble()
        }.coerceIn(0.0, 1.0)
        return DecimalFormat("0.0%").format(progress)
    }

    private fun Book.shareNoteTags(): String = customTag?.trim()?.takeIf { it.isNotBlank() }
        ?: kind?.trim()?.takeIf { it.isNotBlank() }
        ?: when {
            isAudio -> "音频"
            isEpub -> "EPUB"
            isMobi -> "MOBI"
            isLocalTxt -> "TXT"
            isLocal -> getString(R.string.local)
            else -> ""
        }

    private fun currentShareNoteChapterTitle(): String = ReadBook.curTextChapter?.chapter?.title
        ?: ReadBook.book?.durChapterTitle
        ?: ""

    private fun normalizeShareNoteCoverUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        if (value.startsWith("http", ignoreCase = true) ||
            value.startsWith("file:", ignoreCase = true) ||
            value.startsWith("content:", ignoreCase = true) ||
            value.startsWith("data:", ignoreCase = true)
        ) {
            return value
        }
        return runCatching {
            java.io.File(value).takeIf { it.exists() }?.toURI()?.toString()
        }.getOrNull() ?: value
    }

    /** 菜单已关闭：放掉这条划线，[selectedText] 回退成读选区 */
    override fun onTextActionMenuClosed() {
        activeTextHighlight = null
    }

    /**
     * 手指按在正文上、且此刻没有选区：如果划线菜单还开着就关掉（点空白关闭）。
     *
     * ## 为什么放在这里而不是改 popup 的 isOutsideTouchable
     * 菜单窗口刻意保持 `isOutsideTouchable = false`。置 true 会让窗口变成 touch-modal，
     * 而备注框展开时菜单窗口是 focusable 的、输入法是另一个窗口，部分设备会把
     * 「点输入法面板」也判成窗外触摸，正在输入的备注当场被关掉。
     * 保持 false 则 [ReadView] 能照常收到菜单外的按下，关闭判定落在宿主侧，可控。
     *
     * ## 与 [onTouch] 的分工
     * [onTouch] 只挂在两个选区手柄上，入口还有 `if (!readView.isTextSelected) return false`；
     * 划线面板打开时选区早已撤销，那条路必然失效——这正是「只有删掉划线才能关菜单」的原因。
     * 本方法挂在 ACTION_DOWN 的无选区分支，补上了缺失的那一半。
     *
     * 不会误关：落在菜单矩形内的触摸归菜单窗口，到不了 [ReadView]。
     * `dismiss()` 对已关闭的窗口是空操作，与其它关闭路径重复触发也没有副作用。
     */
    override fun dismissTextActionMenuOnTouch() {
        if (textActionMenu.isShowing) {
            textActionMenu.dismiss()
        }
    }

    /**
     * 文本选择菜单操作完成
     */
    override fun onMenuActionFinally() = binding.run {
        textActionMenu.dismiss()
        readView.cancelSelect()
    }

    // ─────────────── 划线操作（菜单内完成，不弹窗） ───────────────
    //
    // 四个回调都只做两件事：落库、让当前章重排版。
    // 重排版是必须的——Max 的高亮样式是在**排版期**并进字符样式数组的
    // （TextChapterLayout.mergeBookmarkStyles），已排好的页面不会自己变色，
    // 与 BookmarkDialog 保存后走的是同一条通道（UP_CONFIG 的 5）。

    /**
     * 点击已有划线或划线末端的备注标识：原地把菜单换成划线操作面板。
     *
     * @param x 点击位置 X（视图坐标，与 [showTextActionMenu] 的锚点同口径）
     * @param y 点击位置 Y（视图坐标）
     */
    override fun onClickBookmark(bookmark: Bookmark, x: Float, y: Float) = binding.run {
        // 点划线时不该停留在文字选择态：选区那层蓝色高亮会盖住面板里刚改的颜色
        cancelTextSelectionForHighlight()
        // 选区撤掉之后 getSelectText() 就是空的，先把这段划线的原文挂上，
        // 第一层菜单的复制 / 朗读 / 搜索才有东西可用。
        // 顺序在 dismiss 之后：cancelTextSelectionForHighlight 可能连带关掉旧菜单，
        // 那里的关闭回调会把这个字段清空
        activeTextHighlight = bookmark
        val navigationBarHeight =
            if (!ReadBookConfig.hideNavigationBar && navigationBarGravity == Gravity.BOTTOM) {
                binding.navigationBar.height
            } else {
                0
            }
        textActionMenu.showTextHighlight(
            binding.textMenuPosition,
            binding.root.height + navigationBarHeight,
            x.toInt(),
            y.toInt(),
            bookmark,
        )
    }

    /**
     * 菜单内点「书签」：把当前选区存成一条文字高亮。
     *
     * 挂起函数，[TextActionMenu] 在自己的协程里调用；返回后菜单不关，
     * 直接转成划线面板，用户接着改备注 / 样式 / 颜色。
     *
     * @return null 表示没有有效选区（脏区间退化成位置书签的情况由
     *   [io.legado.app.ui.book.read.page.ContentTextView.createBookmark] 决定）
     */
    override suspend fun onTextHighlightCreate(): Bookmark? {
        val bookmark = binding.readView.curPage.createBookmark() ?: return null
        withContext(IO) {
            appDb.bookmarkDao.insert(bookmark)
        }
        // 选区已经变成划线了，把蓝色选择层撤掉，新划线的颜色才看得见
        cancelTextSelectionForHighlight()
        notifyHighlightChanged()
        return bookmark
    }

    /** 划线被改（备注 / 样式 / 颜色）。菜单可能还开着，这里不要 dismiss */
    override fun onTextHighlightUpdate(bookmark: Bookmark) {
        lifecycleScope.launch {
            withContext(IO) {
                appDb.bookmarkDao.insert(bookmark)
            }
            notifyHighlightChanged()
        }
    }

    /** 划线被删。菜单会自行关闭，这里只管落库与重排版 */
    override fun onTextHighlightDelete(bookmark: Bookmark) {
        lifecycleScope.launch {
            withContext(IO) {
                appDb.bookmarkDao.delete(bookmark)
            }
            notifyHighlightChanged()
        }
    }

    /**
     * 取消文字选择并收起两个端点手柄，但**不关菜单**。
     *
     * 与 [onCancelSelect] 的差别就是少一次 dismiss：划线面板要留在原地继续操作，
     * 而选择层必须让位给真正的划线颜色。
     */
    private fun cancelTextSelectionForHighlight() {
        val view = binding.readView
        if (!view.isTextSelected) return
        view.dismissSelectionMagnifier()
        // 抑制开关的理由见 keepTextActionMenuOnCancelSelect 注释：
        // cancelSelect 会回调到 onCancelSelect，那里默认要关菜单
        keepTextActionMenuOnCancelSelect = true
        try {
            view.cancelSelect()
        } finally {
            keepTextActionMenuOnCancelSelect = false
        }
        binding.cursorLeft.invisible()
        binding.cursorRight.invisible()
    }

    /**
     * 通知阅读页当前章重排版。
     *
     * UP_CONFIG 的 5 走 `ReadBook.loadContent(forceReload = true)`，
     * 与 BookmarkDialog.notifyReaderRefresh() 完全同一条通道。
     *
     * 必须重排版而不是只 invalidate：Max 的高亮样式是在排版期并进字符样式数组的，
     * 只重画拿到的是旧样式。6（upContent）理论上够用且更轻（书签查询在排版协程里，
     * 重排就会重新查），但 BookmarkDialog 走的一直是 5，这里保持一致以免两处行为分叉。
     *
     * 代价是连续点色块时会连着触发几次整章重排版。可接受：这与在弹窗里改样式再保存
     * 是同一种开销，而且面板不关，用户能看到每次改动的实际效果。
     */
    private fun notifyHighlightChanged() {
        postEvent(EventBus.UP_CONFIG, arrayListOf(5))
    }

    private fun speak(text: String) {
        if (tts == null) {
            tts = TTS()
        }
        tts?.speak(text)
    }

    /**
     * 鼠标滚轮翻页
     */
    private fun mouseWheelPage(direction: PageDirection, distance: Float) {
        if (menuLayoutIsVisible || !AppConfig.mouseWheelPage) {
            return
        }
        if (binding.readView.isScroll) {
            // 滚动视图时滚动,否则翻页
            (binding.readView.pageDelegate as? ScrollPageDelegate)?.curPage?.scroll((distance * 50).toInt())
        } else {
            keyPageDebounce(direction, mouseWheel = true, longPress = false)
        }
    }

    /**
     * 音量键翻页
     */
    private fun volumeKeyPage(direction: PageDirection, longPress: Boolean): Boolean {
        if (!AppConfig.volumeKeyPage) {
            return false
        }
        if (!AppConfig.volumeKeyPageOnPlay && BaseReadAloudService.isPlay()) {
            return false
        }
        handleKeyPage(direction, longPress)
        return true
    }

    private fun handleKeyPage(direction: PageDirection, longPress: Boolean) {
        if (AppConfig.keyPageOnLongPress || direction == PageDirection.NONE) {
            keyPage(direction)
        } else {
            keyPageDebounce(direction, longPress = longPress)
        }
    }

    private fun keyPageDebounce(
        direction: PageDirection,
        mouseWheel: Boolean = false,
        longPress: Boolean,
    ) {
        if (longPress) {
            return
        }
        nextPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        prevPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        when (direction) {
            PageDirection.NEXT -> nextPageDebounce.invoke()
            PageDirection.PREV -> prevPageDebounce.invoke()
            else -> {}
        }
    }

    private fun keyPage(direction: PageDirection) {
        binding.readView.cancelSelect()
        binding.readView.pageDelegate?.isCancel = false
        binding.readView.pageDelegate?.keyTurnPage(direction)
    }

    override fun upMenuView() {
        handler.post {
            upMenu()
            binding.readMenu.upBookView()
        }
    }

    override fun loadChapterList(book: Book) {
        ReadBook.upMsg(getString(R.string.toc_updateing))
        viewModel.loadChapterList(book)
    }

    /**
     * 内容加载完成
     */
    override fun contentLoadFinish() {
        if (intent.getBooleanExtra("readAloud", false)) {
            intent.removeExtra("readAloud")
            ReadBook.readAloud()
        }
        loadStates = true
        // 段评自动缓存挂在「排版完成」这一刻，而不是开章那一刻：按钮清单只能从
        // 排好的列里取（见 ReviewButtonCollector），开章时正文还没解析。
        // TextChapter 自己带着 BookChapter（textChapter.chapter），不必再查库；
        // 少一次数据库往返，也就少一处「查回来的章节和排版的章节不是同一版」的隐患。
        val textChapter = ReadBook.curTextChapter
        ReviewAutoCache.onChapterLayoutReady(
            book = ReadBook.book,
            chapter = textChapter?.chapter,
            textChapter = textChapter,
        )
    }

    /**
     * 更新内容
     */
    override fun upContent(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?,
    ) {
        lifecycleScope.launch {
            binding.readView.upContent(relativePosition, resetPageOffset)
            if (relativePosition == 0) {
                upSeekBarProgress()
            }
            loadStates = false
            success?.invoke()
        }
    }

    override suspend fun upContentAwait(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?,
    ) = withContext(Main.immediate) {
        binding.readView.upContent(relativePosition, resetPageOffset)
        if (relativePosition == 0) {
            upSeekBarProgress()
        }
        loadStates = false
    }

    override fun upPageAnim(upRecorder: Boolean) {
        lifecycleScope.launch {
            binding.readView.upPageAnim(upRecorder)
        }
    }

    override fun notifyBookChanged() {
        bookChanged = true
        if (!ReadBook.inBookshelf) {
            viewModel.removeFromBookshelf { super.finish() }
        }
    }

    override fun cancelSelect() {
        runOnUiThread {
            binding.readView.cancelSelect()
        }
    }

    /**
     * 页面改变
     */
    override fun pageChanged() {
        pageChanged = true
        binding.readView.onPageChange()
        handler.post {
            upSeekBarProgress()
        }
        executor.execute {
            startBackupJob()
        }
    }

    /**
     * 更新进度条位置
     */
    private fun upSeekBarProgress() {
        val progress = when (AppConfig.progressBarBehavior) {
            "page" -> ReadBook.durPageIndex
            // 其余取值按章节进度
            else -> ReadBook.durChapterIndex
        }
        binding.readMenu.setSeekPage(progress)
    }

    /**
     * 显示菜单
     */
    override fun showMenuBar() {
        binding.readMenu.runMenuIn()
    }

    override val oldBook: Book?
        get() = ReadBook.book

    override fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        if (!book.isAudio) {
            viewModel.changeTo(book, toc)
        } else {
            ReadAloud.stop(this)
            lifecycleScope.launch {
                withContext(IO) {
                    ReadBook.book?.let { oldBook ->
                        io.legado.app.help.book.SourceChangeCacheMigrator.migrateBook(oldBook, book, toc)
                    }
                    book.removeType(BookType.updateError)
                    ReadBook.book?.delete()
                    appDb.bookDao.insert(book)
                }
                startActivityForBook(book)
                finish()
            }
        }
    }

    override fun replaceContent(content: String) {
        ReadBook.book?.let {
            viewModel.saveContent(it, content)
        }
    }

    override fun showActionMenu() {
        when {
            isAutoPage -> showDialogFragment<AutoReadDialog>()
            isShowingSearchResult -> binding.searchMenu.runMenuIn()
            else -> binding.readMenu.runMenuIn()
        }
    }

    /**
     * 显示朗读菜单
     */
    override fun showReadAloudDialog() {
        showDialogFragment<ReadAloudDialog>()
    }

    /**
     * 自动翻页
     */
    override fun autoPage() {
        ReadAloud.stop(this)
        if (isAutoPage) {
            autoPageStop()
        } else {
            binding.readView.autoPager.start()
            binding.readMenu.setAutoPage(true)
            screenTimeOut = -1L
            screenOffTimerStart()
        }
    }

    override fun autoPageStop() {
        if (isAutoPage) {
            binding.readView.autoPager.stop()
            binding.readMenu.setAutoPage(false)
            dismissDialogFragment<AutoReadDialog>()
            upScreenTimeOut()
        }
    }

    override fun openSourceEditActivity() {
        ReadBook.bookSource?.let {
            sourceEditActivity.launch {
                putExtra("sourceUrl", it.bookSourceUrl)
            }
        }
    }

    override fun openBookInfoActivity() {
        ReadBook.book?.let {
            bookInfoActivity.launch {
                putExtra("name", it.name)
                putExtra("author", it.author)
            }
        }
    }

    /**
     * 替换
     */
    override fun openReplaceRule() {
        replaceActivity.launch(Intent(this, ReplaceRuleActivity::class.java))
    }

    /**
     * 打开目录
     */
    override fun openChapterList() {
        val book = ReadBook.book ?: return
        val style = ReadCatalogStyle.fromValue(getPrefString(PreferKey.readCatalogStyle))
        if (style == ReadCatalogStyle.PAGE) {
            tocActivity.launch(book.bookUrl)
            return
        }
        val manager = supportFragmentManager
        if (manager.isStateSaved || manager.findFragmentByTag(ReadCatalogDialog.TAG) != null) return
        // 自动翻页和朗读面板本身就占一层，点其目录按钮时保留原面板。
        val fromReaderPanel = bottomDialog == 1 && manager.fragments.any {
            it.isVisible && (it is AutoReadDialog || it is ReadAloudDialog)
        }
        if (bottomDialog != 0 && !fromReaderPanel) return
        ReadCatalogDialog.newInstance(style, book.bookUrl).show(manager, ReadCatalogDialog.TAG)
    }

    /**
     * 打开搜索界面
     */
    override fun openSearchActivity(searchWord: String?) {
        val book = ReadBook.book ?: return
        searchContentActivity.launch {
            putExtra("bookUrl", book.bookUrl)
            putExtra("searchWord", searchWord ?: viewModel.searchContentQuery)
            putExtra("searchResultIndex", viewModel.searchResultIndex)
            viewModel.searchResultList?.first()?.let {
                if (it.query == viewModel.searchContentQuery) {
                    IntentData.put("searchResultList", viewModel.searchResultList)
                }
            }
        }
    }

    /**
     * 禁用书源
     */
    override fun disableSource() {
        viewModel.disableSource()
    }

    /**
     * 显示阅读样式配置
     */
    override fun showReadStyle() {
        showDialogFragment<ReadStyleDialog>()
    }

    /**
     * 显示更多设置
     */
    override fun showMoreSetting() {
        showDialogFragment<MoreConfigDialog>()
    }

    override fun showSearchSetting() {
        showDialogFragment<MoreConfigDialog>()
    }

    /**
     * 更新状态栏,导航栏
     */
    override fun upSystemUiVisibility() {
        upSystemUiVisibility(isInMultiWindow, !menuLayoutIsVisible, bottomDialog > 0)
        upNavigationBarColor()
    }

    // 退出全文搜索
    override fun exitSearchMenu() {
        if (isShowingSearchResult) {
            isShowingSearchResult = false
            binding.searchMenu.invalidate()
            binding.searchMenu.invisible()
            ReadBook.clearSearchResult()
            binding.readView.cancelSelect(true)
        }
    }

    /* 恢复到 全文搜索/进度条跳转前的位置 */
    private fun restoreLastBookProcess() {
        if (confirmRestoreProcess == true) {
            ReadBook.restoreLastBookProgress()
        } else if (confirmRestoreProcess == null) {
            alert(R.string.draw) {
                setMessage(R.string.restore_last_book_process)
                yesButton {
                    confirmRestoreProcess = true
                    ReadBook.restoreLastBookProgress() // 恢复启动全文搜索前的进度
                }
                noButton {
                    ReadBook.lastBookProgress = null
                    confirmRestoreProcess = false
                }
                onCancelled {
                    ReadBook.lastBookProgress = null
                    confirmRestoreProcess = false
                }
            }
        }
    }

    override fun showLogin() {
        ReadBook.bookSource?.let {
            startActivity<SourceLoginActivity> {
                putExtra("bookType", BookType.text)
            }
        }
    }

    override fun payAction() {
        val book = ReadBook.book ?: return
        if (book.isLocal) return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
        if (chapter == null) {
            toastOnUi("no chapter")
            return
        }
        alert(R.string.chapter_pay) {
            setMessage(chapter.title)
            yesButton {
                Coroutine.async(lifecycleScope) {
                    val source =
                        ReadBook.bookSource ?: throw NoStackTraceException("no book source")
                    val payAction = source.getContentRule().payAction
                    if (payAction.isNullOrBlank()) {
                        throw NoStackTraceException("no pay action")
                    }
                    val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
                    runScriptWithContext {
                        source.evalJS(payAction) {
                            put("java", java)
                            put("book", book)
                            put("chapter", chapter)
                            put("title", chapter.title)
                            put("baseUrl", chapter.url)
                            put("result", null)
                            put("src", null)
                        }.toString()
                    }
                }.onSuccess(IO) {
                    if (it.isAbsUrl()) {
                        startActivity<WebViewActivity> {
                            val bookSource = ReadBook.bookSource
                            putExtra("title", getString(R.string.chapter_pay))
                            putExtra("url", it)
                            putExtra("sourceOrigin", bookSource?.bookSourceUrl)
                            putExtra("sourceName", bookSource?.bookSourceName)
                            putExtra("sourceType", bookSource?.getSourceType())
                        }
                    } else if (it.isTrue()) {
                        // 购买成功后刷新目录
                        ReadBook.book?.let {
                            ReadBook.curTextChapter = null
                            BookHelp.delContent(book, chapter)
                            loadChapterList(book)
                        }
                    }
                }.onError {
                    AppLog.put("执行购买操作出错\n${it.localizedMessage}", it, true)
                }
            }
            noButton()
        }
    }

    /**
     * 执行正文图片 click 脚本。部分单文件 JS 书源在会话缓存缺失时会返回延迟标记，
     * 需再回调 mainJs 的 onImageClick 生成会话并写入缓存，否则弹出的 WebView 轮询不到会话。
     */
    private fun evalImageClick(
        source: BookSource,
        java: SourceLoginJsExtensions,
        book: Book,
        chapter: BookChapter,
        click: String,
        src: String,
        coroutineContext: CoroutineContext,
    ): Any? {
        val result = source.evalJS(click) {
            put("java", java)
            put("book", book)
            put("chapter", chapter)
            put("result", src)
        }
        if (result?.toString() == MAIN_JS_IMAGE_CLICK_DEFERRED &&
            !source.mainJs.isNullOrBlank()
        ) {
            val handled = JsSourceEngine(source, coroutineContext).callFunctionIfExists(
                "onImageClick",
                listOf(
                    "click" to click,
                    "result" to src,
                    "book" to book,
                    "chapter" to chapter,
                    "uiJava" to java,
                ),
            ).isTrue()
            if (!handled) {
                throw NoStackTraceException("单文件JS源未处理延迟图片点击")
            }
        }
        return result
    }

    /**
     * 点击图片
     */
    override fun oldClickImg(src: String): Boolean {
        val urlMatcher = paramPattern.matcher(src)
        if (urlMatcher.find()) {
            val urlOptionStr = src.substring(urlMatcher.end())
            val urlOptionMap = GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()
            val click = urlOptionMap?.get("click")
            if (click != null) {
                Coroutine.async(lifecycleScope, IO) {
                    val source = ReadBook.bookSource ?: return@async
                    val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
                    val book = ReadBook.book ?: return@async
                    val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
                    runScriptWithContext {
                        evalImageClick(source, java, book, chapter, click, src, coroutineContext)
                    }
                }.onError {
                    AppLog.put("执行图片链接click键值出错\n${it.localizedMessage}", it, true)
                }
                return true
            }
            val jsStr = urlOptionMap?.get("js") ?: return false
            Coroutine.async(lifecycleScope, IO) {
                val source = ReadBook.bookSource ?: return@async
                val book = ReadBook.book ?: return@async
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
                val urlNoOption = src.take(urlMatcher.start())
                AnalyzeRule(book, source).apply {
                    setCoroutineContext(coroutineContext)
                    setBaseUrl(chapter.url)
                    setChapter(chapter)
                    evalJS(jsStr, urlNoOption)
                }
            }.onError {
                AppLog.put("执行图片链接js键值出错\n${it.localizedMessage}", it, true)
            }
            return true
        }
        return false
    }

    override fun clickImg(click: String, src: String) {
        Coroutine.async(lifecycleScope, IO) {
            val source = ReadBook.bookSource ?: return@async
            val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
            val book = ReadBook.book ?: return@async
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
            runScriptWithContext {
                evalImageClick(source, java, book, chapter, click, src, coroutineContext)
            }
        }.onError {
            AppLog.put("执行图片链接click键值出错\n${it.localizedMessage}", it, true)
        }
    }

    /**
     * 点击段评气泡。
     *
     * ## 两条路，一个体验
     *
     * 1. 本地有快照 → 直接把 HTML 喂给 [BottomWebViewDialog] 离线渲染。断网、书源失效、
     *    评论被删都不影响，翻页也快。
     * 2. 没有快照 → 退回书源自己的 click 脚本，等价于用户「点了一下气泡」。
     *    与改造前完全一致，所以**这个功能不可能让本来能看评论的用户变得看不了**。
     *
     * ## 为什么判断放在这里
     *
     * 「有没有快照」需要书与章节，而 [io.legado.app.ui.book.read.page.ContentTextView]
     * 只拿到一个列对象。所以视图层只负责转发，全部决策在宿主。
     *
     * ## 快照读的是主键，不是地址
     *
     * [reviewKey] 是 click 脚本原文，写入与读出用的都是它。绝不能拿气泡的 src 去查——
     * 那个 URL 只含评论条数，同章两段条数相同时会撞，会把别人的评论渲染到这一段上。
     */
    override fun onClickReview(reviewKey: String) {
        val book = ReadBook.book ?: return
        val source = ReadBook.bookSource ?: return
        val chapterIndex = ReadBook.durChapterIndex
        Coroutine.async(lifecycleScope, IO) {
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
                ?: return@async
            val snapshot = try {
                ReviewSnapshotStore.get(book, chapter.url, reviewKey)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("评论快照读取失败，尝试在线评论", e)
                withContext(Main) { toastOnUi(R.string.review_cache_read_fallback) }
                null
            }
            if (snapshot != null && snapshot.isRenderable) {
                withContext(Main) {
                    showSnapshot(snapshot, source, book.bookUrl)
                }
            } else {
                // 没有快照：交回书源。result 传 reviewKey——真实点击时它是气泡的 src，
                // 但排版层只保留了改写后的 bubble://，原始 src 已经拿不到了；
                // 绝大多数 click 脚本不读 result，读的那部分也只用于拼参数。
                val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
                runScriptWithContext {
                    evalImageClick(source, java, book, chapter, reviewKey, reviewKey, coroutineContext)
                }
            }
        }.onError {
            AppLog.put("打开段评出错\n${it.localizedMessage}", it, true)
        }
    }

    /**
     * 用离线 HTML 打开评论页。
     *
     * [BottomWebViewDialog] 在 `html` 非空时走 `loadDataWithBaseURL`，第二个参数仍传
     * 快照里记录的真实地址——这样页面里的相对路径资源、`location.href` 判断、
     * 以及「在浏览器中打开」之类的按钮都还指向正确的站点。
     */
    private fun showSnapshot(snapshot: ReviewSnapshot, source: BookSource, bookUrl: String) {
        showDialogFragment(
            BottomWebViewDialog(
                sourceKey = source.getKey(),
                bookType = BookType.text,
                url = snapshot.url,
                html = snapshot.html,
                title = snapshot.chapterTitle.ifBlank { snapshot.title },
                reviewResourceBookUrl = bookUrl,
            )
        )
    }

    /**
     * 朗读按钮
     */
    override fun onClickReadAloud() {
        if (AppConfig.readAloudFloatingUi) {
            toggleReadAloud(launchUi = false, allowPauseWhenRunning = false)
        } else {
            toggleReadAloud(launchUi = false, allowPauseWhenRunning = false)
            showReadAloudDialog()
        }
    }

    private fun toggleReadAloud(launchUi: Boolean, allowPauseWhenRunning: Boolean) {
        autoPageStop()
        // 重置朗读返回键计数（当用户主动操作朗读时）
        readAloudBackPressedOnce = false
        when {
            !BaseReadAloudService.isRun -> {
                ReadAloud.upReadAloudClass()
                val scrollPageAnim = ReadBook.pageAnim() == 3
                if (scrollPageAnim) {
                    val pos = binding.readView.getReadAloudPos()
                    if (pos != null) {
                        val (index, line) = pos
                        if (ReadBook.durChapterIndex != index) {
                            ReadBook.openChapter(index, line.chapterPosition, false) {
                                ReadBook.readAloud(startPos = line.pagePosition)
                                if (launchUi) openReadAloudActivity()
                            }
                        } else {
                            ReadBook.durChapterPos = line.chapterPosition
                            ReadBook.readAloud(startPos = line.pagePosition)
                            if (launchUi) openReadAloudActivity()
                        }
                    } else {
                        ReadBook.readAloud()
                        if (launchUi) openReadAloudActivity()
                    }
                } else {
                    ReadBook.readAloud()
                    if (launchUi) openReadAloudActivity()
                }
            }

            BaseReadAloudService.pause -> {
                val scrollPageAnim = ReadBook.pageAnim() == 3
                if (scrollPageAnim && pageChanged) {
                    pageChanged = false
                    val pos = binding.readView.getReadAloudPos()
                    if (pos != null) {
                        val (index, line) = pos
                        if (ReadBook.durChapterIndex != index) {
                            ReadBook.openChapter(index, line.chapterPosition, false) {
                                ReadBook.readAloud(startPos = line.pagePosition)
                                if (launchUi) openReadAloudActivity()
                            }
                        } else {
                            ReadBook.durChapterPos = line.chapterPosition
                            ReadBook.readAloud(startPos = line.pagePosition)
                            if (launchUi) openReadAloudActivity()
                        }
                    } else {
                        ReadBook.readAloud()
                        if (launchUi) openReadAloudActivity()
                    }
                } else if (BaseReadAloudService.hasPendingChapterSwitch()) {
                    ReadBook.readAloud()
                    if (launchUi) openReadAloudActivity()
                } else {
                    ReadAloud.resume(this)
                    if (launchUi) openReadAloudActivity()
                }
            }

            else -> {
                if (launchUi) {
                    openReadAloudActivity()
                } else if (allowPauseWhenRunning) {
                    ReadAloud.pause(this)
                } else {
                    refreshReadAloudMiniBar()
                }
            }
        }
    }

    private fun openReadAloudActivity() {
        startActivity<ReadAloudActivity>()
    }

    override fun readAloudMiniBarBottomMarginDp(): Int = 124

    override fun defaultReadAloudMiniBarColor(): Int = backgroundColor

    override fun lockReadAloudMiniBarPosition(): Boolean = false

    override fun onReadAloudMiniBarClick() {
        if (isCurrentBookReadAloudBook()) {
            openReadAloudActivity()
        } else {
            super.onReadAloudMiniBarClick()
        }
    }

    override fun onReadAloudMiniBarLongClick(): Boolean {
        showReadAloudDialog()
        return true
    }

    override fun showHelp() {
        showHelp("readMenuHelp")
    }

    /**
     * 长按图片
     */
    @SuppressLint("RtlHardcoded")
    override fun onImageLongPress(x: Float, y: Float, src: String) {
        popupAction.setItems(
            listOf(
                SelectItem(getString(R.string.show), "show"),
                SelectItem(getString(R.string.refresh), "refresh"),
                SelectItem(getString(R.string.action_save), "save"),
                SelectItem(getString(R.string.menu), "menu"),
                SelectItem(getString(R.string.select_folder), "selectFolder"),
            ),
        )
        popupAction.onActionClick = {
            when (it) {
                "show" -> showDialogFragment(PhotoDialog(src, isBook = true))
                "refresh" -> viewModel.refreshImage(src)
                "save" -> {
                    val path = ACache.get().getAsString(AppConst.imagePathKey)
                    if (path.isNullOrEmpty()) {
                        selectImageDir.launch {
                            value = src
                        }
                    } else {
                        viewModel.saveImage(src, path.toUri())
                    }
                }

                "menu" -> showActionMenu()
                "selectFolder" -> selectImageDir.launch()
            }
            popupAction.dismiss()
        }
        val navigationBarHeight =
            if (!ReadBookConfig.hideNavigationBar && navigationBarGravity == Gravity.BOTTOM) {
                binding.navigationBar.height
            } else {
                0
            }
        popupAction.showAtLocation(
            binding.readView,
            Gravity.BOTTOM or Gravity.LEFT,
            x.toInt(),
            binding.root.height + navigationBarHeight - y.toInt(),
        )
    }

    /**
     * colorSelectDialog
     */
    override fun onColorSelected(dialogId: Int, color: Int) = ReadBookConfig.durConfig.run {
        when (dialogId) {
            TEXT_COLOR -> {
                setCurTextColor(color)
                postEvent(EventBus.UP_CONFIG, arrayListOf(2, 6, 9, 11))
                if (AppConfig.readBarStyleFollowPage) {
                    postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
                }
            }

            TEXT_ACCENT_COLOR -> {
                setCurTextAccentColor(color)
                postEvent(EventBus.UP_CONFIG, arrayListOf(2, 6, 9, 11))
                if (AppConfig.readBarStyleFollowPage) {
                    postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
                }
            }

            BG_COLOR -> {
                setCurBg(0, color.argbHexString)
                postEvent(EventBus.UP_CONFIG, arrayListOf(1))
                if (AppConfig.readBarStyleFollowPage) {
                    postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
                }
            }

            UNDERLINE_COLOR -> {
                setCurUnderlineColor(color)
                postEvent(EventBus.UP_CONFIG, arrayListOf(6, 9, 11))
            }

            TIP_COLOR -> {
                ReadTipConfig.tipColor = color
                postEvent(EventBus.TIP_COLOR, "")
                postEvent(EventBus.UP_CONFIG, arrayListOf(2))
            }

            TIP_DIVIDER_COLOR -> {
                ReadTipConfig.tipDividerColor = color
                postEvent(EventBus.TIP_COLOR, "")
                postEvent(EventBus.UP_CONFIG, arrayListOf(2))
            }
        }
    }

    /**
     * colorSelectDialog
     */
    override fun onDialogDismissed(dialogId: Int) = Unit

    override fun onTocRegexDialogResult(tocRegex: String) {
        ReadBook.book?.let {
            it.tocUrl = tocRegex
            loadChapterList(it)
        }
    }

    private fun sureSyncProgress(progress: BookProgress) {
        alert(R.string.get_book_progress) {
            setMessage(R.string.current_progress_exceeds_cloud)
            okButton {
                ReadBook.setProgress(progress)
            }
            noButton()
        }
    }

    /* 进度条跳转到指定章节 */
    override fun skipToChapter(index: Int) {
        ReadBook.saveCurrentBookProgress() // 退出章节跳转恢复此时进度
        viewModel.openChapter(index)
    }

    /* 全文搜索跳转 */
    override fun navigateToSearch(searchResult: SearchResult, index: Int) {
        viewModel.searchResultIndex = index
        skipToSearch(searchResult)
    }

    override fun onMenuShow() {
        binding.readView.autoPager.pause()
        if (BaseReadAloudService.isRun) {
            hideReadAloudMiniBar()
        }
        // 底部弹窗（样式/主题等）打开或关闭会改变状态栏背后是阅读背景还是菜单顶栏，
        // 这里同步刷新图标深浅，避免沿用菜单态或旧背景的取色
        upSystemUiVisibility()
    }

    private fun isCurrentBookReadAloudBook(): Boolean = BaseReadAloudService.isActiveBook(ReadBook.book?.bookUrl)

    override fun onMenuHide() {
        binding.readView.autoPager.resume()
        if (BaseReadAloudService.isRun) {
            refreshReadAloudMiniBar()
        }
        upSystemUiVisibility()
    }

    override fun onLayoutPageCompleted(index: Int, page: TextPage) {
        upSeekBarThrottle.invoke()
        binding.readView.onLayoutPageCompleted(index, page)
    }

    /* 全文搜索跳转 */
    private fun skipToSearch(searchResult: SearchResult) {
        if (searchResult.chapterIndex != ReadBook.durChapterIndex) {
            viewModel.openChapter(searchResult.chapterIndex) {
                jumpToPosition(searchResult)
            }
        } else {
            jumpToPosition(searchResult)
        }
    }

    private fun jumpToPosition(searchResult: SearchResult) {
        val curTextChapter = ReadBook.curTextChapter ?: return
        binding.searchMenu.updateSearchInfo()
        val searchResultPositions =
            viewModel.searchResultPositions(curTextChapter, searchResult)
        val (pageIndex, lineIndex, charIndex, addLine, charIndex2) = searchResultPositions
        ReadBook.skipToPage(pageIndex) {
            isSelectingSearchResult = true
            binding.readView.curPage.selectStartMoveIndex(0, lineIndex, charIndex)
            when (addLine) {
                0 -> binding.readView.curPage.selectEndMoveIndex(
                    0,
                    lineIndex,
                    charIndex + searchResultPositions[5] - 1,
                )

                1 -> binding.readView.curPage.selectEndMoveIndex(
                    0,
                    lineIndex + 1,
                    charIndex2,
                )
                // consider change page, jump to scroll position
                -1 -> binding.readView.curPage.selectEndMoveIndex(1, 0, charIndex2)
            }
            binding.readView.isTextSelected = true
            isSelectingSearchResult = false
        }
    }

    override fun addBookmark() {
        val book = ReadBook.book
        val page = ReadBook.curTextChapter?.getPage(ReadBook.durPageIndex)
        if (book != null && page != null) {
            val bookmark = book.createBookMark().apply {
                chapterIndex = ReadBook.durChapterIndex
                chapterPos = ReadBook.durChapterPos
                chapterName = page.title
                bookText = page.text.trim()
            }
            showDialogFragment(BookmarkDialog(bookmark))
        }
    }

    override fun changeReplaceRuleState() {
        ReadBook.book?.let {
            it.setUseReplaceRule(!it.getUseReplaceRule())
            ReadBook.saveRead()
            menu?.findItem(R.id.menu_enable_replace)?.isChecked = it.getUseReplaceRule()
            viewModel.replaceRuleChanged()
        }
    }

    private fun startBackupJob() {
        backupJob?.cancel()
        backupJob = lifecycleScope.launch(IO) {
            delay(300000)
            ReadBook.book?.let {
                AppWebDav.uploadBookProgress(it)
                ensureActive()
                it.update()
                Backup.autoBack(this@ReadBookActivity)
            }
        }
    }

    override fun sureNewProgress(progress: BookProgress) {
        syncDialog?.dismiss()
        syncDialog = alert(R.string.get_book_progress) {
            setMessage(R.string.cloud_progress_exceeds_current)
            okButton {
                ReadBook.setProgress(progress)
            }
            noButton()
        }
    }

    override fun finish() {
        val book = ReadBook.book ?: return super.finish()
        if (ReadBook.inBookshelf) {
            callBackBookEnd()
            return super.finish()
        }
        if (!AppConfig.showAddToShelfAlert) {
            callBackBookEnd()
            viewModel.removeFromBookshelf { super.finish() }
        } else {
            alert(title = getString(R.string.add_to_bookshelf)) {
                setMessage(getString(R.string.check_add_bookshelf, book.name))
                yesButton {
                    ReadBook.book?.removeType(BookType.notShelf)
                    ReadBook.book?.save()
                    SourceCallBack.callBackBook(SourceCallBack.ADD_BOOK_SHELF, ReadBook.bookSource, ReadBook.book)
                    ReadBook.inBookshelf = true
                    setResult(RESULT_OK)
                }
                noButton {
                    callBackBookEnd()
                    viewModel.removeFromBookshelf { super.finish() }
                }
            }
        }
    }

    private fun callBackBookEnd() {
        SourceCallBack.callBackBook(SourceCallBack.END_READ, ReadBook.bookSource, ReadBook.book, ReadBook.curTextChapter?.chapter)
    }

    override fun onDestroy() {
        super.onDestroy()
        shareNotePreviewOverlay?.dismiss()
        shareNotePreviewOverlay = null
        tts?.clearTts()
        textActionMenu.dismiss()
        popupAction.dismiss()
        binding.webSearchPanel.onDestroy()
        binding.readView.onDestroy()
        ReadBook.unregister(this)
        stopAutoShelfTimer(accumulate = false)
        // 退出阅读页就把自动缓存停掉：它会在后台自发抓网页，用户已经不看这本书了，
        // 没有理由继续花他的流量。onPause 不取消——切出去看一眼微信再回来，
        // 这一章本该缓存上的，取消后又不会自动重试（attempted 已记录）。
        // 配置变更（旋屏、深色模式切换）也不取消：那次重建之后用户还在读同一章。
        if (!isChangingConfigurations) {
            ReviewAutoCache.cancel()
        }
        handler.removeCallbacksAndMessages(null) // 清理Handler消息
        if (!ReadBook.inBookshelf && !isChangingConfigurations) {
            viewModel.removeFromBookshelf(null)
        }
        if (!BuildConfig.DEBUG) {
            Backup.autoBack(this)
        }
    }

    override fun observeLiveBus() = binding.run {
        observeEvent<String>(EventBus.TIME_CHANGED) { readView.upTime() }
        observeEvent<Int>(EventBus.BATTERY_CHANGED) { readView.upBattery(it) }
        observeEvent<Boolean>(EventBus.MEDIA_BUTTON) {
            if (it) {
                toggleReadAloud(launchUi = false, allowPauseWhenRunning = true)
            } else {
                ReadBook.readAloud(!BaseReadAloudService.pause)
            }
        }
        observeEvent<ArrayList<Int>>(EventBus.UP_CONFIG) {
            it.forEach { value ->
                when (value) {
                    0 -> upSystemUiVisibility()
                    1 -> {
                        readView.upBg()
                        // 背景（含图片）变化会更新 bgMeanColor，状态栏图标深浅需同步刷新
                        upSystemUiVisibility()
                    }
                    2 -> readView.upStyle()
                    3 -> readView.upBgAlpha()
                    4 -> readView.upPageSlopSquare()
                    5 -> if (isInitFinish) ReadBook.loadContent(resetPageOffset = false, forceReload = true)
                    6 -> readView.upContent(resetPageOffset = false)
                    8 -> ChapterProvider.upStyle()
                    9 -> readView.invalidateTextPage()
                    10 -> ChapterProvider.upLayout()
                    11 -> readView.submitRenderTask()
                    12 -> readView.upPageTouchClick()
                    13 -> upPageAnim()
                }
            }
        }
        observeEvent<Int>(EventBus.ALOUD_STATE) {
            // 朗读停止时重置返回键计数
            if (it == Status.STOP) {
                readAloudBackPressedOnce = false
            }
            if (isCurrentBookReadAloudBook() && (it == Status.STOP || it == Status.PAUSE)) {
                ReadBook.curTextChapter?.let { textChapter ->
                    val page = textChapter.getPageByReadPos(ReadBook.durChapterPos)
                    if (page != null) {
                        page.removePageAloudSpan()
                        readView.upContent(resetPageOffset = false)
                    }
                }
            }
            refreshReadAloudMiniBar()
        }
        observeEventSticky<Int>(EventBus.TTS_PROGRESS) {
            lifecycleScope.launch(IO) {
                if (BaseReadAloudService.isPlay() && isCurrentBookReadAloudBook()) {
                    syncReadAloudProgress(allowChapterMismatch = false)
                }
            }
            refreshReadAloudMiniBar()
        }
        // 用户拖动朗读进度条传送：立即把阅读视角对齐到新位置，
        // 不依赖后续的渐进式跟随（拖动后引擎可能处于暂停态，那时不会有进度事件）。
        observeEvent<Int>(EventBus.READ_ALOUD_SEEK_SYNC) {
            lifecycleScope.launch(IO) {
                if (isCurrentBookReadAloudBook()) {
                    syncReadAloudProgress(allowChapterMismatch = true)
                }
            }
        }
        observeEvent<Boolean>(PreferKey.keepLight) {
            upScreenTimeOut()
        }
        observeEvent<Boolean>(PreferKey.textSelectAble) {
            readView.curPage.upSelectAble(it)
        }
        observeEvent<String>(PreferKey.showBrightnessView) {
            readMenu.upBrightnessState()
        }
        observeEvent<List<SearchResult>>(EventBus.SEARCH_RESULT) {
            viewModel.searchResultList = it
        }
        observeEvent<Boolean>(EventBus.UPDATE_READ_ACTION_BAR) {
            readMenu.reset()
        }
        observeEvent<Boolean>(EventBus.SHOW_READ_MENU) {
            showActionMenu()
        }
        observeEvent<Boolean>(EventBus.UP_SEEK_BAR) {
            readMenu.upSeekBar()
        }
        observeEvent<Boolean>(EventBus.REFRESH_BOOK_CONTENT) {
            // 书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ReadBook.book?.let {
                    ReadBook.curTextChapter = null
                    binding.readView.upContent()
                    viewModel.refreshContentDur(it)
                }
            }
        }
        observeEvent<Boolean>(EventBus.REFRESH_BOOK_TOC) {
            // 书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ReadBook.book?.let {
                    loadChapterList(it)
                }
            }
        }
    }

    private fun upScreenTimeOut() {
        val keepLightPrefer = getPrefString(PreferKey.keepLight)?.toInt() ?: 0
        screenTimeOut = keepLightPrefer * 1000L
        screenOffTimerStart()
    }

    /**
     * 重置黑屏时间
     */
    override fun screenOffTimerStart() {
        handler.post {
            if (screenTimeOut < 0) {
                keepScreenOn(true)
                return@post
            }
            val t = screenTimeOut - sysScreenOffTime
            if (t > 0) {
                keepScreenOn(true)
                handler.removeCallbacks(screenOffRunnable)
                handler.postDelayed(screenOffRunnable, screenTimeOut)
            } else {
                keepScreenOn(false)
            }
        }
    }

    companion object {
        const val RESULT_DELETED = 100
        private const val MAIN_JS_IMAGE_CLICK_DEFERRED =
            "__legado_main_js_image_click_deferred__"
        private val shareNoteProgressPercentRegex = Regex("""(\d+(?:[,.]\d+)?)\s*%""")
    }
}
