package io.legado.app.ui.book.info

// 依照仓库当前 DI 使用手动 Factory；存量服务由 Dialog 适配，无新增依赖或虚构回填期限。
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AiPurifyType { AD, TYPO, NOISE }
internal enum class AiPurifySkipReason { UNCACHED, COMPLETED, EMPTY, OTHER }
internal data class AiPurifyModel(val providerId: String, val modelId: String, val configured: Boolean)
internal data class AiPurifyRequest(
    val startChapterIndex: Int,
    val chapterCount: Int,
    val types: List<AiPurifyType>,
    val model: AiPurifyModel,
)

internal data class AiPurifyResult(
    val inspected: Int,
    val skippedCompleted: Int,
    val skippedUncached: Int,
    val addedRules: Int,
    val failedChapters: Int,
    val failureMessage: String? = null,
) {
    val noChapters: Boolean get() = inspected == 0 && skippedCompleted == 0 &&
        skippedUncached == 0 && failedChapters == 0
}

internal sealed interface AiPurifyProgress {
    data class ChapterStarted(val index: Int, val total: Int, val title: String) : AiPurifyProgress
    data class ChapterFinished(val index: Int, val total: Int, val rules: Int) : AiPurifyProgress
    data class ChapterSkipped(
        val index: Int,
        val total: Int,
        val reason: AiPurifySkipReason,
        val detail: String = "",
    ) : AiPurifyProgress
    data class ChunkStarted(val index: Int, val total: Int) : AiPurifyProgress
    data class ChunkFinished(val index: Int, val total: Int, val rules: Int) : AiPurifyProgress
    data class ChunkRetry(val index: Int, val total: Int, val attempt: Int) : AiPurifyProgress
}

internal enum class AiPurifyStatus { IDLE, LOADING, PROGRESS, SELECT_TYPE, NO_MODEL, CANCELLED }
internal data class AiChapterPurifyUiState(
    val hasBook: Boolean,
    val startChapterIndex: Int,
    val chapterCount: Int = 2,
    val enableAd: Boolean = true,
    val enableTypo: Boolean = true,
    val enableNoise: Boolean = true,
    val hasModel: Boolean = false,
    val refreshingModel: Boolean = true,
    val running: Boolean = false,
    val stopping: Boolean = false,
    val status: AiPurifyStatus = AiPurifyStatus.IDLE,
    val progress: AiPurifyProgress? = null,
    val result: AiPurifyResult? = null,
    val error: String? = null,
    val failed: Boolean = false,
    val refreshFailed: Boolean = false,
) {
    val canStart: Boolean get() = hasBook && hasModel && !running && !refreshingModel
}

/** 唯一的存量服务边界，Book/DAO/处理器不会进入 ViewModel。查询仍以 Flow 提供快照。 */
internal interface AiChapterPurifyGateway {
    fun configuration(): Flow<AiPurifyModel>
    suspend fun processRange(request: AiPurifyRequest, onProgress: (AiPurifyProgress) -> Unit): AiPurifyResult
    suspend fun refreshContent()
}

