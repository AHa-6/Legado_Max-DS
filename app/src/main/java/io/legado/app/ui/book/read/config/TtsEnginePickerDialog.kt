package io.legado.app.ui.book.read.config

// 手动 DI：遵循 repository-rules.md 的迁移期规则，在 Fragment 创建 Factory，
// Repository 构造注入 DAO，不逐类引入 Hilt 或编造 issue/回填日期。

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.TtsPickerRepository
import io.legado.app.domain.model.TtsPickerBook
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.sendToClip
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.dialogs.alert
import androidx.compose.runtime.setValue
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** 可搜索引擎选择抽屉；保留 SpeakEngineDialog.CallBack 给已有播放器宿主。 */
open class TtsEnginePickerDialog() : BaseComposeDialogFragment() {
    constructor(book: Book) : this() {
        arguments = Bundle().apply { putParcelable("book", book) }
    }

    override val rendersInOwnWindow = true
    private val viewModel by viewModels<TtsEnginePickerViewModel> {
        val database = appDb
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<Book>("book")
        TtsEnginePickerViewModelFactory(TtsPickerRepository(
            bookDao = database.bookDao,
            chapterDao = database.bookChapterDao,
            httpTtsDao = database.httpTTSDao,
            database = database,
            fallbackBook = argumentBook,
        ))
    }
    private var targetBook: Book? = null
    private val management by lazy {
        val database = appDb
        TtsPickerRepository(database.bookDao, database.bookChapterDao,
            database.httpTTSDao, database, targetBook)
    }
    private val importDocument = registerForActivityResult(io.legado.app.ui.file.HandleFileContract()) { result ->
        result.uri?.let { uri -> importEngines(uri.toString()) }
    }
    private val exportDocument = registerForActivityResult(io.legado.app.ui.file.HandleFileContract()) { result ->
        io.legado.app.help.ExportResultHandler.handleExportResult(
            requireActivity() as androidx.appcompat.app.AppCompatActivity, result,
            { text -> requireContext().sendToClip(text) }, io.legado.app.utils.StringUtils.TTS_RULE)
    }
    private var editor by androidx.compose.runtime.mutableStateOf<TtsScriptEditorState?>(null)
    private var managerError by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var managerBusy by androidx.compose.runtime.mutableStateOf(false)


    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<Book>("book")
        targetBook = if (argumentBook == null) null else {
            ReadBook.book?.takeIf { it.bookUrl == argumentBook.bookUrl } ?: argumentBook
        }
        viewModel.load(targetBook?.bookUrl)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.saved.collect { saved ->
                    val affectsCurrent = saved.bookUrl == ReadBook.book?.bookUrl ||
                        (saved.global && ReadBook.book?.getTtsEngine() == null)
                    // getReadAloudClass 内有同步 DAO，只在 IO 解析；界面操作及回调在 Main。
                    if (affectsCurrent) {
                        withContext(Dispatchers.IO) { ReadAloud.upReadAloudClass() }
                    }
                    notifyTtsEngineSummary()
                    parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
                        putString("bookUrl", saved.bookUrl)
                    })
                    activity?.toastOnUi(getString(R.string.tts_picker_saved))
                    dismissAllowingStateLoss()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    @Composable
    override fun DialogContent() {
        val pickerState by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(pickerState.saving, managerBusy) { isCancelable = !pickerState.saving && !managerBusy }
        val editing = editor
        if (editing != null) {
            TtsScriptEditorPanel(editing, managerBusy, managerError,
                onChange = { editor = it }, onBack = { editor = null; managerError = null },
                onSave = { saveScript(editing) })
        } else {
            androidx.compose.foundation.layout.Column {
                managerError?.let { androidx.compose.material3.Text(it,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
                if (managerBusy) androidx.compose.material3.LinearProgressIndicator()
                TtsEnginePickerScreen(pickerState,
                    targetBook?.let { TtsPickerBook(it.bookUrl, it.name) }, TtsEnginePickerActions(
                    onSave = viewModel::save,
                    onManage = ::showManagement,
                    onLogin = { id -> startActivity<SourceLoginActivity> {
                        putExtra("type", "httpTts"); putExtra("key", id.toString())
                    } },
                    onRetry = { viewModel.load(targetBook?.bookUrl) },
                    onClose = { dismiss() },
                    onVoices = viewModel::loadVoices,
                ))
            }
        }
    }

    private fun showManagement(entry: io.legado.app.domain.model.TtsPickerEngine?) {
        if (managerBusy || viewModel.state.value.saving) return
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
        if (managerBusy) return
        managerBusy = true
        managerError = null
        viewLifecycleOwner.lifecycleScope.launch {
            try { block() }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (error: Exception) {
                io.legado.app.constant.AppLog.put("AppTag.TtsEngineManager", error)
                managerError = error.localizedMessage ?: error.javaClass.simpleName
            } finally { managerBusy = false }
        }
    }


    companion object {
        const val RESULT_KEY = "tts_engine_picker_saved"
    }
}
/** 多层听书弹窗逐级寻找原回调，兼容播放器位于父 Fragment 的情况。 */
internal fun Fragment.notifyTtsEngineSummary() {
    val callback = generateSequence(parentFragment) { it.parentFragment }
        .filterIsInstance<SpeakEngineDialog.CallBack>().firstOrNull()
        ?: activity as? SpeakEngineDialog.CallBack
    callback?.upSpeakEngineSummary()
}
