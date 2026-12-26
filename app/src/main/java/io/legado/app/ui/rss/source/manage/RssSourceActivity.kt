package io.legado.app.ui.rss.source.manage

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.databinding.ActivityRssSourceBinding
import io.legado.app.databinding.DialogEditTextBinding
import io.legado.app.utils.ACache
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.cnCompare
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.lib.dialogs.alert
import splitties.init.appCtx
import io.legado.app.ui.association.ImportRssSourceDialog
import io.legado.app.ui.association.ImportUrlDialogHelper
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.qrcode.QrCodeResult
import io.legado.app.ui.rss.source.edit.RssSourceEditActivity
import io.legado.app.ui.source.SourceListState
import io.legado.app.ui.source.SourceManagementPage
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.launch
import io.legado.app.help.ExportResultHandler
import io.legado.app.utils.StringUtils
import io.legado.app.utils.sendToClip
import io.legado.app.utils.share
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 订阅源管理
 */
class RssSourceActivity :
    VMBaseActivity<ActivityRssSourceBinding, RssSourceViewModel>() {

    override val binding by viewBinding(ActivityRssSourceBinding::inflate)
    override val viewModel by viewModels<RssSourceViewModel>()
    private val importRecordKey = "rssSourceRecordKey"

    private val listState = SourceListState<RssSource>(
        keyOf = RssSource::sourceUrl,
        orderOf = RssSource::customOrder,
        withOrder = { item, order -> item.copy(customOrder = order) },
        saveOrder = { items -> viewModel.update(*items.toTypedArray()) },
    )
    private var query by mutableStateOf("")
    private var groups by mutableStateOf(emptyList<String>())
    private val sortModes = mapOf(
        R.id.menu_sort_manual to RssSourceSort.Default,
        R.id.menu_sort_name to RssSourceSort.Name,
        R.id.menu_sort_url to RssSourceSort.Url,
        R.id.menu_sort_time to RssSourceSort.Update,
        R.id.menu_sort_enable to RssSourceSort.Enable,
    )
    private var sourceFlowJob: Job? = null

    var sort by mutableStateOf(RssSourceSort.entries[appCtx.getPrefInt(PreferKey.rssSourceSort, 0)])
        private set
    var sortAscending by mutableStateOf(appCtx.getPrefBoolean(PreferKey.rssSourceSortAscending, true))
        private set
    private var groupSourcesByDomain by mutableStateOf(appCtx.getPrefBoolean(PreferKey.rssSourceGroupByDomain, false))

    /**
     * 域名缓存，避免重复提取
     */
    private val hostMap = ConcurrentHashMap<String, String>()
    private var locateSourceUrl: String? = null
    private var locateSourceName: String? = null
    private val qrCodeResult = registerForActivityResult(QrCodeResult()) {
        it ?: return@registerForActivityResult
        showDialogFragment(ImportRssSourceDialog(it))
    }
    private val importDoc = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            showDialogFragment(ImportRssSourceDialog(uri.toString()))
        }
    }
    private val exportResult = registerForActivityResult(HandleFileContract()) {
        ExportResultHandler.handleExportResult(this, it, { text ->
            sendToClip(text)
        }, StringUtils.RSS_SOURCE)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        locateSourceUrl = intent.getStringExtra("locateSourceUrl")
        locateSourceName = intent.getStringExtra("locateSourceName")
        AppLog.put("RssSourceActivity启动: locateSourceUrl=$locateSourceUrl, locateSourceName=$locateSourceName")
        initComposePage()
        initGroupFlow()
        upSourceFlow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        locateSourceUrl = intent.getStringExtra("locateSourceUrl")
        locateSourceName = intent.getStringExtra("locateSourceName")
        AppLog.put("RssSourceActivity onNewIntent: locateSourceUrl=$locateSourceUrl, locateSourceName=$locateSourceName")
        if (locateSourceUrl != null) {
            upSourceFlow("")
        }
    }

    private fun isTopActionChecked(id: Int): Boolean = when (id) {
        R.id.menu_sort_desc -> !sortAscending
        R.id.menu_group_sources_by_domain -> groupSourcesByDomain
        else -> sortModes[id] == sort
    }

    private fun onTopAction(id: Int) {
        sortModes[id]?.let { mode ->
            sort = mode
            appCtx.putPrefInt(PreferKey.rssSourceSort, mode.ordinal)
            upSourceFlow()
            return
        }
        when (id) {
            R.id.menu_add -> startActivity<RssSourceEditActivity>()
            R.id.menu_import_local -> importDoc.launch {
                mode = HandleFileContract.FILE
                allowExtensions = arrayOf("txt", "json")
            }

            R.id.menu_import_onLine -> showImportDialog()
            R.id.menu_import_qr -> qrCodeResult.launch()
            R.id.menu_group_manage -> showDialogFragment<GroupManageDialog>()
            R.id.menu_import_default -> viewModel.importDefault()

            R.id.menu_sort_desc -> {
                sortAscending = !sortAscending
                appCtx.putPrefBoolean(PreferKey.rssSourceSortAscending, sortAscending)
                upSourceFlow()
            }

            R.id.menu_group_sources_by_domain -> {
                groupSourcesByDomain = !groupSourcesByDomain
                appCtx.putPrefBoolean(PreferKey.rssSourceGroupByDomain, groupSourcesByDomain)
                upSourceFlow()
            }

            R.id.menu_content_query -> {
                showDialogFragment(RssSourceContentSearchDialog())
            }

            R.id.menu_help -> showHelp("SourceMRssHelp")
        }
    }

    private fun onSelectionAction(item: MenuItem) {
        when (item.itemId) {
            R.id.menu_enable_selection -> viewModel.enableSelection(listState.selection)
            R.id.menu_disable_selection -> viewModel.disableSelection(listState.selection)
            R.id.menu_add_group -> selectionAddToGroups()
            R.id.menu_remove_group -> selectionRemoveFromGroups()
            R.id.menu_top_sel -> viewModel.topSource(*listState.selection.toTypedArray())
            R.id.menu_bottom_sel -> viewModel.bottomSource(*listState.selection.toTypedArray())
            R.id.menu_export_selection -> viewModel.saveToFile(listState.selection) { file, name ->
                exportResult.launch {
                    mode = HandleFileContract.EXPORT
                    fileData = HandleFileContract.FileData(
                        name,
                        file,
                        "application/json",
                    )
                }
            }

            R.id.menu_share_source -> viewModel.saveToFile(listState.selection) { file, name ->
                share(file)
            }

            R.id.menu_check_selected_interval -> listState.checkSelectedInterval()
        }
    }

    private fun initComposePage() {
        binding.root.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        binding.root.setContent {
            LegadoTheme {
                SourceManagementPage(
                    menuRes = R.menu.rss_source,
                    hint = R.string.search_rss_source,
                    query = query,
                    groups = groups,
                    isChecked = ::isTopActionChecked,
                    onBack = onBackPressedDispatcher::onBackPressed,
                    onQueryChange = ::upSourceFlow,
                    onAction = ::onTopAction,
                ) {
                    RssSourceListScreen(
                        state = listState,
                        hostOf = ::getSourceHost,
                        onToggleEnabled = { source, checked ->
                            val updated = source.copy(enabled = checked)
                            listState.replace(updated)
                            viewModel.update(updated)
                        },
                        onEdit = ::edit,
                        onToTop = ::toTop,
                        onToBottom = ::toBottom,
                        onDelete = ::del,
                        onAction = ::onSelectionAction,
                        onDeleteSelection = ::delSourceDialog,
                    )
                }
            }
        }
    }

    private fun initGroupFlow() {
        lifecycleScope.launch {
            appDb.rssSourceDao.flowGroups().conflate().collect {
                groups = it
            }
        }
    }

    @SuppressLint("InflateParams")
    private fun selectionAddToGroups() {
        alert(titleResource = R.string.add_group) {
            val alertBinding = DialogEditTextBinding.inflate(layoutInflater).apply {
                editView.setHint(R.string.group_name)
                editView.setFilterValues(groups.toList())
                editView.dropDownHeight = 180.dpToPx()
            }
            customView { alertBinding.root }
            okButton {
                alertBinding.editView.text?.toString()?.let {
                    if (it.isNotEmpty()) {
                        viewModel.selectionAddToGroups(listState.selection, it)
                    }
                }
            }
            cancelButton()
        }
    }

    @SuppressLint("InflateParams")
    private fun selectionRemoveFromGroups() {
        alert(titleResource = R.string.remove_group) {
            val alertBinding = DialogEditTextBinding.inflate(layoutInflater).apply {
                editView.setHint(R.string.group_name)
                editView.setFilterValues(groups.toList())
                editView.dropDownHeight = 180.dpToPx()
            }
            customView { alertBinding.root }
            okButton {
                alertBinding.editView.text?.toString()?.let {
                    if (it.isNotEmpty()) {
                        viewModel.selectionRemoveFromGroups(listState.selection, it)
                    }
                }
            }
            cancelButton()
        }
    }

    private fun delSourceDialog() {
        alert(titleResource = R.string.draw, messageResource = R.string.sure_del) {
            yesButton { viewModel.del(*listState.selection.toTypedArray()) }
            noButton()
        }
    }

    private fun upSourceFlow(searchKey: String = query) {
        query = searchKey
        sourceFlowJob?.cancel()
        sourceFlowJob = lifecycleScope.launch {
            when {
                searchKey.isBlank() -> {
                    appDb.rssSourceDao.flowAll()
                }

                searchKey == getString(R.string.enabled) -> {
                    appDb.rssSourceDao.flowEnabled()
                }

                searchKey == getString(R.string.disabled) -> {
                    appDb.rssSourceDao.flowDisabled()
                }

                searchKey == getString(R.string.need_login) -> {
                    appDb.rssSourceDao.flowLogin()
                }

                searchKey == getString(R.string.no_group) -> {
                    appDb.rssSourceDao.flowNoGroup()
                }

                searchKey.startsWith("group:") -> {
                    val key = searchKey.substringAfter("group:")
                    appDb.rssSourceDao.flowGroupSearch(key)
                }

                else -> {
                    appDb.rssSourceDao.flowSearch(searchKey)
                }
            }.map { data ->
                hostMap.clear()
                if (groupSourcesByDomain) {
                    data.sortedWith(
                        compareBy<RssSource> { getSourceHost(it.sourceUrl) == "#" }
                            .thenBy { getSourceHost(it.sourceUrl) }
                            .thenByDescending { it.lastUpdateTime },
                    )
                } else if (sortAscending) {
                    when (sort) {
                        RssSourceSort.Name -> data.sortedWith { o1, o2 ->
                            o1.sourceName.cnCompare(o2.sourceName)
                        }

                        RssSourceSort.Url -> data.sortedBy { it.sourceUrl }
                        RssSourceSort.Update -> data.sortedByDescending { it.lastUpdateTime }
                        RssSourceSort.Enable -> data.sortedWith { o1, o2 ->
                            var sortNum = -o1.enabled.compareTo(o2.enabled)
                            if (sortNum == 0) {
                                sortNum = o1.sourceName.cnCompare(o2.sourceName)
                            }
                            sortNum
                        }

                        else -> data
                    }
                } else {
                    when (sort) {
                        RssSourceSort.Name -> data.sortedWith { o1, o2 ->
                            o2.sourceName.cnCompare(o1.sourceName)
                        }

                        RssSourceSort.Url -> data.sortedByDescending { it.sourceUrl }
                        RssSourceSort.Update -> data.sortedBy { it.lastUpdateTime }
                        RssSourceSort.Enable -> data.sortedWith { o1, o2 ->
                            var sortNum = o1.enabled.compareTo(o2.enabled)
                            if (sortNum == 0) {
                                sortNum = o1.sourceName.cnCompare(o2.sourceName)
                            }
                            sortNum
                        }

                        else -> data.reversed()
                    }
                }
            }.catch {
                AppLog.put("订阅源管理界面更新数据出错", it)
            }.flowOn(IO).conflate().collect {
                listState.submitItems(
                    list = it,
                    manual = sort == RssSourceSort.Default,
                    ascending = sortAscending,
                    byDomain = groupSourcesByDomain,
                )
                tryLocateSource(it)
                delay(100)
            }
        }
    }

    private fun tryLocateSource(data: List<RssSource>) {
        val urlToLocate = locateSourceUrl ?: return
        val nameToLocate = locateSourceName
        val index = data.indexOfFirst { it.sourceUrl == urlToLocate }.takeIf { it >= 0 }
            ?: data.indexOfFirst { nameToLocate != null && it.sourceName == nameToLocate }
        AppLog.put("locate rss source: url=$urlToLocate, name=$nameToLocate, index=$index, dataSize=${data.size}")
        if (index < 0) {
            return
        }
        locateSourceUrl = null
        locateSourceName = null
        listState.locate(index, clearPrevious = true)
        AppLog.put("locate rss source done: index=$index")
    }

    private fun getSourceHost(origin: String): String = hostMap.getOrPut(origin) {
        NetworkUtils.getSubDomainOrNull(origin) ?: "#"
    }

    @SuppressLint("InflateParams")
    private fun showImportDialog() {
        val aCache = ACache.get(cacheDir = false)
        val cacheUrls: MutableList<String> = aCache
            .getAsString(importRecordKey)
            ?.splitNotBlank(",")
            ?.toMutableList() ?: mutableListOf()
        alert(titleResource = R.string.import_on_line) {
            val alertBinding = ImportUrlDialogHelper.createBinding(
                layoutInflater = layoutInflater,
                context = this@RssSourceActivity,
                lifecycleOwner = this@RssSourceActivity,
                cacheUrls = cacheUrls,
                onUrlsChanged = {
                    aCache.put(importRecordKey, it.joinToString(","))
                },
                openBrowser = { url ->
                    startActivity<WebViewActivity> {
                        putExtra("url", url)
                    }
                },
            )
            customView { alertBinding.root }
            okButton {
                val text = alertBinding.editView.text?.toString()?.trim()
                text?.let {
                    if (it.isAbsUrl() && !cacheUrls.contains(it)) {
                        cacheUrls.add(0, it)
                        aCache.put(importRecordKey, cacheUrls.joinToString(","))
                    }
                    showDialogFragment(
                        ImportRssSourceDialog(it),
                    )
                }
            }
            cancelButton()
        }
    }

    private fun del(source: RssSource) {
        alert(R.string.draw) {
            setMessage(getString(R.string.sure_del) + "\n" + source.sourceName)
            noButton()
            yesButton {
                viewModel.del(source)
            }
        }
    }

    private fun edit(source: RssSource) {
        startActivity<RssSourceEditActivity> {
            putExtra("sourceUrl", source.sourceUrl)
        }
    }

    private fun toTop(source: RssSource) {
        if (sortAscending) {
            viewModel.topSource(source)
        } else {
            viewModel.bottomSource(source)
        }
    }

    private fun toBottom(source: RssSource) {
        if (sortAscending) {
            viewModel.bottomSource(source)
        } else {
            viewModel.topSource(source)
        }
    }
}
