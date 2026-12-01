package io.legado.app.service

import io.legado.app.utils.toSafeFileName
import java.security.MessageDigest
import java.util.Locale

/** 以整本目录的曲目生成名称，调用方应先排除卷标题，不能只传本次已缓存的曲目。 */
internal object AudioExportFileNames {
    private val wrappers = listOf('《' to '》', '〈' to '〉', '【' to '】', '[' to ']',
        '(' to ')', '（' to '）', '「' to '」', '『' to '』', '"' to '"', '\'' to '\'')

    fun create(bookName: String, author: String, chapterTitles: List<String>): List<String> {
        val book = clean(bookName).ifBlank { "audio" }
        val authorPart = shorten(clean(author), 60).takeIf { it.isNotEmpty() }?.let { " 作者：$it" }.orEmpty()
        val multiple = chapterTitles.size > 1
        val chapters = chapterTitles.mapIndexed { index, title ->
            if (multiple) distinctChapter(bookName.trim(), title).ifBlank { "${index + 1}" } else ""
        }
        fun compose(chapter: String, suffix: String = ""): String {
            val title = shorten(book, if (multiple) 90 else 160)
            if (chapter.isEmpty()) return title + authorPart
            // 预留扩展名空间；冲突后缀最后拼接，不能在截短时被丢掉造成重复。
            val budget = 240 - title.toByteArray(Charsets.UTF_8).size -
                authorPart.toByteArray(Charsets.UTF_8).size - suffix.toByteArray(Charsets.UTF_8).size - 1
            return "$title ${shorten(chapter, budget)}$suffix$authorPart"
        }

        // 按最终安全文件名判重，兼顾大小写不敏感的存储；序号来自完整目录，部分缓存也保持稳定。
        val names = chapters.map { compose(it) }
        val counts = names.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
        val used = HashSet<String>()
        return names.mapIndexed { index, name ->
            if (counts.getValue(name.lowercase(Locale.ROOT)) == 1 && used.add(name.lowercase(Locale.ROOT))) {
                name
            } else {
                var attempt = 0
                var candidate: String
                do {
                    attempt++
                    val number = if (attempt == 1) "${index + 1}" else "${index + 1}-$attempt"
                    candidate = compose(chapters[index], "（$number）")
                } while (counts.containsKey(candidate.lowercase(Locale.ROOT)) ||
                    !used.add(candidate.lowercase(Locale.ROOT))
                )
                candidate
            }
        }
    }

    /**
     * 目标目录已有同名文件时只生成新名称，不复用旧文件。
     * 调用方须独占创建文件；exists 只用于选名，不能替代文件系统的创建结果检查。
     */
    fun available(stem: String, extension: String, exists: (String) -> Boolean): String {
        val budget = minOf(240, 254 - extension.toByteArray(Charsets.UTF_8).size)
        val requested = "${shorten(stem, budget)}.$extension"
        if (!exists(requested)) return requested
        var number = 2L
        while (true) {
            val suffix = "（$number）"
            val candidate = shorten(stem, budget - suffix.toByteArray(Charsets.UTF_8).size) +
                "$suffix.$extension"
            if (!exists(candidate)) return candidate
            number++
        }
    }

    /** 超长组件保留可读前缀和稳定摘要；按 UTF-8 字节限长，不拆开 emoji 的代理对。 */
    private fun shorten(value: String, budget: Int): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size <= budget) return value
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).take(4)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val tail = "…$hash"
        val limit = budget - tail.toByteArray(Charsets.UTF_8).size
        var end = 0
        var length = 0
        while (end < value.length) {
            val point = Character.codePointAt(value, end)
            val count = Character.charCount(point)
            val size = value.substring(end, end + count).toByteArray(Charsets.UTF_8).size
            if (length + size > limit) break
            length += size
            end += count
        }
        return value.substring(0, end) + tail
    }

    private fun distinctChapter(bookName: String, chapterTitle: String): String {
        val book = unwrap(bookName)
        var chapter = chapterTitle.trim(::isSeparator)
        if (book.isEmpty()) return clean(chapter)
        val variants = wrappers.map { (left, right) -> "$left$book$right" } + book
        while (true) {
            val prefix = variants.firstOrNull { variant ->
                if (!chapter.startsWith(variant, ignoreCase = true)) false else {
                    val rest = chapter.substring(variant.length)
                    rest.isEmpty() || variant != book || isBoundary(rest.first()) ||
                        rest.startsWith("第") || rest.first().isDigit()
                }
            } ?: break
            chapter = chapter.substring(prefix.length).trim(::isSeparator)
        }
        while (true) {
            val suffix = variants.firstOrNull { variant ->
                if (!chapter.endsWith(variant, ignoreCase = true)) false else {
                    val rest = chapter.dropLast(variant.length)
                    rest.isEmpty() || variant != book || isBoundary(rest.last())
                }
            } ?: break
            chapter = chapter.dropLast(suffix.length).trim(::isSeparator)
        }
        return clean(chapter)
    }

    private fun unwrap(value: String): String {
        var result = value.trim(::isSeparator)
        while (result.length >= 2 && wrappers.any { result.first() == it.first && result.last() == it.second }) {
            result = result.substring(1, result.lastIndex).trim(::isSeparator)
        }
        return result
    }

    private fun isSeparator(c: Char): Boolean = c.isWhitespace() || c in "：:－—-_·|｜"

    private fun isBoundary(c: Char): Boolean = isSeparator(c) || wrappers.any { c == it.first || c == it.second }

    private fun clean(value: String): String = value.toSafeFileName().trim().trimEnd('.')
}
