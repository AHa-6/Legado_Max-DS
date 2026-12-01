package io.legado.app.ui.book.info

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewGroup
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
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.Scope
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.buildUseWebInjection
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.runtime.getValue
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
        view
    }

    private var pooledWebView: PooledWebView? = null

    /**
     * 详情页 Compose 状态载体（头部与后续信息行区共用）。
     *
     * 不直接把 Book 塞进 @Composable：详情页是 View 宿主，数据来自
     * `viewModel.bookData.observe` 回调，需要一个可被多次局部更新的稳定持有者。
     */
    private val composeState = BookInfoComposeState()

    /**
     * 头部 ComposeView 是否已装好内容。
     *
     * 竖屏才有 `compose_header`，横屏（layout-land）仍是旧版 View 头部，所以这里
     * 必须容忍 null；同时避免重复 setContent 造成 composition 重建。
     */
    private var composeHeaderInstalled = false

    /** 正文区 ComposeView（动作区 + 信息行 + 简介 + 作者其他作品）是否已装好内容 */
    private var composeBodyInstalled = false

    /** 底部主操作条 ComposeView 是否已装好内容（只有竖屏存在，容忍 null） */
    private var composeActionBarInstalled = false

    /**
     * 正文区当前的实际底色（ARGB）。
     *
     * 初始为 -1（无效值），保证首次回调一定会写一次。之后由 [BookInfoBody] 的
     * `onContentColorChange` 在「整页跟随封面取色」算出新颜色时更新 ——
     * 存下来是为了去重：Compose 每帧都可能回报同一个颜色，重复 `setBackgroundColor`
     * 会让整页不断重绘。
     */
    private var contentBgColor: Int = -1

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

    private val imgAvailableWidth by lazy {
        val textView = introTextView
        textView.width - textView.paddingLeft - textView.paddingRight - 8.dpToPx() // 8是为了文字对齐额外的右边距
    }
    private var initGetter = false
    private val glideImageGetter by lazy {
        initGetter = true
        GlideImageGetter(
            this,
            introTextView,
            lifecycle,
            imgAvailableWidth,
            viewModel.bookSource?.bookSourceUrl,
        )
    }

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
        register(this)
        binding.titleBar.setBackgroundResource(R.color.transparent)
        // 顶栏被改成透明（露出封面底图）后必须重算前景色：applyTopBarConfig 是按"不透明底"
        // 算的内容色，不重算会让标题停在旧配色上，与随后重算的图标不同色、也可能与底图撞色
        binding.titleBar.refreshTopBarContentColor()
        // 顶栏改成透明后标题直接压在模糊封面上，与头部文字同一个问题，用同一套光晕兜底
        applyBackdropTitleShadow()
        binding.refreshLayout?.setColorSchemeColors(accentColor)
        // 弧形装饰已移除，arc_view 不再存在。整页渐变蒙层改由 installBackdropGradient()
        // 运行时画（md3 曲线渐变，fillMaxSize 铺满整屏、负责整段过渡），
        // ll_content_bg 仍按同一个 backgroundColor 不透明收口 —— 两者同源，
        // 交界处才不会出现色阶台阶。
        binding.llContentBg?.setBackgroundColor(backgroundColor)
        binding.vSpacerBottom?.setBackgroundColor(backgroundColor)
        // 竖屏头部已换成 Compose（compose_header），iv_cover_c 只剩 layout-land 才有，
        // 因此这里的封面卡片配色只在横屏生效，必须用安全调用，否则竖屏直接 NPE。
        binding.ivCoverC?.setCardBackgroundColor(backgroundColor)
        if (!AppConfig.bookCoverShadow) {
            binding.ivCoverC?.cardElevation = 0f
            binding.ivCoverC?.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        binding.flAction.setBackgroundColor(bottomBackground)
        binding.flAction.applyNavigationBarPadding(withInitialPadding = true)
        // tv_toc 只剩 layout-land（竖屏目录行由 Compose 信息行渲染），故用安全调用
        binding.tvToc?.text = getString(R.string.toc_s, getString(R.string.loading))
        initAuthorOtherWorksView()
        // 头部/正文/悬浮按钮三块 ComposeView 必须在首个 showBook 回调之前装好，
        // 否则状态更新时还没有 composition 接收；横屏没有这些 View，
        // install 函数内部对 null 直接返回
        installComposeHeader()
        installComposeBody()
        installComposeActionBar()
        installBackdropGradient()
        installBackdropCover()
        installCollapsingTopBar()
        viewModel.bookData.observe(this) { showBook(it) }
        viewModel.chapterListData.observe(this) { upLoading(false, it) }
        viewModel.authorOtherWorksData.observe(this) {
            showAuthorOtherWorks(it)
        }
        viewModel.waitDialogData.observe(this) { upWaitDialogStatus(it) }
        viewModel.initData(intent)
        initViewEvent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.initData(intent)
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.book_info, menu)
        editMenuItem = menu.findItem(R.id.menu_edit)
        menuCustomBtn = menu.findItem(R.id.menu_custom_btn).also {
            it.isVisible = viewModel.hasCustomBtn
        }
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val prepared = super.onPrepareOptionsMenu(menu)
        // BaseActivity 的菜单创建晚于折叠底色更新，需要再次与详情页前景策略对齐。
        bookInfoTopBar?.refreshContentColor()
        return prepared
    }

    override fun setupSystemBar() {
        super.setupSystemBar()
        bookInfoTopBar?.refreshContentColor()
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        menu.findItem(R.id.menu_can_update)?.isChecked =
            viewModel.bookData.value?.canUpdate ?: true
        menu.findItem(R.id.menu_split_long_chapter)?.isChecked =
            viewModel.bookData.value?.getSplitLongChapter() ?: true
        menu.findItem(R.id.menu_login)?.isVisible =
            !viewModel.bookSource?.loginUrl.isNullOrBlank()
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
        return super.onMenuOpened(featureId, menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_custom_btn -> {
                viewModel.bookSource?.customButton?.let {
                    viewModel.getBook()?.let { book ->
                        SourceCallBack.callBackBtn(
                            this,
                            SourceCallBack.CLICK_CUSTOM_BUTTON,
                            viewModel.bookSource,
                            book,
                            null,
                        )
                    }
                }
            }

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

    override fun observeLiveBus() {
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
        AppLog.putReaderDebug(
            "[TOC] showBook回调: name=${book.name}, " +
                "intro.len=${book.intro?.length ?: -1}, intro.prefix='${book.intro?.take(16) ?: "null"}', " +
                "coverUrl='${book.coverUrl?.take(40) ?: "null"}', " +
                "latestChapterTitle='${book.latestChapterTitle}', " +
                "totalChapterNum=${book.totalChapterNum}",
        )
        showCover(book)
        // tv_name / tv_author / tv_origin / tv_lasted 只剩 layout-land（竖屏头部与信息行
        // 已 Compose 化），全部用安全调用
        tvName?.text = book.name
        tvAuthor?.text = getString(R.string.author_show, book.getRealAuthor())
        tvOrigin?.text = getString(R.string.origin_show, book.originName)
        tvLasted?.text = getString(R.string.lasted_show, book.latestChapterTitle)
        // 喂给 Compose：封面路径走与 View 侧同一个 BookCover.getDisplayCover，
        // 避免两套布局取到不同封面。分类（kinds）不在这里填——本地书要先把文件大小
        // 追加进分类列表，那份计算在 upKinds 里，由那边补写，否则横竖屏分类会不一致。
        // 分组名与标签同样由 upGroup / upTag 补写（它们各自带可见性与兜底文案逻辑）。
        composeState.update {
            copy(
                name = book.name,
                author = book.getRealAuthor(),
                originName = book.originName,
                // 书源标识：封面与取色都要它（受保护书源的图片必须带 Referer/Cookie）
                origin = book.origin,
                coverPath = BookCover.getDisplayCover(book),
                isLocal = book.isLocal,
                isWebFile = book.isWebFile,
                // 阅读进度：摘要区的「共 N 章｜已读至第 M 章」要它（问题 6，对齐 md3）。
                // 用 durChapterIndex 而不是目录里的下标：换源后目录可能还没刷新，
                // Book 上的进度才是用户真实的阅读位置。
                durChapterIndex = book.durChapterIndex,
                durChapterPos = book.durChapterPos,
            )
        }
        showBookIntro(book)
        upReadRecord(book)
        if (book.isWebFile) {
            llToc?.gone()
            tvLasted?.text = getString(R.string.lasted_show, getString(R.string.downloading))
        } else {
            llToc?.visible()
        }
        menuCustomBtn?.isVisible = viewModel.hasCustomBtn
        upTvBookshelf()
        upKinds(book)
        upGroup(book.group)
        viewModel.prepareAuthorOtherWorks(book)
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
        private val source: BaseSource?,
    ) : WebViewClient() {
        private val jsStr = buildUseWebInjection(source)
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
        val intro = book.getDisplayIntro()
        if (intro?.startsWith("<useweb>") == true) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 8) {
                introTextView.text = intro
                return
            }
            val rawHtml = intro.substring(8, lastIndex)
            val source = viewModel.bookSource
            // wrapUseWebHtml 会同步拼装 jsLib，URL 未命中缓存时内部 runBlocking 会阻塞主线程
            // 因此先切 IO 拼装，完成后回主线程做 WebView 装配 + loadDataWithBaseURL
            lifecycleScope.launch {
                val html = withContext(IO) { wrapUseWebHtml(rawHtml, source) }
                bindUseWebIntro(html, source)
            }
            return
        }
        if (!initIntroView || pooledWebView != null) {
            destroyWeb()
            introContainer.removeAllViews()
            introContainer.addView(introTextView)
        }
        if (intro.isNullOrBlank()) {
            return
        }
        val tvIntro = introTextView
        if (intro.startsWith("<usehtml>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 9) {
                tvIntro.text = intro
                return
            }
            val html = intro.substring(9, lastIndex)
            tvIntro.setHtml(
                html,
                glideImageGetter,
                textViewTagHandler,
                imgOnLongClickListener = {
                    showDialogFragment(PhotoDialog(it, viewModel.bookSource?.bookSourceUrl))
                },
                imgOnClickListener = {
                    viewModel.onButtonClick(this@BookInfoActivity, "info image", it)
                },
            )
        } else if (intro.startsWith("<md>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 4) {
                tvIntro.text = intro
                return
            }
            val mark = intro.substring(4, lastIndex)
            lifecycleScope.launch {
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
        } else {
            tvIntro.text = intro
        }
    }

    /**
     * 主线程执行 useweb 简介的 WebView 装配与内容加载。
     *
     * 前置假设：html 已经在 IO 线程拼装完成（参考 [showBookIntro] 的 <useweb> 分支），
     * 本方法内不再触碰 SharedJsScope 相关的同步接口，避免主线程重新陷入 runBlocking。
     */
    private fun bindUseWebIntro(html: String, source: BookSource?) {
        val pooledWebView = this.pooledWebView ?: let {
            val pooledWebView = WebViewPool.acquire(this, Scope.INLINE)
            val webView = pooledWebView.realWebView
            webView.onResume()
            prepareForInlineContent(webView)
            installInlineContentRefitOnTouch(webView) {
                introContainer.requestLayout()
            }
            webView.webViewClient = CustomWebViewClient(source)
            webView.addJavascriptInterface(WebCacheManager, nameCache)
            source?.let {
                webView.addJavascriptInterface(it as BaseSource, nameSource)
                val webJsExtensions = WebJsExtensions(it, this, webView)
                webView.addJavascriptInterface(webJsExtensions, nameJava)
            }
            pooledWebView
        }
        val webView = pooledWebView.realWebView
        prepareForInlineContent(webView)
        installInlineContentRefitOnTouch(webView) {
            introContainer.requestLayout()
        }
        if (initIntroView || this.pooledWebView == null) {
            initIntroView = false
            this.pooledWebView = pooledWebView
            introContainer.removeAllViews()
        }
        (webView.parent as? ViewGroup)?.removeView(webView)
        introContainer.addView(webView)
        val bookUrl = viewModel.getBook()?.bookUrl
            ?.takeIf { it.startsWith("http", true) }
            ?.substringBefore(",")
        webView.loadDataWithBaseURL(bookUrl, html, "text/html", "utf-8", bookUrl)
    }

    private fun upKinds(book: Book) = binding.run {
        lifecycleScope.launch {
            var kinds = book.getKindList()
            if (book.isLocal) {
                withContext(IO) {
                    val size = FileDoc.fromFile(book.bookUrl).size
                    if (size > 0) {
                        kinds = kinds.toMutableList()
                        kinds.add(ConvertUtils.formatFileSize(size))
                    }
                }
            }
            if (kinds.isEmpty()) {
                // Compose 头部按 kinds 是否为空自行决定不渲染分类行，这里只需同步状态
                composeState.update { copy(kinds = emptyList()) }
                lbKind?.gone()
            } else {
                // 必须在下面 `source == null` 的早退之前喂状态：否则本地书/无书源时
                // Compose 头部拿不到分类，横竖屏（land 仍用 LabelsBar）会不一致。
                // kinds 已含本地书追加的文件大小，与旧 View 完全同源。
                // 先落成 kindList 再 copy：update 的接收者也是 BookInfoUiState，它同样有
                // kinds 属性，直接写 copy(kinds = kinds) 会让两侧同名、依赖「局部变量优先于
                // 隐式接收者成员」这条解析规则才碰巧正确，换个写法就可能悄悄复制成旧值。
                val kindList = kinds
                composeState.update { copy(kinds = kindList) }
                lbKind?.visible()
                val source = viewModel.bookSource
                if (source == null) {
                    lbKind?.setLabels(kinds)
                    return@launch
                }
                lbKind?.setLabels(
                    kinds,
                    { kind ->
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
                    },
                    { kind ->
                        SourceCallBack.callBackBtn(
                            this@BookInfoActivity,
                            SourceCallBack.LONG_CLICK_BOOK_LABEL,
                            source,
                            book,
                            null,
                            result = kind,
                        )
                        true
                    },
                )
            }
        }
    }

    private data class BackdropCover(val path: String?, val sourceOrigin: String)

    private var backdropCover: BackdropCover? = null

    private fun installBackdropCover() {
        if (binding.composeHeader == null) return
        binding.bgBook.addOnLayoutChangeListener { _, left, top, right, bottom,
                                                 oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                loadBackdropCover()
            }
        }
    }

    private fun loadBackdropCover() {
        val cover = backdropCover ?: return
        if (isFinishing || isDestroyed) return
        val bgBook = binding.bgBook
        val backdropSize = if (binding.composeHeader != null) {
            // 首次测量前不猜屏宽；分屏等尺寸变化由布局监听重新发起请求。
            if (bgBook.width <= 0 || bgBook.height <= 0) return
            Size(bgBook.width, bgBook.height)
        } else {
            null
        }
        if (applyDisplayBlur(bgBook)) {
            // ── API 31+：与 md3 完全同款的显示层高斯模糊 ─────────────────────
            //
            // md3 的 `BookInfoBackdrop` 是 `BookCoverImage(...).blur(24.dp)`：
            // 图片按 384 宽解码，模糊发生在**渲染层**（RenderEffect，sigma 直接取 24dp）。
            // 本仓此前把所有机型都走 Glide 预模糊：先在 384 宽的位图上做 stackBlur，
            // 再放大 3~4 倍铺屏。两者在数学上「看起来」接近，实测观感不同 ——
            // 预模糊是把小图的结构先抹掉再放大，放大后的细节是插值糊出来的；
            // 显示层模糊是放大后再做高斯，边缘仍是高斯分布。用户第 1 条
            // 「模糊程度不同」就是这条路径差异。
            //
            // 因此 31+ 直接用 RenderEffect 对齐 md3：只降采样、不做预模糊。
            BookCover.load(
                context = this,
                path = cover.path,
                loadOnlyWifi = false,
                sourceOrigin = cover.sourceOrigin,
            )
                .override(384, (384f * bgBook.height / bgBook.width).toInt().coerceAtLeast(1))
                // 800ms 交叉淡入，与 md3 的 `Crossfade(animationSpec = tween(800))` 对齐。
                // 没有这一层时，进页面背景图是硬切上来的（用户第 9 条「无动画」的另一处）。
                .transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(800))
                .into(bgBook)
        } else {
            // ── API 23~30：没有 RenderEffect，保留预模糊 ─────────────────────
            //
            // 这条路径只能近似：半径仍按显示端 24dp 折算到解码尺寸（`loadBlur` 内部换算），
            // 保证不同屏宽下强度一致 —— 旧实现「md3Style 有尺寸 / 无尺寸」两条分支
            // 分别用 25px 与 24dp 两种口径，同一台设备横竖屏强度都会变，也是第 1 条的来源之一。
            BookCover.loadBlur(
                context = this,
                path = cover.path,
                loadOnlyWifi = false,
                sourceOrigin = cover.sourceOrigin,
                md3Style = true,
                backdropSize = backdropSize,
            ).into(bgBook)
        }
    }

    /**
     * 给背景图挂显示层高斯模糊（md3 的 `Modifier.blur(24.dp)`）。
     *
     * 返回 true 表示已接管模糊，调用方不要再做预模糊。
     * 半径严格取 24dp（与 md3 同一个常量），由系统按像素密度换算成 sigma。
     */
    private fun applyDisplayBlur(view: android.widget.ImageView): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val radius = 24f * resources.displayMetrics.density
        return runCatching {
            view.setRenderEffect(
                android.graphics.RenderEffect.createBlurEffect(
                    radius,
                    radius,
                    android.graphics.Shader.TileMode.CLAMP,
                ),
            )
            true
        }.getOrDefault(false)
    }

    private fun showCover(book: Book) {
        binding.bgBook.colorFilter = EInkRender.androidFilterOrNull()
        backdropCover = BackdropCover(BookCover.getDisplayCover(book), book.origin)
        loadBackdropCover()
        // 横屏保留 View 封面；竖屏封面由 Compose 的 AppBookCover 负责。
        binding.ivCover?.load(book, false)
    }

    private fun upLoading(isLoading: Boolean, chapterList: List<BookChapter>? = null) {
        when {
            isLoading -> {
                binding.tvToc?.text = getString(R.string.toc_s, getString(R.string.loading))
                composeState.update { copy(tocLoading = true, tocLoadFailed = false) }
            }

            chapterList.isNullOrEmpty() -> {
                binding.tvToc?.text = getString(
                    R.string.toc_s,
                    getString(R.string.error_load_toc),
                )
                binding.tvLasted?.text = getString(R.string.lasted_show, book?.latestChapterTitle)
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
                    binding.tvToc?.text = getString(R.string.toc_s, it.durChapterTitle)
                    binding.tvLasted?.text = getString(R.string.lasted_show, it.latestChapterTitle)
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
     * 竖屏动作区第一格（Compose）与横屏 `tv_shelf` 共用这一份逻辑：两套 UI 的判定必须一致，
     * 否则横竖屏切换后同一本书的行为会漂移。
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
     * 竖屏底部主操作条（Compose）与横屏 `tv_read` 共用。网页文件要先走下载确认对话框，
     * 这条分支不能丢，否则横屏能读的书在竖屏会直接打开空白页。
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
        // 竖屏「加入书架」按钮在 Compose 动作区里，View 侧的 tv_shelf 只剩 layout-land，
        // 所以状态一律先同步到 composeState，再更新横屏 View（可空）。
        composeState.update { copy(inBookshelf = viewModel.inBookshelf) }
        if (viewModel.inBookshelf) {
            binding.tvShelf?.text = getString(R.string.remove_from_bookshelf)
        } else {
            binding.tvShelf?.text = getString(R.string.add_to_bookshelf)
        }
        editMenuItem?.isVisible = viewModel.inBookshelf
        // 书架状态变化（如加入书架）时同步刷新标签行的可见性
        viewModel.getBook(false)?.let { upTag(it) }
    }

    private fun upGroup(groupId: Long) {
        viewModel.loadGroup(groupId) {
            if (it.isNullOrEmpty()) {
                binding.tvGroup?.text = if (book?.isLocal == true) {
                    getString(R.string.group_s, getString(R.string.local_no_group))
                } else {
                    getString(R.string.group_s, getString(R.string.no_group))
                }
                // 空分组：state 置 null，Compose 信息行按 isLocal 落到「本地未分组/未分组」
                composeState.update { copy(groupNames = null) }
            } else {
                binding.tvGroup?.text = getString(R.string.group_s, it)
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
            binding.llBookTag?.gone()
            composeState.update { copy(showTagRow = false, tags = emptyList()) }
            return
        }
        binding.llBookTag?.visible()
        val tagList = BookTagHelper.parse(book.customTag)
        val text = if (tagList.isEmpty()) {
            getString(R.string.bookshelf_tag_none)
        } else {
            tagList.joinToString(", ")
        }
        binding.tvTag?.text = getString(R.string.book_tag_s, text)
        composeState.update { copy(showTagRow = true, tags = tagList) }
    }

    /**
     * 头部点击回调：View 头部（横屏）与 Compose 头部（竖屏）共用同一批实现。
     *
     * 抽成具名函数而不是各自内联 lambda：两套布局必须行为一致，内联写两遍迟早走偏
     * （原来 `ivCover`/`tvName`/`tvAuthor` 的点击、长按语义就是分散在 initViewEvent 里的）。
     */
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
     * 信息行区回调：View 行（横屏）与 Compose 信息行（竖屏）共用同一批实现。
     *
     * 与头部回调同理抽成具名函数，两套布局行为必须一致。
     */

    /** 书源文字点击：看书源（本地书直接 return，与原 tvOrigin 行为一致） */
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

    /** 换源胶囊点击 */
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

    /** 阅读时长/阅读记录点击：进阅读记录页（头部与信息行共用） */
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

    /**
     * 给顶栏标题加与头部文字一致的柔和光晕。
     *
     * 顶栏背景已改成透明，标题色由 `refreshTopBarContentColor()` 按主题算：浅色主题深字、
     * 深色主题浅字。而它压着的是模糊封面，亮暗不可控 —— 浅色主题遇到暗封面、深色主题遇到
     * 亮封面都会糊住。光晕取 `backgroundColor`（本主题的正常内容底色），正好是文字色的
     * 反方向，两种主题都能读。
     *
     * Toolbar 的标题 TextView 是私有字段，只能靠「文本等于 title」在子 View 里认，
     * 与 `TitleBar.applyCompactTitleInset` 的判定方式一致。
     */
    private fun applyBackdropTitleShadow() {
        val title = binding.titleBar.title?.toString() ?: return
        // alpha 直接拼进 ARGB，避免引入 androidx 的 ColorUtils 与仓内 io.legado.app.utils.ColorUtils
        // 同名冲突（本文件已在用后者的 isColorLight）
        val shadowColor = (backgroundColor and 0x00FFFFFF) or (0xA6 shl 24)
        val radius = 3f * resources.displayMetrics.density
        val bar = binding.titleBar
        for (i in 0 until bar.childCount) {
            val child = bar.getChildAt(i)
            if (child is TextView && child.text?.toString() == title) {
                child.setShadowLayer(radius, 0f, 0f, shadowColor)
            }
        }
    }

    /**
     * 安装详情页整页渐变蒙层（md3 `BookInfoBackdrop` 后两层的等价物，2026-11-14）。
     *
     * 只在竖屏装：layout-land 是另一套互斥的布局（`vw_bg` 自带 `#50000000` 深色蒙层、
     * 顶栏 `themeMode="dark"`、头部是旧 View + 白字），套上浅色渐变会让横屏的白字压在
     * 浅底上。判据用 `compose_header` 是否为 null —— 只有竖屏布局有这个 View。
     *
     * **2026-11-18 用户要求「照抄 md3」后，anchor 机制已整体移除**：
     * md3 的渐变是 `Modifier.fillMaxSize()`，曲线铺满整屏；此前本类把曲线归一化到
     * 头部底边，导致渐变在头部范围内就走满 100%、头部下段被压成纯色，
     * 与 md3 观感不同。现在曲线按整屏高度铺，与 md3 逐值一致。
     *
     * 不再需要 `OnLayoutChangeListener` → 少了一个随布局变化的回调，
     * 也消除了「anchor 未测到先用整屏、测到后再跳变」的那一帧。
     */
    private fun installBackdropGradient() {
        val vwBg = binding.vwBg ?: return
        // 只在竖屏装页级渐变。两套布局的 vw_bg 语义不同：
        //   竖屏 background=transparent，底图 bg_book 只有 480dp 高，渐变负责 480dp → 整屏的过渡；
        //   横屏 background=#50000000（50% 黑），是给旧版 View 头部的浅色文字压暗用的，
        //        底图 bg_book 是 match_parent 铺满，没有「上半截封面 → 下半截内容」的过渡需求。
        // 横屏若装渐变，drawable 会按整屏高度铺色，底部不透明主题色直接盖掉整屏模糊封面，
        // 同时把这层 50% 暗化一起冲掉，旧头部的浅色文字会失去对比度。
        // BookInfoActivity 未声明 configChanges，旋转会重建 Activity，这里判一次即可。
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return
        val drawable = BookInfoBackdropDrawable(backgroundColor)
        backdropDrawable = drawable
        // 补上在 drawable 创建之前就已回报过的值。
        // `installComposeHeader()` 排在 `installBackdropGradient()` 之前，Compose 的
        // SideEffect 有机会先跑一轮 —— 那一轮 `backdropDrawable` 还是 null，回传被丢弃；
        // 不在这里补，页级蒙层会一直保持「不叠加」，直到封面取色再次变化（可能永不发生）。
        if (seedOverlayColor != -1) drawable.setSeedOverlay(seedOverlayColor)
        // 同理补 baseColor：正文 Compose 的首轮回调也可能早于这里
        if (contentBgColor != -1) drawable.setBaseColor(contentBgColor)
        vwBg.background = drawable
    }

    private var bookInfoTopBar: BookInfoTopBarController? = null

    private fun installCollapsingTopBar() {
        val appBar = findViewById<com.google.android.material.appbar.AppBarLayout>(R.id.book_info_app_bar)
            ?: return
        val collapsing = findViewById<com.google.android.material.appbar.CollapsingToolbarLayout>(
            R.id.book_info_collapsing_bar,
        ) ?: return
        val scrollView = binding.scrollView ?: return
        val controller = BookInfoTopBarController(
            appBar = appBar,
            collapsing = collapsing,
            titleBar = binding.titleBar,
            window = window,
            onLightStatusBarChanged = { setLightStatusBar(it) },
        )
        bookInfoTopBar = controller
        controller.setSurfaceColor(contentBgColor.takeIf { it != -1 } ?: backgroundColor)
        controller.install()
        binding.refreshLayout?.setOnChildScrollUpCallback { _, _ ->
            !controller.isExpanded || scrollView.canScrollVertically(-1)
        }
    }

    /**
     * 安装头部 ComposeView 的内容。
     *
     * 只有竖屏布局有 `compose_header`；layout-land 仍是旧版 View 头部（封面 165×240 居中、
     * `tv_name` 用 `@color/primaryText`，并不叠在模糊底图上），故这里对 null 直接返回，
     * 不能把竖屏那套白字配色套到横屏去。
     *
     * 头部接管：封面 / 书名 / 作者 / **书源名** / 分类胶囊 / 阅读时长。
     *
     * 书源名于 2026-11-14 从信息行搬到这里（`showOrigin = true`），对齐 md3：md3 的
     * `BookInfoHeader` 就是「书名 → 作者 → 书源名」三行，书源名用 `origin_show` +
     * labelMedium 并绑定 `onOriginClick`（`ref_repos/legado_MD3/.../BookInfoScreen.kt:1373-1378`）。
     * 用户主清单第 4 项点名的第一件事就是「书源名称的位置」。搬到头部后信息行少一行、
     * 更紧凑，「看书源」点击一并上移（两处都是 `onOriginClick`，行为不变）。
     *
     * 标签行已打开（`showTags = true`）：2026-11-18 起分组 / 标签那两张正文卡片已删除
     * （问题 5 的重复入口），头部胶囊是标签在详情页的**唯一展示位置**。编辑入口不受影响 ——
     * 动作区第三格仍是「点按改分组 / 长按改标签」。
     */
    private fun installComposeHeader() {
        val header = binding.composeHeader ?: return
        if (composeHeaderInstalled) return
        composeHeaderInstalled = true
        // 与仓内其它 ComposeView 宿主一致：随 ViewTree 生命周期销毁，
        // 否则退出页面后 composition 仍持有 Activity（详情页历史上已有泄漏排查记录）
        header.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        header.setContent {
            LegadoTheme {
                val state = composeState.state
                BookInfoHeaderWithBackdrop(
                    state = state,
                    showOrigin = true,
                    showTags = true,
                    onCoverClick = ::onCoverClickAction,
                    onCoverLongClick = ::onCoverLongClickAction,
                    onNameClick = ::onBookNameClickAction,
                    onNameLongClick = ::onBookNameLongClickAction,
                    onAuthorClick = ::onAuthorClickAction,
                    onAuthorLongClick = ::onAuthorLongClickAction,
                    // 书源行点击 = 换源（用户 2026-11-17 补充确认：换源按钮从四宫格删除，
                    // 只保留「点当前书源名进入换源页」这一条入口）。
                    // 原绑定是 ::onOriginClickAction（打开书源详情），与图标语义不符：头部书源行
                    // 已加 SwapHoriz 提示与「点击换源」无障碍描述，行为必须同步，否则界面说换源、
                    // 实际去看了书源详情。
                    onOriginClick = ::onChangeSourceAction,
                    onKindClick = ::onKindClickAction,
                    onKindLongClick = ::onKindLongClickAction,
                    // 页级 seedOverlay（封面色雾）：md3 的 `BookInfoBackdrop` 三层里有
                    // 两层用它 —— 整页 34% 叠加 + 渐变前 40%。`0` 表示关掉（未取到色 /
                    // 用户关闭跟随封面取色），此时页面退回纯底色深浅。
                    //
                    // 为什么由头部这一层算：`rememberCoverSeedColor` 在头部与正文各自跑，
                    // 两处算出的 seed 相同，但页级 drawable 只有一个，挂在头部更好定位 ——
                    // 头部是叠加层唯一有意义的区域（封面在头部）。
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
     * 只有竖屏有 `compose_body`；layout-land 是整套独立的旧 View 布局
     * （`scroll_view_l` + `scroll_view_r` 双栏、`tv_shelf` / `tv_read` 双按钮），
     * 连简介宿主都是它自己的 `tv_intro_container`，故对 null 直接返回。
     *
     * 简介与「作者其他作品」两块 View 由本 Activity 创建并持有
     * （[introContainer] / [authorWorksView]），通过参数交给 Compose 挂载 ——
     * 它们的渲染逻辑（`showBookIntro` 的四个分支、`showAuthorOtherWorks` 的四态）
     * 保持原地不动，这次统一只改结构不改渲染。
     */
    private fun installComposeBody() {
        val body = binding.composeBody ?: return
        if (composeBodyInstalled) return
        composeBodyInstalled = true
        body.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        body.setContent {
            LegadoTheme {
                val state = composeState.state
                BookInfoBody(
                    state = state,
                    introView = introContainer,
                    authorWorksView = authorWorksView,
                    onShelfClick = ::onShelfAction,
                    onTocClick = ::onViewTocAction,
                    onGroupClick = ::onChangeGroupAction,
                    onTagLongClick = ::onSetTagAction,
                    onReadRecordClick = ::onReadRecordAction,
                    // 整页跟随封面取色（用户主清单第 2 条）：正文 Compose 侧自己算的
                    // `surface` 同步回 View 层的两层不透明底色，否则 Compose 与 View
                    // 会在交界处撞出色阶缝。
                    onContentColorChange = { color ->
                        val argb = color.toArgb()
                        // 只有真变色时才写，避免每帧重复 setBackgroundColor 触发重绘
                        if (argb != contentBgColor) {
                            contentBgColor = argb
                            binding.llContentBg?.setBackgroundColor(argb)
                            binding.vSpacerBottom?.setBackgroundColor(argb)
                            // 渐变蒙层的收口色必须跟着走：它画的最后一个色标就是
                            // 「内容区的不透明底色」，不同步会在头部底边露一条旧色
                            backdropDrawable?.setBaseColor(argb)
                            bookInfoTopBar?.setSurfaceColor(argb)
                        }
                    },
                )
            }
        }
    }

    /**
     * 安装底部主操作条（竖屏）：唯一一颗「阅读」胶囊按钮。
     *
     * md3 的底部主操作是 FAB，这里保留条状容器、把按钮做成右对齐胶囊（理由见
     * `BookInfoBottomActionBar`）。「加入书架」已移到动作区第一格，不再重复。
     * 横屏 layout-land 仍是旧的 tv_shelf + tv_read，由 `initViewEvent` 里的安全调用绑定。
     */
    private fun installComposeActionBar() {
        val bar = binding.composeActionBar ?: return
        if (composeActionBarInstalled) return
        composeActionBarInstalled = true
        bar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        bar.setContent {
            LegadoTheme {
                BookInfoBottomActionBar(onReadClick = ::onReadAction)
            }
        }
    }

    private fun initViewEvent() = binding.run {
        // 竖屏头部已 Compose 化，ivCover / tvName / lbKind / ivCoverC 只剩 layout-land 存在，
        // 对应 binding 变成可空类型，全部改为安全调用。横屏仍是旧 View 头部，语义不能丢，
        // 所以这里保留监听绑定，只把接收者改成可空；竖屏由 installComposeHeader 接管同一批回调。
        ivCover?.setOnClickListener { onCoverClickAction() }
        ivCover?.setOnLongClickListener {
            onCoverLongClickAction()
            true
        }
        // 竖屏这两个按钮已换成 Compose（「加入书架」进动作区第一格、「阅读」进底部主操作条），
        // 只有 layout-land 还留着 tv_shelf / tv_read，故接收者改成可空。
        // 行为抽到 onShelfAction / onReadAction，两套 UI 共用同一份逻辑，不复制粘贴。
        tvRead?.setOnClickListener { onReadAction() }
        tvShelf?.setOnClickListener { onShelfAction() }
        // 信息行区竖屏已 Compose 化：tvOrigin / tvChangeSource / tvTocView / llReadRecord /
        // tvReadRecordView / tvChangeGroup / tvSetTag / tvAuthor 只剩 layout-land，全部安全调用；
        // 行为抽成具名函数，与 installComposeInfoRows 共用，避免横竖屏语义漂移。
        tvOrigin?.setOnClickListener { onOriginClickAction() }
        tvChangeSource?.setOnClickListener { onChangeSourceAction() }
        tvTocView?.setOnClickListener { onViewTocAction() }
        llReadRecord?.setOnClickListener { onReadRecordAction() }
        tvReadRecordView?.setOnClickListener { onReadRecordAction() }
        tvChangeGroup?.setOnClickListener { onChangeGroupAction() }
        tvSetTag?.setOnClickListener { onSetTagAction() }
        // tv_name 只剩 layout-land 有（竖屏头部已 Compose 化），binding 变为可空；
        // tv_author 也只剩 layout-land（竖屏作者行由 Compose 头部渲染）。
        // 回调统一走上面的具名函数，与 Compose 头部同源，避免横竖屏行为漂移。
        tvAuthor?.setOnClickListener { onAuthorClickAction() }
        tvAuthor?.setOnLongClickListener {
            onAuthorLongClickAction()
            true
        }
        tvName?.setOnClickListener { onBookNameClickAction() }
        tvName?.setOnLongClickListener {
            onBookNameLongClickAction()
            true
        }
        refreshLayout?.setOnRefreshListener {
            refreshLayout?.isRefreshing = false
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
            binding.llReadRecord?.gone()
            binding.llReadRecordList?.gone()
            composeState.update { copy(showReadRecord = false) }
            return
        }
        binding.llReadRecord?.visible()
        binding.llReadRecordList?.gone()
        composeState.update { copy(showReadRecord = true) }
        readRecordJob?.cancel()
        readRecordJob = lifecycleScope.launch {
            readRecordRepository.getBookReadTime(book.name, book.author)
                .collect { totalReadTime ->
                    val summary = if (totalReadTime <= 0L) {
                        getString(R.string.no_read_record)
                    } else {
                        val totalStr = io.legado.app.utils.formatReadDuration(this@BookInfoActivity, totalReadTime)
                        getString(R.string.book_read_time_label, totalStr)
                    }
                    binding.tvReadRecord?.text = summary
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
        if (initGetter) {
            glideImageGetter.start()
        }
    }

    override fun onStop() {
        super.onStop()
        if (initGetter) {
            glideImageGetter.stop()
        }
    }

    override fun onDestroy() {
        unregister(this)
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
        if (initGetter) {
            glideImageGetter.clear()
        }
    }

    private fun destroyWeb() {
        pooledWebView?.let { WebViewPool.release(it) }
        pooledWebView = null
    }

    private fun initAuthorOtherWorksView() = authorWorksBinding.run {
        rvAuthorOtherWorks.layoutManager = LinearLayoutManager(this@BookInfoActivity)
        rvAuthorOtherWorks.adapter = authorOtherWorksAdapter
        rvAuthorOtherWorks.itemAnimator = null
        rvAuthorOtherWorks.isNestedScrollingEnabled = false
        rvAuthorOtherWorks.setEdgeEffectColor(accentColor)
        authorOtherWorksAdapter.showOriginCount = false
        ivAuthorOtherWorksRefresh.setOnClickListener {
            viewModel.searchAuthorOtherWorks()
        }
    }

    private fun showAuthorOtherWorks(state: BookInfoViewModel.AuthorOtherWorksState) =
        authorWorksBinding.run {
            ivAuthorOtherWorksRefresh.isEnabled = state !is BookInfoViewModel.AuthorOtherWorksState.Loading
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