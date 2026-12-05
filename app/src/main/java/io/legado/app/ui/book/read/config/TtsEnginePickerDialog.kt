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
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** 可搜索引擎选择抽屉；保留 SpeakEngineDialog.CallBack 给已有播放器宿主。 */
class TtsEnginePickerDialog() : BaseComposeDialogFragment() {
    constructor(book: Book) : this() {
        arguments = Bundle().apply { putParcelable("book", book) }
    }

    override val rendersInOwnWindow = true
    private val viewModel by viewModels<TtsEnginePickerViewModel> {
        val database = appDb
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<Book>("book") ?: ReadBook.book
        TtsEnginePickerViewModelFactory(TtsPickerRepository(
            bookDao = database.bookDao,
            chapterDao = database.bookChapterDao,
            httpTtsDao = database.httpTTSDao,
            database = database,
            fallbackBook = argumentBook,
        ))
    }
    private var targetBook: Book? = null

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<Book>("book")
        targetBook = if (argumentBook == null) ReadBook.book else {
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
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    @Composable
    override fun DialogContent() {
        val pickerState by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(pickerState.saving) { isCancelable = !pickerState.saving }
        TtsEnginePickerScreen(pickerState, targetBook?.let { TtsPickerBook(it.bookUrl, it.name) }, TtsEnginePickerActions(
            onSave = viewModel::save,
            onManage = {
                val manager = targetBook?.let { SpeakEngineDialog(it) } ?: SpeakEngineDialog()
                manager.show(parentFragmentManager, SpeakEngineDialog::class.simpleName)
                dismissAllowingStateLoss()
            },
            onLogin = { id -> startActivity<SourceLoginActivity> {
                putExtra("type", "httpTts"); putExtra("key", id.toString())
            } },
            onRetry = { viewModel.load(targetBook?.bookUrl) },
            onClose = { dismiss() },
        ))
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
