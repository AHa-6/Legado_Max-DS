package io.legado.app.ui.book.read.config

import android.os.Bundle
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.getBookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.review.ReviewButtonCollector
import io.legado.app.model.ReadBook
import kotlinx.coroutines.CancellationException
import io.legado.app.help.review.ReviewAutoCache
import io.legado.app.help.review.ReviewCacheOverview
import io.legado.app.help.review.ReviewSnapshotManager
import io.legado.app.help.review.ReviewSnapshotStore
import io.legado.app.help.review.runCatchingCancellable
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 段评缓存管理弹窗。
 *
 * ## 为什么是弹窗而不是独立页面
 *
 * 缓存是按书存的（`<book cache>/reviews/`），脱离书就没有意义。做成阅读页里的
 * 弹窗，「看某本书的段评缓存」这件事只需要一个动作；做成 Activity 还得从书架
 * 传 Book 进来，多一层跳转却没有多出任何能力。
 *
 * ## 三种状态必须分开显示
 *
 * - 没尝试过（`known == false`）：显示「未缓存」。
 *   不能写「0/N 已缓存」，那看起来像「试过但全失败了」
 * - 部分失败且有失败身份：显示「M/N 已缓存」+ 可重试
 * - 部分失败但没有失败身份（旧格式状态）：提示需要整章重抓。
 *   [io.legado.app.help.review.ReviewChapterSnapshotStatus.failedButtonSourcesForRetry]
 *   在身份不可信时返回 null，这里不能把它当成「没有失败」
 *
 * ## 重试为什么要按 index 反查章节
 *
 * `ReviewSnapshotManager` 收的是 [BookChapter]，它需要 `index` 写状态文件。
 * 按**标题**反查在真实书源里会出错——同名章节很常见（分卷书里可以有多个「第一章」），
 * 查到另一章就会把状态写到错误的位置。所以反查用 [BookChapter.index]；
 * 章节已不在目录里时禁用重试，而不是拿一个假 index 写进状态。
 */
class ReviewCacheDialog() : BaseComposeDialogFragment() {

    /**
     * 书不能放在构造参数上。
     *
     * Fragment 被系统回收后重建时，走的是**无参反射构造**，构造参数上的字段全是
     * 未初始化状态（Book 这种非空类型会直接 `UninitializedPropertyAccessException`，
     * 或者在 Kotlin 里因为字段为 null 而在首次访问时崩）。放到 `arguments` 里，
     * 重建时由系统一并恢复，是唯一安全的传法。
     */
    constructor(book: Book) : this() {
        arguments = Bundle().apply {
            putParcelable(ARG_BOOK, book)
        }
    }

