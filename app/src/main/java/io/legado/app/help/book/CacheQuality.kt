package io.legado.app.help.book

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable

/** 在线文本缓存检查规则，一行一条正则；0 表示仅将空正文列为过短。 */
@Keep
data class CacheQualitySettings(
    val shortChapterThreshold: Int = 600,
    val regexRules: String = DEFAULT_REGEX_RULES,
) {
    companion object {
        const val DEFAULT_REGEX_RULES = "(?i)^\\s*获取(?:正文|章节|内容)失败[\\s\\S]*$\n" +
            "(?i)^\\s*(?:error\\s*code|错误码)\\s*[:：]\\s*\\d+[\\s\\S]*$"
    }
}

@Keep
@Immutable
data class CacheQualityMatch(val rule: String = "", val text: String = "")

/** 文件名和内容摘要保留检查时的正文身份，清理前复核，避免删除后来重下的正文。 */
@Keep
@Immutable
data class CacheQualityIssue(
    val bookUrl: String = "",
    val bookName: String = "",
    val chapterUrl: String = "",
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val fileName: String = "",
    val contentHash: String = "",
    val preview: String = "",
    val effectiveCharacterCount: Int = 0,
    val tooShort: Boolean = false,
    val matches: List<CacheQualityMatch> = emptyList(),
) {
    val id: String get() = "$bookUrl\n$chapterUrl"
}

@Keep
@Immutable
data class CacheQualityFailure(
    val bookUrl: String = "",
    val bookName: String = "",
    val chapterUrl: String = "",
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val attempts: Int = 0,
    val message: String = "",
    val failedAt: Long = 0L,
) {
    val id: String get() = "$bookUrl\n$chapterUrl"
}

@Keep
data class CacheQualityCheck(
    val bookUrl: String = "",
    val checkedChapters: Int = 0,
    val checkedAt: Long = 0L,
    val settings: CacheQualitySettings = CacheQualitySettings(),
)

@Keep
data class CacheQualityReport(
    val issues: List<CacheQualityIssue> = emptyList(),
    val failures: List<CacheQualityFailure> = emptyList(),
    val checks: List<CacheQualityCheck> = emptyList(),
)

/** 编译一次规则后复用于整本书，检查原始缓存，不请求网络，也不修改正文。 */
class CacheQualityChecker(private val settings: CacheQualitySettings) {
    private val rules = settings.regexRules.lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map { it to Regex(it) }
        .toList()

    fun inspect(content: String): Result {
        val count = effectiveCharacterCount(content)
        return Result(
            effectiveCharacterCount = count,
            tooShort = count <= settings.shortChapterThreshold,
            matches = rules.mapNotNull { (rule, regex) ->
                regex.find(content)?.let { CacheQualityMatch(rule, it.value.take(MATCH_PREVIEW_LENGTH)) }
            },
        )
    }

    data class Result(
        val effectiveCharacterCount: Int,
        val tooShort: Boolean,
        val matches: List<CacheQualityMatch>,
    ) {
        val suspicious: Boolean get() = tooShort || matches.isNotEmpty()
    }

    companion object {
        private const val MATCH_PREVIEW_LENGTH = 160

        /** 返回第一条无效正则所在行号（从 1 开始）；空行不作为规则。 */
        fun invalidRuleLine(rawRules: String): Int? = rawRules.lineSequence()
            .mapIndexedNotNull { index, rule ->
                if (rule.isBlank() || runCatching { Regex(rule.trim()) }.isSuccess) null else index + 1
            }
            .firstOrNull()

        fun effectiveCharacterCount(content: String): Int {
            var count = 0
            var offset = 0
            while (offset < content.length) {
                val codePoint = content.codePointAt(offset)
                if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint) &&
                    Character.getType(codePoint) != Character.FORMAT.toInt() &&
                    codePoint !in 0xFE00..0xFE0F && codePoint !in 0xE0100..0xE01EF) count++
                offset += Character.charCount(codePoint)
            }
            return count
        }
    }
}
