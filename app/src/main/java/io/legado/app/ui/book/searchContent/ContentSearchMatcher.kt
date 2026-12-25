package io.legado.app.ui.book.searchContent

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.regex.PatternSyntaxException

/** 正文搜索返回 UTF-16 位置；只容错非法正则，不拦截协程取消。 */
internal object ContentSearchMatcher {

    suspend fun findPositions(content: String, pattern: String, regex: Boolean): List<Int> {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (!regex && pattern.isEmpty()) return emptyList()
        val positions = mutableListOf<Int>()
        if (regex) {
            val compiled = try {
                Regex(pattern)
            } catch (_: PatternSyntaxException) {
                context.ensureActive()
                return emptyList()
            }
            compiled.findAll(content).forEach { match ->
                context.ensureActive()
                positions.add(match.range.first)
            }
        } else {
            var index = content.indexOf(pattern)
            while (index >= 0) {
                context.ensureActive()
                positions.add(index)
                index = content.indexOf(pattern, index + pattern.length)
            }
        }
        context.ensureActive()
        return positions
    }
}
