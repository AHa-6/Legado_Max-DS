package io.legado.app.model.debug

import java.io.PrintStream
import java.io.PrintWriter

/**
 * 旧日志接口需要 Throwable，但书源异常可能持有整个脚本作用域和页面。
 * 保留顶层栈帧，嵌套异常、被抑制的异常和脚本栈只保留原始打印文本。
 */
internal class DetachedDebugThrowable(
    private val originalTypeName: String,
    message: String?,
    frames: Array<StackTraceElement>,
    val traceText: String
) : RuntimeException(message, null) {

    init {
        stackTrace = frames
    }

    override fun fillInStackTrace(): Throwable = this

    override fun toString(): String =
        if (message == null) originalTypeName else "$originalTypeName: $message"

    override fun printStackTrace(s: PrintWriter) = s.print(traceText)

    override fun printStackTrace(s: PrintStream) = s.print(traceText)
}

/** 异步派发前截断原异常引用；经过多个日志入口时复用同一份快照。 */
internal fun Throwable.detachedForDebugLog(): DetachedDebugThrowable {
    if (this is DetachedDebugThrowable) return this
    return DetachedDebugThrowable(javaClass.name, message, stackTrace, stackTraceToString())
}

/** 流程日志的嵌套记录同样不能保留原异常对象图。 */
internal fun JsExecutionRecord.detachedForDebugLog(): JsExecutionRecord =
    copy(error = error?.detachedForDebugLog())

/** 复制规则树及所有子节点，保留诊断字段，不修改解析过程正在使用的记录。 */
internal fun RuleExecutionTree.detachedForDebugLog(): RuleExecutionTree =
    copy(root = root.detachedForDebugLog())

private fun RuleExecutionNode.detachedForDebugLog(): RuleExecutionNode = copy(
    error = error?.detachedForDebugLog(),
    children = children.map { it.detachedForDebugLog() }
)
