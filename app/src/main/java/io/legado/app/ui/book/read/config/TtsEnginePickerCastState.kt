package io.legado.app.ui.book.read.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.domain.model.TtsPickerAnalysisResult
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerLocalAnalysisResult
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.domain.model.TtsPickerVoiceUndo
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class TtsEnginePickerCastFeedback {
    NONE, SAVED, ANALYZED, NOTHING, UNAVAILABLE, FAILED, ENGINE_CHANGED, VOICE_UNDONE,
    PERMISSION_SAVED, PERMISSION_FAILED,
}

internal sealed interface TtsCastAiDialog {
    data class Confirm(val bookUrl: String, val mode: TtsCastAiMode, val shown: TtsCastAiPermission) : TtsCastAiDialog
}

internal enum class TtsEnginePickerLocalCastFeedback { NONE, ANALYZED, UNAVAILABLE, FAILED }
internal data class TtsSpeakerEditorState(val oldName: String? = null, val name: String = "", val aliases: String = "")
internal data class TtsEnginePickerCastApplied(val bookUrl: String, val enabled: Boolean)
internal data class TtsEnginePickerSingleVoiceApplied(
    val bookUrl: String,
    val engineKey: String,
    val voiceId: String,
    val voiceUndo: TtsPickerVoiceUndo? = null,
)
internal data class TtsEnginePickerVoiceTarget(val kind: TtsPickerSpeakerKind? = null, val speaker: String? = null)
internal data class TtsEnginePickerCastState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val analyzing: Boolean = false,
    val localAnalyzing: Boolean = false,
    val localFeedback: TtsEnginePickerLocalCastFeedback = TtsEnginePickerLocalCastFeedback.NONE,
    val localResult: TtsPickerLocalAnalysisResult? = null,
    val localError: String? = null,
    val cast: TtsPickerCast = TtsPickerCast(),
    val kind: TtsPickerEngineKind = TtsPickerEngineKind.SYSTEM,
    val voices: List<TtsPickerVoice> = emptyList(),
    val modelConfigured: Boolean = false,
    val modelName: String = "",
    val aiPermission: TtsCastAiPermission = TtsCastAiPermission(),
    val feedback: TtsEnginePickerCastFeedback = TtsEnginePickerCastFeedback.NONE,
    val result: TtsPickerAnalysisResult? = null,
    val error: String? = null,
    val voiceTarget: TtsEnginePickerVoiceTarget? = null,
    val expandedSpeaker: String? = null,
    val aiConfirmation: TtsCastAiDialog? = null,
    val clearConfirmation: Boolean = false,
    val speakerEditor: TtsSpeakerEditorState? = null,
    val engineKey: String = "",
    val bookUrl: String = "",
    val singleVoiceId: String = "",
    val effectiveSingleVoiceId: String = "",
    val singleVoiceSupported: Boolean = false,
    val voiceUndo: TtsPickerVoiceUndo? = null,
    /** 冷读成功代次；同一选择键更新脚本时也重建试听引擎。 */
    val catalogGeneration: Long = 0L,
)

private data class TtsEnginePickerCastRequest(val bookUrl: String, val chapterIndex: Int, val generation: Long)
private data class TtsEnginePickerCastRead(val request: TtsEnginePickerCastRequest?, val state: TtsEnginePickerCastState)
private data class TtsEnginePickerCastEdits(
    val busy: Boolean = false,
    val analyzing: Boolean = false,
    val localAnalyzing: Boolean = false,
    val localFeedback: TtsEnginePickerLocalCastFeedback = TtsEnginePickerLocalCastFeedback.NONE,
    val localResult: TtsPickerLocalAnalysisResult? = null,
    val localError: String? = null,
    val cast: TtsPickerCast? = null,
    val aiPermission: TtsCastAiPermission? = null,
    val kind: TtsPickerEngineKind? = null,
    val feedback: TtsEnginePickerCastFeedback = TtsEnginePickerCastFeedback.NONE,
    val result: TtsPickerAnalysisResult? = null,
    val error: String? = null,
    val voiceTarget: TtsEnginePickerVoiceTarget? = null,
    val expandedSpeaker: String? = null,
    val aiConfirmation: TtsCastAiDialog? = null,
    val clearConfirmation: Boolean = false,
    val speakerEditor: TtsSpeakerEditorState? = null,
    val voiceUndo: TtsPickerVoiceUndo? = null,
)

