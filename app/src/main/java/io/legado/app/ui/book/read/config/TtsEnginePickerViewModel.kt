package io.legado.app.ui.book.read.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.TtsPickerGateway
import io.legado.app.domain.model.TtsPickerEngine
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

internal data class TtsEnginePickerSaved(val bookUrl: String?, val global: Boolean)

internal data class TtsEnginePickerState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val error: String? = null,
    val entries: List<TtsPickerEngine> = emptyList(),
    val selectedKey: String = "",
    val bookOverride: Boolean = false,
    val voices: List<TtsPickerVoice> = emptyList(),
    val voiceId: String = "",
    val voiceEngineKey: String = "",
    val voicesLoading: Boolean = false,
    val voiceError: String? = null,
    val catalogGeneration: Long = 0L,
)

private data class TtsEnginePickerRequest(val bookUrl: String?, val generation: Long)
private data class TtsEnginePickerWriteState(val saving: Boolean = false, val error: String? = null)

/** 仅依赖 Gateway；路由解析、偏好和 Store/Entity 兼容由 Repository 负责。 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TtsEnginePickerViewModel(private val gateway: TtsPickerGateway) : ViewModel() {
    private val requests = MutableStateFlow<TtsEnginePickerRequest?>(null)
    private val writeState = MutableStateFlow(TtsEnginePickerWriteState())
    private var generation = 0L
    private var saveJob: Job? = null
    private val voiceRequests = MutableStateFlow<Pair<String, Long>?>(null)
    private var voiceGeneration = 0L
    private val voiceState = voiceRequests.flatMapLatest { request ->
        if (request == null) return@flatMapLatest flowOf(TtsEnginePickerState())
        gateway.observeVoices(request.first).map { snapshot ->
            TtsEnginePickerState(loading = false, voiceEngineKey = snapshot.engineKey,
                voices = snapshot.voices, voiceId = snapshot.selectedId, catalogGeneration = request.second)
        }.onStart { emit(TtsEnginePickerState(voicesLoading = true, voiceEngineKey = request.first)) }
            .catch { error ->
                if (error is CancellationException) throw error
                logFailure("observeVoices", requests.value?.bookUrl, error)
                emit(TtsEnginePickerState(voiceEngineKey = request.first, voiceError = error.displayMessage()))
            }
    }

    fun loadVoices(key: String, force: Boolean = false) {
        if (!force && voiceRequests.value?.first == key) return
        voiceRequests.value = key to ++voiceGeneration
    }

    private val readState = requests.flatMapLatest { request ->
        if (request == null) return@flatMapLatest flowOf(TtsEnginePickerState())
        gateway.observeEngines(request.bookUrl)
            .map { snapshot ->
                TtsEnginePickerState(
                    loading = false,
                    entries = snapshot.entries,
                    selectedKey = snapshot.selectedKey,
                    bookOverride = snapshot.bookOverride,
                    voices = snapshot.voices,
                    voiceId = snapshot.voiceId,
                )
            }
            .onStart { emit(TtsEnginePickerState()) }
            .catch { error ->
                if (error is CancellationException) throw error
                logFailure("observeEngines", request.bookUrl, error)
                emit(TtsEnginePickerState(loading = false, error = error.displayMessage()))
            }
    }

    val state: StateFlow<TtsEnginePickerState> = combine(readState, writeState, voiceState) { read, write, voice ->
        read.copy(saving = write.saving, error = write.error ?: read.error,
            voices = voice.voices, voiceId = voice.voiceId,
            voiceEngineKey = voice.voiceEngineKey, voicesLoading = voice.voicesLoading,
            voiceError = voice.voiceError, catalogGeneration = voice.catalogGeneration)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TtsEnginePickerState())

    // 关键保存事件在暂停/旋转期间排队；由 Fragment 在 STARTED 消费。
    private val results = Channel<TtsEnginePickerSaved>(Channel.UNLIMITED)
    val saved = results.receiveAsFlow()
    private var pendingSavedResult: TtsEnginePickerSaved? = null
    val pendingSave: TtsEnginePickerSaved? get() = pendingSavedResult

    /** Fragment 的服务刷新可能在 STOPPED 取消；完成后才确认，不丢失旋转前的结果。 */
    fun acknowledgeSaved(saved: TtsEnginePickerSaved) {
        if (pendingSavedResult == saved) pendingSavedResult = null
    }

    fun load(bookUrl: String?) {
        val previous = requests.value
        if (previous?.bookUrl == bookUrl && writeState.value.saving) return
        if (previous != null && previous.bookUrl != bookUrl) {
            pendingSavedResult = null
            while (results.tryReceive().isSuccess) { /* 丢弃已完成的旧书事件。 */ }
        }
        saveJob?.cancel()
        writeState.value = TtsEnginePickerWriteState()
        requests.value = TtsEnginePickerRequest(bookUrl, ++generation)
        // 管理、导入和引擎库返回沿用同一选择键，也要重读目录及试听定义。
        voiceRequests.value?.first?.let { loadVoices(it, force = true) }
    }

    // 宿主同步读取写态，避免合并 StateFlow 尚未发出 saving 时重复进入。
    val saveInFlight: Boolean get() = writeState.value.saving

    fun save(entry: TtsPickerEngine?, global: Boolean, voiceId: String) {
        trySave(entry, global, voiceId)
    }

    /** 接纳保存时立即返回 true；持久化结果仍由 state/saved 反馈。 */
    fun trySave(entry: TtsPickerEngine?, global: Boolean, voiceId: String): Boolean {
        val request = requests.value ?: return false
        if (entry?.enabled == false) return false
        if (writeState.value.saving || (entry == null && (request.bookUrl == null || global))) return false
        writeState.value = TtsEnginePickerWriteState(saving = true)
        saveJob = viewModelScope.launch {
            try {
                gateway.saveEngine(request.bookUrl, entry, global, voiceId)
                coroutineContext.ensureActive()
                if (requests.value == request) {
                    val saved = TtsEnginePickerSaved(request.bookUrl, global)
                    pendingSavedResult = saved
                    results.send(saved)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("saveEngine", request.bookUrl, error)
                if (requests.value == request) writeState.update { it.copy(error = error.displayMessage()) }
            } finally {
                if (requests.value == request) writeState.update { it.copy(saving = false) }
            }
        }
        return true
    }

    private fun logFailure(operation: String, bookUrl: String?, error: Throwable) {
        logger.log(Level.WARNING, "operation=$operation bookUrl=$bookUrl", error)
    }

    private fun Throwable.displayMessage(): String = localizedMessage ?: javaClass.simpleName

    private companion object {
        // java.util.logging 在 JVM 测试也可用，保留异常对象与操作上下文，不触碰 Android Context。
        val logger: Logger = Logger.getLogger("AppTag.TtsEnginePickerViewModel")
    }
}
