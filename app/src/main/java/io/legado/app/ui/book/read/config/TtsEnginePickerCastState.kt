package io.legado.app.ui.book.read.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsPickerAnalysisResult
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.domain.model.TtsPickerVoice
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

internal enum class TtsEnginePickerCastFeedback { NONE, SAVED, ANALYZED, NOTHING, UNAVAILABLE, FAILED, ENGINE_CHANGED }
internal data class TtsEnginePickerVoiceTarget(val kind: TtsPickerSpeakerKind? = null, val speaker: String? = null)
internal data class TtsEnginePickerCastState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val analyzing: Boolean = false,
    val cast: TtsPickerCast = TtsPickerCast(),
    val kind: TtsPickerEngineKind = TtsPickerEngineKind.SYSTEM,
    val voices: List<TtsPickerVoice> = emptyList(),
    val modelConfigured: Boolean = false,
    val modelName: String = "",
    val feedback: TtsEnginePickerCastFeedback = TtsEnginePickerCastFeedback.NONE,
    val result: TtsPickerAnalysisResult? = null,
    val error: String? = null,
    val voiceTarget: TtsEnginePickerVoiceTarget? = null,
    val expandedSpeaker: String? = null,
    val clearConfirmation: Boolean = false,
)

private data class TtsEnginePickerCastRequest(val bookUrl: String, val chapterIndex: Int, val generation: Long)
private data class TtsEnginePickerCastEdits(
    val busy: Boolean = false,
    val analyzing: Boolean = false,
    val cast: TtsPickerCast? = null,
    val kind: TtsPickerEngineKind? = null,
    val feedback: TtsEnginePickerCastFeedback = TtsEnginePickerCastFeedback.NONE,
    val result: TtsPickerAnalysisResult? = null,
    val error: String? = null,
    val voiceTarget: TtsEnginePickerVoiceTarget? = null,
    val expandedSpeaker: String? = null,
    val clearConfirmation: Boolean = false,
)

