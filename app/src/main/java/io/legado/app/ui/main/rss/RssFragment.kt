package io.legado.app.ui.main.rss

import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.base.VMBaseFragment
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.databinding.FragmentRssBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.blockrule.BlockRuleConfigDialog
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.main.rss.compose.ModernRssContent
import io.legado.app.ui.main.rss.compose.ModernRssController
import io.legado.app.ui.main.rss.compose.RssMoreMenuItem
import io.legado.app.ui.main.rss.compose.RssSourceActions
import io.legado.app.ui.main.rss.compose.RssSourceGrid
import io.legado.app.ui.main.rss.compose.RssSourceItem
import io.legado.app.ui.main.rss.compose.RssSourceMenuAction
import io.legado.app.ui.main.rss.compose.RssTopBar
import io.legado.app.ui.main.rss.compose.toRssSourceItems
import io.legado.app.ui.rss.article.ReadRecordDialog
import io.legado.app.ui.rss.article.RssArticlesViewModel
import io.legado.app.ui.rss.article.RssSortActivity
import io.legado.app.ui.rss.article.RssSortViewModel
import io.legado.app.ui.rss.favorites.RssFavoritesActivity
import io.legado.app.ui.rss.read.ReadRss
import io.legado.app.ui.rss.read.ReadRssActivity
import io.legado.app.ui.rss.source.edit.RssSourceEditActivity
import io.legado.app.ui.rss.source.manage.RssSourceActivity
import io.legado.app.ui.rss.source.manage.RssSourceSort
import io.legado.app.ui.rss.subscription.RuleSubActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.dialog.VariableDialog
import io.legado.app.ui.widget.number.NumberPickerDialog
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.cnCompare
import io.legado.app.utils.flowWithLifecycleAndDatabaseChange
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.openUrl
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import splitties.init.appCtx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 订阅界面。
 *
 * 整页 Compose：顶栏（搜索框 + 刷新 + 菜单）与内容都在同一棵 Compose 树里。
 * 顶栏从 View 版 TitleBar 换成 [RssTopBar] 的原因见该组件注释（SearchView 的几何钉死、
 * 四个 always 图标把搜索框挤没）；配色仍读同一份 `PageTopBarColors`，因此壁纸、夜间、
 * 透明导航栏、墨水屏等 TopBarConfig 配置照常生效，只是不再经由 Toolbar 中转。
 *
 * 内容两种形态由顶栏菜单里的「切换新版订阅」切换（持久化在 [AppConfig.rssModernPage]）：
 * 旧版为订阅源网格（[RssSourceGrid]），新版为"源选择行 + 分类标签栏 + 文章列表"
 * （[ModernRssContent]，参考 Legado_R 新版订阅）。新版页仍有自己的溢出菜单
 * （`MENU_ID_SWITCH_LEGACY`）可以切回旧版，订阅源管理页的溢出菜单也保留了一份，
 * 三处入口都落到同一个 [applyModernRss]。
 *
 * 搜索与分组是互斥条件：输入搜索词会清空分组，选分组会清空搜索词（同 NG）。
 */
