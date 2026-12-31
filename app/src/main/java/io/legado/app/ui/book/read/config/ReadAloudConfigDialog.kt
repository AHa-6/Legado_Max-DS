package io.legado.app.ui.book.read.config

import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.ReadAloudPlayerRepository
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.help.IntentHelp
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.observeEvent
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 单窗口分组设置；沿用旧首选项键值及服务刷新行为。 */
class ReadAloudConfigDialog : BaseComposeDialogFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    override val rendersInOwnWindow = true
    private var configState by mutableStateOf(ReadAloudConfigState())
    private var targetBook: Book? = null
    private var summaryJob: Job? = null
    // 手动组装边界与播放器一致，Composable 不接触数据库。
    private val gateway: ReadAloudSettingsGateway by lazy {
        ReadAloudPlayerRepository(requireContext().applicationContext,
            appDb.bookDao, appDb.bookChapterDao, appDb.httpTTSDao)
    }
    private val actions = ReadAloudConfigActions(
        onToggle = { key, value -> requireContext().putPrefBoolean(key, value) },
        onPreloadCount = { value ->
            requireContext().putPrefInt(PreferKey.ttsCachePreloadChapterCount, value.coerceIn(1, 20))
        },
        onEntry = ::openEntry,
        onClose = { dismiss() },
    )

    @Composable
    override fun DialogContent() {
        ReadAloudConfigScreen(state = configState, actions = actions)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        childFragmentManager.setFragmentResultListener(TtsEnginePickerDialog.RESULT_KEY, viewLifecycleOwner) { _, _ ->
            refreshEngineSummary()
        }
        refreshPreferences()
        refreshEngineSummary()
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    override fun onResume() {
        super.onResume()
        requireContext().defaultSharedPreferences.registerOnSharedPreferenceChangeListener(this)
        refreshPreferences()
        refreshEngineSummary()
    }

    override fun onPause() {
        requireContext().defaultSharedPreferences.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    private fun refreshPreferences() {
        val context = requireContext()
        configState = configState.copy(
            booleans = ReadAloudConfigDefaults.mapValues { (key, default) -> context.getPrefBoolean(key, default) },
            preloadCount = context.getPrefInt(PreferKey.ttsCachePreloadChapterCount, 3).coerceIn(1, 20),
        )
    }

    private fun refreshEngineSummary() {
        if (view == null) return
        summaryJob?.cancel()
        targetBook = null
        configState = configState.copy(engineLoading = true, engineLabel = getString(R.string.read_aloud_player_preparing))
        val requestedUrl = readAloudSettingsBookUrl()
        summaryJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val book = currentReadAloudSettingsBook(gateway)
                val label = gateway.loadEngineLabel(book?.bookUrl, book?.toReadAloudHint())
                if (requestedUrl != readAloudSettingsBookUrl()) {
                    refreshEngineSummary()
                    return@launch
                }
                targetBook = book
                configState = configState.copy(engineLabel = label, engineLoading = false,
                    bookName = book?.name.orEmpty(), hasBook = book != null)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudConfig: load engine summary failed", error)
                configState = configState.copy(engineLoading = false,
                    engineLabel = getString(R.string.read_aloud_player_load_failed), hasBook = false)
            }
        }
    }

    private fun openEntry(key: String) {
        if (key == "sysTtsConfig") {
            IntentHelp.openTTSSetting()
            return
        }
        if (configState.engineLoading || childFragmentManager.isStateSaved) return
        if (targetBook?.bookUrl != readAloudSettingsBookUrl()) {
            refreshEngineSummary()
            return
        }
        when (key) {
            PreferKey.ttsEngine -> {
                val book = targetBook
                val picker = if (book == null) TtsEnginePickerDialog() else TtsEnginePickerDialog(book)
                picker.show(childFragmentManager, "ttsEnginePickerDialog")
            }
            "ttsCastConfig" -> targetBook?.let { book ->
                TtsEnginePickerDialog.show(childFragmentManager, book, ReadAloudDrawerPage.CAST,
                    BaseReadAloudService.activeChapterIndex.takeIf { BaseReadAloudService.isActiveBook(book.bookUrl) }
                        ?: book.durChapterIndex)
            }
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        refreshPreferences()
        when (key) {
            PreferKey.readAloudByPage, PreferKey.streamReadAloudAudio, PreferKey.readAloudFloatingUi -> {
                if (BaseReadAloudService.isRun) postEvent(EventBus.MEDIA_BUTTON, false)
            }
            PreferKey.ttsEngine -> refreshEngineSummary()
        }
    }

    override fun observeLiveBus() {
        observeEvent<Int>(EventBus.ALOUD_STATE) {
            if (targetBook?.bookUrl != readAloudSettingsBookUrl()) refreshEngineSummary()
        }
    }

    override fun onDestroyView() {
        summaryJob?.cancel()
        summaryJob = null
        super.onDestroyView()
    }
}
