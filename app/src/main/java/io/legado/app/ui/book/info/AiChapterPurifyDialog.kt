package io.legado.app.ui.book.info

// 当前项目使用手动 Factory；Book 与存量服务只在宿主适配器边界出现。
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import androidx.lifecycle.AbstractSavedStateViewModelFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.help.ai.AiChapterPurifyHelper
import io.legado.app.help.ai.AiChapterPurifyService
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.book.ContentProcessor
import io.legado.app.model.ReadBook
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** 净化弹窗宿主；旋转保留任务，显式关闭停止任务，原始章节缓存仍不改写。 */
class AiChapterPurifyDialog : BaseComposeDialogFragment() {
    private var book: Book? = null
    private var startChapterIndex = 0
    private val viewModel by viewModels<AiChapterPurifyViewModel> {
        object : AbstractSavedStateViewModelFactory(this, arguments) {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(key: String, modelClass: Class<T>, handle: SavedStateHandle): T {
                require(modelClass == AiChapterPurifyViewModel::class.java)
                return AiChapterPurifyViewModel(
                    gateway = LegacyChapterPurifyGateway(book),
                    savedState = handle,
                    bookUrl = book?.bookUrl,
                    startChapterIndex = startChapterIndex,
                    logFailure = { operation, error -> AppLog.put("AppTag.AiChapterPurify $operation", error) },
                ) as T
            }
        }
    }

    companion object {
        fun newInstance(book: Book, startChapterIndex: Int) = AiChapterPurifyDialog().apply {
            arguments = Bundle().apply {
                putString("book", GSON.toJson(book))
                putInt("startChapterIndex", startChapterIndex)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        book = GSON.fromJsonObject<Book>(arguments?.getString("book")).getOrNull()
        startChapterIndex = arguments?.getInt("startChapterIndex", 0)?.coerceAtLeast(0) ?: 0
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshConfiguration()
    }

    @Composable
    override fun DialogContent() {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        AiChapterPurifyContent(
            state = state,
            actions = AiChapterPurifyActions(
                onDismiss = { viewModel.stop(); dismiss() },
                onOpenSettings = {
                    startActivity(Intent(requireContext(), ConfigActivity::class.java)
                        .putExtra("configTag", ConfigTag.AI_CONFIG))
                },
                onChapterCountChange = viewModel::setChapterCount,
                onTypeChange = viewModel::setType,
                onStart = viewModel::start,
                onStop = viewModel::stop,
            ),
        )
    }
}

/** 适配既有净化服务；工厂注入 Book，ViewModel 只看到请求/结果值对象。 */
private class LegacyChapterPurifyGateway(private val book: Book?) : AiChapterPurifyGateway {
    override fun configuration(): Flow<AiPurifyModel> = flow {
        AiConfigStore.invalidate()
        val ref = AiConfigStore.purifyModel()
        emit(AiPurifyModel(ref.providerId, ref.modelId, AiConfigStore.isConfigured(ref)))
    }

    override suspend fun processRange(
        request: AiPurifyRequest,
        onProgress: (AiPurifyProgress) -> Unit,
    ): AiPurifyResult {
        val currentBook = requireNotNull(book)
        val result = AiChapterPurifyService.processRange(
            book = currentBook,
            startChapterIndex = request.startChapterIndex,
            chapterCount = request.chapterCount,
            enabledTypes = request.types.map { type ->
                when (type) {
                    AiPurifyType.AD -> AiChapterPurifyHelper.TYPE_AD
                    AiPurifyType.TYPO -> AiChapterPurifyHelper.TYPE_TYPO
                    AiPurifyType.NOISE -> AiChapterPurifyHelper.TYPE_NOISE
                }
            },
            ref = AiModelRef(request.model.providerId, request.model.modelId),
            onProgress = { onProgress(it.toUiProgress()) },
        )
        return AiPurifyResult(result.inspected, result.skippedCompleted, result.skippedUncached,
            result.addedRules, result.failedChapters, result.message.takeIf(String::isNotBlank))
    }

    override suspend fun refreshContent() {
        val currentBook = book ?: return
        ContentProcessor.get(currentBook).upReplaceRules()
        // 处理器查询在 IO，当前阅读器的刷新入口回到 Main，且保留原来的滚动位置。
        withContext(Dispatchers.Main) {
            if (ReadBook.book?.bookUrl == currentBook.bookUrl) ReadBook.loadContent(resetPageOffset = false)
        }
    }

    private fun AiChapterPurifyService.Progress.toUiProgress(): AiPurifyProgress = when (this) {
        is AiChapterPurifyService.Progress.ChapterStarted -> AiPurifyProgress.ChapterStarted(index, total, title)
        is AiChapterPurifyService.Progress.ChapterFinished -> AiPurifyProgress.ChapterFinished(index, total, rules)
        is AiChapterPurifyService.Progress.ChapterSkipped -> AiPurifyProgress.ChapterSkipped(
            index, total,
            reason = when (reason) {
                "未缓存" -> AiPurifySkipReason.UNCACHED
                "已完成" -> AiPurifySkipReason.COMPLETED
                "正文为空" -> AiPurifySkipReason.EMPTY
                else -> AiPurifySkipReason.OTHER
            },
            detail = reason,
        )
        is AiChapterPurifyService.Progress.Chunk -> when (val chunk = inner) {
            is AiChapterPurifyHelper.Progress.ChunkStarted -> AiPurifyProgress.ChunkStarted(chunk.index, chunk.total)
            is AiChapterPurifyHelper.Progress.ChunkFinished -> AiPurifyProgress.ChunkFinished(chunk.index, chunk.total, chunk.rules)
            is AiChapterPurifyHelper.Progress.ChunkRetry -> AiPurifyProgress.ChunkRetry(chunk.index, chunk.total, chunk.attempt)
        }
    }
}
