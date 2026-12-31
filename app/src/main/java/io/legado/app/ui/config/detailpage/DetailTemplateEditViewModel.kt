package io.legado.app.ui.config.detailpage

import android.app.Application
import android.util.Log
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateDraft
import io.legado.app.help.config.DetailTemplateDraftStore
import io.legado.app.help.config.DetailTemplateEditConflict
import io.legado.app.help.config.DetailTemplateNameTaken
import io.legado.app.help.config.DetailTemplatePreview
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.help.config.normalized
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 原生和 HTML 编辑共用草稿、确认和保存状态，不持有 Activity 或书籍数据。 */
internal class DetailTemplateEditViewModel(application: Application) : BaseViewModel(application) {
    private val _uiState = MutableStateFlow(DetailTemplateEditState())
    val uiState = _uiState.asStateFlow()
    // 预览/关闭不可丢失；由可见 Activity 消费。
    private val _events = Channel<DetailTemplateEditEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()
    private lateinit var store: DetailTemplateDraftStore
    private val checkpointMutex = Mutex()
    private var checkpointJob: Coroutine<Unit>? = null
    @Volatile private var generation = 0L

    fun openHtml(editId: String?, sourceId: String?) = open(html = true) {
        DetailPageTemplateConfig.loadTemplates()
        val source = (editId ?: sourceId)?.let(DetailPageTemplateConfig::getTemplateById)
        if (editId != null) require(source != null && !source.builtin && source.type == DetailTemplateType.HTML)
        val body = source?.let { DetailPageTemplateConfig.loadTemplateHtml(it) }
        require(source == null || body != null)
        val initial = (source ?: DetailPageTemplate(type = DetailTemplateType.HTML)).copy(
            id = if (editId != null) requireNotNull(source).id else newId(),
            name = when {
                editId != null -> requireNotNull(source).name
                source != null -> getApplication<Application>().getString(R.string.detail_template_copy_name, source.name)
                else -> ""
            },
            builtin = false,
            type = DetailTemplateType.HTML,
            html = body ?: BLANK_HTML_SKELETON,
            assetPath = "",
        ).normalized()
        DetailTemplateDraft(UUID.randomUUID().toString(), initial, initial, source.takeIf { editId != null })
    }

    fun openNative(template: DetailPageTemplate?, creating: Boolean) = open(html = false) {
        DetailPageTemplateConfig.loadTemplates()
        val source = requireNotNull(DetailPageTemplateConfig.getTemplateById(
            template?.id ?: DetailPageTemplateConfig.BUILTIN_DEFAULT_ID))
        require(source.type != DetailTemplateType.HTML && (creating || !source.builtin))
        val initial = source.normalized().copy(
            id = if (creating) newId() else source.id,
            name = if (creating) "" else source.name,
            builtin = false,
        )
        DetailTemplateDraft(UUID.randomUUID().toString(), initial, initial, source.takeUnless { creating })
    }

    private fun open(html: Boolean, build: suspend () -> DetailTemplateDraft) {
        if (_uiState.value.loading || _uiState.value.draft != null) return
        store = DetailTemplateDraftStore(File(getApplication<Application>().filesDir,
            if (html) "detailPageDraft-html.json" else "detailPageDraft-native.json"))
        _uiState.value = DetailTemplateEditState(loading = true)
        executeLazy {
            val initial = build()
            val saved = runCatching {
                store.read()?.also { require((it.value.type == DetailTemplateType.HTML) == html) }
            }
            val recovery = saved.getOrNull()
            val changed = recovery?.expected?.let {
                DetailPageTemplateConfig.getTemplateById(it.id) != it
            } ?: false
            DetailTemplateEditState(
                draft = initial,
                recovery = recovery,
                recoveryUnreadable = saved.isFailure,
                recoveryChanged = changed,
                dialog = if (recovery != null || saved.isFailure) DetailTemplateDialog.RECOVERY else null,
            )
        }.onSuccess { _uiState.value = it }
            .onError { fail(R.string.detail_draft_load_failed, it); closeState() }.start()
    }

