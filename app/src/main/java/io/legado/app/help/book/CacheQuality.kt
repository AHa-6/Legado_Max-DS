package io.legado.app.help.book

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.google.gson.Gson

/** 同一表达式可以有多个独立条目；0 仅用于尚未加入列表的编辑草稿。 */
@Keep
@Immutable
data class CacheQualityRule(
    val id: Int = 0,
    val pattern: String = "",
    val name: String = "",
    val enabled: Boolean = true,
) {
    fun isValid(): Boolean = pattern.isNotBlank() && runCatching { Regex(pattern) }.isSuccess
}

/** 保留旧首选项和报告的字符串字段，读取旧配置时才拆行，保存时写入完整列表。 */
@Keep
data class CacheQualitySettings(
    val shortChapterThreshold: Int = 600,
    val regexRules: String = DEFAULT_REGEX_RULES,
    val autoClear: Boolean = false,
) {
    constructor(shortChapterThreshold: Int, rules: List<CacheQualityRule>, autoClear: Boolean = false) :
        this(shortChapterThreshold, gson.toJson(RuleList(rules)), autoClear)

    /** 新下载和磁盘扫描共用清理条件，短章或空白匹配本身不触发清理。 */
    private fun shouldAutoClear(count: Int, matches: List<CacheQualityMatch>): Boolean =
        autoClear && (count == 0 || matches.any { it.text.isNotBlank() })

    internal fun shouldAutoClear(issue: CacheQualityIssue): Boolean =
        shouldAutoClear(issue.effectiveCharacterCount, issue.matches)

    /** 在写文件前识别异常响应，不先覆盖已有的正常缓存。 */
    internal fun shouldDiscardDownload(content: String): Boolean {
        if (!autoClear) return false
        val result = CacheQualityChecker(this).inspect(content)
        return shouldAutoClear(result.effectiveCharacterCount, result.matches)
    }

    val rules: List<CacheQualityRule>
        get() {
            // 旧正则也可能以 [ 开头，不能把字符组当 JSON 数组。
            if (regexRules.startsWith("{\"rules\":")) {
                return gson.fromJson(regexRules, RuleList::class.java).rules
            }
            return regexRules.lineSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .mapIndexed { index, pattern -> CacheQualityRule(index + 1, pattern) }
                .toList()
        }

    @Keep
    private data class RuleList(val rules: List<CacheQualityRule>)

    companion object {
        private val gson = Gson()
        const val FETCH_FAILED = "(?i)^\\s*获取(?:正文|章节|内容)失败[\\s\\S]*$"
        const val ERROR_CODE = "(?i)^\\s*(?:error\\s*code|错误码)\\s*[:：]\\s*\\d+[\\s\\S]*$"
        const val DEFAULT_REGEX_RULES = "$FETCH_FAILED\n$ERROR_CODE"
    }
}

@Keep
@Immutable
data class CacheQualityMatch(val rule: String = "", val text: String = "", val name: String = "")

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
    val autoCleared: Int = 0,
)

@Keep
data class CacheQualityReport(
    val issues: List<CacheQualityIssue> = emptyList(),
    val failures: List<CacheQualityFailure> = emptyList(),
    val checks: List<CacheQualityCheck> = emptyList(),
)

/** 编译一次规则后复用于整本书，检查原始缓存，不请求网络，也不修改正文。 */
class CacheQualityChecker(private val settings: CacheQualitySettings) {
    private val rules = settings.rules
        .filter { it.enabled }
        .map { it to Regex(it.pattern) }

    fun inspect(content: String): Result {
        val count = effectiveCharacterCount(content)
        return Result(
            effectiveCharacterCount = count,
            tooShort = count <= settings.shortChapterThreshold,
            matches = rules.mapNotNull { (rule, regex) ->
                val firstMatch = regex.find(content) ?: return@mapNotNull null
                // 空匹配不能遮住同一规则后面的异常文字；片段截断也不能截掉唯一的有效命中。
                val match = generateSequence(firstMatch) { it.next() }
                    .firstOrNull { it.value.isNotBlank() } ?: firstMatch
                val text = match.value
                val preview = if (text.isBlank()) text else text.trimStart()
                CacheQualityMatch(rule.pattern, preview.take(MATCH_PREVIEW_LENGTH), rule.name)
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