    /** 由 [onFragmentCreated] 从 arguments 还原，早于首次组合。 */
    private var book: Book? = null

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        @Suppress("DEPRECATION")
        book = arguments?.getParcelable(ARG_BOOK)
        if (book == null) {
            // 拿不到书就没什么可展示的，直接关掉，别让用户对着空弹窗
            dismiss()
        }
    }

    @Composable
    override fun DialogContent() {
        // onFragmentCreated 里已经判过空；这里再兜一次是因为组合发生在 onViewCreated
        // 之后，字段被清空（进程重建中）时不该让页面崩
        val currentBook = book ?: return
        val context = requireContext()
        val scope = rememberCoroutineScope()
        var overview by remember { mutableStateOf<ReviewCacheOverview?>(null) }
        var loadFailed by remember { mutableStateOf(false) }
        var chapterByUrl by remember { mutableStateOf<Map<String, BookChapter>>(emptyMap()) }
        var busy by remember { mutableStateOf(false) }
        var reloadKey by remember { mutableStateOf(0) }
        var confirmClear by remember { mutableStateOf(false) }

        // 磁盘统计 + 章节对象一起查：两者都需要 IO，合成一段免得重算统计时又单跑一趟数据库
        LaunchedEffect(currentBook.bookUrl, reloadKey) {
            overview = null
            loadFailed = false
            val result = runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    val chapters = appDb.bookChapterDao.getChapterList(currentBook.bookUrl)
                    chapters.associateBy { it.url } to ReviewCacheOverview.read(currentBook, chapters)
                }
            }.getOrElse {
                loadFailed = true
                return@LaunchedEffect
            }
            chapterByUrl = result.first
            overview = result.second
        }

        AppAdaptiveDialog(
            title = stringResource(R.string.review_cache_manage),
            onDismiss = { dismiss() },
            description = currentBook.name,
            buttons = {
                TextButton(onClick = { dismiss() }) {
                    Text(stringResource(R.string.close))
                }
            },
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.read_more_auto_cache_review))
                        Text(
                            stringResource(R.string.read_more_auto_cache_review_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = AppConfig.autoCacheReview,
                        onCheckedChange = { enabled ->
                            AppConfig.autoCacheReview = enabled
                            if (!enabled) {
                                ReviewAutoCache.cancel()
                            } else if (ReadBook.book?.bookUrl == currentBook.bookUrl) {
                                ReadBook.curTextChapter?.let {
                                    ReviewAutoCache.onChapterLayoutReady(currentBook, it.chapter, it)
                                }
                            }
                            reloadKey++
                        },
                    )
                }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (busy) return@TextButton
                        val textChapter = ReadBook.curTextChapter
                        if (ReadBook.book?.bookUrl != currentBook.bookUrl || textChapter == null) {
                            context.toastOnUi(R.string.review_cache_open_chapter)
                            return@TextButton
                        }
                        val chapter = textChapter.chapter
                        val keys = ReviewButtonCollector.collect(textChapter)
                        busy = true
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    val source = currentBook.getBookSource()?.takeIf { it.hasReviewRule }
                                        ?: return@withContext null
                                    if (keys.isEmpty()) return@withContext -1
                                    ReviewSnapshotManager.cacheChapterByClicks(
                                        currentBook, chapter, source.getReviewRule(), keys, source,
                                    )
                                    ReviewSnapshotManager.missingButtons(currentBook, chapter, keys).size
                                }
                                when (result) {
                                    null -> context.toastOnUi(R.string.review_cache_no_rule)
                                    -1 -> context.toastOnUi(R.string.review_cache_no_buttons)
                                    else -> context.toastOnUi(context.getString(
                                        R.string.review_cache_capture_result,
                                        keys.size - result, keys.size,
                                    ))
                                }
                                reloadKey++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                context.toastOnUi(R.string.review_cache_capture_failed)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.review_cache_current_chapter))
                }
                TextButton(enabled = !busy, onClick = { reloadKey++ }) {
                    Text(stringResource(R.string.refresh))
                }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.review_cache_offline_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                val data = overview
                if (data == null) {
                    if (loadFailed) {
                        Text(
                            stringResource(R.string.review_cache_load_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { reloadKey++ }) {
                            Text(stringResource(R.string.dynamic_click_retry))
                        }
                    } else {
                        // 首次统计要遍历目录并读文件头，给一行占位，免得弹窗先空一帧
                        Text(
                            text = stringResource(R.string.loading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    return@Column
                }
                if (!data.hasAnything) {
                    Text(
                        text = stringResource(R.string.review_cache_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.review_cache_manage_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    return@Column
                }

                Text(
                    text = stringResource(
                        R.string.review_cache_cached_count,
                        data.totalSnapshots,
                        data.chapters.sumOf { it.total },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.review_cache_chapter_progress,
                        data.chapters.count { it.isDone },
                        data.attemptedChapters,
                    ) + " · " + ConvertUtils.formatFileSize(data.totalBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                ) {
                    items(data.chapters, key = { it.chapterUrl }) { item ->
                        val chapter = chapterByUrl[item.chapterUrl]
                        // 只有拿得到「可信的失败按钮身份」才能精确重试。旧格式状态只记了
                        // 失败数量没记身份，此时无法构造重试清单——**不提供按钮**，
                        // 只提示需整章重抓。给一个点了没反应的按钮比没有更糟。
                        val canRetry = !busy && chapter != null && item.retryable.isNotEmpty()
                        ChapterRow(
                            item = item,
                            onRetry = if (canRetry) {
                                {
                                    if (!busy) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val remaining = withContext(Dispatchers.IO) {
                                                    retryChapter(currentBook, chapter, item)
                                                }
                                                if (remaining == null) {
                                                    context.toastOnUi(R.string.review_cache_no_rule)
                                                } else {
                                                    context.toastOnUi(context.getString(
                                                        R.string.review_cache_capture_result,
                                                        item.total - remaining, item.total,
                                                    ))
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                context.toastOnUi(R.string.review_cache_capture_failed)
                                            } finally {
                                                busy = false
                                                reloadKey++
                                            }
                                        }
                                    }
                                }
                            } else null,
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        enabled = !busy,
                        onClick = { confirmClear = true },
                    ) {
                        Text(
                            text = stringResource(R.string.review_cache_clear_book),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        if (confirmClear) {
            AppConfirmDialog(
                title = stringResource(R.string.review_cache_clear_book),
                text = stringResource(R.string.sure_del),
                confirmText = stringResource(R.string.ok),
                destructive = true,
                onConfirm = {
                    confirmClear = false
                    scope.launch {
                        busy = true
                        val ok = try {
                            withContext(Dispatchers.IO) {
                                ReviewSnapshotManager.clearBook(currentBook)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // 删目录失败不该让 App 崩：走到这里说明有 IO 异常，
                            // 后面按「没删掉」处理，重新统计让用户看到真实状态。
                            false
                        } finally {
                            busy = false
                        }
                        if (ok) {
                            context.toastOnUi(R.string.review_cache_cleared)
                            // 清完必须让自动缓存忘掉这本书的「已尝试」标记，否则那些章节
                            // 在本次会话内再也不会自动缓存回来，用户会以为清缓存把功能弄坏了。
                            ReviewAutoCache.forgetBook(currentBook.bookUrl)
                            dismiss()
                        } else {
                            // 删不掉通常是文件被占用；重新统计让用户看到还剩多少，
                            // 而不是弹一个「已清除」然后数据还在
                            reloadKey++
                        }
                    }
                },
                onDismissRequest = { confirmClear = false },
            )
        }
    }

    /**
     * 重试一章。
     *
     * 只补 [ReviewCacheOverview.ChapterItem.retryable] 里那几个按钮：
     * 已经成功的快照不该再抓一遍，那是白花流量。
     *
     * 必须在 IO 调用。返回整章剩余失败数；null 仅表示书源已无段评规则。
     * 网络/存储异常向上抛出，不能把它们误报成“没有规则”。
     */
    private suspend fun retryChapter(
        currentBook: Book,
        chapter: BookChapter,
        item: ReviewCacheOverview.ChapterItem,
    ): Int? {
        val source = currentBook.getBookSource()?.takeIf { it.hasReviewRule } ?: return null
        ReviewSnapshotManager.cacheChapterByClicks(
            book = currentBook,
            chapter = chapter,
            rule = source.getReviewRule(),
            reviewKeys = item.retryable,
            source = source,
            retryOnly = true,
        )
        return ReviewSnapshotStore.chapterStatus(currentBook, chapter)?.failedSnapshots
            ?: error("review retry did not persist chapter status")
    }

    @Composable
    private fun ChapterRow(
        item: ReviewCacheOverview.ChapterItem,
        onRetry: (() -> Unit)?,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = onRetry != null) { onRetry?.invoke() }
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.chapterTitle.ifBlank { item.chapterUrl },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        !item.known -> stringResource(R.string.review_cache_status_unknown, item.cached)
                        item.needsFullRetry -> stringResource(
                            R.string.review_cache_cached_count,
                            item.cached,
                            item.total,
                        ) + " · " + stringResource(R.string.review_cache_full_retry_needed)
                        else -> stringResource(
                            R.string.review_cache_cached_count,
                            item.cached,
                            item.total,
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.needsFullRetry || !item.known) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (item.failed > 0) {
                Text(
                    stringResource(R.string.review_cache_failed_count, item.failed),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (onRetry != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.review_cache_retry_failed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    private companion object {
        /** arguments 里存书的键。重建后靠它把书还原回来。 */
        const val ARG_BOOK = "book"
    }
}
