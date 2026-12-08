package io.legado.app.ui.book.read.config

// 手动 DI：遵循 repository-rules.md 的迁移期规则，在 Fragment 创建 Factory，
// Repository 构造注入 DAO，不逐类引入 Hilt 或编造 issue/回填日期。

import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.TtsPickerRepository
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialogPanel
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 分角色朗读配置。输入与音色选择始终留在 Fragment 自己的窗口。 */
class TtsCastConfigDialog() : BaseComposeDialogFragment() {
    constructor(book: Book, chapterIndex: Int) : this() {
        arguments = Bundle().apply {
            putParcelable("book", book)
            putInt("chapterIndex", chapterIndex)
        }
    }

    override val rendersInOwnWindow = true
    private val viewModel by viewModels<TtsEnginePickerCastViewModel> {
        val database = appDb
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<Book>("book") ?: ReadBook.book
        TtsEnginePickerCastViewModelFactory(TtsPickerRepository(
            bookDao = database.bookDao,
            chapterDao = database.bookChapterDao,
            httpTtsDao = database.httpTTSDao,
            database = database,
            fallbackBook = argumentBook,
        ))
    }
    private var book: Book? = null

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        val argumentBook = arguments?.getParcelable<Book>("book") ?: run { dismiss(); return }
        val currentBook = ReadBook.book?.takeIf { it.bookUrl == argumentBook.bookUrl } ?: argumentBook
        book = currentBook
        viewModel.bind(currentBook.bookUrl, arguments?.getInt("chapterIndex", 0) ?: 0)
        childFragmentManager.setFragmentResultListener(TtsEnginePickerDialog.RESULT_KEY, viewLifecycleOwner) { _, _ ->
            viewModel.refresh()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.engineChanges.collect {
                    if (ReadBook.book?.bookUrl == currentBook.bookUrl) {
                        withContext(Dispatchers.IO) { ReadAloud.upReadAloudClass() }
                    }
                    notifyTtsEngineSummary()
                    activity?.toastOnUi(getString(R.string.tts_picker_saved))
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.castChanges.collect { change ->
                    if (change.bookUrl == currentBook.bookUrl && BaseReadAloudService.isActiveBook(change.bookUrl)) {
                        ReadAloud.setTtsCastMode(requireContext(), change.bookUrl, change.enabled)
                    }
                    notifyTtsEngineSummary()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    @Composable
    override fun DialogContent() {
        val currentBook = book ?: return
        val castState by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(castState.busy, castState.analyzing) {
            isCancelable = !castState.busy && !castState.analyzing
        }
        AppAdaptiveDialogPanel(
            title = stringResource(R.string.tts_cast_title),
            description = currentBook.name,
            buttons = { TextButton(onClick = { dismiss() }, enabled = !castState.busy && !castState.analyzing) { Text(stringResource(R.string.close)) } },
        ) {
            // 固定可用内容区给 LazyColumn；音色目录再长也不产生无限高度嵌套滚动。
            Box(Modifier.fillMaxWidth().height((LocalConfiguration.current.screenHeightDp * 0.55f).dp)) {
                TtsCastConfigScreen(castState, TtsEnginePickerCastActions(
                    onEnabled = viewModel::setEnabled,
                    onBuiltin = viewModel::switchToBuiltin,
                    onPicker = { showDialogFragment(TtsEnginePickerDialog(currentBook)) },
                    onAiSettings = { startActivity<ConfigActivity> { putExtra("configTag", ConfigTag.AI_CONFIG) } },
                    onAnalyze = viewModel::analyze,
                    onAssign = viewModel::assignVoices,
                    onVoiceTarget = viewModel::selectVoice,
                    onSaveVoice = viewModel::saveVoice,
                    onExpand = viewModel::expand,
                    onKind = viewModel::setKind,
                    onRemove = viewModel::remove,
                    onClearConfirm = viewModel::confirmClear,
                    onClear = viewModel::clear,
                    onApply = { applyNow(currentBook, castState.cast.enabled, castState.kind) },
                    onRetry = viewModel::refresh,
                    onEditSpeaker = viewModel::editSpeaker,
                    onSpeakerEditor = viewModel::updateSpeakerEditor,
                    onSaveSpeaker = viewModel::saveSpeaker,
                ))
            }
        }
    }

    private fun applyNow(currentBook: Book, enabled: Boolean, kind: TtsPickerEngineKind) {
        val host = activity ?: return
        if (BaseReadAloudService.activeBookUrl != currentBook.bookUrl || !BaseReadAloudService.isRun) {
            host.toastOnUi(host.getString(R.string.tts_cast_apply_not_reading))
            return
        }
        if (kind == TtsPickerEngineKind.SYSTEM) {
            host.toastOnUi(host.getString(R.string.tts_picker_cast_system_hint))
            return
        }
        // 复用服务的模式重建指令：保留当前段落与暂停态，同模式也会刷新音色计划。
        ReadAloud.setTtsCastMode(host, currentBook.bookUrl, enabled)
        host.toastOnUi(host.getString(R.string.tts_picker_cast_apply_requested))
    }
}
