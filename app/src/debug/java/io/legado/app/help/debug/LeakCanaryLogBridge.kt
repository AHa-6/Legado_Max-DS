package io.legado.app.help.debug

import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import io.legado.app.model.debug.DebugLogScope
import kotlinx.coroutines.launch
import leakcanary.EventListener
import leakcanary.LeakCanary
import shark.HeapAnalysis
import shark.HeapAnalysisFailure
import shark.HeapAnalysisSuccess
import shark.Leak
import shark.LeakTrace

/**
 * 把 LeakCanary 的分析结果写进应用内调试日志（仅 debug 构建）。
 *
 * ## 为什么需要这个桥
 *
 * LeakCanary 的分析结果存在 `databases/leaks.db`（应用私有）。
 * 在各种收紧权限的环境里，外部工具与系统文件选择器都够不到应用私有目录，
 * 而 `leaks.db` 又是二进制 SQLite，即便拿到也要额外解析。
 *
 * 把结果**在产生的那一刻**文本化并写入 `DebugEventCenter`，
 * 用户从「调试日志 → 导出」分享一段文本即可，不需要任何特殊权限，
 * 也不依赖数据库能否被读出来。
 *
 * ## 接入方式
 *
 * LeakCanary 2.14 推荐挂 `Config.eventListeners`（`onHeapAnalyzedListener` 已废弃）。
 * 这里在 `Config.eventListeners` 末尾追加一个监听器，
 * 保留默认监听器 —— 否则 LeakCanary 自己的通知与界面列表就收不到结果了。
 *
 * ## 只读字段
 *
 * 全部用 shark 的公开 API：`HeapAnalysisSuccess.applicationLeaks / libraryLeaks`、
 * `Leak.shortDescription / signature / totalRetainedHeapByteSize`、
 * `LeakTrace.toSimplePathString()`。不触碰任何 internal 实现，升级时不易碎。
 */
object LeakCanaryLogBridge {

    /** 单个事件的详情里最多保留多少条泄漏的引用链，避免一次灌爆日志缓冲区。 */
    private const val MAX_TRACES_PER_ANALYSIS = 10

    /** 单条引用链的最大字符数。`DebugEventCenter` 自身还有 4096 的硬上限。 */
    private const val MAX_TRACE_CHARS = 3000

    /**
     * 安装监听器。应在 `App.onCreate` 里、且只在 debuggable 构建调用。
     *
     * 幂等：重复调用只是再追加一次，不会抛错；但为避免重复记录，
     * 调用方只应调用一次。
     */
    fun install() {
        runCatching {
            val current = LeakCanary.config
            // 追加而不是替换：默认监听器负责通知栏与 LeakCanary 自己的列表界面
            LeakCanary.config = current.copy(
                eventListeners = current.eventListeners + EventListener { event ->
                    runCatching { handle(event) }
                }
            )
        }
    }

    private fun handle(event: EventListener.Event) {
        when (event) {
            is EventListener.Event.HeapDump -> emit(
                level = DebugLevel.INFO,
                message = "堆快照已生成：${event.file.name}",
                detail = buildString {
                    appendLine("位置：${event.file.absolutePath}")
                    appendLine("大小：${formatBytes(event.file.length())}")
                    appendLine("耗时：${event.durationMillis} ms")
                    append("原因：${event.reason}")
                }
            )

            is EventListener.Event.HeapDumpFailed -> emit(
                level = DebugLevel.ERROR,
                message = "堆快照生成失败：${event.exception.message}",
                detail = buildString {
                    appendLine("将稍后重试：${event.willRetryLater}")
                    append(event.exception.stackTraceToString())
                }
            )

            is EventListener.Event.HeapAnalysisDone.HeapAnalysisSucceeded ->
                emitSuccess(event.heapAnalysis)

            is EventListener.Event.HeapAnalysisDone.HeapAnalysisFailed ->
                emitFailure(event.heapAnalysis)

            // 进度事件很密集，写进日志只会淹没真正有用的条目
            is EventListener.Event.HeapAnalysisProgress -> Unit
            is EventListener.Event.DumpingHeap -> Unit
        }
    }