/** 角色页面的状态机；书和章节使用稳定 ID，Store/分析器只能经由 Gateway 调用。 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TtsEnginePickerCastViewModel(private val gateway: TtsPickerCastGateway) : ViewModel() {
    private val requests = MutableStateFlow<TtsEnginePickerCastRequest?>(null)
    private val edits = MutableStateFlow(TtsEnginePickerCastEdits())
    private var generation = 0L
    private var operationJob: Job? = null

    private val readState = requests.flatMapLatest { request ->
        if (request == null) return@flatMapLatest flowOf(TtsEnginePickerCastState())
        gateway.observeCast(request.bookUrl)
            .map { snapshot ->
                TtsEnginePickerCastState(
                    loading = false,
                    cast = snapshot.cast,
                    kind = snapshot.kind,
                    voices = snapshot.voices,
                    modelConfigured = snapshot.modelConfigured,
                    modelName = snapshot.modelName,
                )
            }
            .onStart { emit(TtsEnginePickerCastState()) }
            .catch { error ->
                if (error is CancellationException) throw error
                logFailure("observeCast", request, error)
                emit(TtsEnginePickerCastState(loading = false, error = error.displayMessage()))
            }
    }

    val state: StateFlow<TtsEnginePickerCastState> = combine(readState, edits) { read, edit ->
        read.copy(
            busy = edit.busy,
            analyzing = edit.analyzing,
            cast = edit.cast ?: read.cast,
            kind = edit.kind ?: read.kind,
            feedback = edit.feedback,
            result = edit.result,
            error = edit.error ?: read.error,
            voiceTarget = edit.voiceTarget,
            expandedSpeaker = edit.expandedSpeaker,
            clearConfirmation = edit.clearConfirmation,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TtsEnginePickerCastState())

    private val engineEvents = Channel<Unit>(Channel.UNLIMITED)
    val engineChanges = engineEvents.receiveAsFlow()

    fun bind(bookUrl: String, chapterIndex: Int) {
        val current = requests.value
        if (current?.bookUrl == bookUrl && current.chapterIndex == chapterIndex) return
        while (engineEvents.tryReceive().isSuccess) { /* 旧书的引擎刷新不能作用于新书。 */ }
        operationJob?.cancel()
        edits.value = TtsEnginePickerCastEdits()
        requests.value = TtsEnginePickerCastRequest(bookUrl, chapterIndex, ++generation)
    }

    fun refresh() {
        val request = requests.value ?: return
        if (isBusy()) return
        edits.update { it.copy(cast = null, kind = null, error = null) }
        requests.value = request.copy(generation = ++generation)
    }

    fun setEnabled(enabled: Boolean) = change(TtsPickerCastChange.Enabled(enabled))
    fun setKind(name: String, kind: TtsPickerSpeakerKind) = change(TtsPickerCastChange.SpeakerKind(name, kind))
    fun remove(name: String) = change(TtsPickerCastChange.RemoveSpeaker(name))
    fun assignVoices() = change(TtsPickerCastChange.AssignVoices)

    fun selectVoice(target: TtsEnginePickerVoiceTarget?) {
        if (target == null || !isBusy()) edits.update { it.copy(voiceTarget = target) }
    }

    fun saveVoice(voiceId: String) {
        if (isBusy()) return
        val target = edits.value.voiceTarget ?: return
        val command = target.speaker?.let { TtsPickerCastChange.SpeakerVoice(it, voiceId) }
            ?: target.kind?.let { TtsPickerCastChange.FallbackVoice(it, voiceId) }
            ?: return
        selectVoice(null)
        change(command)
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
        edits.update { it.copy(busy = true, error = null) }
        operationJob = viewModelScope.launch {
            try {
                val updated = gateway.useBuiltin(request.bookUrl)
                coroutineContext.ensureActive()
                if (requests.value == request) {
                    edits.update { it.copy(cast = updated, kind = TtsPickerEngineKind.BUILTIN,
                        feedback = TtsEnginePickerCastFeedback.ENGINE_CHANGED) }
                    engineEvents.send(Unit)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onFailure("useBuiltin", request, error)
            } finally {
                finish(request)
            }
        }
    }

    private fun change(change: TtsPickerCastChange) {
        val request = requests.value ?: return
        if (isBusy()) return
        edits.update { it.copy(busy = true, error = null) }
        operationJob = viewModelScope.launch {
            try {
                val updated = gateway.changeCast(request.bookUrl, change)
                coroutineContext.ensureActive()
                if (requests.value == request) edits.update {
                    it.copy(cast = updated, feedback = TtsEnginePickerCastFeedback.SAVED)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onFailure("changeCast:${change.javaClass.simpleName}", request, error)
            } finally {
                finish(request)
            }
        }
    }

    fun analyze(force: Boolean) {
        val request = requests.value ?: return
        if (isBusy() || !state.value.modelConfigured) return
        edits.update { it.copy(analyzing = true, error = null, result = null) }
        operationJob = viewModelScope.launch {
            try {
                val analysis = gateway.analyzeChapter(request.bookUrl, request.chapterIndex, force)
                coroutineContext.ensureActive()
                if (requests.value == request) edits.update { old ->
                    val result = analysis?.result
                    old.copy(cast = analysis?.cast ?: old.cast, result = result,
                        feedback = when {
                            analysis == null -> TtsEnginePickerCastFeedback.UNAVAILABLE
                            result == null -> TtsEnginePickerCastFeedback.NOTHING
                            result.failedChunks > 0 && !result.hasProgress -> TtsEnginePickerCastFeedback.FAILED
                            else -> TtsEnginePickerCastFeedback.ANALYZED
                        })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onFailure("analyzeChapter", request, error)
            } finally {
                finish(request)
            }
        }
    }

    private fun isBusy(): Boolean = edits.value.busy || edits.value.analyzing

    private fun finish(request: TtsEnginePickerCastRequest) {
        if (requests.value == request) edits.update { it.copy(busy = false, analyzing = false) }
    }

    private fun onFailure(operation: String, request: TtsEnginePickerCastRequest, error: Exception) {
        logFailure(operation, request, error)
        if (requests.value == request) edits.update {
            it.copy(feedback = TtsEnginePickerCastFeedback.FAILED, error = error.displayMessage())
        }
    }

    private fun logFailure(operation: String, request: TtsEnginePickerCastRequest, error: Throwable) {
        logger.log(Level.WARNING, "operation=$operation bookUrl=${request.bookUrl} chapterIndex=${request.chapterIndex}", error)
    }

    private fun Throwable.displayMessage(): String = localizedMessage ?: javaClass.simpleName

    private companion object {
        val logger: Logger = Logger.getLogger("AppTag.TtsEnginePickerCastViewModel")
    }
}