    fun updateDraft(transform: (DetailPageTemplate) -> DetailPageTemplate) {
        val state = _uiState.value
        if (state.busy || state.dialog != null) return
        val draft = state.draft ?: return
        val updated = draft.copy(value = transform(draft.value).normalized())
        if (updated == draft) return
        _uiState.value = state.copy(draft = updated)
        val serial = nextGeneration()
        checkpointJob = executeLazy {
            // 合并连续输入；预览、保存和主动退出会直接等待最新检查点。
            delay(400)
            checkpoint(updated, serial)
        }.onError { fail(R.string.detail_draft_write_failed, it) }.also { it.start() }
    }

    /** 离开前补写最后一次输入，避免仍在防抖等待的草稿被生命周期取消。 */
    fun flushDraft() {
        val state = _uiState.value
        if (state.busy || state.dialog == DetailTemplateDialog.RECOVERY) return
        val draft = state.draft?.takeIf { it.dirty } ?: return
        val serial = nextGeneration()
        checkpointJob = executeLazy { checkpoint(draft, serial) }
            .onError { fail(R.string.detail_draft_write_failed, it) }.also { it.start() }
    }

    private fun nextGeneration(): Long {
        generation++
        checkpointJob?.cancel()
        checkpointJob = null
        return generation
    }

    private suspend fun checkpoint(draft: DetailTemplateDraft, serial: Long) {
        withContext(NonCancellable) {
            checkpointMutex.withLock {
                if (generation != serial) return@withLock
                store.write(draft)
            }
        }
    }

    fun showHtmlAssist() {
        val state = _uiState.value
        if (state.loading || state.busy || state.dialog != null || state.htmlAssist != null ||
            state.draft?.value?.type != DetailTemplateType.HTML) return
        _uiState.value = state.copy(htmlAssist = DetailHtmlAssistCategory.FIELDS)
    }

    fun selectHtmlAssist(category: DetailHtmlAssistCategory) {
        val state = _uiState.value
        if (state.htmlAssist == null || state.busy) return
        _uiState.value = state.copy(htmlAssist = category)
    }

    fun dismissHtmlAssist() {
        val state = _uiState.value
        if (state.htmlAssist != null) _uiState.value = state.copy(htmlAssist = null)
    }

    fun requestClose() {
        val state = _uiState.value
        if (state.busy) return
        if (state.htmlAssist != null) {
            dismissHtmlAssist()
            return
        }
        when (state.dialog) {
            DetailTemplateDialog.RECOVERY -> choose(DetailTemplateChoice.CANCEL_RECOVERY)
            DetailTemplateDialog.EXIT, DetailTemplateDialog.CONFLICT -> choose(DetailTemplateChoice.CONTINUE)
            null -> if (state.draft?.dirty == true) {
                _uiState.value = state.copy(dialog = DetailTemplateDialog.EXIT)
            } else close(keep = false)
        }
    }