    private fun emitSuccess(analysis: HeapAnalysisSuccess) {
        val appLeaks = analysis.applicationLeaks
        val libLeaks = analysis.libraryLeaks
        // 用两个 List 求和，而不是 analysis.allLeaks（Sequence<Leak>）：
        // Iterable 版的 sumOf 一定可用，Sequence 版在部分 stdlib/Kotlin 组合下解析更易出歧义。
        // 另外 selector 返回 Int 而 formatBytes 收 Long —— Kotlin 不做隐式数值转换，
        // 这里必须显式 toLong()，否则报 "Type mismatch: inferred type is Int but Long was expected"。
        val totalBytes = analysis.applicationLeaks.sumOf { (it.totalRetainedHeapByteSize ?: 0).toLong() } +
            analysis.libraryLeaks.sumOf { (it.totalRetainedHeapByteSize ?: 0).toLong() }

        if (appLeaks.isEmpty() && libLeaks.isEmpty()) {
            emit(
                level = DebugLevel.INFO,
                message = "堆分析完成：未发现泄漏",
                detail = commonDetail(analysis)
            )
            return
        }

        emit(
            level = DebugLevel.WARN,
            message = "堆分析完成：应用泄漏 ${appLeaks.size} 处，" +
                "库泄漏 ${libLeaks.size} 处，累计持有 ${formatBytes(totalBytes)}",
            detail = buildString {
                appendLine(commonDetail(analysis))
                appendLine()
                appendLine("=== 应用泄漏（我们自己代码的问题）===")
                if (appLeaks.isEmpty()) {
                    appendLine("无")
                } else {
                    appendLeaks(appLeaks)
                }
                appendLine()
                appendLine("=== 库泄漏（第三方已知问题，通常无法直接修）===")
                if (libLeaks.isEmpty()) {
                    append("无")
                } else {
                    appendLeaks(libLeaks)
                }
            }
        )
    }

    private fun emitFailure(analysis: HeapAnalysisFailure) {
        emit(
            level = DebugLevel.ERROR,
            message = "堆分析失败：${analysis.exception.message ?: "未知原因"}",
            detail = buildString {
                appendLine(commonDetail(analysis))
                appendLine()
                append("${analysis.exception}")
            }
        )
    }

    private fun commonDetail(analysis: HeapAnalysis): String = buildString {
        appendLine("堆文件：${analysis.heapDumpFile.name}")
        appendLine("大小：${formatBytes(analysis.heapDumpFile.length())}")
        if (analysis.dumpDurationMillis >= 0) {
            appendLine("转储耗时：${analysis.dumpDurationMillis} ms")
        }
        append("分析耗时：${analysis.analysisDurationMillis} ms")
    }

    private fun StringBuilder.appendLeaks(leaks: List<Leak>) {
        leaks.take(MAX_TRACES_PER_ANALYSIS).forEachIndexed { index, leak ->
            val bytes = leak.totalRetainedHeapByteSize
            appendLine("--- [${index + 1}] ${leak.shortDescription}")
            if (bytes != null) {
                appendLine("    持有：${formatBytes(bytes.toLong())}")
            }
            appendLine("    签名：${leak.signature}")
            leak.leakTraces.firstOrNull()?.let { trace ->
                appendLine("    引用链：")
                append(trace.digest())
                appendLine()
            }
        }
        if (leaks.size > MAX_TRACES_PER_ANALYSIS) {
            appendLine("... 另有 ${leaks.size - MAX_TRACES_PER_ANALYSIS} 处未展开")
        }
    }

    /**
     * 引用链摘要。
     *
     * 用 shark 自带的 `toSimplePathString()` 而不是自己拼，
     * 保证与 LeakCanary 界面里看到的一致，也免得跟着其内部格式变化而失效。
     */
    private fun LeakTrace.digest(): String {
        val full = runCatching { toSimplePathString() }.getOrElse { toString() }
        // 缩进四格，让它嵌在上面的「引用链：」下面
        val indented = full.lineSequence().joinToString("\n") { "      $it" }
        return if (indented.length <= MAX_TRACE_CHARS) {
            indented
        } else {
            indented.take(MAX_TRACE_CHARS) + "\n      ...[已截断]"
        }
    }

    private fun emit(level: DebugLevel, message: String, detail: String?) {
        DebugLogScope.launch {
            DebugEventCenter.emit(
                DebugEvent(
                    level = level,
                    category = DebugCategory.LEAK,
                    message = message,
                    detail = detail
                )
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }
}