/** 净化任务跟随 Fragment 的 ViewModel 生命周期；停止后完成进度与已落库规则的收尾。 */
internal class AiChapterPurifyViewModel(
    private val gateway: AiChapterPurifyGateway,
    private val savedState: SavedStateHandle,
    private val bookUrl: String?,
    startChapterIndex: Int,
    private val logFailure: (String, Throwable) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        AiChapterPurifyUiState(
            hasBook = bookUrl != null,
            startChapterIndex = startChapterIndex.coerceAtLeast(0),
            chapterCount = (savedState.get<Int>(COUNT) ?: 2).coerceIn(1, 20),
            enableAd = savedState[AD] ?: true,
            enableTypo = savedState[TYPO] ?: true,
            enableNoise = savedState[NOISE] ?: true,
            // 进程终止不会自动重复计费请求；保留选项并允许用户重试。
            status = if (savedState.get<Boolean>(WAS_RUNNING) == true) AiPurifyStatus.CANCELLED else AiPurifyStatus.IDLE,
        )
    )
    val uiState = mutableState.asStateFlow()
    private var runJob: Job? = null
    private var configurationJob: Job? = null
    private var configurationRevision = 0

    init {
        refreshConfiguration()
    }

    fun setChapterCount(value: Float) {
        if (mutableState.value.running) return
        val count = value.toInt().coerceIn(1, 20)
        savedState[COUNT] = count
        mutableState.update { it.copy(chapterCount = count) }
    }

    fun setType(type: AiPurifyType, enabled: Boolean) {
        if (mutableState.value.running) return
        when (type) {
            AiPurifyType.AD -> { savedState[AD] = enabled; mutableState.update { it.copy(enableAd = enabled) } }
            AiPurifyType.TYPO -> { savedState[TYPO] = enabled; mutableState.update { it.copy(enableTypo = enabled) } }
            AiPurifyType.NOISE -> { savedState[NOISE] = enabled; mutableState.update { it.copy(enableNoise = enabled) } }
        }
    }

    fun refreshConfiguration() {
        val revision = ++configurationRevision
        configurationJob?.cancel()
        mutableState.update { it.copy(refreshingModel = true) }
        configurationJob = viewModelScope.launch {
            try {
                val model = gateway.configuration().flowOn(ioDispatcher).first()
                mutableState.update { it.copy(hasModel = model.configured) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("refreshConfiguration bookUrl=$bookUrl", error)
                mutableState.update { it.copy(hasModel = false, failed = true, error = error.message) }
            } finally {
                if (revision == configurationRevision) mutableState.update { it.copy(refreshingModel = false) }
            }
        }
    }

    fun start() {
        val before = mutableState.value
        if (!before.hasBook || before.running || before.refreshingModel) return
        val types = buildList {
            if (before.enableAd) add(AiPurifyType.AD)
            if (before.enableTypo) add(AiPurifyType.TYPO)
            if (before.enableNoise) add(AiPurifyType.NOISE)
        }
        if (types.isEmpty()) {
            mutableState.update { it.copy(status = AiPurifyStatus.SELECT_TYPE) }
            return
        }
        mutableState.update {
            it.copy(running = true, stopping = false, status = AiPurifyStatus.LOADING,
                progress = null, result = null, error = null, failed = false, refreshFailed = false)
        }
        savedState[WAS_RUNNING] = true
        // 立即进入 try/finally，防止首次调度前就点停止导致清理逻辑未执行。
        val task = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var needsRefresh = false
            try {
                val model = gateway.configuration().flowOn(ioDispatcher).first()
                mutableState.update { it.copy(hasModel = model.configured) }
                if (!model.configured) {
                    mutableState.update { it.copy(status = AiPurifyStatus.NO_MODEL) }
                    return@launch
                }
                val request = AiPurifyRequest(before.startChapterIndex, before.chapterCount, types, model)
                needsRefresh = true
                val result = process(request)
                needsRefresh = result.addedRules > 0
                mutableState.update {
                    it.copy(status = AiPurifyStatus.IDLE, progress = null, result = result,
                        failed = result.failedChapters > 0, error = result.failureMessage)
                }
            } catch (error: CancellationException) {
                mutableState.update { it.copy(status = AiPurifyStatus.CANCELLED, progress = null) }
                throw error
            } catch (error: Exception) {
                logFailure("processRange bookUrl=$bookUrl start=${before.startChapterIndex} count=${before.chapterCount}", error)
                mutableState.update {
                    it.copy(status = AiPurifyStatus.IDLE, progress = null, failed = true, error = error.message)
                }
            } finally {
                // 即使停止时最后一章未发 ChapterFinished，已落库的部分规则也必须刷新。
                withContext(NonCancellable) {
                    try {
                        if (needsRefresh) withContext(ioDispatcher) { gateway.refreshContent() }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        logFailure("refreshContent bookUrl=$bookUrl", error)
                        mutableState.update { it.copy(refreshFailed = true) }
                    } finally {
                        savedState[WAS_RUNNING] = false
                        mutableState.update { it.copy(running = false, stopping = false) }
                        runJob = null
                    }
                }
            }
        }
        // 同步完成时不留下过期 Job；运行中的任务才暴露给停止操作。
        runJob = task.takeIf { it.isActive }
    }

    fun stop() {
        if (!mutableState.value.running || mutableState.value.stopping) return
        mutableState.update { it.copy(stopping = true) }
        runJob?.cancel()
    }

    private suspend fun process(request: AiPurifyRequest): AiPurifyResult = coroutineScope {
        // 高频进度只保留最新值；消费者在 Main 更新 StateFlow，终态写入前先排空并结束。
        val progress = Channel<AiPurifyProgress>(Channel.CONFLATED)
        val observer = launch {
            for (item in progress) mutableState.update { it.copy(status = AiPurifyStatus.PROGRESS, progress = item) }
        }
        try {
            withContext(ioDispatcher) { gateway.processRange(request) { progress.trySend(it) } }
        } finally {
            progress.close()
            withContext(NonCancellable) { observer.join() }
        }
    }

    private companion object {
        const val COUNT = "aiPurifyCount"
        const val AD = "aiPurifyAd"
        const val TYPO = "aiPurifyTypo"
        const val NOISE = "aiPurifyNoise"
        const val WAS_RUNNING = "aiPurifyWasRunning"
    }
}
