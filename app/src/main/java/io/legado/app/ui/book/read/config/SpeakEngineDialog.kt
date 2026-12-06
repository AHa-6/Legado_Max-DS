package io.legado.app.ui.book.read.config

import android.content.Context
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.repository.TtsPickerRepository
import io.legado.app.data.entities.HttpTTS
import io.legado.app.databinding.DialogEditTextBinding
import io.legado.app.databinding.DialogRecyclerViewBinding
import io.legado.app.databinding.ItemHttpTtsBinding
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.primaryColor
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.ui.association.ImportHttpTtsDialog
import io.legado.app.ui.association.ImportUrlDialogHelper
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.applyTint
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.gone
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isJsonObject
import io.legado.app.help.ExportResultHandler
import io.legado.app.utils.StringUtils
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.setLayout
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

/**
 * tts引擎管理
 */
class SpeakEngineDialog() : BaseDialogFragment(R.layout.dialog_recycler_view),
    Toolbar.OnMenuItemClickListener {

    constructor(book: io.legado.app.data.entities.Book) : this() {
        arguments = Bundle().apply { putParcelable("book", book) }
    }

    private val binding by viewBinding(DialogRecyclerViewBinding::bind)
    private val viewModel: SpeakEngineViewModel by viewModels()
    private val ttsUrlKey = "ttsUrlKey"
    private val adapter by lazy { Adapter(requireContext()) }
    private var currentBook: io.legado.app.data.entities.Book? = null
    private var ttsEngine: String? = null
    private var selectedBuiltin = false
    private val sysTtsViews = arrayListOf<RadioButton>()
    private var currentSelect = -1
    private val importDocResult = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            showDialogFragment(ImportHttpTtsDialog(uri.toString()))
        }
    }
    private val exportDirResult = registerForActivityResult(HandleFileContract()) {
ExportResultHandler.handleExportResult(requireActivity() as androidx.appcompat.app.AppCompatActivity, it, { text ->
requireContext().sendToClip(text)
}, StringUtils.TTS_RULE)
    }

    override fun onStart() {
        super.onStart()
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, 0.9f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<io.legado.app.data.entities.Book>("book")
        currentBook = if (argumentBook == null) ReadBook.book else {
            ReadBook.book?.takeIf { it.bookUrl == argumentBook.bookUrl } ?: argumentBook
        }
        ttsEngine = TtsCacheParams.engineSelection(currentBook)
            .takeUnless { it == TtsEngineStore.BOOK_ENGINE_SELECTION } ?: AppConfig.ttsEngine
        selectedBuiltin = TtsCacheParams.kind(currentBook) == TtsCacheParams.Kind.BUILTIN
        // 这个管理页只认「内置 / 系统 / HTTP」三类，导入的脚本引擎不在这里管理。
        // 若本书当前用的是脚本引擎，不拦一下就会把它的选择串当成「系统默认」显示，
        // 用户随手一保存就把脚本引擎覆盖掉了。这里给出提示，并让系统默认项保持未选中。
        if (TtsCacheParams.kind(currentBook) == TtsCacheParams.Kind.SCRIPT) {
            toastOnUi(R.string.tts_engine_script_not_managed_here)
        }
        initView()
        initMenu()
        initData()
    }

    private fun initView() = binding.run {
        toolBar.setBackgroundColor(primaryColor)
        toolBar.setTitle(R.string.speak_engine)
        recyclerView.setEdgeEffectColor(primaryColor)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter
        adapter.addHeaderView {
            ItemHttpTtsBinding.inflate(layoutInflater, recyclerView, false).apply {
                sysTtsViews.add(cbName)
                ivEdit.gone()
                ivMenuDelete.gone()
                labelSys.visible()
                cbName.text = getString(R.string.tts_picker_system_default)
                cbName.tag = ""
                // 脚本引擎的选择串不是系统 TTS 的 JSON，上面那个条件会把它的 value 取成空
                // 而误判成「系统默认」勾上。这里显式排除，避免误导用户以为自己用的是系统 TTS。
                cbName.isChecked = !selectedBuiltin &&
                    TtsCacheParams.scriptEngineId(ttsEngine) == null &&
                    (ttsEngine == null || ttsEngine!!.isJsonObject()
                        && GSON.fromJsonObject<SelectItem<String>>(ttsEngine)
                            .getOrNull()?.value.isNullOrEmpty())
                cbName.setOnClickListener {
                    upTts(GSON.toJson(SelectItem(getString(R.string.tts_picker_system_default), "")))
                }
            }
        }
        // 内置项的启用范围在保存时决定：书级使用哨兵值，全局沿用原开关。
        adapter.addHeaderView {
            ItemHttpTtsBinding.inflate(layoutInflater, recyclerView, false).apply {
                sysTtsViews.add(cbName)
                ivEdit.gone()
                ivMenuDelete.gone()
                labelSys.visible()
                cbName.setText(getString(R.string.tts_builtin_microsoft))
                cbName.tag = TtsEngineStore.MICROSOFT_TRANSLATOR_ID
                cbName.isChecked = selectedBuiltin
                cbName.setOnClickListener {
                    upTts(ttsEngine ?: GSON.toJson(SelectItem(getString(R.string.tts_picker_system_default), "")), builtin = true)
                }
            }
        }
        viewModel.sysEngines.forEach { engine ->
            adapter.addHeaderView {
                ItemHttpTtsBinding.inflate(layoutInflater, recyclerView, false).apply {
                    sysTtsViews.add(cbName)
                    ivEdit.gone()
                    ivMenuDelete.gone()
                    labelSys.visible()
                    cbName.text = engine.label
                    cbName.tag = engine.name
                    cbName.isChecked = !selectedBuiltin && GSON.fromJsonObject<SelectItem<String>>(ttsEngine)
                        .getOrNull()?.value == cbName.tag
                    cbName.setOnClickListener {
                        upTts(GSON.toJson(SelectItem(engine.label, engine.name)))
                    }
                }
            }
        }
        tvFooterLeft.setText(R.string.book)
        tvFooterLeft.visible()
        tvFooterLeft.isEnabled = currentBook != null
        tvFooterLeft.setOnClickListener { saveSelection(global = false) }
        tvOk.setText(R.string.general)
        tvOk.visible()
        tvOk.setOnClickListener { saveSelection(global = true) }
        tvCancel.visible()
        tvCancel.setOnClickListener {
            dismissAllowingStateLoss()
        }
    }

    private var savingSelection = false

    private fun saveSelection(global: Boolean) {
        if (savingSelection) return
        savingSelection = true
        isCancelable = false
        binding.tvFooterLeft.isEnabled = false
        binding.tvOk.isEnabled = false
        val targetBook = currentBook
        val selection = ttsEngine
        val builtin = selectedBuiltin
        // Fragment 作为手动 DI 组装入口，沿用原选择串和书级/全局语义。
        val database = appDb
        val repository = TtsPickerRepository(
            bookDao = database.bookDao,
            chapterDao = database.bookChapterDao,
            httpTtsDao = database.httpTTSDao,
            database = database,
            fallbackBook = targetBook,
        )
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                repository.saveLegacySelection(targetBook?.bookUrl, selection, builtin, global)
                val affectsCurrent = targetBook?.bookUrl == ReadBook.book?.bookUrl ||
                    (global && ReadBook.book?.getTtsEngine() == null)
                if (affectsCurrent) {
                    withContext(Dispatchers.IO) { ReadAloud.upReadAloudClass() }
                }
                notifyTtsEngineSummary()
                parentFragmentManager.setFragmentResult(TtsEnginePickerDialog.RESULT_KEY, Bundle())
                activity?.toastOnUi(getString(R.string.tts_picker_saved))
                dismissAllowingStateLoss()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("朗读引擎选择保存失败", error)
                activity?.toastOnUi(getString(R.string.tts_picker_error,
                    error.localizedMessage ?: error.javaClass.simpleName))
            } finally {
                savingSelection = false
                isCancelable = true
                view?.let {
                    binding.tvFooterLeft.isEnabled = currentBook != null
                    binding.tvOk.isEnabled = true
                }
            }
        }
    }

    private fun initMenu() = binding.run {
        toolBar.inflateMenu(R.menu.speak_engine)
        toolBar.menu.applyTint(requireContext())
        toolBar.setOnMenuItemClickListener(this@SpeakEngineDialog)
    }

    private fun initData() {
        lifecycleScope.launch {
            appDb.httpTTSDao.flowAll().catch {
                AppLog.put("朗读引擎界面获取数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).conflate().collect {
                adapter.setItems(it)
            }
        }
    }

    override fun onMenuItemClick(item: MenuItem?): Boolean {
        when (item?.itemId) {
            R.id.menu_clear -> clearCache()
            R.id.menu_add -> showDialogFragment<HttpTtsEditDialog>()
            R.id.menu_default -> viewModel.importDefault()
            R.id.menu_import_local -> importDocResult.launch {
                mode = HandleFileContract.FILE
                allowExtensions = arrayOf("txt", "json")
            }

            R.id.menu_import_onLine -> importAlert()
            R.id.menu_content_query -> showDialogFragment(SpeakEngineContentSearchDialog())
            R.id.menu_export_all -> exportDirResult.launch {
                mode = HandleFileContract.EXPORT
                fileData = HandleFileContract.FileData(
                    "httpTts.json",
                    GSON.toJson(adapter.getItems()).toByteArray(),
                    "application/json"
                )
            }
            R.id.menu_export -> {
                if (currentSelect == -1) {
                    toastOnUi(R.string.is_system_tts_no_export)
                    return true
                }
                val tts = adapter.getItem(currentSelect) ?: return true
                exportDirResult.launch {
                    mode = HandleFileContract.EXPORT
                    fileData = HandleFileContract.FileData(
                        "httpTts_${tts.name}.json",
                        GSON.toJson(tts).toByteArray(),
                        "application/json"
                    )
                }
            }
        }
        return true
    }

    fun clearCache() {
        execute {
            ReadAloud.upReadAloudClass()
            val ttsFolderPath = "${requireContext().cacheDir.absolutePath}${File.separator}httpTTS${File.separator}"
            FileUtils.listDirsAndFiles(ttsFolderPath)?.forEach {
                FileUtils.delete(it.absolutePath)
            }
            toastOnUi(R.string.clear_cache_success)
        }
    }

    private fun importAlert() {
        val aCache = ACache.get(cacheDir = false)
        val cacheUrls: MutableList<String> = aCache
            .getAsString(ttsUrlKey)
            ?.splitNotBlank(",")
            ?.toMutableList() ?: mutableListOf()
        alert(R.string.import_on_line) {
            val alertBinding = ImportUrlDialogHelper.createBinding(
                layoutInflater = layoutInflater,
                context = requireContext(),
                lifecycleOwner = viewLifecycleOwner,
                cacheUrls = cacheUrls,
                onUrlsChanged = {
                    aCache.put(ttsUrlKey, it.joinToString(","))
                },
                openBrowser = { url ->
                    startActivity<WebViewActivity> {
                        putExtra("url", url)
                    }
                }
            )
            customView { alertBinding.root }
            okButton {
                alertBinding.editView.text?.toString()?.trim()?.let { url ->
                    if (url.isAbsUrl() && !cacheUrls.contains(url)) {
                        cacheUrls.add(0, url)
                        aCache.put(ttsUrlKey, cacheUrls.joinToString(","))
                    }
                    showDialogFragment(ImportHttpTtsDialog(url))
                }
            }
        }
    }

    private fun upTts(tts: String, builtin: Boolean = false) {
        selectedBuiltin = builtin
        ttsEngine = tts
        sysTtsViews.forEach {
            val isChecked = if (it.tag == TtsEngineStore.MICROSOFT_TRANSLATOR_ID) selectedBuiltin else {
                !selectedBuiltin && GSON.fromJsonObject<SelectItem<String>>(ttsEngine)
                    .getOrNull()?.value == it.tag
            }
            if (isChecked) {
                currentSelect = -1
            }
            it.isChecked = isChecked
        }
        adapter.notifyItemRangeChanged(adapter.getHeaderCount(), adapter.itemCount)
    }

    inner class Adapter(context: Context) :
        RecyclerAdapter<HttpTTS, ItemHttpTtsBinding>(context) {

        override fun getViewBinding(parent: ViewGroup): ItemHttpTtsBinding {
            return ItemHttpTtsBinding.inflate(inflater, parent, false)
        }

        override fun convert(
            holder: ItemViewHolder,
            binding: ItemHttpTtsBinding,
            item: HttpTTS,
            payloads: MutableList<Any>
        ) {
            binding.apply {
                cbName.text = item.name
                val isChecked = !selectedBuiltin && item.id.toString() == ttsEngine
                if (isChecked) {
                    currentSelect = holder.layoutPosition - getHeaderCount()
                }
                cbName.isChecked = isChecked
            }
        }

        override fun registerListener(holder: ItemViewHolder, binding: ItemHttpTtsBinding) {
            binding.run {
                cbName.setOnClickListener {
                    getItemByLayoutPosition(holder.layoutPosition)?.let { httpTTS ->
                        val id = httpTTS.id.toString()
                        upTts(id)
                        if (!httpTTS.loginUrl.isNullOrBlank()
                            && httpTTS.getLoginInfo().isNullOrBlank()
                        ) {
                            startActivity<SourceLoginActivity> {
                                putExtra("type", "httpTts")
                                putExtra("key", id)
                            }
                        }
                    }
                }
                cbName.setOnLongClickListener {
                    getItemByLayoutPosition(holder.layoutPosition)?.let { httpTTS ->
                        if (!httpTTS.loginUrl.isNullOrBlank()) {
                            val id = httpTTS.id.toString()
                            startActivity<SourceLoginActivity> {
                                putExtra("type", "httpTts")
                                putExtra("key", id)
                            }
                            return@setOnLongClickListener true
                        }
                    }
                    false
                }
                ivEdit.setOnClickListener {
                    val id = getItemByLayoutPosition(holder.layoutPosition)!!.id
                    showDialogFragment(HttpTtsEditDialog(id))
                }
                ivMenuDelete.setOnClickListener {
                    getItemByLayoutPosition(holder.layoutPosition)?.let { httpTTS ->
                        alert(R.string.draw) {
                            setMessage(getString(R.string.sure_del) + "\n" + httpTTS.name)
                            noButton()
                            yesButton {
                                SourceRecycleBinHelp.recycleHttpTtsRules(listOf(httpTTS))
                                appDb.httpTTSDao.delete(httpTTS)
                            }
                        }
                    }
                }
            }
        }

    }

    interface CallBack {
        fun upSpeakEngineSummary()
    }

}