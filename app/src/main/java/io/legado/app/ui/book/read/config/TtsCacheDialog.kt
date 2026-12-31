package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.tts.TtsCacheManager
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsCacheStore
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.ui.widget.components.dialog.AppCacheRangeContent
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.ConvertUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 朗读音频批量预缓存：选起止章节。
 *
 * 与音频播放页的「离线缓存」弹窗共用 [AppCacheRangeContent]，两者外观一致。
 * 确认后本弹窗立即消失，真正的任务由 [TtsCacheManager] 在自己的应用级作用域里跑，
 * 进度交给 [TtsCacheProgressDialog] 展示。
 */
class TtsCacheDialog(
    private val book: Book,
    private val defaultStartChapter: Int,
    private val onConfirm: (startChapter: Int, chapterCount: Int) -> Unit,
) : BaseComposeDialogFragment() {

    @Composable
    override fun DialogContent() {
        // 共用表单只在首次组合时初始化起止章，不能用占位章数提前创建表单。
        var total by remember(book.bookUrl) { mutableStateOf<Int?>(null) }
        LaunchedEffect(book.bookUrl) {
            total = withContext(Dispatchers.IO) {
                appDb.bookChapterDao.getChapterCount(book.bookUrl)
            }
        }
        val chapterCount = total
        if (chapterCount == null || chapterCount <= 0) {
            AppAdaptiveDialog(
                title = stringResource(R.string.offline_cache),
                description = book.name,
                onDismiss = { dismiss() },
                buttons = {
                    TextButton(onClick = { dismiss() }) { Text(stringResource(R.string.cancel)) }
                },
            ) {
                if (chapterCount == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Text(stringResource(R.string.no_chapter))
            }
            return
        }
        AppCacheRangeContent(
            bookName = book.name,
            totalChapterNum = chapterCount,
            defaultStart = defaultStartChapter,
            onDismiss = { dismiss() },
            onConfirm = { start, end ->
                dismiss()
                // UI 用 1 基章节号，管理器用 0 基下标 + 数量
                onConfirm(start - 1, end - start + 1)
            },
        )
    }
}

/**
 * 预缓存进度面板。
 *
 * 同一个界面服务两种入口：
 * - 点了「开始」后立刻弹出，实时看进度；
 * - 任务在后台跑着，用户重新点开「缓存」格也能看到进度与「停止」按钮。
 *
 * 任务句柄不在弹窗里，关掉弹窗不会中断缓存，所以这里只读 [TtsCacheManager.state]。
 */
class TtsCacheProgressDialog(
    private val book: Book,
    private val onStartRequest: () -> Unit,
) : BaseComposeDialogFragment() {

    @Composable
    override fun DialogContent() {
        val state by TtsCacheManager.state.collectAsStateWithLifecycle()
        // 磁盘统计不能在组合里同步做，先给空值再异步填
        var statistics by remember(book.bookUrl) { mutableStateOf<Pair<Int, String>?>(null) }
        var statisticsFailed by remember(book.bookUrl) { mutableStateOf(false) }
        // 任务推进时统计会变，目录权限变化只能影响统计，不能让进度面板崩溃。
        LaunchedEffect(book.bookUrl, state.running, state.doneUnits) {
            try {
                statistics = withContext(Dispatchers.IO) {
                    val count = TtsCacheStore.countOf(book)
                    val size = ConvertUtils.formatFileSize(TtsCacheStore.sizeOf(book))
                    count to size
                }
                statisticsFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                statistics = null
                statisticsFailed = true
                AppLog.put("AppTag.TtsCacheDialog: read statistics failed", error)
            }
        }

        AppAdaptiveDialog(
            title = stringResource(R.string.tts_cache_range_title),
            onDismiss = { dismiss() },
            description = if (state.running) state.bookName.ifBlank { book.name } else book.name,
            buttons = {
                TextButton(onClick = { dismiss() }) {
                    Text(stringResource(R.string.close))
                }
                if (state.running) {
                    TextButton(onClick = { TtsCacheManager.stop() }) {
                        Text(stringResource(R.string.tts_cache_stop))
                    }
                } else {
                    TextButton(
                        onClick = {
                            dismiss()
                            onStartRequest()
                        }
                    ) {
                        Text(stringResource(R.string.download_start))
                    }
                }
            },
        ) {
            if (state.running) {
                Text(
                    text = stringResource(R.string.tts_cache_running),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
            }
            if (state.chapterTotal > 0) {
                Text(
                    text = stringResource(
                        R.string.tts_cache_chapter_progress,
                        (state.chapterIndex + 1).coerceAtMost(state.chapterTotal),
                        state.chapterTotal,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { state.chapterProgress },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
            }
            if (state.totalUnits > 0) {
                Text(
                    text = stringResource(
                        R.string.tts_cache_unit_progress,
                        state.doneUnits,
                        state.totalUnits,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { state.unitProgress },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
            }
            if (state.message.isNotEmpty()) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
            }
            if (statisticsFailed) {
                Text(
                    text = stringResource(R.string.tts_cache_stat_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
            }
            statistics?.let { (count, size) ->
                Text(
                    text = stringResource(
                        R.string.tts_cache_stat,
                        count.toString(),
                        size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = stringResource(R.string.tts_cache_range_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    companion object {
        /**
         * 当前引擎是否支持批量预缓存（HTTP 与内置 JS 可用；系统 TTS 尚未实现文件合成）。
         *
         * 放在这里，让宿主页在弹窗之前就能判断并提示，
         * 免得用户选完范围才被告知不支持。
         */
        fun isSupported(book: Book): Boolean =
            TtsCacheParams.kind(book) != TtsCacheParams.Kind.SYSTEM
    }
}