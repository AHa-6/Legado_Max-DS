package io.legado.app.ui.book.info

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import io.legado.app.ui.book.info.html.BookInfoHtmlDataBuilder
import io.legado.app.ui.widget.text.ScrollTextView
import android.view.textclassifier.TextClassifier
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.Theme
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.databinding.ActivityBookInfoBinding
import io.legado.app.databinding.ViewBookInfoAuthorWorksBinding
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.GlideImageGetter
import io.legado.app.help.SourceWebCacheManager
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.WebCacheManager
import io.legado.app.help.book.addType
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.lib.theme.EInkRender
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isWebFile
import io.legado.app.help.book.removeType
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailTemplatePreview
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailSectionKey
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.help.config.classicTemplate
import io.legado.app.help.config.isSectionVisible
import io.legado.app.ui.book.info.compose.BookInfoActions as PageActions
import io.legado.app.ui.book.info.compose.BookInfoScreen
import io.legado.app.ui.book.info.compose.BookInfoClassicContent
import io.legado.app.ui.book.info.compose.isBookInfoComplexIntro
import io.legado.app.ui.book.info.html.BookInfoHtmlPage
import io.legado.app.ui.book.info.html.BookInfoHtmlPageHandler
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.Scope
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.buildUseWebInjection
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSourceCache
import io.legado.app.help.webView.WebJsExtensions.Companion.wrapUseWebHtml
import io.legado.app.help.webView.WebViewPool
import io.legado.app.help.webView.WebViewPool.installInlineContentRefitOnTouch
import io.legado.app.help.webView.WebViewPool.prepareForInlineContent
import io.legado.app.help.webView.WebViewPool.scheduleInlineContentFit
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.model.BookCover
import io.legado.app.model.remote.RemoteBookWebDav
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.ui.book.changecover.ChangeCoverDialog
import io.legado.app.ui.book.changesource.ChangeBookSourceDialog
import io.legado.app.ui.book.group.GroupSelectDialog
import io.legado.app.ui.book.info.edit.BookInfoEditActivity
import io.legado.app.ui.book.manga.ReadMangaActivity
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadBookActivity.Companion.RESULT_DELETED
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.book.search.SearchAdapter
import io.legado.app.domain.model.BookShelfState
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.readRecord.BookReadRecordActivity
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.dialog.VariableDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.FileDoc
import io.legado.app.utils.GSON
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.dpToPx
import io.legado.app.utils.gone
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.observeEvent
import io.legado.app.utils.openFileUri
import io.legado.app.utils.openUrl
import io.legado.app.utils.postEvent
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setHtml
import io.legado.app.utils.setLightStatusBar
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.setMarkdown
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import io.legado.app.help.InnerBrowserLinkResolver
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.Dispatchers.IO
import java.lang.ref.WeakReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.BookBottomSheet
import io.legado.app.ui.widget.refreshTopBarContentColor

