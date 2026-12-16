package io.legado.app.help.ai

/**
 * 可跨 chunk 的正文过滤器。只在已确认不是推理标签前缀后交出字符，避免 `<thi` 等
 * 半截标签先进入 UI；支持嵌套标签，未闭合的推理块在流结束时继续丢弃。
 */
internal class AiIncrementalTextFilter {
    private val pending = StringBuilder()
    private val hidden = mutableListOf<String>()
    private val tags = listOf("think", "thinking", "analysis", "reasoning")
    private val markers = tags.flatMap { listOf("<$it>", "</$it>") }
    private val maxMarkerLength = markers.maxOf { it.length }

    fun push(text: String): String {
        pending.append(text)
        var position = 0
        val output = StringBuilder()
        while (position < pending.length) {
            if (pending[position] != '<') {
                val next = pending.indexOf("<", position).let { if (it < 0) pending.length else it }
                if (hidden.isEmpty()) output.append(pending, position, next)
                position = next
                continue
            }
            val marker = markers.firstOrNull { pending.startsWith(it, position, ignoreCase = true) }
            if (marker != null) {
                val closing = marker.startsWith("</")
                val tag = marker.removePrefix("<").removePrefix("/").removeSuffix(">")
                if (closing) {
                    if (hidden.lastOrNull() == tag) hidden.removeAt(hidden.lastIndex)
                } else {
                    if (hidden.size >= 64) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
                    hidden.add(tag)
                }
                position += marker.length
                continue
            }
            val remaining = pending.length - position
            if (remaining < maxMarkerLength && markers.any {
                it.startsWith(pending.substring(position), ignoreCase = true)
            }) break
            if (hidden.isEmpty()) output.append('<')
            position++
        }
        pending.delete(0, position)
        return output.toString()
    }

    /** 末尾疑似标签前缀不外泄；正常字符已由 push 交出。 */
    fun finish(): String {
        val remainder = if (hidden.isEmpty() && markers.none { it.startsWith(pending.toString(), true) }) {
            pending.toString()
        } else ""
        pending.clear()
        hidden.clear()
        return remainder
    }
}
