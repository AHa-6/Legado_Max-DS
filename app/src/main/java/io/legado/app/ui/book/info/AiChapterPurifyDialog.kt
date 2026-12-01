package io.legado.app.ui.book.info

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.help.ai.AiChapterPurifyHelper
import io.legado.app.help.ai.AiChapterPurifyService
import io.legado.app.help.ai.AiChatException
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.launch

/**
 * AI 整章净化对话框（移植自阅读C 的「章节净化」交互）。
 *
 * ## 交互顺序
 *
 * 1. 选章节范围（从当前阅读章起 N 章）
 * 2. 选净化类型（广告 / 错字 / 噪声）
 * 3. 点「开始净化」→ 实时显示「第 x/N 章 · 第 a/b 块」
 * 4. 完成后汇总：新增多少条规则、跳过多少章、失败多少章
 *
 * 规则落进「替换净化」的「AI净化」分组，用户可随时在那边查看、禁用或删除。
 * 这里刻意**不**提供「直接改写章节缓存」的选项 —— 那条路不可回退。
 */
class AiChapterPurifyDialog : BaseComposeDialogFragment() {

    private var book: Book? = null
    private var startChapterIndex: Int = 0

    companion object {
        fun newInstance(book: Book, startChapterIndex: Int): AiChapterPurifyDialog {
            return AiChapterPurifyDialog().apply {
                arguments = Bundle().apply {
                    putString("book", GSON.toJson(book))
                    putInt("startChapterIndex", startChapterIndex)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            book = GSON.fromJsonObject<Book>(it.getString("book")).getOrNull()
            startChapterIndex = it.getInt("startChapterIndex", 0)
        }
    }

    @Composable
    override fun DialogContent() {
        val currentBook = book
        if (currentBook == null) {
            AppAdaptiveDialog(title = "AI 整章净化", onDismiss = { dismiss() }) {
                Text("书籍信息缺失，请重新打开详情页后再试。")
            }
            return
        }
        AiChapterPurifyContent(
            book = currentBook,
            startChapterIndex = startChapterIndex,
            onDismiss = { dismiss() },
        )
    }
}

@Composable
private fun AiChapterPurifyContent(
    book: Book,
    startChapterIndex: Int,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var chapterCount by remember { mutableStateOf(2f) }
    var enableAd by remember { mutableStateOf(true) }
    var enableTypo by remember { mutableStateOf(true) }
    var enableNoise by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }

    // 只在首次组合时读一次：运行过程中用户可能去设置里改模型，
    // 但这次任务应该用「开始时选定的那个」，中途换模型会让同一批次规则风格不一致。
    val modelRef = remember { AiConfigStore.purifyModel() }
    val hasModel = modelRef != AiModelRef.NONE

    AppAdaptiveDialog(
        title = "AI 整章净化",
        onDismiss = { if (!running) onDismiss() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "从第 ${startChapterIndex + 1} 章开始，让 AI 找出广告、错字与噪声，" +
                    "生成替换净化规则。规则会出现在「替换净化」的「AI净化」分组里，可随时修改或删除。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!hasModel) {
                Text(
                    text = "还没有指定净化模型。请先到「设置 → AI」里给「净化」选一个模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            HorizontalDivider()

            Text(
                text = "处理章节数：${chapterCount.toInt()} 章",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = chapterCount,
                onValueChange = { chapterCount = it },
                valueRange = 1f..20f,
                steps = 18,
                enabled = !running,
            )

            Text("净化类型", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PurifyTypeChip("广告", enableAd, !running) { enableAd = it }
                PurifyTypeChip("错字", enableTypo, !running) { enableTypo = it }
                PurifyTypeChip("噪声", enableNoise, !running) { enableNoise = it }
            }

            if (status.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (running) {
                        CircularProgressIndicator()
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
            }

            if (summary.isNotBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss, enabled = !running) { Text("关闭") }
                if (!running) {
                    Button(
                        onClick = {
                            val types = buildList {
                                if (enableAd) add(AiChapterPurifyHelper.TYPE_AD)
                                if (enableTypo) add(AiChapterPurifyHelper.TYPE_TYPO)
                                if (enableNoise) add(AiChapterPurifyHelper.TYPE_NOISE)
                            }
                            if (types.isEmpty()) {
                                status = "请至少选择一种净化类型"
                                return@Button
                            }
                            running = true
                            summary = ""
                            status = "准备中…"
                            scope.launch {
                                try {
                                    val result = AiChapterPurifyService.processRange(
                                        book = book,
                                        startChapterIndex = startChapterIndex,
                                        chapterCount = chapterCount.toInt(),
                                        enabledTypes = types,
                                        onProgress = { p ->
                                            status = when (p) {
                                                is AiChapterPurifyService.Progress.ChapterStarted ->
                                                    "第 ${p.index}/${p.total} 章：${p.title}"

                                                is AiChapterPurifyService.Progress.ChapterFinished ->
                                                    "第 ${p.index}/${p.total} 章完成，新增 ${p.rules} 条"

                                                is AiChapterPurifyService.Progress.ChapterSkipped ->
                                                    "第 ${p.index}/${p.total} 章跳过（${p.reason}）"

                                                is AiChapterPurifyService.Progress.Chunk ->
                                                    when (val c = p.inner) {
                                                        is AiChapterPurifyHelper.Progress.ChunkStarted ->
                                                            "第 ${c.index}/${c.total} 块分析中…"

                                                        is AiChapterPurifyHelper.Progress.ChunkFinished ->
                                                            "第 ${c.index}/${c.total} 块完成，${c.rules} 条"

                                                        is AiChapterPurifyHelper.Progress.ChunkRetry ->
                                                            "第 ${c.index}/${c.total} 块重试（第 ${c.attempt} 次）"
                                                    }
                                            }
                                        },
                                    )
                                    summary = buildString {
                                        append("完成：检查 ${result.inspected} 章，")
                                        append("新增 ${result.addedRules} 条规则")
                                        if (result.skippedCompleted > 0) {
                                            append("，跳过 ${result.skippedCompleted} 章（已完成）")
                                        }
                                        if (result.skippedUncached > 0) {
                                            append("，跳过 ${result.skippedUncached} 章（未缓存）")
                                        }
                                        if (result.failedChapters > 0) {
                                            append("，失败 ${result.failedChapters} 章")
                                        }
                                    }
                                    status = ""
                                } catch (e: AiChatException) {
                                    status = ""
                                    summary = "AI 调用失败：${e.message}"
                                } catch (e: Throwable) {
                                    status = ""
                                    summary = "净化失败：${e.message ?: e.javaClass.simpleName}"
                                } finally {
                                    running = false
                                }
                            }
                        },
                        enabled = hasModel,
                    ) {
                        Text("开始净化")
                    }
                }
            }
        }
    }
}

@Composable
private fun PurifyTypeChip(
    text: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    if (checked) {
        Button(onClick = { onChange(false) }, enabled = enabled) { Text(text) }
    } else {
        OutlinedButton(onClick = { onChange(true) }, enabled = enabled) { Text(text) }
    }
}