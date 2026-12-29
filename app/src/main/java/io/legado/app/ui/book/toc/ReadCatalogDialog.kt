package io.legado.app.ui.book.toc

import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.bundleOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
import androidx.fragment.app.activityViewModels
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.repository.TocProgressRepository
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.bookmark.BookmarkDialog
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadBookViewModel
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.observeEvent
import io.legado.app.utils.showDialogFragment

/** 阅读页内的目录窗口。复用全屏目录列表，但不启动新 Activity 或切换阅读生命周期。 */
internal class ReadCatalogDialog : BaseComposeDialogFragment() {
    override val rendersInOwnWindow = true
    private val reader by activityViewModels<ReadBookViewModel>()
    private val catalogStyle by lazy { ReadCatalogStyle.fromValue(arguments?.getString(STYLE)) }
    private lateinit var lists: TocListState
    private var registered = false
    private var refreshing by mutableStateOf(false)

    override fun onCreateDialog(savedInstanceState: Bundle?) =
        ComponentDialog(requireContext(), R.style.AppTheme_Transparent).apply {
            setCanceledOnTouchOutside(true)
        }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            val bars = WindowCompat.getInsetsController(this, decorView)
            // 独立窗口不继承阅读页的沉浸行为，普通点击不应唤出已隐藏的系统栏。
            if (ReadBookConfig.hideNavigationBar || ReadBookConfig.hideStatusBar) {
                bars.systemBarsBehavior = BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            if (ReadBookConfig.hideStatusBar) bars.hide(WindowInsetsCompat.Type.statusBars())
            if (ReadBookConfig.hideNavigationBar) bars.hide(WindowInsetsCompat.Type.navigationBars())
            if (catalogStyle == ReadCatalogStyle.COMPACT_SIDE) {
                // 侧栏和遮罩要盖住阅读页页眉，只有面板内的控件需要避开刘海。
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    attributes = attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                // 侧栏的遮罩跟随拖动进度，由 ModalNavigationDrawer 绘制。
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            } else {
                if (!AppConfig.isEInkMode) {
                    addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    setDimAmount(AppDimens.CATALOG_SCRIM_ALPHA)
                }
                setGravity(Gravity.BOTTOM)
                val height = requireActivity().window.decorView.height.takeIf { it > 0 }
                    ?: resources.displayMetrics.heightPixels
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (height * AppDimens.CATALOG_SHEET_FRACTION).toInt())
            }
        }
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val host = activity as? ReadBookActivity
        val book = ReadBook.book
        if (catalogStyle == ReadCatalogStyle.PAGE || host == null || book == null ||
            book.bookUrl != arguments?.getString(BOOK_URL)
        ) {
            dismissAllowingStateLoss()
            return
        }
        lists = TocListState(viewLifecycleOwner, TocProgressRepository(appDb.bookChapterDao))
        host.bottomDialog++
        registered = true
        lists.showBook(book)
    }

    override fun onDestroyView() {
        if (registered) {
            (activity as? ReadBookActivity)?.let { it.bottomDialog = (it.bottomDialog - 1).coerceAtLeast(0) }
            registered = false
        }
        super.onDestroyView()
    }

    override fun observeLiveBus() {
        if (!registered) return
        observeEvent<Pair<Book, BookChapter>>(EventBus.SAVE_CONTENT) { (book, chapter) ->
            lists.onCacheSaved(book, chapter)
        }
        // 详情页完成时可能只更新了同一批章节的名称和顺序，行数不会变化。
        observeEvent<String>(EventBus.TOC_LOAD_COMPLETE) { url ->
            if (url == lists.bookState?.bookUrl) lists.reloadChapters()
        }
    }

    @Composable
    override fun DialogContent() {
        if (!registered) return
        TocScreen(
            state = lists.snapshot(ReadBook.durChapterIndex),
            catalogStyle = catalogStyle,
            refreshing = refreshing,
            onRefresh = ::refresh,
            onAction = ::handleAction,
        )
    }

    private fun refresh() {
        val book = lists.bookState ?: return
        if (refreshing || book.bookUrl != ReadBook.book?.bookUrl) return
        refreshing = true
        reader.loadChapterList(book) {
            refreshing = false
            if (registered && book.bookUrl == ReadBook.book?.bookUrl) {
                // 书源刷新可能更新本书 URL，恢复窗口时也必须使用新地址。
                arguments?.putString(BOOK_URL, book.bookUrl)
                lists.showBook(book)
            }
        }
    }

    private fun handleAction(action: TocScreenAction) {
        if (lists.bookState?.bookUrl != ReadBook.book?.bookUrl) {
            dismissAllowingStateLoss()
            return
        }
        when (action) {
            TocScreenAction.Back -> dismissAllowingStateLoss()
            is TocScreenAction.QueryChanged -> lists.changeQuery(action.query)
            is TocScreenAction.Menu -> lists.handleDisplayMenu(action.action)
            is TocScreenAction.EditBookmark -> showDialogFragment(BookmarkDialog(action.bookmark, action.position))
            is TocScreenAction.OpenChapter -> {
                reader.openChapter(action.chapter.index)
                dismissAllowingStateLoss()
            }
            is TocScreenAction.OpenBookmark -> {
                reader.openChapter(action.bookmark.chapterIndex, action.bookmark.chapterPos)
                dismissAllowingStateLoss()
            }
        }
    }

    companion object {
        const val TAG = "readCatalog"
        private const val STYLE = "style"
        private const val BOOK_URL = "bookUrl"

        fun newInstance(style: ReadCatalogStyle, bookUrl: String) = ReadCatalogDialog().apply {
            arguments = bundleOf(STYLE to style.value, BOOK_URL to bookUrl)
        }
    }
}