/** 书、引擎和异步代次共同限定结果；撤销只消费数据层成功返回的原子凭据。 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TtsEnginePickerCastViewModel(private val gateway: TtsPickerCastGateway) : ViewModel() {
    private val requests = MutableStateFlow<TtsEnginePickerCastRequest?>(null)
    private val edits = MutableStateFlow(TtsEnginePickerCastEdits())
    private var generation = 0L
    private var engineGeneration = 0L
    private var observedEngineKey: String? = null
    private var latestRead: TtsEnginePickerCastRead? = null
    private var operationJob: Job? = null
    private var refreshAfterOperation = false
    private var catalogGeneration = 0L
    private var pendingChapterIndex: Int? = null

    private val engineEvents = Channel<Unit>(Channel.UNLIMITED)
    val engineChanges = engineEvents.receiveAsFlow()
    private val castEvents = Channel<TtsEnginePickerCastApplied>(Channel.UNLIMITED)
    val castChanges = castEvents.receiveAsFlow()
    private val singleVoiceEvents = Channel<TtsEnginePickerSingleVoiceApplied>(Channel.UNLIMITED)
    val singleVoiceChanges = singleVoiceEvents.receiveAsFlow()

    private val readState = requests.flatMapLatest { request ->
        if (request == null) return@flatMapLatest flowOf(TtsEnginePickerCastRead(null, TtsEnginePickerCastState()))
        gateway.observeCast(request.bookUrl)
            .map { snapshot ->
                acceptSnapshot(request, snapshot)
                TtsEnginePickerCastRead(request, TtsEnginePickerCastState(
                    loading = false, bookUrl = request.bookUrl,
                    cast = snapshot.cast.copy(voiceUndo = null),
                    kind = snapshot.kind, voices = snapshot.voices,
                    modelConfigured = snapshot.modelConfigured, modelName = snapshot.modelName,
                    aiPermission = snapshot.aiPermission,
                    engineKey = snapshot.engineKey, singleVoiceId = snapshot.singleVoiceId,
                    effectiveSingleVoiceId = snapshot.effectiveSingleVoiceId,
                    singleVoiceSupported = snapshot.singleVoiceSupported,
                    catalogGeneration = ++catalogGeneration,
                )).also { if (requests.value == request) latestRead = it }
            }
            .onStart { emit(TtsEnginePickerCastRead(request, loadingState(request))) }
            .catch { error ->
                if (error is CancellationException) throw error
                logFailure("observeCast", request, error)
                emit(TtsEnginePickerCastRead(request,
                    loadingState(request).copy(loading = false, error = error.displayMessage())))
            }
    }

    val state: StateFlow<TtsEnginePickerCastState> = combine(readState, edits, requests) { observed, edit, request ->
        val read = observed.state.takeIf { observed.request == request }
            ?: request?.let(::loadingState) ?: TtsEnginePickerCastState()
        read.copy(
            busy = edit.busy, analyzing = edit.analyzing, localAnalyzing = edit.localAnalyzing,
            localFeedback = edit.localFeedback, localResult = edit.localResult, localError = edit.localError,
            cast = edit.cast ?: read.cast,
            aiPermission = edit.aiPermission ?: read.aiPermission,
            kind = edit.kind ?: read.kind,
            engineKey = if (edit.kind == TtsPickerEngineKind.BUILTIN) "builtin" else read.engineKey,
            singleVoiceId = edit.cast?.singleVoiceId ?: read.singleVoiceId,
            // 非空覆盖本身就是有效 ID；清除后的默认值只能由新快照提供。
            effectiveSingleVoiceId = edit.cast?.singleVoiceId?.takeIf { it.isNotEmpty() }
                ?: read.effectiveSingleVoiceId,
            feedback = edit.feedback, result = edit.result, error = edit.error ?: read.error,
            voiceTarget = edit.voiceTarget, expandedSpeaker = edit.expandedSpeaker,
            aiConfirmation = edit.aiConfirmation,
            clearConfirmation = edit.clearConfirmation, speakerEditor = edit.speakerEditor,
            voiceUndo = edit.voiceUndo,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TtsEnginePickerCastState())

    /** 刷新只标记 loading，保留同书目录与实际路由，成功事件消费时仍能核对引擎。 */
    private fun loadingState(request: TtsEnginePickerCastRequest): TtsEnginePickerCastState =
        latestRead?.takeIf { it.request?.bookUrl == request.bookUrl }?.state?.copy(loading = true, error = null)
            ?: TtsEnginePickerCastState(bookUrl = request.bookUrl)

    private fun acceptSnapshot(request: TtsEnginePickerCastRequest, snapshot: TtsPickerCastSnapshot) {
        if (requests.value != request) return
        if (observedEngineKey != null && observedEngineKey != snapshot.engineKey) {
            ++engineGeneration
            operationJob?.cancel()
            refreshAfterOperation = false
            edits.value = TtsEnginePickerCastEdits()
            drainEvents()
        }
        observedEngineKey = snapshot.engineKey
        // 冷流重新订阅或外部保存后，以真实修订和引擎判定旧凭据是否仍有效。
        edits.update { old ->
            old.copy(
                aiConfirmation = null,
                aiPermission = if (old.busy) old.aiPermission else null,
                cast = if (old.busy || old.analyzing || old.localAnalyzing) old.cast else null,
                kind = if (old.busy || old.analyzing || old.localAnalyzing) old.kind else null,
                voiceUndo = old.voiceUndo?.takeIf {
                    it.bookUrl == request.bookUrl && it.expectedEngineKey == snapshot.engineKey &&
                        it.expectedRevision == snapshot.cast.revision
                },
            )
        }
    }
    fun bind(bookUrl: String, chapterIndex: Int) {
        val current = requests.value
        if (current?.bookUrl == bookUrl && current.chapterIndex == chapterIndex) {
            pendingChapterIndex = null
            return
        }
        val sameBook = current?.bookUrl == bookUrl
        // 已提交的是书级写入：同书推进只排队最新章，不能取消可能已落盘的保存。
        if (sameBook && edits.value.busy && !edits.value.analyzing && !edits.value.localAnalyzing) {
            pendingChapterIndex = chapterIndex.takeUnless { it == current?.chapterIndex }
            return
        }
        pendingChapterIndex = null
        // 分析属于章节；换章立即取消，代次校验拒绝不合作的迟到结果。
        if (!sameBook) drainEvents()
        operationJob?.cancel()
        refreshAfterOperation = false
        if (!sameBook) {
            observedEngineKey = null
            latestRead = null
        }
        ++engineGeneration
        edits.value = if (sameBook) edits.value.copy(busy = false, analyzing = false, localAnalyzing = false, aiConfirmation = null,
            localFeedback = TtsEnginePickerLocalCastFeedback.NONE, localResult = null, localError = null,
            feedback = TtsEnginePickerCastFeedback.NONE, result = null, error = null)
            else TtsEnginePickerCastEdits()
        requests.value = TtsEnginePickerCastRequest(bookUrl, chapterIndex, ++generation)
    }
    fun refresh(keepVoiceUndo: Boolean = false) {
        if (isBusy()) {
            refreshAfterOperation = true
            return
        }
        if (!keepVoiceUndo) dismissVoiceUndo()
        reload(keepResult = keepVoiceUndo)
    }
    private fun reload(keepResult: Boolean = false, keepError: Boolean = false) {
        val request = requests.value ?: return
        edits.update { it.copy(aiConfirmation = null, cast = if (keepResult) it.cast else null,
            kind = if (keepResult) it.kind else null, error = if (keepError) it.error else null) }
        requests.value = request.copy(generation = ++generation)
    }

    /** 扩大用途要先展示本书接收方；收紧无需二次确认，分析中也允许。 */
    fun setAiMode(bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission) {
        val request = requests.value ?: return
        val current = state.value
        if (bookUrl != request.bookUrl || bookUrl != current.bookUrl || bookUrl.isBlank() ||
            edits.value.busy || edits.value.localAnalyzing || shown != current.aiPermission
        ) return
        if (mode == TtsCastAiMode.OFF || (shown.mode == TtsCastAiMode.AUTO && mode == TtsCastAiMode.MANUAL)) {
            saveAiMode(request, mode, shown)
        } else if (!isBusy() && !current.loading && current.modelConfigured && shown.targetId.isNotBlank() &&
            latestRead?.request == request && mode != shown.mode
        ) {
            edits.update { it.copy(aiConfirmation = TtsCastAiDialog.Confirm(bookUrl, mode, shown)) }
        }
    }

    /** null 只关闭弹窗；过期确认不能应用到新书、新接收方或另一次操作。 */
    fun confirmAiMode(dialog: TtsCastAiDialog?) {
        val pending = edits.value.aiConfirmation
        if (dialog != null && dialog !== pending) return
        edits.update { it.copy(aiConfirmation = null) }
        val request = requests.value ?: return
        val current = state.value
        if (dialog !is TtsCastAiDialog.Confirm || isBusy() || current.loading || !current.modelConfigured ||
            request.bookUrl != dialog.bookUrl || current.bookUrl != dialog.bookUrl || latestRead?.request != request ||
            current.aiPermission != dialog.shown
        ) return
        saveAiMode(request, dialog.mode, dialog.shown)
    }

    private fun saveAiMode(request: TtsEnginePickerCastRequest, mode: TtsCastAiMode, shown: TtsCastAiPermission) {
        if (edits.value.analyzing) {
            // 先废弃旧回调再取消，避免旧 finally 解锁正在保存的选择。
            ++engineGeneration
            operationJob?.cancel()
        }
        val engineToken = engineGeneration
        edits.update { it.copy(busy = true, analyzing = false, result = null, aiConfirmation = null, error = null,
            feedback = TtsEnginePickerCastFeedback.NONE) }
        operationJob = viewModelScope.launch {
            try {
                val saved = gateway.setCastAiMode(request.bookUrl, mode, shown)
                coroutineContext.ensureActive()
                if (!isCurrent(request, engineToken)) return@launch
                edits.update { it.copy(aiPermission = saved, feedback = TtsEnginePickerCastFeedback.PERMISSION_SAVED) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (isCurrent(request, engineToken)) {
                    logFailure("setCastAiMode", request, error)
                    edits.update { it.copy(feedback = TtsEnginePickerCastFeedback.PERMISSION_FAILED) }
                    refreshAfterOperation = true
                }
            } finally {
                finish(request, engineToken)
            }
        }
    }

    fun setEnabled(enabled: Boolean) = change(TtsPickerCastChange.Enabled(enabled))
    fun setKind(name: String, kind: TtsPickerSpeakerKind) = change(TtsPickerCastChange.SpeakerKind(name, kind))
    fun remove(name: String) = change(TtsPickerCastChange.RemoveSpeaker(name))
    fun assignVoices() = change(TtsPickerCastChange.AssignVoices)
    fun editSpeaker(name: String?) {
        if (isBusy()) return
        val speaker = name?.let { state.value.cast.speaker(it) }
        edits.update { it.copy(speakerEditor = TtsSpeakerEditorState(name,
            speaker?.name.orEmpty(), speaker?.aliases?.joinToString("、").orEmpty())) }
    }
    fun updateSpeakerEditor(editor: TtsSpeakerEditorState?) {
        if (!isBusy()) edits.update { it.copy(speakerEditor = editor) }
    }
    fun saveSpeaker() {
        val editor = edits.value.speakerEditor ?: return
        if (editor.name.isBlank()) return
        change(TtsPickerCastChange.EditSpeaker(editor.oldName, editor.name.trim(),
            editor.aliases.split(",", "，", "、").map { it.trim() }.filter { it.isNotBlank() }))
    }
    fun selectVoice(target: TtsEnginePickerVoiceTarget?) {
        if (!isBusy()) edits.update { it.copy(voiceTarget = target, error = null) }
    }
    fun saveVoice(voiceId: String) {
        if (isBusy()) return
        val target = edits.value.voiceTarget ?: return
        val command = target.speaker?.let { TtsPickerCastChange.SpeakerVoice(it, voiceId) }
            ?: target.kind?.let { TtsPickerCastChange.FallbackVoice(it, voiceId) }
            ?: return
        change(command)
    }

    /** 空 ID 清除本书当前实际引擎的覆盖；不会保存引擎或改动全局默认声音。 */
    fun saveSingleVoice(voiceId: String) {
        val current = state.value
        if (isBusy() || current.loading || !current.singleVoiceSupported || current.engineKey.isBlank()) return
        change(TtsPickerCastChange.SingleVoice(current.engineKey, voiceId))
    }

    /** 透传数据层凭据；成功或失败均消费，不生成反向凭据或回写旧配置。 */
    fun undoVoice() {
        if (isBusy()) return
        val receipt = edits.value.voiceUndo ?: return
        change(TtsPickerCastChange.UndoVoice(receipt))
    }
    fun dismissVoiceUndo() {
        edits.update { it.copy(voiceUndo = null) }
    }
    fun expand(name: String) {
        edits.update { it.copy(expandedSpeaker = name.takeUnless { _ -> it.expandedSpeaker == name }) }
    }
    fun confirmClear(visible: Boolean) {
        if (!visible || !isBusy()) edits.update { it.copy(clearConfirmation = visible) }
    }
    fun clear() {
        confirmClear(false)
        change(TtsPickerCastChange.Clear)
    }
    fun switchToBuiltin() {
        val request = requests.value ?: return
        if (isBusy()) return
        edits.update { it.copy(busy = true, error = null, voiceUndo = null) }
        val engineToken = engineGeneration
        operationJob = viewModelScope.launch {
            try {
                val updated = gateway.useBuiltin(request.bookUrl)
                coroutineContext.ensureActive()
                if (isCurrent(request, engineToken)) {
                    // 记录本次成功的实际路由，让随后的冷读不误判为外部切换并丢掉成功通知。
                    observedEngineKey = "builtin"
                    latestRead = null
                    drainEvents()
                    edits.update { it.copy(cast = updated.copy(voiceUndo = null), kind = TtsPickerEngineKind.BUILTIN,
                        feedback = TtsEnginePickerCastFeedback.ENGINE_CHANGED) }
                    engineEvents.send(Unit)
                    refreshAfterOperation = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (isCurrent(request, engineToken)) onFailure("useBuiltin", request, error)
            } finally {
                finish(request, engineToken)
            }
        }
    }
    private fun change(change: TtsPickerCastChange) {
        val request = requests.value ?: return
        if (isBusy()) return
        val engineToken = engineGeneration
        val engineKey = state.value.engineKey
        edits.update { it.copy(busy = true, error = null, voiceUndo = null) }
        operationJob = viewModelScope.launch {
            try {
                val updated = gateway.changeCast(request.bookUrl, change)
                coroutineContext.ensureActive()
                if (!isCurrent(request, engineToken)) return@launch
                val voiceWrite = change is TtsPickerCastChange.SpeakerVoice ||
                    change is TtsPickerCastChange.FallbackVoice || change is TtsPickerCastChange.SingleVoice
                edits.update {
                    it.copy(cast = updated.copy(voiceUndo = null),
                        feedback = if (change is TtsPickerCastChange.UndoVoice) TtsEnginePickerCastFeedback.VOICE_UNDONE
                            else TtsEnginePickerCastFeedback.SAVED,
                        voiceUndo = if (voiceWrite) updated.voiceUndo else null,
                        // 写入成功才返回人物页；失败仍保留目标与目录，允许原处重试。
                        voiceTarget = if (change is TtsPickerCastChange.SpeakerVoice ||
                            change is TtsPickerCastChange.FallbackVoice) null else it.voiceTarget,
                        speakerEditor = if (change is TtsPickerCastChange.EditSpeaker) null else it.speakerEditor)
                }
                if (change is TtsPickerCastChange.SingleVoice) {
                    singleVoiceEvents.send(TtsEnginePickerSingleVoiceApplied(request.bookUrl, engineKey, updated.singleVoiceId, updated.voiceUndo))
                }
                // 单人有效默认值由 Repository 新快照回填，成功凭据在相同修订下保留。
                refreshAfterOperation = refreshAfterOperation || change is TtsPickerCastChange.SingleVoice ||
                    change is TtsPickerCastChange.UndoVoice
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (isCurrent(request, engineToken)) {
                    onFailure("changeCast:${change.javaClass.simpleName}", request, error)
                    // 生产查询是单次冷读；失败时也重取目录，保留目标和错误供原处重试。
                    refreshAfterOperation = true
                }
            } finally {
                finish(request, engineToken)
            }
        }
    }
    /** 本地识别只补充书级名册；AI 结果、模型配置与多人开关各自保留。 */
    fun analyzeLocal() {
        val request = requests.value ?: return
        if (isBusy() || state.value.loading) return
        val engineToken = engineGeneration
        edits.update { it.copy(localAnalyzing = true, localResult = null, localError = null,
            localFeedback = TtsEnginePickerLocalCastFeedback.NONE, voiceUndo = null) }
        operationJob = viewModelScope.launch {
            try {
                val analysis = gateway.discoverLocalChapter(request.bookUrl, request.chapterIndex)
                coroutineContext.ensureActive()
                if (!isCurrent(request, engineToken)) return@launch
                edits.update { old ->
                    old.copy(cast = analysis?.cast?.copy(voiceUndo = null) ?: old.cast,
                        localResult = analysis?.result,
                        localFeedback = if (analysis == null) TtsEnginePickerLocalCastFeedback.UNAVAILABLE
                            else TtsEnginePickerLocalCastFeedback.ANALYZED)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (isCurrent(request, engineToken)) {
                    logFailure("discoverLocalChapter", request, error)
                    edits.update { it.copy(localFeedback = TtsEnginePickerLocalCastFeedback.FAILED,
                        localError = error.displayMessage()) }
                }
            } finally {
                finish(request, engineToken)
            }
        }
    }

    fun analyze(force: Boolean) {
        val request = requests.value ?: return
        val current = state.value
        val permission = current.aiPermission
        if (isBusy() || current.loading || current.bookUrl != request.bookUrl || latestRead?.request != request ||
            !current.modelConfigured || !permission.allows(automatic = false, enabled = current.cast.enabled)
        ) return
        val engineToken = engineGeneration
        edits.update { it.copy(analyzing = true, error = null, result = null, voiceUndo = null) }
        operationJob = viewModelScope.launch {
            try {
                val analysis = gateway.analyzeChapter(request.bookUrl, request.chapterIndex, force, permission)
                coroutineContext.ensureActive()
                if (!isCurrent(request, engineToken)) return@launch
                if (analysis == null) refreshAfterOperation = true
                var updatedCast = analysis?.cast
                val result = analysis?.result
                val usableResult = result != null && !result.superseded && result.assignedLines > 0 &&
                    (result.resolvedLines > 0 || (result.complete && result.failedChunks == 0 && result.remainingLines == 0))
                val supportsVoices = state.value.kind == TtsPickerEngineKind.BUILTIN ||
                    state.value.kind == TtsPickerEngineKind.SCRIPT
                var modeChanged = false
                if (analysis != null && usableResult && supportsVoices && state.value.voices.isNotEmpty() &&
                    analysis.cast.speakers.isNotEmpty()) {
                    val assigned = gateway.changeCast(request.bookUrl, TtsPickerCastChange.AssignVoices, permission)
                    coroutineContext.ensureActive()
                    if (!isCurrent(request, engineToken)) return@launch
                    updatedCast = assigned
                    if (!assigned.enabled) {
                        val enabled = gateway.changeCast(request.bookUrl, TtsPickerCastChange.Enabled(true), permission)
                        coroutineContext.ensureActive()
                        updatedCast = enabled
                        modeChanged = enabled.enabled != assigned.enabled
                    }
                }
                if (isCurrent(request, engineToken)) {
                    edits.update { old ->
                        old.copy(cast = updatedCast?.copy(voiceUndo = null) ?: old.cast, result = result,
                            feedback = when {
                                analysis == null -> TtsEnginePickerCastFeedback.UNAVAILABLE
                                result == null -> TtsEnginePickerCastFeedback.NOTHING
                                result.superseded -> TtsEnginePickerCastFeedback.ANALYZED
                                result.assignedLines == 0 && result.unknownLines == 0 && result.failedChunks > 0 ->
                                    TtsEnginePickerCastFeedback.FAILED
                                result.complete && result.assignedLines == 0 && result.unknownLines == 0 ->
                                    TtsEnginePickerCastFeedback.NOTHING
                                else -> TtsEnginePickerCastFeedback.ANALYZED
                            })
                    }
                    if (modeChanged) {
                        // 仅模式真正改变时重启；补归属由播放器在自然边界接入。
                        updatedCast?.let { updated ->
                            castEvents.send(TtsEnginePickerCastApplied(request.bookUrl, updated.enabled))
                        }
                    }
                }
            } catch (error: CancellationException) {
                // 外部收紧授权会取消分析子作用域，活跃页面需重新读取本书选择。
                if (isCurrent(request, engineToken)) refreshAfterOperation = true
                throw error
            } catch (error: Exception) {
                if (isCurrent(request, engineToken)) onFailure("analyzeChapter", request, error)
            } finally {
                finish(request, engineToken)
            }
        }
    }
    private fun isBusy(): Boolean = edits.value.busy || edits.value.analyzing || edits.value.localAnalyzing
    private fun isCurrent(request: TtsEnginePickerCastRequest, engineToken: Long): Boolean =
        requests.value == request && engineGeneration == engineToken
    private fun finish(request: TtsEnginePickerCastRequest, engineToken: Long) {
        if (isCurrent(request, engineToken)) {
            edits.update { it.copy(busy = false, analyzing = false, localAnalyzing = false) }
            val chapterIndex = pendingChapterIndex
            pendingChapterIndex = null
            val refresh = refreshAfterOperation
            refreshAfterOperation = false
            if (chapterIndex != null) {
                // 保留书级保存反馈和原始凭据，只丢弃旧章的分析结果。
                edits.update { it.copy(result = null, localResult = null, localError = null,
                    localFeedback = TtsEnginePickerLocalCastFeedback.NONE) }
                requests.value = request.copy(chapterIndex = chapterIndex, generation = ++generation)
            } else if (refresh) {
                reload(keepResult = true, keepError = edits.value.error != null)
            }
        }
    }
    private fun drainEvents() {
        while (engineEvents.tryReceive().isSuccess) { /* 丢弃旧书/旧引擎通知。 */ }
        while (castEvents.tryReceive().isSuccess) { /* 丢弃旧书/旧引擎通知。 */ }
        while (singleVoiceEvents.tryReceive().isSuccess) { /* 丢弃旧书/旧引擎通知。 */ }
    }
    private fun onFailure(operation: String, request: TtsEnginePickerCastRequest, error: Exception) {
        logFailure(operation, request, error)
        if (requests.value == request) edits.update {
            it.copy(feedback = TtsEnginePickerCastFeedback.FAILED, error = error.displayMessage())
        }
    }
    private fun logFailure(operation: String, request: TtsEnginePickerCastRequest, error: Throwable) {
        logger.log(Level.WARNING, "operation=$operation chapterIndex=${request.chapterIndex} type=${error.javaClass.simpleName}")
    }
    private fun Throwable.displayMessage(): String = localizedMessage ?: javaClass.simpleName

    private companion object {
        val logger: Logger = Logger.getLogger("AppTag.TtsEnginePickerCastViewModel")
    }
}