class RssFragment() :
    VMBaseFragment<RssViewModel>(R.layout.fragment_rss),
    MainFragmentInterface,
    VariableDialog.Callback {

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentRssBinding::bind)
    override val viewModel by viewModels<RssViewModel>()

    /** Compose 侧直接读这些快照状态，写入即触发重组 */
    private var sourceItems by mutableStateOf<List<RssSource>>(emptyList())

    /** 条目 UI 模型：过滤排序后的结果转一次，网格重组时不再逐项加工 */
    private var displayItems by mutableStateOf<List<RssSourceItem>>(emptyList())
    private var bottomPaddingPx by mutableIntStateOf(0)

    /** 搜索词：与分组互斥，非空时按搜索词过滤 */
    private var searchQuery by mutableStateOf("")

    /** 当前分组，null = 全部 */
    private var selectedGroup by mutableStateOf<String?>(null)
    private var groups by mutableStateOf<List<String>>(emptyList())

    private var groupsFlowJob: Job? = null
    private var rssFlowJob: Job? = null

    private val actions by lazy {
        RssSourceActions(
            onOpen = ::openRss,
            onMenuAction = ::onSourceMenuAction,
            onOpenRuleSub = { startActivity<RuleSubActivity>() },
        )
    }

    /**
     * 订阅源排序方式，从 SharedPreferences 读取，与订阅源管理页面同步
     */
    private val sort: RssSourceSort
        get() = RssSourceSort.entries[appCtx.getPrefInt(PreferKey.rssSourceSort, 0)]

    /**
     * 排序方向，从 SharedPreferences 读取
     */
    private val sortAscending: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.rssSourceSortAscending, true)

    // ── 新版订阅 ──

    private companion object {
        private const val MENU_ID_PAGE = 1
        private const val MENU_ID_LOGIN = 2
        private const val MENU_ID_REFRESH_SORT = 3
        private const val MENU_ID_SET_VARIABLE = 4
        private const val MENU_ID_EDIT_SOURCE = 5
        private const val MENU_ID_SWITCH_LAYOUT = 6
        private const val MENU_ID_BLOCK_RULE = 7
        private const val MENU_ID_READ_RECORD = 8
        private const val MENU_ID_CLEAR = 9
        private const val MENU_ID_SWITCH_LEGACY = 10
        private const val MENU_ID_SOURCE_MANAGE = 11
    }

    /** 是否显示新版订阅，由顶栏/内容区的切换入口改写并持久化 */
    private var modernRss by mutableStateOf(AppConfig.rssModernPage)
    private var modernRssInited = false
    private var modernRssSourceUrl by mutableStateOf(AppConfig.modernRssSourceUrl)

    /** 构造期不能读 Fragment 扩展 prefs（未 attach），onFragmentCreated 里回填 */
    private var modernShowBlockProgress by mutableStateOf(false)

    /** 新版订阅的源级操作（清除文章缓存 / 清除分类缓存） */
    private val rssSortViewModel by viewModels<RssSortViewModel>()

    /** 新版订阅的文章加载（复用分类页 ViewModel） */
    private val rssArticlesViewModel by viewModels<RssArticlesViewModel>()

    private val modernController by lazy {
        ModernRssController(
            articlesViewModel = rssArticlesViewModel,
            sortViewModel = rssSortViewModel,
            // 用 VM 作用域：视图在 offscreen 分步放开期间可能销毁重建，
            // viewLifecycleOwner 的 scope 会随视图死亡导致控制器协程静默失效
            scope = rssSortViewModel.viewModelScope,
        )
    }

    private val editSourceResult = registerForActivityResult(
        StartActivityContract(RssSourceEditActivity::class.java),
    ) {
        if (it.resultCode == androidx.appcompat.app.AppCompatActivity.RESULT_OK) {
            // 编辑源后重载当前源（分类缓存可能已变）
            modernController.source?.let { source -> selectModernRssSource(source) }
        }
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        modernShowBlockProgress = getPrefBoolean(PreferKey.blockRuleShowProgress, false)
        // 首次进入时主动取一次底栏高度，之后由 MainActivity 通过接口推送变化
        bottomPaddingPx = (activity as? MainActivity)?.mainContentBottomPadding() ?: 0
        initComposeContent()
        initGroupData()
        initModernRssBridge()
        upRssFlowJob()
    }

    /**
     * 订阅源管理页现在承接了「切换到新版订阅」，回到订阅页时要把持久化开关同步回来。
     *
     * [modernRss] 只在 Fragment 创建时读过一次 [AppConfig.rssModernPage]，而 ViewPager 里的
     * Fragment 不会因为从别的 Activity 返回就重建——不在这里补一次，用户在管理页点了切换、
     * 退回来看到的还是旧形态。
     */
    override fun onResume() {
        super.onResume()
        val target = AppConfig.rssModernPage
        if (modernRss == target) return
        modernRss = target
        if (target && !modernRssInited) {
            // 数据流处于 RESUMED 不会重发，就地初始化
            initModernRssData()
        }
    }

    /** 新版订阅的数据桥接：文章加载 ViewModel → Compose 控制器 */
    private fun initModernRssBridge() {
        rssArticlesViewModel.pageLiveData.observe(this) { modernController.onPageChanged(it) }
        rssArticlesViewModel.loadFinallyLiveData.observe(this) { modernController.onFinally(it) }
        rssArticlesViewModel.loadErrorLiveData.observe(this) { modernController.onError(it) }
    }

    private fun initComposeContent() {
        binding.root.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        binding.root.setContent {
            LegadoTheme {
                if (modernRss) {
                    ModernRssContent(
                        controller = modernController,
                        sources = sourceItems,
                        showBlockProgress = modernShowBlockProgress,
                        onReadArticle = ::readModernArticle,
                        onSelectSource = ::selectModernRssSource,
                        onOpenInWeb = ::openModernRssInWeb,
                        onShowBlockRule = { showModernBlockRuleConfig() },
                        moreMenuItems = ::buildModernRssMenuItems,
                        onMenuItem = ::handleModernRssMenu,
                        bottomPaddingPx = bottomPaddingPx,
                    )
                } else {
                    Column(Modifier.fillMaxSize()) {
                        RssTopBar(
                            query = searchQuery,
                            groups = groups,
                            selectedGroup = selectedGroup,
                            onQueryChange = ::updateSearchQuery,
                            onGroupSelected = ::selectGroup,
                            onOpenHistory = { showDialogFragment<ReadRecordDialog>() },
                            onOpenFavorites = { startActivity<RssFavoritesActivity>() },
                            onOpenSourceManage = { startActivity<RssSourceActivity>() },
                            onSwitchToModern = { applyModernRss(true) },
                        )
                        RssSourceGrid(
                            modifier = Modifier.weight(1f),
                            sourceItems = displayItems,
                            bottomPaddingPx = bottomPaddingPx,
                            actions = actions,
                        )
                    }
                }
            }
        }
    }

    override fun updateMainBottomPadding(bottomPadding: Int) {
        bottomPaddingPx = bottomPadding
    }

    // ── 搜索 / 分组（互斥条件）──

    private fun updateSearchQuery(query: String) {
        if (searchQuery == query) return
        searchQuery = query
        if (query.isNotBlank() && selectedGroup != null) {
            selectedGroup = null
        }
        upRssFlowJob()
    }

    private fun selectGroup(group: String?) {
        if (selectedGroup == group && searchQuery.isEmpty()) return
        selectedGroup = group
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
        }
        upRssFlowJob()
    }

    private fun initGroupData() {
        groupsFlowJob?.cancel()
        groupsFlowJob = viewLifecycleOwner.lifecycleScope.launch {
            appDb.rssSourceDao.flowEnabledGroups().catch {
                AppLog.put("订阅界面获取分组数据失败\n${it.localizedMessage}", it)
            }.flowWithLifecycleAndDatabaseChange(
                viewLifecycleOwner.lifecycle,
                Lifecycle.State.RESUMED,
                AppDatabase.RSS_SOURCE_TABLE_NAME,
            ).conflate().collect {
                groups = it
                // 当前分组被删掉时回落到全部，否则列表会一直空着
                val group = selectedGroup
                if (group != null && group !in it) {
                    selectedGroup = null
                    upRssFlowJob()
                }
            }
        }
    }

    private fun upRssFlowJob() {
        rssFlowJob?.cancel()
        val query = searchQuery.trim()
        val group = selectedGroup
        rssFlowJob = viewLifecycleOwner.lifecycleScope.launch {
            when {
                query.isNotEmpty() -> appDb.rssSourceDao.flowEnabled(query)
                group != null -> appDb.rssSourceDao.flowEnabledByGroup(group)
                else -> appDb.rssSourceDao.flowEnabled()
            }.map { data ->
                // 应用排序逻辑，与订阅源管理页面保持一致
                when (sort) {
                    RssSourceSort.Name -> {
                        if (sortAscending) {
                            data.sortedWith { o1, o2 ->
                                o1.sourceName.cnCompare(o2.sourceName)
                            }
                        } else {
                            data.sortedWith { o1, o2 ->
                                o2.sourceName.cnCompare(o1.sourceName)
                            }
                        }
                    }

                    RssSourceSort.Url -> {
                        if (sortAscending) {
                            data.sortedBy { it.sourceUrl }
                        } else {
                            data.sortedByDescending { it.sourceUrl }
                        }
                    }

                    RssSourceSort.Update -> {
                        if (sortAscending) {
                            data.sortedBy { it.lastUpdateTime }
                        } else {
                            data.sortedByDescending { it.lastUpdateTime }
                        }
                    }

                    RssSourceSort.Enable -> {
                        if (sortAscending) {
                            data.sortedWith { o1, o2 ->
                                var sortNum = -o1.enabled.compareTo(o2.enabled)
                                if (sortNum == 0) sortNum = o1.sourceName.cnCompare(o2.sourceName)
                                sortNum
                            }
                        } else {
                            data.sortedWith { o1, o2 ->
                                var sortNum = o1.enabled.compareTo(o2.enabled)
                                if (sortNum == 0) sortNum = o1.sourceName.cnCompare(o2.sourceName)
                                sortNum
                            }
                        }
                    }

                    else -> data // 手动排序时，数据库已按 customOrder 排序
                }
            }.flowWithLifecycleAndDatabaseChange(
                viewLifecycleOwner.lifecycle,
                Lifecycle.State.RESUMED,
                AppDatabase.RSS_SOURCE_TABLE_NAME,
            ).catch {
                AppLog.put("订阅界面更新数据出错", it)
            }.conflate().flowOn(IO).collect {
                sourceItems = it
                displayItems = it.toRssSourceItems()
                if (modernRss && !modernRssInited) {
                    initModernRssData()
                }
            }
        }
    }

    // ── 订阅源条目动作（由 Compose 侧回调） ──

    private fun onSourceMenuAction(item: RssSourceItem, action: RssSourceMenuAction) {
        // 条目模型只带 url，置顶 / 删除 / 禁用要拿完整的 RssSource，从当前列表里反查
        val source = sourceItems.firstOrNull { it.sourceUrl == item.sourceUrl } ?: return
        when (action) {
            RssSourceMenuAction.Edit -> edit(source)
            RssSourceMenuAction.ToTop -> viewModel.topSource(source)
            RssSourceMenuAction.Login -> login(source)
            RssSourceMenuAction.Disable -> viewModel.disable(source)
            RssSourceMenuAction.Delete -> del(source)
        }
    }

    private fun openRss(item: RssSourceItem) {
        val rssSource = sourceItems.firstOrNull { it.sourceUrl == item.sourceUrl } ?: return
        if (rssSource.singleUrl) {
            viewModel.getSingleUrl(rssSource) { url ->
                if (url.startsWith("http", true)) {
                    ReadRssActivity.start(
                        requireContext(),
                        true,
                        rssSource.sourceUrl,
                        rssSource.sourceName,
                        url,
                    )
                } else {
                    context?.openUrl(url)
                }
            }
        } else {
            viewModel.launchRssWithHtml(rssSource, {
                startActivity<RssSortActivity> {
                    putExtra("sourceUrl", rssSource.sourceUrl)
                }
            }) { html ->
                ReadRssActivity.start(
                    requireContext(),
                    true,
                    rssSource.sourceUrl,
                    rssSource.sourceName,
                    startHtml = html,
                )
            }
        }
    }

    private fun login(rssSource: RssSource) {
        startActivity<SourceLoginActivity> {
            putExtra("type", "rssSource")
            putExtra("key", rssSource.sourceUrl)
        }
    }

    private fun edit(rssSource: RssSource) {
        startActivity<RssSourceEditActivity> {
            putExtra("sourceUrl", rssSource.sourceUrl)
        }
    }

    private fun del(rssSource: RssSource) {
        alert(R.string.draw) {
            setMessage(getString(R.string.sure_del) + "\n" + rssSource.sourceName)
            noButton()
            yesButton {
                viewModel.del(rssSource)
            }
        }
    }

    // ── 新版订阅 ──

    /** 新版订阅头部三点菜单项（弹出时求值，携带动态可见性与页码标题） */
    private fun buildModernRssMenuItems(): List<RssMoreMenuItem> {
        val source = modernController.source
        return listOf(
            RssMoreMenuItem(
                MENU_ID_PAGE,
                getString(R.string.menu_page, modernController.currentPage),
                visible = !source?.ruleNextPage.isNullOrEmpty(),
            ),
            RssMoreMenuItem(
                MENU_ID_LOGIN,
                getString(R.string.login),
                visible = !source?.loginUrl.isNullOrBlank(),
            ),
            RssMoreMenuItem(MENU_ID_REFRESH_SORT, getString(R.string.refresh_sort)),
            RssMoreMenuItem(MENU_ID_SET_VARIABLE, getString(R.string.set_source_variable)),
            RssMoreMenuItem(MENU_ID_EDIT_SOURCE, getString(R.string.edit_source)),
            // 上游把这颗入口删了，恢复回订阅页的菜单里（2026-11-13 用户要求）
            RssMoreMenuItem(MENU_ID_SOURCE_MANAGE, getString(R.string.rss_source_manage)),
            RssMoreMenuItem(MENU_ID_SWITCH_LAYOUT, getString(R.string.switchLayout)),
            RssMoreMenuItem(MENU_ID_BLOCK_RULE, getString(R.string.explore_block_rule)),
            RssMoreMenuItem(MENU_ID_READ_RECORD, getString(R.string.read_record)),
            RssMoreMenuItem(MENU_ID_CLEAR, getString(R.string.clear)),
            RssMoreMenuItem(MENU_ID_SWITCH_LEGACY, getString(R.string.switch_to_old_rss)),
        )
    }

    private fun handleModernRssMenu(itemId: Int) {
        when (itemId) {
            MENU_ID_PAGE -> {
                if (!modernController.source?.ruleNextPage.isNullOrEmpty()) {
                    modernExplorePagePick()
                }
            }

            MENU_ID_LOGIN -> modernController.source?.let {
                startActivity<SourceLoginActivity> {
                    putExtra("type", "rssSource")
                    putExtra("key", it.sourceUrl)
                }
            }

            MENU_ID_REFRESH_SORT -> modernController.refreshSorts()
            MENU_ID_SET_VARIABLE -> setModernSourceVariable()
            MENU_ID_EDIT_SOURCE -> modernController.source?.let {
                editSourceResult.launch {
                    putExtra("sourceUrl", it.sourceUrl)
                }
            }

            MENU_ID_SWITCH_LAYOUT -> modernController.toggleLayout()
            MENU_ID_SOURCE_MANAGE -> startActivity<RssSourceActivity>()
            MENU_ID_BLOCK_RULE -> showModernBlockRuleConfig()
            MENU_ID_READ_RECORD -> showDialogFragment(
                ReadRecordDialog(modernController.source?.sourceUrl),
            )

            MENU_ID_CLEAR -> modernController.clearArticles()
            MENU_ID_SWITCH_LEGACY -> applyModernRss(false)
        }
    }

    private fun modernExplorePagePick() {
        NumberPickerDialog(requireActivity())
            .setTitle(getString(R.string.change_page))
            .setMinValue(1)
            .setMaxValue(999)
            .setValue(modernController.currentPage)
            .show { targetPage -> modernController.skipPageTo(targetPage) }
    }

    /** 首次进入新版模式时选中上次的订阅源并加载数据；源列表未就绪时不置位，等数据流再触发 */
    private fun initModernRssData() {
        val source = sourceItems.firstOrNull { it.sourceUrl == modernRssSourceUrl }
            ?: sourceItems.firstOrNull()
            ?: return
        modernRssInited = true
        selectModernRssSource(source)
    }

    /**
     * 新版订阅的"网页打开态"：单 URL 源 / 无文章列表规则的源解析不出分类，
     * 点按钮时按旧版流程打开（singleUrl 走网页，其余走 startHtml 或分类页）。
     */
    private fun openModernRssInWeb(source: RssSource) {
        openRss(
            RssSourceItem(
                sourceUrl = source.sourceUrl,
                sourceName = source.sourceName,
                sourceIcon = source.sourceIcon,
                hasLoginUrl = !source.loginUrl.isNullOrBlank(),
            ),
        )
    }

    /** 切换新版订阅的订阅源：持久化后由控制器重建分类与文章列表 */
    private fun selectModernRssSource(source: RssSource) {
        modernRssSourceUrl = source.sourceUrl
        AppConfig.modernRssSourceUrl = source.sourceUrl
        modernController.selectSource(source)
    }

    private fun readModernArticle(article: RssArticle) {
        modernController.source?.let { ReadRss.readRss(this, article, it) }
    }

    /** 新版订阅的屏蔽规则配置（对齐 RssSortActivity） */
    private fun showModernBlockRuleConfig() {
        val dialog = BlockRuleConfigDialog()
        dialog.sourceUrl = modernController.source?.sourceUrl.orEmpty()
        dialog.allBooks = emptyList()
        dialog.allRssArticles = modernController.rawArticlesForRules()
        dialog.onRulesChanged = {
            modernController.applyBlockRules()
        }
        dialog.show(parentFragmentManager, "rssModernBlockRuleConfig")
    }

    private fun setModernSourceVariable() {
        viewLifecycleOwner.lifecycleScope.launch {
            val source = modernController.source
            if (source == null) {
                toastOnUi(R.string.source_not_exist)
                return@launch
            }
            val comment =
                source.getDisplayVariableComment("源变量可在js中通过source.getVariable()获取")
            val variable = withContext(Dispatchers.IO) { source.getVariable() }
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

    private fun applyModernRss(value: Boolean) {
        modernRss = value
        AppConfig.rssModernPage = value
        if (value && !modernRssInited) {
            // 数据流处于 RESUMED 不会重发，就地初始化
            initModernRssData()
        }
    }

    override fun setVariable(key: String, variable: String?) {
        modernController.source?.setVariable(variable)
    }
}