    fun choose(choice: DetailTemplateChoice) {
        val state = _uiState.value
        if (state.busy) return
        when (choice) {
            DetailTemplateChoice.RECOVER -> {
                val recovered = state.recovery ?: return
                _uiState.value = state.copy(draft = recovered, recovery = null, dialog = null)
            }
            DetailTemplateChoice.DISCARD_RECOVERY -> {
                _uiState.value = state.copy(busy = true)
                executeLazy {
                    checkpointMutex.withLock { store.clear(state.recovery?.token) }
                }.onSuccess {
                    _uiState.value = state.copy(recovery = null, recoveryUnreadable = false, dialog = null)
                }.onError { _uiState.value = state; fail(R.string.detail_draft_write_failed, it) }.start()
            }
            DetailTemplateChoice.CANCEL_RECOVERY -> closeState()
            DetailTemplateChoice.KEEP_EXIT -> close(keep = true)
            DetailTemplateChoice.DISCARD_EXIT -> close(keep = false)
            DetailTemplateChoice.CONTINUE -> _uiState.value = state.copy(dialog = null)
            DetailTemplateChoice.COPY -> {
                val draft = state.draft ?: return
                val initial = draft.value.copy(id = newId(), name = "")
                val value = initial.copy(name = getApplication<Application>().getString(
                    R.string.detail_template_copy_name, draft.value.name))
                _uiState.value = state.copy(
                    draft = DetailTemplateDraft(draft.token, initial, value, null), dialog = null,
                )
                val serial = nextGeneration()
                val copied = requireNotNull(_uiState.value.draft)
                checkpointJob = executeLazy { checkpoint(copied, serial) }
                    .onError { fail(R.string.detail_draft_write_failed, it) }.also { it.start() }
            }
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.busy || state.htmlAssist != null) return
        val draft = state.draft ?: return
        if (draft.value.name.isBlank()) { toast(R.string.input_is_empty); return }
        if (draft.value.type == DetailTemplateType.HTML && draft.value.html.isBlank()) {
            toast(R.string.detail_html_empty); return
        }
        nextGeneration()
        _uiState.value = state.copy(busy = true)
        executeLazy {
            // 写盘后即使 Activity 被取消也完成清理；固定 id 使回执丢失后的重试幂等。
            withContext(NonCancellable) {
                checkpointMutex.withLock {
                    store.write(draft)
                    DetailPageTemplateConfig.saveEdited(draft.value, draft.expected)
                    store.clear(draft.token)
                }
            }
        }.onSuccess {
            toast(R.string.success)
            closeState()
        }.onError {
            _uiState.value = state.copy(dialog = if (it is DetailTemplateEditConflict) DetailTemplateDialog.CONFLICT else null)
            when (it) {
                is DetailTemplateEditConflict -> Unit
                is DetailTemplateNameTaken -> toast(R.string.detail_template_name_taken)
                else -> fail(R.string.detail_draft_save_failed, it)
            }
        }.start()
    }

    fun preview() {
        val state = _uiState.value
        if (state.busy || state.htmlAssist != null) return
        val draft = state.draft ?: return
        if (draft.value.type == DetailTemplateType.HTML && draft.value.html.isBlank()) {
            toast(R.string.detail_html_empty); return
        }
        val serial = nextGeneration()
        _uiState.value = state.copy(busy = true)
        executeLazy { checkpoint(draft, serial) }.onSuccess {
            _uiState.value = state
            _events.trySend(DetailTemplateEditEvent.Preview(DetailTemplatePreview.put(draft.value)))
        }.onError { _uiState.value = state; fail(R.string.detail_draft_write_failed, it) }.start()
    }

    private fun close(keep: Boolean) {
        val state = _uiState.value
        val draft = state.draft ?: return closeState()
        val serial = nextGeneration()
        _uiState.value = state.copy(busy = true)
        executeLazy {
            withContext(NonCancellable) {
                checkpointMutex.withLock {
                    if (generation != serial) return@withLock
                    if (keep) store.write(draft) else store.clear(draft.token)
                }
            }
        }.onSuccess { closeState() }
            .onError { _uiState.value = state; fail(R.string.detail_draft_write_failed, it) }.start()
    }

    private fun closeState() {
        nextGeneration()
        _uiState.value = DetailTemplateEditState()
        _events.trySend(DetailTemplateEditEvent.Closed)
    }

    private fun toast(resId: Int) { _events.trySend(DetailTemplateEditEvent.Toast(resId)) }

    private fun fail(resId: Int, error: Throwable) {
        // 解析异常可能含用户 HTML，不能直接回传或记录原始异常内容。
        Log.e("AppTag.DetailTemplateEdit", "Detail template operation failed",
            IllegalStateException(error.javaClass.simpleName))
        toast(resId)
    }

    private fun newId() = "u${UUID.randomUUID()}"
}