class BookInfoActivity :
    VMBaseActivity<ActivityBookInfoBinding, BookInfoViewModel>(toolBarTheme = Theme.Dark, showOpenMenuIcon = false),
    GroupSelectDialog.CallBack,
    ChangeBookSourceDialog.CallBack,
    ChangeCoverDialog.CallBack,
    VariableDialog.Callback,
    BookTagSelectDialog.Callback,
    SearchAdapter.CallBack {

    companion object {
        const val EXTRA_PREVIEW_TEMPLATE_ID = "previewDetailTemplateId"
        const val EXTRA_PREVIEW_DRAFT_KEY = "previewDetailDraftKey"

        /**
         * 详情页堆叠深度上限：内部跳转（作者其他作品、底部弹窗查看详情）超过该层数时，
         * 淘汰最底层（最旧）实例再入栈，形成滑动窗口，避免深度浏览时任务栈无限增长
         */
        private const val MAX_STACK_DEPTH = 3

        /** 存活实例注册表（弱引用，按创建顺序排列），用于统计当前堆叠深度 */
        private val liveInstances = ArrayList<WeakReference<BookInfoActivity>>()

        private fun register(instance: BookInfoActivity) {
            liveInstances.removeAll { it.get() == null || it.get() === instance }
            liveInstances.add(WeakReference(instance))
        }

        private fun unregister(instance: BookInfoActivity) {
            liveInstances.removeAll { it.get() == null || it.get() === instance }
        }

        /** 当前有效实例（排除已销毁、正在退出、正在重建的），同时顺带清理失效引用 */
        private fun aliveInstances(): List<BookInfoActivity> {
            liveInstances.removeAll { it.get() == null || it.get()!!.isDestroyed }
            return liveInstances.mapNotNull { ref ->
                ref.get()?.takeUnless { it.isFinishing || it.isChangingConfigurations }
            }
        }

        /**
         * 详情页内部跳转到另一本书的详情页。
         * 堆叠深度达到 [MAX_STACK_DEPTH] 时先 finish 最底层（最旧）实例再入栈新实例，
         * 栈内最多保留最近浏览的 [MAX_STACK_DEPTH] 本书。
         */
        fun jumpToBookInfo(context: Context, configIntent: Intent.() -> Unit) {
            val instances = aliveInstances()
            if (instances.size >= MAX_STACK_DEPTH) {
                instances.firstOrNull()?.finish()
            }
            context.startActivity<BookInfoActivity>(configIntent)
        }
    }

    private val tocActivityResult = registerForActivityResult(TocActivityResult()) {
        it?.let {
            viewModel.getBook(false)?.let { book ->
                lifecycleScope.launch {
                    withContext(IO) {
                        val durChapterIndex = it[0] as Int
                        val durChapterPos = it[1] as Int
                        val durVolumeIndex = it[3] as Int
                        val chapterInVolumeIndex = it[4] as Int
                        book.durChapterIndex = durChapterIndex
                        book.durChapterPos = durChapterPos
                        chapterChanged = it[2] as Boolean
                        book.durVolumeIndex = durVolumeIndex
                        book.chapterInVolumeIndex = chapterInVolumeIndex
                        appDb.bookDao.update(book)
                    }
                    startReadActivity(book)
                }
            }
        } ?: let {
            if (!viewModel.inBookshelf) {
                viewModel.delBook(clearSearchBooks = false) // 进目录会保存book，此时退出目录触发的book删除，保留搜索记录以便再次进入
            }
        }
    }
    private val localBookTreeSelect = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { treeUri ->
            AppConfig.defaultBookTreeUri = treeUri.toString()
        }
    }
    private val readBookResult = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.upBook(intent)
        when (it.resultCode) {
            RESULT_OK -> {
                viewModel.inBookshelf = true
                upTvBookshelf()
            }

            RESULT_DELETED -> {
                setResult(RESULT_OK)
                finish()
            }
        }
    }
    private val infoEditResult = registerForActivityResult(
        StartActivityContract(BookInfoEditActivity::class.java),
    ) {
        if (it.resultCode == RESULT_OK) {
            viewModel.upEditBook()
        }
    }
    private val editSourceResult = registerForActivityResult(
        StartActivityContract(BookSourceEditActivity::class.java),
    ) {
        if (it.resultCode == RESULT_CANCELED) {
            return@registerForActivityResult
        }
        book?.let { book ->
            // 书源 URL 可能已变更（含迁移关联书籍），重新从数据库加载书籍以获取最新 origin，
            // 否则用内存缓存的旧 origin 查源会查不到（旧 URL 的源已被删除），导致详情页显示“没有源”
            val freshBook = appDb.bookDao.getBook(book.bookUrl) ?: book
            viewModel.bookSource =
                appDb.bookSourceDao.getBookSource(freshBook.origin)?.also { source ->
                    viewModel.hasCustomBtn = source.customButton
                }
            viewModel.refreshBook(freshBook)
        }
    }
    private var chapterChanged = false
    private val waitDialog by lazy { WaitDialog(this) }
    private var editMenuItem: MenuItem? = null
    private var menuCustomBtn: MenuItem? = null
    private var hasCustomButton by mutableStateOf(false)
    private var authorOtherWorksRawBooks = emptyList<SearchBook>()

    /** 书籍底部弹窗状态 */
    private var showBookSheet by mutableStateOf(false)
    private var selectedBook by mutableStateOf<SearchBook?>(null)
    private var selectedBookShelfState by mutableStateOf(BookShelfState.NOT_IN_SHELF)
    private var bookSheetComposeView: ComposeView? = null
    private val book get() = viewModel.getBook(false)
    private var readRecordJob: Job? = null

    override val binding by viewBinding(ActivityBookInfoBinding::inflate)
    override val viewModel by viewModels<BookInfoViewModel>()
    private var initIntroView = false
    private val introTextView by lazy {
        initIntroView = true
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.view_book_intro, introContainer, false) as ScrollTextView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            view.revealOnFocusHint = false
        }
        // 简介有可能晚于封面色板完成后才创建，创建时也要应用当前颜色。
        if (appliedTemplate?.type != DetailTemplateType.COMPOSE) {
            coverColorScheme?.let { scheme ->
                view.setTextColor(scheme.onSurface.toArgb())
                view.setLinkTextColor(scheme.primary.toArgb())
            }
        }
        view
    }

    private var pooledWebView: PooledWebView? = null
    private var pooledWebViewSourceKey: String? = null
    private var introWebJob: Job? = null

    /**
     * 详情页 Compose 状态载体（头部与后续信息行区共用）。
     *
     * 不直接把 Book 塞进 @Composable：详情页是 View 宿主，数据来自
     * `viewModel.bookData.observe` 回调，需要一个可被多次局部更新的稳定持有者。
     */
    private val composeState = BookInfoComposeState()

    private val previewId by lazy { intent.getStringExtra(EXTRA_PREVIEW_TEMPLATE_ID) }
    private val previewKey by lazy { intent.getStringExtra(EXTRA_PREVIEW_DRAFT_KEY) }
    private val isPreview get() = previewId != null || previewKey != null
    private var templateJob: Job? = null
    private var appliedTemplate: DetailPageTemplate? = null
    private var menuRequested by mutableStateOf(false)
    // HTML 仍从书籍和作品 LiveData 取样；revision 不代替原生简介的独立字符串快照。
    private var htmlRevision by mutableIntStateOf(0)

    private val pageActions by lazy {
        if (isPreview) PageActions() else PageActions(
            onCoverClick = ::onCoverClickAction,
            onCoverLongClick = ::onCoverLongClickAction,
            onNameClick = ::onBookNameClickAction,
            onNameLongClick = ::onBookNameLongClickAction,
            onAuthorClick = ::onAuthorClickAction,
            onAuthorLongClick = ::onAuthorLongClickAction,
            onOriginClick = ::onOriginClickAction,
            onChangeSourceClick = ::onChangeSourceAction,
            onChangeGroupClick = ::onChangeGroupAction,
            onSetTagClick = ::onSetTagAction,
            onOpenTocClick = ::onViewTocAction,
            onReadRecordClick = ::onReadRecordAction,
            onShelfClick = ::onShelfAction,
            onReadClick = ::onReadAction,
            onRefresh = ::refreshBook,
            onKindClick = ::onKindClickAction,
            onKindLongClick = { onKindLongClickAction(it); true },
        )
    }

    private val htmlHandler by lazy {
        object : BookInfoHtmlPageHandler {
            override fun startRead() = pageActions.onReadClick()
            override fun toggleShelf() = pageActions.onShelfClick()
            override fun changeSource() = pageActions.onChangeSourceClick()
            override fun openToc() = pageActions.onOpenTocClick()
            override fun changeGroup() = pageActions.onChangeGroupClick()
            override fun setTag() {
                if (composeState.state.showTagRow) pageActions.onSetTagClick()
            }
            override fun openReadRecord() {
                if (composeState.state.showReadRecord) pageActions.onReadRecordClick()
            }
            override fun searchName() = pageActions.onNameClick()
            override fun searchAuthor() = pageActions.onAuthorClick()
            override fun changeCover() = pageActions.onCoverClick()
            override fun showCover() = pageActions.onCoverLongClick()
            override fun refresh() = pageActions.onRefresh()
            override fun searchAuthorWorks() {
                if (composeState.state.showAuthorOtherWorks) viewModel.searchAuthorOtherWorks()
            }
            override fun openAuthorWork(index: Int) {
                if (!composeState.state.showAuthorOtherWorks) return
                val work = authorOtherWorksRawBooks.getOrNull(index) ?: return
                showBookInfo(work.name, work.author, work.bookUrl, work.origin)
            }
            override fun openMenu() { menuRequested = true }
            override fun toast(msg: String) { toastOnUi(msg) }

            override fun onButtonClick(name: String, click: String) {
                // onButtonClick 最终会以书源身份执行脚本，不能把模板传入的字符串直接交给它。
                val current = book ?: return
                if (current.origin != viewModel.bookSource?.bookSourceUrl || !current.customIntro.isNullOrEmpty()) return
                val intro = current.intro?.takeIf { it.startsWith("<usehtml>") } ?: return
                val declared = BookInfoHtmlDataBuilder.declaredButton(intro, name, click) ?: return
                viewModel.onButtonClick(this@BookInfoActivity, "info button ${declared[0]}", declared[1])
            }
        }
    }

    private fun loadDetailTemplate() {
        templateJob?.cancel()
        templateJob = lifecycleScope.launch {
            val selected = withContext(IO) {
                val id = previewId
                when {
                    previewKey != null -> DetailTemplatePreview.get(requireNotNull(previewKey))
                    id != null -> DetailPageTemplateConfig.getTemplateById(id)
                    else -> DetailPageTemplateConfig.activeTemplate()
                }
            }
            if (selected == null && previewKey != null) toastOnUi(R.string.detail_draft_preview_missing)
            displayTemplate(selected ?: classicTemplate(getString(R.string.detail_template_max)))
        }
    }

    /** 模板只替换展示层。切换前释放旧组合，不重走 initData 或触发新的目录请求。 */
    private fun displayTemplate(template: DetailPageTemplate) {
        if (isFinishing || isDestroyed || appliedTemplate == template) return
        val previous = appliedTemplate
        if (previous?.type == DetailTemplateType.MD3) {
            binding.composeHeader.disposeComposition()
            binding.composeBody.disposeComposition()
            binding.composeActionBar.disposeComposition()
        } else if (previous != null) {
            binding.composeTemplate.disposeComposition()
        }
        appliedTemplate = template
        val md3 = template.type == DetailTemplateType.MD3
        val classic = template.type == DetailTemplateType.COMPOSE
        // 原生经典和 MD3 互斥；隐藏的控制器不再决定经典的系统栏或内容避让。
        binding.titleBar.gone(!classic)
        binding.composeTopBar.gone(classic)
        supportActionBar?.setDisplayShowTitleEnabled(classic)
        contentBgColor = -1
        if (classic) {
            coverColorScheme = null
            binding.vwBg.setBackgroundColor(0x50000000)
            binding.titleBar.refreshTopBarContentColor()
        } else {
            binding.vwBg.background = backdropDrawable
        }
        if (classic) {
            updateClassicSideInsets(ViewCompat.getRootWindowInsets(binding.vwBg))
        } else {
            updateTemplateTopPadding()
        }
        refreshDetailSystemBar()
        val showBackdrop = template.type != DetailTemplateType.HTML &&
            template.isSectionVisible(DetailSectionKey.COVER)
        binding.refreshLayout.gone(!md3)
        binding.flAction.gone(!md3)
        binding.composeTemplate.gone(md3)
        binding.bgBook.gone(!md3 || !showBackdrop)
        binding.classicBgBook.gone(!classic || !showBackdrop)
        if (!md3 || !showBackdrop) {
            Glide.with(this).clear(binding.bgBook)
            binding.bgBook.setImageDrawable(null)
        }
        if (!classic || !showBackdrop) {
            Glide.with(this).clear(binding.classicBgBook)
            binding.classicBgBook.setImageDrawable(null)
        }
        if (showBackdrop) loadBackdropCover()
        if (md3) {
            installComposeHeader(template)
            installComposeBody(template)
            installComposeActionBar()
        } else {
            seedOverlayColor = 0
            backdropDrawable?.setSeedOverlay(0)
            installTemplatePage(template)
        }
        book?.let { bindTemplateIntro(template, it) }
    }

    private fun installTemplatePage(template: DetailPageTemplate) {
        val content = BookInfoClassicContent(introContainer, authorWorksView)
        val host = binding.composeTemplate
        host.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        host.setContent {
            LegadoTheme {
                val colors = MaterialTheme.colorScheme
                SideEffect {
                    if (template.type == DetailTemplateType.COMPOSE) applyClassicColorScheme(colors)
                    else applyDetailColorScheme(colors)
                }
                val state = composeState.state
                if (template.type == DetailTemplateType.COMPOSE) {
                    BookInfoScreen(
                        template = template,
                        state = state,
                        content = content,
                        actions = pageActions,
                    )
                } else {
                    val revision = htmlRevision
                    val snapshot = remember(revision) { book?.copy() }
                    if (snapshot != null && snapshot.bookUrl == state.bookUrl) {
                        BookInfoHtmlPage(
                            template = template,
                            state = state,
                            book = snapshot,
                            revision = revision,
                            works = viewModel.authorOtherWorksData.value ?: BookInfoViewModel.AuthorOtherWorksState.Idle,
                            handler = if (isPreview) null else htmlHandler,
                            onRenderError = {
                                host.post {
                                    if (!isDestroyed && !isFinishing && appliedTemplate === template) {
                                        toastOnUi(R.string.detail_page_html_render_failed)
                                        displayTemplate(classicTemplate(getString(R.string.detail_template_max)))
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    /** 不在后台重复运行隐藏的简介脚本。预览只展示纯文本，不安装带书源权限的桥。 */
    private fun bindTemplateIntro(template: DetailPageTemplate, book: Book) {
        introBindingId++
        introWebJob?.cancel()
        glideImageGetter?.clear()
        glideImageGetter = null
        // 用 String 值驱动 Compose；网络详情可能原地改写同一个 Book 实例。
        val intro = if (isPreview) BookInfoHtmlDataBuilder.plainIntro(book) else book.getDisplayIntro()
        composeState.update { copy(introText = intro) }
        // 作者作品的边距不能依赖简介是否显示。
        if (template.type != DetailTemplateType.HTML) {
            val side = (template.horizontalPadding ?: 8).dpToPx()
            authorWorksView.setPadding(side, authorWorksView.paddingTop, side, authorWorksView.paddingBottom)
        }
        if (template.type == DetailTemplateType.HTML || !template.isSectionVisible(DetailSectionKey.INTRO)) {
            destroyWeb()
            return
        }
        if (template.type == DetailTemplateType.COMPOSE && !isBookInfoComplexIntro(intro)) {
            destroyWeb()
            return
        }
        if (isPreview) {
            if (introTextView.parent == null) introContainer.addView(introTextView)
            introTextView.text = BookInfoHtmlDataBuilder.plainIntro(book)
        } else {
            showBookIntro(book)
        }
        if (initIntroView) {
            introTextView.textSize = template.introFontSize.toFloat()
            val rawIntro = book.getDisplayIntro().orEmpty()
            val plainIntro = isPreview || (!rawIntro.startsWith("<usehtml>") &&
                !rawIntro.startsWith("<md>") && !rawIntro.startsWith("<useweb>"))
            // view_book_intro 的原行距为 0 / 1；切到富文本时恢复，不覆盖网页内部样式。
            introTextView.setLineSpacing(
                if (plainIntro) template.introLineSpacing.dpToPx().toFloat() else 0f, 1f,
            )
            introTextView.setPaddingRelative(
                if (template.horizontalPadding == null) 8.dpToPx() else 0,
                introTextView.paddingTop, 0, introTextView.paddingBottom,
            )
        }
    }

    /**
     * 正文区当前的实际底色（ARGB）。
     *
     * 初始为 -1（无效值），保证首次回调一定会写一次。之后由 [BookInfoBody] 的
     * `onContentColorChange` 在「整页跟随封面取色」算出新颜色时更新 ——
     * 存下来是为了去重：Compose 每帧都可能回报同一个颜色，重复 `setBackgroundColor`
     * 会让整页不断重绘。
     */
    private var contentBgColor: Int = -1
    private var coverColorScheme by mutableStateOf<ColorScheme?>(null)
    private var followCoverColor by mutableStateOf(AppConfig.bookInfoFollowCoverColor)

    /**
     * 页级渐变蒙层（`vw_bg` 的背景）。
     *
     * 「整页跟随封面取色」会把内容区底色换掉，而渐变的最后一个色标必须与内容区底色
     * 逐值相同，否则头部底边会露出旧色的缝。因此这里持有引用，取色变化时同步
     * [BookInfoBackdropDrawable.setBaseColor]。
     */
    private var backdropDrawable: BookInfoBackdropDrawable? = null
    /**
     * 页级 seedOverlay 当前值（ARGB），0 = 不叠加。
     *
     * 与 [contentBgColor] 同理只做去重：Compose 每个组合提交都会回报一次，
     * 直接转给 drawable 会让 `invalidateSelf` 每帧触发整页重绘。
     */
    private var seedOverlayColor: Int = -1

    // 两套布局的简介可用宽度不同，延迟到本次排版完成再交给图片加载器。
    private var introBindingId = 0L
    private var glideImageGetter: GlideImageGetter? = null

    private val textViewTagHandler by lazy {
        TextViewTagHandler(object : TextViewTagHandler.OnButtonClickListener {
            override fun onButtonClick(name: String, click: String) {
                viewModel.onButtonClick(this@BookInfoActivity, "info button $name", click)
            }
        })
    }

    private val authorOtherWorksAdapter by lazy {
        SearchAdapter(this, this)
    }

    /**
     * 「作者其他作品」整块的 View（`view_book_info_author_works.xml`）。
     *
     * 2026-11-17 正文区统一化后，这块从 `activity_book_info.xml` 抽出成独立布局，
     * 由 `compose_body`（[BookInfoBody]）的 `AndroidView` 挂载。
     *
     * 之所以由 Activity 持有而不是 `remember` 在 Compose 里：`showAuthorOtherWorks(state)`
     * 会在 ViewModel 的任意一次 `authorOtherWorksData` 回调里直接改子 View 的可见性与文案，
     * 与 Compose 的组合周期无关。lazy 保证 `initAuthorOtherWorksView()` 能在
     * `setContent` 之前先把它装好适配器 —— 否则第一次组合时 RecyclerView 还是空的。
     */
    private val authorWorksView by lazy {
        LayoutInflater.from(this).inflate(R.layout.view_book_info_author_works, null)
    }

    private val authorWorksBinding by lazy {
        ViewBookInfoAuthorWorksBinding.bind(authorWorksView)
    }

    /**
     * 简介宿主（`tv_intro_container` 的替代）。
     *
     * 原来它直接写在 `activity_book_info.xml` 的 `ll_info` 里，靠
     * `binding.tvIntroContainer` 访问；正文区统一化后不再有这个 id，改由这里
     * new 一个等价的 FrameLayout 交给 [BookInfoBody] 的 `AndroidView`。
     *
     * ⚠️ 高度必须是 `WRAP_CONTENT`：`showBookIntro` 的四条分支都靠它随内容长高
     * （`introTextView` 是 wrap_content 的 ScrollTextView，`<useweb>` 分支则是
     * WebView 自己改 layoutParams.height）。给 `MATCH_PARENT` 会让 Compose 在
     * 约束为 Infinity 时量出 0 高度，简介整块消失。
     */
    private val introContainer by lazy {
        FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    @SuppressLint("PrivateResource")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        if (!isPreview) register(this)
        binding.titleBar.setBackgroundResource(R.color.transparent)
        binding.titleBar.refreshTopBarContentColor()
        binding.refreshLayout.setColorSchemeColors(accentColor)
        binding.llContentBg.setBackgroundColor(backgroundColor)
        binding.vSpacerBottom.setBackgroundColor(backgroundColor)
        binding.flAction.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        binding.flAction.applyNavigationBarPadding(withInitialPadding = true)
        initAuthorOtherWorksView()
        installBackdropGradient()
        installBackdropCover()
        installFloatingTopBar()
        // 观察共同父容器，不替换 TitleBar 自己的状态栏顶距监听，也不消费子控件的 inset。
        binding.vwBg.setOnApplyWindowInsetsListenerCompat { _, insets ->
            updateClassicSideInsets(insets)
            insets
        }
        ViewCompat.requestApplyInsets(binding.vwBg)
        binding.composeTopBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateTemplateTopPadding()
        }
        binding.titleBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateTemplateTopPadding()
        }
        loadDetailTemplate()
        viewModel.bookData.observe(this) { showBook(it) }
        viewModel.chapterListData.observe(this) { upLoading(false, it) }
        viewModel.authorOtherWorksData.observe(this) {
            showAuthorOtherWorks(it)
            htmlRevision++
        }
        viewModel.waitDialogData.observe(this) { upWaitDialogStatus(it) }
        if (isPreview) {
            binding.refreshLayout.isEnabled = false
            viewModel.loadPreview()
        } else {
            viewModel.initData(intent)
            initViewEvent()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isPreview || intent.hasExtra(EXTRA_PREVIEW_TEMPLATE_ID) || intent.hasExtra(EXTRA_PREVIEW_DRAFT_KEY)) return
        setIntent(intent)
        viewModel.initData(intent)
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        if (isPreview) return false
        menuInflater.inflate(R.menu.book_info, menu)
        editMenuItem = menu.findItem(R.id.menu_edit)
        menuCustomBtn = menu.findItem(R.id.menu_custom_btn).also {
            it.isVisible = viewModel.hasCustomBtn
        }
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val prepared = super.onPrepareOptionsMenu(menu)
        // 兼容菜单准备和系统栏更新共用当前详情页色板。
        refreshDetailSystemBar()
        return prepared
    }

    override fun setupSystemBar() {
        super.setupSystemBar()
        refreshDetailSystemBar()
    }

    private fun refreshDetailSystemBar() {
        if (appliedTemplate?.type == DetailTemplateType.COMPOSE) {
            // 与上游 themeMode=dark 的透明 TitleBar 一致，不跟随 MD3 的正文色板。
            setLightStatusBar(false)
        } else {
            bookInfoTopBar?.refreshSystemBar()
        }
    }

    @Suppress("DEPRECATION")
    private fun updateClassicSideInsets(insets: WindowInsetsCompat?) {
        if (appliedTemplate?.type != DetailTemplateType.COMPOSE) return
        // 沿用原悬浮顶栏的侧边避让条件；只补左右，顶部仍由 TitleBar 自身维护。
        val systemUi = window.decorView.systemUiVisibility
        val drawsUnderStatusBar = systemUi and View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN != 0 ||
            window.attributes.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS != 0
        val sides = if (drawsUnderStatusBar) {
            insets?.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.navigationBars())
        } else null
        val bar = binding.titleBar
        bar.setPadding(sides?.left ?: 0, bar.paddingTop, sides?.right ?: 0, bar.paddingBottom)
        updateTemplateTopPadding()
    }

    private fun updateTemplateTopPadding() {
        val bar = if (appliedTemplate?.type == DetailTemplateType.COMPOSE) {
            binding.titleBar
        } else {
            binding.composeTopBar
        }
        binding.composeTemplate.setPadding(bar.paddingLeft, bar.bottom, bar.paddingRight, 0)
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        prepareBookInfoMenu(menu)
        return super.onMenuOpened(featureId, menu)
    }

    /** Compose 菜单和兼容菜单共用动态可见性、开关及勾选状态。 */
    private fun prepareBookInfoMenu(menu: Menu) {
        menu.findItem(R.id.menu_custom_btn)?.isVisible = viewModel.hasCustomBtn
        menu.findItem(R.id.menu_can_update)?.isChecked =
            viewModel.bookData.value?.canUpdate ?: true
        menu.findItem(R.id.menu_split_long_chapter)?.isChecked =
            viewModel.bookData.value?.getSplitLongChapter() ?: true
        menu.findItem(R.id.menu_login)?.isVisible =
            viewModel.bookSource?.hasLogin() == true
        menu.findItem(R.id.menu_set_source_variable)?.isVisible =
            viewModel.bookSource != null
        menu.findItem(R.id.menu_set_book_variable)?.isVisible =
            viewModel.bookSource != null
        menu.findItem(R.id.menu_can_update)?.isVisible =
            viewModel.bookSource != null
        menu.findItem(R.id.menu_split_long_chapter)?.isVisible =
            viewModel.bookData.value?.isLocalTxt ?: false
        menu.findItem(R.id.menu_upload)?.isVisible =
            viewModel.bookData.value?.isLocal ?: false
        menu.findItem(R.id.menu_delete_alert)?.isChecked =
            LocalConfig.bookInfoDeleteAlert
        menu.findItem(R.id.menu_show_read_record)?.isChecked =
            AppConfig.bookInfoShowReadRecord
        menu.findItem(R.id.menu_show_author_other_works)?.isChecked =
            AppConfig.bookInfoShowAuthorOtherWorks
        menu.findItem(R.id.menu_show_book_tag)?.isChecked =
            AppConfig.bookInfoShowBookTag
        menu.findItem(R.id.menu_follow_cover_color)?.isChecked = AppConfig.bookInfoFollowCoverColor
        menu.findItem(R.id.menu_follow_cover_color)?.isEnabled = !AppConfig.isEInkMode &&
            appliedTemplate?.let {
                it.type == DetailTemplateType.MD3 && it.tintCover && it.isSectionVisible(DetailSectionKey.COVER)
            } == true
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        if (isPreview) return super.onCompatOptionsItemSelected(item)
        when (item.itemId) {
            R.id.menu_custom_btn -> onCustomButtonAction()

            R.id.menu_edit -> {
                viewModel.getBook()?.let {
                    infoEditResult.launch {
                        putExtra("bookUrl", it.bookUrl)
                    }
                }
            }

            R.id.menu_share_it -> {
                viewModel.getBook()?.let {
                    val bookJson = GSON.toJson(it)
                    val shareStr = "${it.bookUrl}#$bookJson"
                    SourceCallBack.callBackBtn(
                        this,
                        SourceCallBack.CLICK_SHARE_BOOK,
                        viewModel.bookSource,
                        it,
                        null,
                        result = shareStr,
                    ) {
                        val intent = Intent(Intent.ACTION_SEND)
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        intent.putExtra(Intent.EXTRA_TEXT, shareStr)
                        intent.type = "text/plain"
                        startActivity(Intent.createChooser(intent, it.name))
                    }
                }
            }

            R.id.menu_refresh -> {
                refreshBook()
            }

            R.id.menu_login -> viewModel.bookSource?.let {
                startActivity<SourceLoginActivity> {
                    putExtra("type", "bookSource")
                    putExtra("key", it.bookSourceUrl)
                    putExtra("bookUrl", book?.bookUrl)
                }
            }

            R.id.menu_top -> viewModel.topBook()
            R.id.menu_set_source_variable -> setSourceVariable()
            R.id.menu_set_book_variable -> setBookVariable()
            // AI 整章净化（移植自阅读C）：以当前阅读进度所在章为起点，
            // 由对话框让用户决定处理多少章。这里只负责把「书 + 起点」传进去。
            R.id.menu_ai_purify -> {
                viewModel.getBook()?.let { book ->
                    val start = book.durChapterIndex.coerceAtLeast(0)
                    showDialogFragment(AiChapterPurifyDialog.newInstance(book, start))
                }
            }

            R.id.menu_copy_book_url -> viewModel.getBook()?.let {
                SourceCallBack.callBackBtn(
                    this,
                    SourceCallBack.CLICK_COPY_BOOK_URL,
                    viewModel.bookSource,
                    it,
                    null,
                    result = it.bookUrl,
                ) {
                    sendToClip(it.bookUrl)
                }
            }

            R.id.menu_copy_toc_url -> viewModel.getBook()?.let {
                SourceCallBack.callBackBtn(
                    this,
                    SourceCallBack.CLICK_COPY_TOC_URL,
                    viewModel.bookSource,
                    it,
                    null,
                    result = it.tocUrl,
                ) {
                    sendToClip(it.tocUrl)
                }
            }

            // 是否禁止更新
            R.id.menu_can_update -> {
                viewModel.getBook()?.let {
                    it.canUpdate = !it.canUpdate
                    if (viewModel.inBookshelf) {
                        if (!it.canUpdate) {
                            it.removeType(BookType.updateError)
                            toastOnUi("已禁止更新，书架刷新时将不再检查此书的新章节")
                        }
                        viewModel.saveBook(it)
                    }
                }
            }

            R.id.menu_clear_cache -> viewModel.getBook()?.let { book ->
                alert(R.string.clear_cache) {
                    setMessage(getString(R.string.sure_clear_cache, book.name))
                    noButton()
                    yesButton {
                        SourceCallBack.callBackBtn(this@BookInfoActivity, SourceCallBack.CLICK_CLEAR_CACHE, viewModel.bookSource, book, null) {
                            viewModel.clearCache(book)
                        }
                    }
                }
            }
            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_split_long_chapter -> {
                upLoading(true)
                viewModel.getBook()?.let {
                    it.setSplitLongChapter(!item.isChecked)
                    viewModel.loadBookInfo(it, false)
                }
                item.isChecked = !item.isChecked
                if (!item.isChecked) longToastOnUi(R.string.need_more_time_load_content)
            }

            R.id.menu_delete_alert -> LocalConfig.bookInfoDeleteAlert = !item.isChecked
            R.id.menu_show_read_record -> {
                AppConfig.bookInfoShowReadRecord = !item.isChecked
                viewModel.getBook()?.let { upReadRecord(it) }
            }
            R.id.menu_show_author_other_works -> {
                AppConfig.bookInfoShowAuthorOtherWorks = !item.isChecked
                viewModel.getBook()?.let { upAuthorOtherWorksVisibility(it) }
            }
            R.id.menu_follow_cover_color -> {
                followCoverColor = !AppConfig.bookInfoFollowCoverColor
                AppConfig.bookInfoFollowCoverColor = followCoverColor
                item.isChecked = followCoverColor
            }
            R.id.menu_show_book_tag -> {
                AppConfig.bookInfoShowBookTag = !item.isChecked
                viewModel.getBook()?.let { upTag(it) }
            }
            R.id.menu_upload -> {
                viewModel.getBook()?.let { book ->
                    book.getRemoteUrl()?.let {
                        alert(R.string.draw, R.string.sure_upload) {
                            okButton {
                                upLoadBook(book)
                            }
                            cancelButton()
                        }
                    } ?: upLoadBook(book)
                }
            }
        }
        return super.onCompatOptionsItemSelected(item)
    }

    /** 主页定制入口与兼容菜单复用书源原有动作，不另建第二套定制功能。 */
    private fun onCustomButtonAction() {
        if (!viewModel.hasCustomBtn) return
        val source = viewModel.bookSource ?: return
        val book = viewModel.getBook() ?: return
        SourceCallBack.callBackBtn(
            this,
            SourceCallBack.CLICK_CUSTOM_BUTTON,
            source,
            book,
            null,
        )
    }

    override fun observeLiveBus() {
        if (isPreview) return
        observeEvent<Unit>(EventBus.DETAIL_PAGE_TEMPLATE_CHANGED) { loadDetailTemplate() }
        viewModel.actionLive.observe(this) {
            when (it) {
                "selectBooksDir" -> localBookTreeSelect.launch {
                    title = getString(R.string.select_book_folder)
                }
            }
        }

        observeEvent<Boolean>(EventBus.REFRESH_BOOK_INFO) {
            // 书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                refreshBook()
            }
        }

        observeEvent<Boolean>(EventBus.REFRESH_BOOK_TOC) {
            // 书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                refreshToc()
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (initIntroView && ev.action == MotionEvent.ACTION_DOWN) {
            currentFocus?.let {
                if (it === introTextView && introTextView.hasSelection()) {
                    it.clearFocus()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun refreshBook() {
        upLoading(true)
        viewModel.getBook()?.let {
            viewModel.refreshBook(it)
        }
    }

    private fun refreshToc() {
        upLoading(true)
        viewModel.getBook()?.let {
            viewModel.loadChapter(it, true, isFromBookInfo = true)
        }
    }

    private fun upLoadBook(
        book: Book,
        bookWebDav: RemoteBookWebDav? = AppWebDav.defaultBookWebDav,
    ) {
        lifecycleScope.launch {
            waitDialog.setText("上传中.....")
            waitDialog.show()
            try {
                bookWebDav
                    ?.upload(book)
                    ?: throw NoStackTraceException("未配置webDav")
                // 更新书籍最后更新时间,使之比远程书籍的时间新
                book.lastCheckTime = System.currentTimeMillis()
                viewModel.saveBook(book)
            } catch (e: Exception) {
                toastOnUi(e.localizedMessage)
            } finally {
                waitDialog.dismiss()
            }
        }
    }

    private fun showBook(book: Book) = binding.run {
        if (!isPreview) AppLog.putReaderDebug(
            "[TOC] showBook回调: name=${book.name}, " +
                "intro.len=${book.intro?.length ?: -1}, intro.prefix='${book.intro?.take(16) ?: "null"}', " +
                "coverUrl='${book.coverUrl?.take(40) ?: "null"}', " +
                "latestChapterTitle='${book.latestChapterTitle}', " +
                "totalChapterNum=${book.totalChapterNum}",
        )
        showCover(book)
        // 书籍元数据由共享 Compose 状态提供；封面更新统一在 showCover 中分发。
        composeState.update {
            copy(
                name = book.name,
                author = book.getRealAuthor(),
                originName = book.originName,
                // 书源标识：封面与取色都要它（受保护书源的图片必须带 Referer/Cookie）
                origin = book.origin,
                isLocal = book.isLocal,
                isWebFile = book.isWebFile,
                // 目录加载失败时仍展示书籍已有章数与真实阅读进度。
                totalChapterNum = book.totalChapterNum,
                durChapterTitle = book.durChapterTitle,
                latestChapterTitle = book.latestChapterTitle,
                // 阅读进度：摘要区的「共 N 章 | 已读 M 章」使用书籍记录。
                // 用 durChapterIndex 而不是目录里的下标：换源后目录可能还没刷新，
                // Book 上的进度才是用户真实的阅读位置。
                durChapterIndex = book.durChapterIndex,
                durChapterPos = book.durChapterPos,
            )
        }
        appliedTemplate?.let { bindTemplateIntro(it, book) }
        htmlRevision++
        upReadRecord(book)
        hasCustomButton = viewModel.hasCustomBtn
        menuCustomBtn?.isVisible = hasCustomButton
        upTvBookshelf()
        upKinds(book)
        upGroup(book.group)
        if (!isPreview) viewModel.prepareAuthorOtherWorks(book)
        upAuthorOtherWorksVisibility(book)
    }

    private fun upAuthorOtherWorksVisibility(book: Book) {
        if (!AppConfig.bookInfoShowAuthorOtherWorks || book.isLocal || book.getRealAuthor().isBlank()) {
            composeState.update { copy(showAuthorOtherWorks = false) }
        } else {
            composeState.update { copy(showAuthorOtherWorks = true) }
        }
    }

    inner class CustomWebViewClient(
        private val jsStr: String,
    ) : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            request?.let {
                val uri = it.url
                return when (uri.scheme) {
                    "http", "https" -> false
                    "legado", "yuedu" -> {
                        startActivity<OnLineImportActivity> {
                            data = uri
                        }
                        true
                    }

                    else -> {
                        binding.root.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                            openUrl(uri)
                        }
                        true
                    }
                }
            }
            return true
        }
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            view?.evaluateJavascript(jsStr, null)
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            view?.let {
                scheduleInlineContentFit(it, afterLayout = {
                    introContainer.requestLayout()
                })
            }
        }
    }

    private fun showBookIntro(book: Book) {
        // 切换到其他简介（包括纯文本）后，不再挂回尚在拼装的旧网页。
        introWebJob?.cancel()
        val intro = book.getDisplayIntro()
        if (intro?.startsWith("<useweb>") == true) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 8) {
                introTextView.text = intro
                return
            }
            val rawHtml = intro.substring(8, lastIndex)
            val source = viewModel.bookSource
            val sourceKey = source?.getKey()
            if (pooledWebView != null && pooledWebViewSourceKey != sourceKey) {
                destroyWeb()
            }
            introWebJob = lifecycleScope.launch {
                // jsLib 可能同步读取远程脚本，首屏和后续导航只在 IO 拼装一次。
                val (html, injection) = withContext(IO) {
                    val injection = buildString {
                        appendLine("var globalCache=window.$nameCache,sourceCache=window.$nameSourceCache;")
                        append(buildUseWebInjection(source))
                    }
                    wrapUseWebHtml(rawHtml, injection) to injection
                }
                if (viewModel.bookSource?.getKey() != sourceKey) return@launch
                bindUseWebIntro(html, source, injection)
            }
            return
        }
        if (!initIntroView || pooledWebView != null) {
            destroyWeb()
            introContainer.removeAllViews()
            introContainer.addView(introTextView)
            initIntroView = true
        }
        if (intro.isNullOrBlank()) {
            introTextView.setText(R.string.book_intro)
            return
        }
        val tvIntro = introTextView
        if (!intro.startsWith("<usehtml>") && !intro.startsWith("<md>")) {
            tvIntro.text = intro
            return
        }
        val bindingId = introBindingId
        tvIntro.requestLayout()
        tvIntro.doOnLayout {
            if (bindingId != introBindingId || isDestroyed || isFinishing) return@doOnLayout
            val imgAvailableWidth = (it.width - it.paddingLeft - it.paddingRight - 8.dpToPx()).coerceAtLeast(1)
            showRichIntro(tvIntro, intro, imgAvailableWidth)
        }
    }

    private fun showRichIntro(tvIntro: ScrollTextView, intro: String, imgAvailableWidth: Int) {
        if (intro.startsWith("<usehtml>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 9) {
                tvIntro.text = intro
                return
            }
            val html = intro.substring(9, lastIndex)
            tvIntro.setHtml(
                html,
                GlideImageGetter(
                    this, tvIntro, lifecycle, imgAvailableWidth, viewModel.bookSource?.bookSourceUrl,
                ).also { glideImageGetter = it },
                textViewTagHandler,
                imgOnLongClickListener = {
                    showDialogFragment(PhotoDialog(it, viewModel.bookSource?.bookSourceUrl))
                },
                imgOnClickListener = {
                    viewModel.onButtonClick(this@BookInfoActivity, "info image", it)
                },
            )
        } else {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 4) {
                tvIntro.text = intro
                return
            }
            val mark = intro.substring(4, lastIndex)
            introWebJob = lifecycleScope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tvIntro.setTextClassifier(TextClassifier.NO_OP)
                }
                val context = this@BookInfoActivity
                val markwon: Markwon
                val markdown = withContext(IO) {
                    markwon = Markwon.builder(context)
                        .usePlugin(object : io.noties.markwon.AbstractMarkwonPlugin() {
                            override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                                builder.linkResolver(InnerBrowserLinkResolver)
                            }
                        })
                        .usePlugin(
                            GlideImagesPlugin.create(
                                Glide.with(context)
                                    .applyDefaultRequestOptions(
                                        RequestOptions()
                                            .override(imgAvailableWidth)
                                            .encodeQuality(88),
                                    ),
                            ),
                        )
                        .usePlugin(HtmlPlugin.create())
                        .usePlugin(TablePlugin.create(context))
                        .build()
                    markwon.toMarkdown(mark)
                }
                tvIntro.setMarkdown(
                    markwon,
                    markdown,
                    imgOnLongClickListener = { source ->
                        showDialogFragment(PhotoDialog(source, viewModel.bookSource?.bookSourceUrl))
                    },
                )
            }
        }
    }

    /**
     * 主线程执行 useweb 简介的 WebView 装配与内容加载。
     *
     * 前置假设：html 已经在 IO 线程拼装完成（参考 [showBookIntro] 的 <useweb> 分支），
     * 本方法内不再触碰 SharedJsScope 相关的同步接口，避免主线程重新陷入 runBlocking。
     */
    private fun bindUseWebIntro(html: String, source: BookSource?, injection: String) {
        val pooledWebView = this.pooledWebView ?: let {
            val pooledWebView = WebViewPool.acquire(this, Scope.INLINE)
            val webView = pooledWebView.realWebView
            webView.onResume()
            prepareForInlineContent(webView)
            installInlineContentRefitOnTouch(webView) {
                introContainer.requestLayout()
            }
            webView.addJavascriptInterface(WebCacheManager, nameCache)
            val sourceKey = source?.getKey()
            // 空源标识会让源缓存回退到全局键，不能把它当作独立缓存。
            if (!sourceKey.isNullOrBlank()) {
                webView.addJavascriptInterface(SourceWebCacheManager(sourceKey), nameSourceCache)
            } else {
                webView.removeJavascriptInterface(nameSourceCache)
            }
            source?.let {
                webView.addJavascriptInterface(it as BaseSource, nameSource)
                val webJsExtensions = WebJsExtensions(it, this, webView)
                webView.addJavascriptInterface(webJsExtensions, nameJava)
            }
            pooledWebView
        }
        val webView = pooledWebView.realWebView
        webView.webViewClient = CustomWebViewClient(injection)
        prepareForInlineContent(webView)
        installInlineContentRefitOnTouch(webView) {
            introContainer.requestLayout()
        }
        if (initIntroView || this.pooledWebView == null) {
            initIntroView = false
            this.pooledWebView = pooledWebView
            pooledWebViewSourceKey = source?.getKey()
            introContainer.removeAllViews()
        }
        (webView.parent as? ViewGroup)?.removeView(webView)
        introContainer.addView(webView)
        val bookUrl = viewModel.getBook()?.bookUrl
            ?.takeIf { it.startsWith("http", true) }
            ?.substringBefore(",")
        webView.loadDataWithBaseURL(bookUrl, html, "text/html", "utf-8", bookUrl)
    }

    private fun upKinds(book: Book) {
        lifecycleScope.launch {
            val kinds = book.getKindList().toMutableList()
            if (!isPreview && book.isLocal) {
                val size = withContext(IO) { FileDoc.fromFile(book.bookUrl).size }
                if (size > 0) kinds.add(ConvertUtils.formatFileSize(size))
            }
            if (viewModel.getBook(false)?.bookUrl == book.bookUrl) {
                val kindList = kinds.toList()
                composeState.update { copy(kinds = kindList) }
            }
        }
    }

    private data class BackdropCover(val path: String?, val sourceOrigin: String)

    private var backdropCover: BackdropCover? = null

    private fun installBackdropCover() {
        binding.bgBook.addOnLayoutChangeListener { _, left, top, right, bottom,
                                                 oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                loadBackdropCover()
            }
        }
    }

    private fun loadBackdropCover() {
        val template = appliedTemplate ?: return
        if (template.type == DetailTemplateType.HTML || !template.isSectionVisible(DetailSectionKey.COVER)) return
        val cover = backdropCover ?: return
        if (isFinishing || isDestroyed) return
        if (template.type == DetailTemplateType.COMPOSE) {
            BookCover.loadBlur(this, cover.path, false, cover.sourceOrigin)
                .into(binding.classicBgBook)
            return
        }
        val bgBook = binding.bgBook
        // 新旧系统和横竖屏均使用实际显示比例，首次测量前由布局监听补发请求。
        if (bgBook.width <= 0 || bgBook.height <= 0) return
        loadBookInfoBackdrop(
            context = this,
            view = bgBook,
            path = cover.path,
            sourceOrigin = cover.sourceOrigin,
        )
    }

    private fun showCover(book: Book) {
        binding.bgBook.colorFilter = EInkRender.androidFilterOrNull()
        binding.classicBgBook.colorFilter = EInkRender.androidFilterOrNull()
        val displayCover = BookCover.getDisplayCover(book)
        backdropCover = BackdropCover(displayCover, book.origin)
        composeState.update {
            copy(bookUrl = book.bookUrl, coverPath = displayCover, origin = book.origin)
        }
        loadBackdropCover()
    }

    private fun upLoading(isLoading: Boolean, chapterList: List<BookChapter>? = null) {
        when {
            isLoading -> {
                composeState.update { copy(tocLoading = true, tocLoadFailed = false) }
            }

            chapterList.isNullOrEmpty() -> {
                composeState.update {
                    copy(
                        tocLoading = false,
                        tocLoadFailed = true,
                        latestChapterTitle = book?.latestChapterTitle,
                    )
                }
            }

            else -> {
                book?.let {
                    composeState.update {
                        copy(
                            tocLoading = false,
                            tocLoadFailed = false,
                            durChapterTitle = it.durChapterTitle,
                            latestChapterTitle = it.latestChapterTitle,
                            totalChapterNum = it.totalChapterNum,
                        )
                    }
                }
            }
        }
    }

    /**
     * 加入书架 / 移出书架。
     *
     * 动作区的书架入口统一调用这里，保留网页文件的下载确认分支。
     */
    private fun onShelfAction() {
        viewModel.getBook()?.let { book ->
            if (viewModel.inBookshelf) {
                deleteBook()
            } else {
                if (book.isWebFile) {
                    showWebFileDownloadAlert()
                } else {
                    viewModel.addToBookshelf(success = {
                        upTvBookshelf()
                    })
                }
            }
        }
    }

    /**
     * 打开阅读。
     *
     * 网页文件先走下载确认，再交给既有阅读页面。
     */
    private fun onReadAction() {
        viewModel.getBook()?.let { book ->
            if (book.isWebFile) {
                showWebFileDownloadAlert {
                    readBook(it)
                }
            } else {
                readBook(book)
            }
        }
    }

    private fun upTvBookshelf() {
        composeState.update { copy(inBookshelf = viewModel.inBookshelf) }
        editMenuItem?.isVisible = viewModel.inBookshelf
        // 书架状态变化（如加入书架）时同步刷新标签行的可见性
        viewModel.getBook(false)?.let { upTag(it) }
    }

    private fun upGroup(groupId: Long) {
        val forBook = book?.bookUrl
        viewModel.loadGroup(groupId) {
            if (book?.bookUrl != forBook || book?.group != groupId) return@loadGroup
            if (it.isNullOrEmpty()) {
                // 空分组：state 置 null，Compose 信息行按 isLocal 落到「本地未分组/未分组」
                composeState.update { copy(groupNames = null) }
            } else {
                // it 在 lambda 里是 String，update 接收者的 groupNames 同名，
                // 必须先落成局部变量再 copy，避免解析歧义悄悄复制旧值
                val groupName = it
                composeState.update { copy(groupNames = groupName) }
            }
        }
    }

    private fun upTag(book: Book) {
        // 标签属于书架管理功能，未加入书架的书籍不显示标签行与设置入口
        val showTagRow = AppConfig.bookInfoShowBookTag && viewModel.inBookshelf
        if (!showTagRow) {
            composeState.update { copy(showTagRow = false, tags = emptyList()) }
            return
        }
        val tagList = BookTagHelper.parse(book.customTag)
        composeState.update { copy(showTagRow = true, tags = tagList) }
    }

    /** 更换封面入口；横竖屏由同一头部回调调用。 */
    private fun onCoverClickAction() {
        viewModel.getBook()?.let {
            showDialogFragment(ChangeCoverDialog(it.name, it.author))
        }
    }

    /** 长按封面看大图：原来挂在 CoverImageView.setOnLongClickListener 上 */
    private fun onCoverLongClickAction() {
        viewModel.getBook()?.let { book ->
            BookCover.getDisplayCover(book)?.let { path ->
                showDialogFragment(PhotoDialog(path, isBook = true))
            }
        }
    }

    private fun onBookNameClickAction() {
        viewModel.getBook(false)?.let { book ->
            SourceCallBack.callBackBtn(
                this@BookInfoActivity,
                SourceCallBack.CLICK_BOOK_NAME,
                viewModel.bookSource,
                book,
                null,
                result = book.name,
            ) {
                SearchActivity.start(this@BookInfoActivity, book.name)
            }
        }
    }

    private fun onBookNameLongClickAction() {
        viewModel.getBook(false)?.let { book ->
            SourceCallBack.callBackBtn(
                this@BookInfoActivity,
                SourceCallBack.LONG_CLICK_BOOK_NAME,
                viewModel.bookSource,
                book,
                null,
                result = book.name,
            ) {
                SearchActivity.start(this@BookInfoActivity, book.name)
            }
        }
    }

    private fun onAuthorClickAction() {
        viewModel.getBook(false)?.let { book ->
            SourceCallBack.callBackBtn(
                this@BookInfoActivity,
                SourceCallBack.CLICK_AUTHOR,
                viewModel.bookSource,
                book,
                null,
                result = book.author,
            ) {
                SearchActivity.start(this@BookInfoActivity, book.author)
            }
        }
    }

    private fun onAuthorLongClickAction() {
        viewModel.getBook(false)?.let { book ->
            SourceCallBack.callBackBtn(
                this@BookInfoActivity,
                SourceCallBack.LONG_CLICK_AUTHOR,
                viewModel.bookSource,
                book,
                null,
                result = book.author,
            ) {
                SearchActivity.start(this@BookInfoActivity, book.author)
            }
        }
    }

    /**
     * 分类胶囊点击：按该分类搜索。
     *
     * 无书源时（`viewModel.bookSource == null`）原实现给 `LabelsBar` 传的是不带回调的
     * `setLabels(kinds)`，即点了什么都不发生；这里用早退保持同一语义。
     */
    private fun onKindClickAction(kind: String) {
        val source = viewModel.bookSource ?: return
        val book = viewModel.getBook(false) ?: return
        SourceCallBack.callBackBtn(
            this@BookInfoActivity,
            SourceCallBack.CLICK_BOOK_LABEL,
            source,
            book,
            null,
            result = kind,
        ) {
            SearchActivity.start(this@BookInfoActivity, source, kind)
        }
    }

    /** 分类胶囊长按：只触发书源回调，不进搜索（与原 LabelsBar 长按一致） */
    private fun onKindLongClickAction(kind: String) {
        val source = viewModel.bookSource ?: return
        val book = viewModel.getBook(false) ?: return
        SourceCallBack.callBackBtn(
            this@BookInfoActivity,
            SourceCallBack.LONG_CLICK_BOOK_LABEL,
            source,
            book,
            null,
            result = kind,
        )
    }

    /**
     * 详情信息行共用的业务回调。
     *
     * 与头部回调同理抽成具名函数，两套布局行为必须一致。
     */

    /** 点击在线书源名称，编辑当前书源。 */
    private fun onOriginClickAction() {
        viewModel.getBook()?.let { book ->
            if (book.isLocal) return@let
            if (!appDb.bookSourceDao.has(book.origin)) {
                toastOnUi(R.string.error_no_source)
                return@let
            }
            editSourceResult.launch {
                putExtra("sourceUrl", book.origin)
            }
        }
    }

    /** 操作区第四格：换源。 */
    private fun onChangeSourceAction() {
        viewModel.getBook()?.let { book ->
            showDialogFragment(ChangeBookSourceDialog(book.name, book.author))
        }
    }

    /** 查看目录：未入架先保存 book 与章节列表再打开（与原 tvTocView 行为一致） */
    private fun onViewTocAction() {
        viewModel.getBook()?.let { book ->
            AppLog.putReaderDebug(
                "[TOC] 点击查看目录: bookUrl=${book.bookUrl}, " +
                    "inBookshelf=${viewModel.inBookshelf}, " +
                    "chapterListData.size=${viewModel.chapterListData.value?.size}",
            )
            if (!viewModel.inBookshelf) {
                viewModel.saveBook(book) {
                    // 点击目录会保存book
                    viewModel.saveChapterList {
                        openChapterList()
                    }
                }
            } else {
                openChapterList()
            }
        }
    }

    /** 点击摘要中的阅读时长，查看本书阅读记录。 */
    private fun onReadRecordAction() {
        openBookReadRecord()
    }

    /** 设置分组 */
    private fun onChangeGroupAction() {
        viewModel.getBook()?.let {
            showDialogFragment(
                GroupSelectDialog(it.group),
            )
        }
    }

    /** 设置标签 */
    private fun onSetTagAction() {
        viewModel.getBook()?.let {
            showDialogFragment(
                BookTagSelectDialog(it.customTag),
            )
        }
    }

    /** 整页色雾覆盖整个窗口，头部到正文的渐变由 Compose 按头部实际高度绘制。 */
    private fun installBackdropGradient() {
        val vwBg = binding.vwBg
        val drawable = BookInfoBackdropDrawable(backgroundColor)
        backdropDrawable = drawable
        vwBg.background = drawable
    }

    private var bookInfoTopBar: BookInfoTopBarController? = null

    private fun installFloatingTopBar() {
        val content = findViewById<android.view.View>(R.id.book_info_scroll_content) ?: return
        val scrollView = binding.scrollView
        supportActionBar?.setDisplayShowTitleEnabled(false)
        val topBar = binding.composeTopBar
        topBar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        topBar.setContent {
            LegadoTheme {
                MaterialTheme(colorScheme = coverColorScheme ?: MaterialTheme.colorScheme) {
                    BookInfoTopBar(
                        inBookshelf = composeState.state.inBookshelf,
                        hasCustomButton = hasCustomButton,
                        preview = isPreview,
                        menuRequested = menuRequested,
                        onMenuShown = { menuRequested = false },
                        onCustomButtonClick = ::onCustomButtonAction,
                        onBackClick = { supportFinishAfterTransition() },
                        onPrepareMenu = ::prepareBookInfoMenu,
                        onMenuItemClick = { onCompatOptionsItemSelected(it) },
                    )
                }
            }
        }
        val controller = BookInfoTopBarController(
            scrollContent = content,
            scrollView = scrollView,
            topBar = topBar,
            window = window,
            onLightStatusBarChanged = {
                if (appliedTemplate?.type != DetailTemplateType.COMPOSE) setLightStatusBar(it)
            },
        )
        bookInfoTopBar = controller
        coverColorScheme?.let {
            controller.setPalette(it.surface.toArgb())
        }
        controller.install()
        binding.refreshLayout.setOnChildScrollUpCallback { _, _ -> !controller.isExpanded }
    }

    /** 经典沿用上游背景/次要文字/作品刷新色，不将 MD3 的封面色板写入共享 View。 */
    private fun applyClassicColorScheme(scheme: ColorScheme) {
        val background = scheme.background.toArgb()
        if (contentBgColor != background) {
            contentBgColor = background
            binding.root.setBackgroundColor(background)
        }
        if (initIntroView) {
            introTextView.setTextColor(scheme.onSurfaceVariant.toArgb())
            introTextView.setLinkTextColor(scheme.primary.toArgb())
        }
        val summary = ContextCompat.getColor(this, R.color.tv_text_summary)
        authorWorksBinding.tvAuthorOtherWorksState.setTextColor(summary)
        authorWorksBinding.ivAuthorOtherWorksRefresh.imageTintList =
            android.content.res.ColorStateList.valueOf(summary)
    }

    /** 统一头部、正文、顶部按钮、FAB 与 View 边界，取色只在头部发起一次。 */
    private fun applyDetailColorScheme(scheme: ColorScheme) {
        coverColorScheme = scheme
        val surface = scheme.surface.toArgb()
        if (contentBgColor != surface) {
            contentBgColor = surface
            binding.root.setBackgroundColor(surface)
            binding.llContentBg.setBackgroundColor(surface)
            binding.vSpacerBottom.setBackgroundColor(surface)
            backdropDrawable?.setBaseColor(surface)
        }
        bookInfoTopBar?.setPalette(surface)
        if (initIntroView) {
            introTextView.setTextColor(scheme.onSurface.toArgb())
            introTextView.setLinkTextColor(scheme.primary.toArgb())
        }
        authorWorksBinding.tvAuthorOtherWorksState.setTextColor(scheme.onSurfaceVariant.toArgb())
        authorWorksBinding.ivAuthorOtherWorksRefresh.imageTintList =
            android.content.res.ColorStateList.valueOf(scheme.primary.toArgb())
        binding.refreshLayout.setColorSchemeColors(scheme.primary.toArgb())
    }

    /**
     * 安装头部 ComposeView 的内容。
     *
     * 横竖屏使用相同的可滚动 Compose 结构，头部负责取色，正文和悬浮按钮共用色板。
     *
     * 书源名打开当前书源编辑页；换源由操作区第四格负责，阅读时长链接属于正文摘要。
     *
     * 隐藏或调序由当前模板决定，分组按钮的长按操作仍然设置标签。
     */
    private fun installComposeHeader(template: DetailPageTemplate) {
        val header = binding.composeHeader
        // 与仓内其它 ComposeView 宿主一致：随 ViewTree 生命周期销毁，
        // 否则退出页面后 composition 仍持有 Activity（详情页历史上已有泄漏排查记录）
        header.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        header.setContent {
            LegadoTheme {
                val state = composeState.state
                BookInfoHeaderWithBackdrop(
                    state = state,
                    template = template,
                    followCoverColor = followCoverColor && template.tintCover,
                    onCoverClick = pageActions.onCoverClick,
                    onCoverLongClick = pageActions.onCoverLongClick,
                    onNameClick = pageActions.onNameClick,
                    onNameLongClick = pageActions.onNameLongClick,
                    onAuthorClick = pageActions.onAuthorClick,
                    onAuthorLongClick = pageActions.onAuthorLongClick,
                    onOriginClick = pageActions.onOriginClick,
                    onKindClick = pageActions.onKindClick,
                    onKindLongClick = { pageActions.onKindLongClick(it) },
                    // 同一帧色板分发到正文、FAB、顶栏及 View 背景；色雾另做 400ms 颜色过渡。
                    onColorSchemeChange = ::applyDetailColorScheme,
                    onSeedOverlayChange = { argb ->
                        if (argb != seedOverlayColor) {
                            seedOverlayColor = argb
                            backdropDrawable?.setSeedOverlay(argb)
                        }
                    },
                )
            }
        }
    }

    /**
     * 安装正文区 ComposeView 的内容（`compose_body` → [BookInfoBody]）。
     *
     * 2026-11-17 用户要求「先统一」后，原来分列的三个 ComposeView
     * （`compose_actions` / `compose_info_rows` / 简介宿主）合并成这一个。
     * 原先 `installComposeActions` 与 `installComposeInfoRows` 两个方法已删除，
     * 内容按区块顺序搬进 [BookInfoBody]。
     *
     * 简介与「作者其他作品」两块 View 由本 Activity 创建并持有
     * （[introContainer] / [authorWorksView]），通过参数交给 Compose 挂载 ——
     * 它们的渲染逻辑（`showBookIntro` 的四个分支、`showAuthorOtherWorks` 的四态）
     * 保持原地不动，这次统一只改结构不改渲染。
     */
    private fun installComposeBody(template: DetailPageTemplate) {
        val body = binding.composeBody
        body.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        body.setContent {
            LegadoTheme {
                MaterialTheme(colorScheme = coverColorScheme ?: MaterialTheme.colorScheme) {
                    BookInfoBody(
                        state = composeState.state,
                        introView = introContainer,
                        authorWorksView = authorWorksView,
                        template = template,
                        onShelfClick = pageActions.onShelfClick,
                        onTocClick = pageActions.onOpenTocClick,
                        onGroupClick = pageActions.onChangeGroupClick,
                        onTagLongClick = pageActions.onSetTagClick,
                        onChangeSourceClick = pageActions.onChangeSourceClick,
                        onReadRecordClick = pageActions.onReadRecordClick,
                    )
                }
            }
        }
    }

    private fun installComposeActionBar() {
        val bar = binding.composeActionBar
        bar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        bar.setContent {
            LegadoTheme {
                MaterialTheme(colorScheme = coverColorScheme ?: MaterialTheme.colorScheme) {
                    BookInfoBottomActionBar(onReadClick = pageActions.onReadClick)
                }
            }
        }
    }

    private fun initViewEvent() = binding.run {
        refreshLayout.setOnRefreshListener {
            refreshLayout.isRefreshing = false
            refreshBook()
        }
    }

    private fun openBookReadRecord() {
        viewModel.getBook(false)?.let { book ->
            startActivity<BookReadRecordActivity> {
                putExtra(BookReadRecordActivity.EXTRA_BOOK_NAME, book.name)
                putExtra(BookReadRecordActivity.EXTRA_BOOK_AUTHOR, book.author)
            }
        }
    }

    private val readRecordRepository by lazy { ReadRecordRepository(appDb.readRecordDao) }

    private fun upReadRecord(book: Book) {
        if (!AppConfig.enableReadRecord || !AppConfig.bookInfoShowReadRecord) {
            composeState.update { copy(showReadRecord = false) }
            return
        }
        composeState.update { copy(showReadRecord = true) }
        readRecordJob?.cancel()
        readRecordJob = lifecycleScope.launch {
            readRecordRepository.getBookReadTime(book.name, book.author)
                .collect { totalReadTime ->
                    composeState.update { copy(readTimeMillis = totalReadTime) }
                }
        }
    }

    private fun setSourceVariable() {
        lifecycleScope.launch {
            val source = viewModel.bookSource
            if (source == null) {
                toastOnUi("书源不存在")
                return@launch
            }
            val comment =
                source.getDisplayVariableComment("源变量可在js中通过source.getVariable()获取")
            val variable = withContext(IO) { source.getVariable() }
            showDialogFragment(
                VariableDialog(
                    getString(R.string.set_source_variable),
                    source.getKey(),
                    variable,
                    comment,
                ),
            )
        }
    }

    private fun setBookVariable() {
        lifecycleScope.launch {
            val source = viewModel.bookSource
            if (source == null) {
                toastOnUi("书源不存在")
                return@launch
            }
            val book = viewModel.getBook() ?: return@launch
            val variable = withContext(IO) { book.getCustomVariable() }
            val comment = source.getDisplayVariableComment(
                """书籍变量可在js中通过book.getVariable("custom")获取""",
            )
            showDialogFragment(
                VariableDialog(
                    getString(R.string.set_book_variable),
                    book.bookUrl,
                    variable,
                    comment,
                ),
            )
        }
    }

    override fun setVariable(key: String, variable: String?) {
        when (key) {
            viewModel.bookSource?.getKey() -> viewModel.bookSource?.setVariable(variable)
            viewModel.bookData.value?.bookUrl -> viewModel.bookData.value?.let {
                it.putCustomVariable(variable)
                if (viewModel.inBookshelf) {
                    viewModel.saveBook(it)
                }
            }
        }
    }

    @SuppressLint("InflateParams")
    private fun deleteBook() {
        viewModel.getBook()?.let { book ->
            if (LocalConfig.bookInfoDeleteAlert) {
                alert(
                    titleResource = R.string.draw,
                    messageResource = R.string.sure_del,
                ) {
                    var checkBox: CheckBox? = null
                    if (book.isLocal) {
                        checkBox = CheckBox(this@BookInfoActivity).apply {
                            setText(R.string.delete_book_file)
                            isChecked = LocalConfig.deleteBookOriginal
                        }
                        val view = LinearLayout(this@BookInfoActivity).apply {
                            setPadding(16.dpToPx(), 0, 16.dpToPx(), 0)
                            addView(checkBox)
                        }
                        customView { view }
                    }
                    yesButton {
                        if (checkBox != null) {
                            LocalConfig.deleteBookOriginal = checkBox.isChecked
                        }
                        SourceCallBack.callBackBook(SourceCallBack.DEL_BOOK_SHELF, viewModel.bookSource, book) // 确认后删除书架
                        viewModel.delBook(LocalConfig.deleteBookOriginal) {
                            setResult(RESULT_OK)
                            finish()
                        }
                    }
                    noButton()
                }
            } else {
                SourceCallBack.callBackBook(SourceCallBack.DEL_BOOK_SHELF, viewModel.bookSource, book) // 点按钮直接删除书架
                viewModel.delBook(LocalConfig.deleteBookOriginal) {
                    setResult(RESULT_OK)
                    finish()
                }
            }
        }
    }

    private fun openChapterList() {
        viewModel.getBook()?.let {
            tocActivityResult.launch(it.bookUrl)
        }
    }

    private fun showWebFileDownloadAlert(
        onClick: ((Book) -> Unit)? = null,
    ) {
        val webFiles = viewModel.webFiles
        if (webFiles.isEmpty()) {
            toastOnUi("Unexpected webFileData")
            return
        }
        selector(
            R.string.download_and_import_file,
            webFiles,
        ) { _, webFile, _ ->
            if (webFile.isSupported) {
                /* import */
                viewModel.importOrDownloadWebFile<Book>(webFile) {
                    onClick?.invoke(it)
                }
            } else if (webFile.isSupportDecompress) {
                /* 解压筛选后再选择导入项 */
                viewModel.importOrDownloadWebFile<Uri>(webFile) { uri ->
                    viewModel.getArchiveFilesName(uri) { fileNames ->
                        if (fileNames.size == 1) {
                            viewModel.importArchiveBook(uri, fileNames[0]) {
                                onClick?.invoke(it)
                            }
                        } else {
                            showDecompressFileImportAlert(uri, fileNames, onClick)
                        }
                    }
                }
            } else {
                alert(
                    title = getString(R.string.draw),
                    message = getString(R.string.file_not_supported, webFile.name),
                ) {
                    neutralButton(R.string.open_fun) {
                        /* download only */
                        viewModel.importOrDownloadWebFile<Uri>(webFile) {
                            openFileUri(it, "*/*")
                        }
                    }
                    noButton()
                }
            }
        }
    }

    private fun showDecompressFileImportAlert(
        archiveFileUri: Uri,
        fileNames: List<String>,
        success: ((Book) -> Unit)? = null,
    ) {
        if (fileNames.isEmpty()) {
            toastOnUi(R.string.unsupport_archivefile_entry)
            return
        }
        selector(
            R.string.import_select_book,
            fileNames,
        ) { _, name, _ ->
            viewModel.importArchiveBook(archiveFileUri, name) {
                success?.invoke(it)
            }
        }
    }

    private fun readBook(book: Book) {
        if (!viewModel.inBookshelf) {
            book.addType(BookType.notShelf)
            viewModel.saveBook(book) {
                viewModel.saveChapterList {
                    startReadActivity(book)
                }
            }
        } else {
            viewModel.saveBook(book) {
                startReadActivity(book)
            }
        }
    }

    private fun startReadActivity(book: Book) {
        when {
            book.isAudio -> readBookResult.launch(
                Intent(this, AudioPlayActivity::class.java)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf),
            )
            book.isVideo -> readBookResult.launch(
                Intent(this, VideoPlayerActivity::class.java)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf),
            )

            else -> readBookResult.launch(
                Intent(
                    this,
                    if (!book.isLocal && book.isImage && AppConfig.showMangaUi) {
                        ReadMangaActivity::class.java
                    } else {
                        ReadBookActivity::class.java
                    },
                )
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf)
                    .putExtra("chapterChanged", chapterChanged),
            )
        }
    }

    override val oldBook: Book?
        get() = viewModel.bookData.value

    override fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        viewModel.changeTo(source, book, toc)
    }

    override fun coverChangeTo(coverUrl: String) {
        viewModel.bookData.value?.let { book ->
            book.customCoverUrl = coverUrl
            showCover(book)
            if (viewModel.inBookshelf) {
                viewModel.saveBook(book)
            }
        }
    }

    override fun upGroup(requestCode: Int, groupId: Long) {
        upGroup(groupId)
        viewModel.getBook()?.let { book ->
            book.group = groupId
            if (viewModel.inBookshelf) {
                // 改分组会同时改变原分组与新分组的标签命中数量，写库完成后必须刷新书架标签栏
                viewModel.saveBook(book) {
                    postEvent(EventBus.BOOKSHELF_REFRESH, "")
                }
            } else if (groupId > 0) {
                viewModel.addToBookshelf({
                    upTvBookshelf()
                    postEvent(EventBus.BOOKSHELF_REFRESH, "")
                }, groupId)
            }
        }
    }

    override fun setTags(tags: List<String>) {
        viewModel.getBook()?.let { book ->
            book.customTag = BookTagHelper.join(tags)
            upTag(book)
            if (viewModel.inBookshelf) {
                // 新增标签同步注册进所属分组的标签配置，与管理标签"添加标签"行为一致
                viewModel.registerBookTags(book, tags)
                // 刷新事件必须在写库完成后发出，否则书架可能读到旧的 customTag
                viewModel.saveBook(book) {
                    postEvent(EventBus.BOOKSHELF_REFRESH, "")
                }
            }
        }
    }

    private fun upWaitDialogStatus(isShow: Boolean) {
        val showText = "Loading....."
        if (isShow) {
            waitDialog.run {
                setText(showText)
                show()
            }
        } else {
            waitDialog.dismiss()
        }
    }

    override fun onStart() {
        super.onStart()
        // 从另一本书详情返回时，同步在那里修改过的全局开关。
        followCoverColor = AppConfig.bookInfoFollowCoverColor
        glideImageGetter?.start()
    }

    override fun onStop() {
        super.onStop()
        glideImageGetter?.stop()
    }

    override fun onDestroy() {
        unregister(this)
        templateJob?.cancel()
        if (isFinishing) previewKey?.let(DetailTemplatePreview::remove)
        introWebJob?.cancel()
        readRecordJob?.cancel()
        destroyWeb()
        // 清理动态添加的 ComposeView，避免 Activity 销毁后 ComposeView 仍被
        // AccessibilityInteractionController.mTempArrayList 持有导致内存泄漏
        bookSheetComposeView?.let { view ->
            try {
                (view.parent as? ViewGroup)?.removeView(view)
            } catch (_: Exception) {
            }
        }
        bookSheetComposeView = null
        super.onDestroy()
        glideImageGetter?.clear()
    }

    private fun destroyWeb() {
        pooledWebView?.let { pooled ->
            pooled.realWebView.apply {
                removeJavascriptInterface(nameCache)
                removeJavascriptInterface(nameSourceCache)
                removeJavascriptInterface(nameSource)
                removeJavascriptInterface(nameJava)
            }
            WebViewPool.release(pooled)
        }
        pooledWebView = null
        pooledWebViewSourceKey = null
    }

    private fun initAuthorOtherWorksView() = authorWorksBinding.run {
        rvAuthorOtherWorks.layoutManager = LinearLayoutManager(this@BookInfoActivity)
        rvAuthorOtherWorks.adapter = authorOtherWorksAdapter
        rvAuthorOtherWorks.itemAnimator = null
        rvAuthorOtherWorks.isNestedScrollingEnabled = false
        rvAuthorOtherWorks.setEdgeEffectColor(accentColor)
        authorOtherWorksAdapter.showOriginCount = false
        ivAuthorOtherWorksRefresh.setOnClickListener {
            if (!isPreview) viewModel.searchAuthorOtherWorks()
        }
    }

    private fun showAuthorOtherWorks(state: BookInfoViewModel.AuthorOtherWorksState) =
        authorWorksBinding.run {
            ivAuthorOtherWorksRefresh.isEnabled = !isPreview && state !is BookInfoViewModel.AuthorOtherWorksState.Loading
            when (state) {
                BookInfoViewModel.AuthorOtherWorksState.Idle -> {
                    rvAuthorOtherWorks.gone()
                    tvAuthorOtherWorksState.visible()
                    tvAuthorOtherWorksState.text = getString(R.string.book_author_other_works_idle)
                    resetAuthorOtherWorksDisplay()
                }

                BookInfoViewModel.AuthorOtherWorksState.Loading -> {
                    rvAuthorOtherWorks.gone()
                    tvAuthorOtherWorksState.visible()
                    tvAuthorOtherWorksState.text = getString(R.string.book_author_other_works_loading)
                    resetAuthorOtherWorksDisplay()
                }

                BookInfoViewModel.AuthorOtherWorksState.Empty -> {
                    rvAuthorOtherWorks.gone()
                    tvAuthorOtherWorksState.visible()
                    tvAuthorOtherWorksState.text = getString(R.string.book_author_other_works_empty)
                    resetAuthorOtherWorksDisplay()
                }

                is BookInfoViewModel.AuthorOtherWorksState.Success -> {
                    tvAuthorOtherWorksState.gone()
                    rvAuthorOtherWorks.visible()
                    updateAuthorOtherWorksDisplay(state.books)
                }

                is BookInfoViewModel.AuthorOtherWorksState.Error -> {
                    rvAuthorOtherWorks.gone()
                    tvAuthorOtherWorksState.visible()
                    tvAuthorOtherWorksState.text =
                        getString(R.string.book_author_other_works_error, state.message)
                    resetAuthorOtherWorksDisplay()
                }
            }
        }

    private fun resetAuthorOtherWorksDisplay() {
        authorOtherWorksRawBooks = emptyList()
        authorOtherWorksAdapter.setItems(emptyList())
    }

    private fun updateAuthorOtherWorksDisplay(books: List<SearchBook>) {
        authorOtherWorksRawBooks = books
        authorOtherWorksAdapter.setItems(books)
    }

    // SearchAdapter.CallBack 实现
    override fun getBookShelfState(book: SearchBook): BookShelfState = viewModel.getBookShelfState(book)

    override fun showBookInfo(name: String, author: String, bookUrl: String, origin: String) {
        jumpToBookInfo(this) {
            putExtra("name", name)
            putExtra("author", author)
            putExtra("bookUrl", bookUrl)
            putExtra("origin", origin)
            putExtra("fromAuthorOtherWorks", true)
        }
    }

    override fun onBookLongClick(book: SearchBook) {
        selectedBook = book
        selectedBookShelfState = viewModel.getBookShelfState(book)
        showBookSheet = true
        updateBookSheetView()
    }

    /**
     * 更新书籍底部弹窗的显示状态
     * 与首页、发现页、搜索页的长按弹窗行为完全一致
     */
    private fun updateBookSheetView() {
        val contentView = binding.root
        if (showBookSheet) {
            if (bookSheetComposeView == null) {
                bookSheetComposeView = ComposeView(this).also { composeView ->
                    composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                    composeView.setContent {
                        LegadoTheme {
                            BookBottomSheet(
                                show = showBookSheet,
                                book = selectedBook,
                                shelfState = selectedBookShelfState,
                                onDismiss = {
                                    showBookSheet = false
                                    updateBookSheetView()
                                },
                                onAddToShelf = { book ->
                                    viewModel.addAuthorOtherWorkToBookshelf(book)
                                },
                                onShowInfo = { book ->
                                    jumpToBookInfo(this@BookInfoActivity) {
                                        putExtra("name", book.name)
                                        putExtra("author", book.author)
                                        putExtra("bookUrl", book.bookUrl)
                                        putExtra("fromAuthorOtherWorks", true)
                                    }
                                },
                            )
                        }
                    }
                    val params = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    contentView.addView(composeView, params)
                }
            }
        } else {
            bookSheetComposeView?.let {
                contentView.removeView(it)
                bookSheetComposeView = null
            }
        }
    }
}