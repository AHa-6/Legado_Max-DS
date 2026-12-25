package io.legado.app.ui.book.read.page.provider

internal fun Map<String, String>.valueIgnoreCase(key: String): String? =
    entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

/** 段评脚本只在确实负责生成气泡图片时执行，不能把点击回调当作渲染函数。 */
internal object ParagraphBubbleScriptPolicy {

    fun isClickAlias(js: String?, click: String?): Boolean {
        if (js.isNullOrBlank() || click.isNullOrBlank()) return false
        return normalizeScript(js) == normalizeScript(click)
    }

    fun isClickScript(option: Map<String, String>): Boolean {
        val js = option.valueIgnoreCase("js")
        return isClickAlias(js, option.valueIgnoreCase("pclick")) ||
            isClickAlias(js, option.valueIgnoreCase("click"))
    }

    /** 回退普通图片时还会经过 AnalyzeUrl；仅去除重复的 js，保留点击及请求选项。 */
    fun imageOptions(option: Map<String, String>): Map<String, String> =
        if (isClickScript(option)) option.filterKeys { !it.equals("js", ignoreCase = true) } else option

    fun hasStaticDisplayHint(option: Map<String, String>): Boolean {
        displayKeys.forEach { key ->
            if (!option.valueIgnoreCase(key).isNullOrBlank()) return true
        }
        scriptKeys.forEach { key ->
            val script = option.valueIgnoreCase(key)
            if (!script.isNullOrBlank() && createSvgCountRegex.containsMatchIn(script)) return true
        }
        return false
    }

    fun isRenderableSrc(result: String?): Boolean {
        val value = result?.trim().orEmpty()
        if (value.isEmpty() || value.length > MAX_SRC_LENGTH) return false
        return renderablePrefixes.any { value.startsWith(it, ignoreCase = true) }
    }

    private fun normalizeScript(script: String): String = script.replace(scriptNoiseRegex, "").trimEnd(';')

    private const val MAX_SRC_LENGTH = 2_000_000
    private val scriptNoiseRegex = Regex("""\s+|\b\d{10,13}\b""")
    val createSvgCountRegex = Regex(
        """createSvg2?\s*\((?:[^,)]*,){3}\s*([0-9]{1,8})""",
        RegexOption.IGNORE_CASE
    )
    val displayKeys = listOf("displayText", "num", "\$num", "\${num}", "{{num}}", "count", "text", "label")
    private val scriptKeys = listOf("click", "pclick", "js")
    private val renderablePrefixes = listOf(
        "data:image/", "http://", "https://", "file://", "content://", "dp:"
    )
}
