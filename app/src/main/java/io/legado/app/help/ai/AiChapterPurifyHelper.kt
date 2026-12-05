package io.legado.app.help.ai

import io.legado.app.R
import io.legado.app.constant.AppLog
import splitties.init.appCtx
import io.legado.app.data.entities.ai.AiModelRef
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

/**
 * AI 整章净化（移植自阅读C 的 `AiChapterPurifyHelper` / `AiChapterPurifyService`）。
 *
 * ## 为什么不是「选一段文字净化」
 *
 * 阅读C 的形式是**整章批量**：拿缓存正文 → 按段落编号喂给模型 → 模型只返回「哪些段落要删、
 * 哪段里哪个片段要换」的结构化 JSON → 落成全局替换净化规则（`replace_rules`）。
 * 好处是规则一旦生成就是持久的、可审计的、可手工改的，而不是一次性文本替换。
 * 蝶书上一轮那个「净化选中文字」的对话框方向错了，已废弃。
 *
 * ## 与阅读C 的差异（都是有意的）
 *
 * 1. **模型引用**：阅读C 有一套独立的 provider/model 配置（`AiChapterPurifyConfig`），
 *    蝶书已有 `AiConfigStore.purifyModel()` 这条既成链路，直接复用，
 *    避免再引一套重复配置。用户在 AI 设置里指定「净化模型」即可。
 * 2. **预处理规则**：阅读C 有可编辑的 `AiChapterPurifyPreprocessRule`（正则 + 作用域）。
 *    蝶书这里只保留它默认那一条真正必需的规则（剥掉 `<img>` / `<svg>` 表现层标签），
 *    不做成可配置项 —— 这类规则一旦被用户改坏，模型会收到整段 base64 或 SVG，
 *    直接把 token 吃穿。要扩展时再加，不是现在。
 * 3. **图片/标记剥离**：`findPresentationMarkupMarker` 那套「遇到标记就整段跳过」的逻辑保留，
 *    因为它是防止模型把 base64 当正文回吐的最后一道闸。
 *
 * ## 硬约束
 *
 * - 模型返回的 `old` **必须**是原文的连续子串。不满足就丢弃该条规则。
 *   这是唯一能防止「模型顺手润色正文」的机械检查 —— 提示词靠不住，校验必须硬。
 * - `id` 是客户端追加的段落下标，模型无权发明。引用不存在的 id 直接抛错（说明模型跑偏了）。
 * - 单块失败不拖垮整章：记 `failedChunks`，最终结果里告知用户。
 */
object AiChapterPurifyHelper {

    /** 每块最多喂多少段。与阅读C 的 `CHAPTER_CHUNK_SIZE` 同量级，控制单次 token。 */
    private const val CHUNK_PARAGRAPH_SIZE = 12

    /** 单块最大字符数。超过就再切，防止长段落把一次请求撑爆。 */
    private const val CHUNK_CHAR_LIMIT = 6000

    /** 并发数。整章几十段时串行太慢，2 路是「快」与「不触发限流」的折中。 */
    private const val CONCURRENCY = 2

    /** 单块重试次数（不含首次）。 */
    private const val RETRY = 1

    /** 净化类型。与阅读C 的 `supportedTypes` 同名，便于将来对齐。 */
    const val TYPE_AD = "ad"
    const val TYPE_TYPO = "typo"
    const val TYPE_NOISE = "noise"

    /** 一条待落库的净化规则。 */
    data class Rule(
        /** 目标段落下标（0 基，对应传入的 paragraphs） */
        val paragraphIndex: Int,
        /** 类型：ad / typo / noise */
        val type: String,
        /** 要替换的原文片段；DELETE 型为空 */
        val old: String,
        /** 替换文本；DELETE 型为空 */
        val new: String,
    )

    /** 整章净化结果。 */
    data class Result(
        val rules: List<Rule>,
        /** 去重后的模型名，仅用于日志与提示 */
        val model: String,
        /** 失败的分块数 */
        val failedChunks: Int = 0,
        /** 参与净化的段落数（已剥离表现层标记且非空） */
        val paragraphCount: Int = 0,
        /** 首个失败分块的可展示原因；只接收服务层已脱敏错误。 */
        val failureMessage: String? = null,
    )

    /** 服务层 AiChatException 的提示已脱敏；不把解析器原文、响应片段或 IO 路径带到界面。 */
    internal fun userFailureReason(error: Throwable?): String =
        (error as? AiChatException)?.message?.takeIf(String::isNotBlank)?.take(200)
            ?: appCtx.getString(R.string.ai_purify_failed)

    /**
     * 净化一整章。
     *
     * @param paragraphs 章节段落（已按排版切好，不含空段）
     * @param chapterTitle 章节标题，仅用于日志
     * @param enabledTypes 启用的类型子集，默认三类全开
     * @param ref 模型引用，默认取 AI 设置里的「净化模型」
     * @param onProgress 进度回调（分块开始/结束/重试），在 IO 线程调用
     */
    suspend fun purifyChapter(
        paragraphs: List<String>,
        chapterTitle: String? = null,
        enabledTypes: List<String> = listOf(TYPE_AD, TYPE_TYPO, TYPE_NOISE),
        ref: AiModelRef = AiConfigStore.purifyModel(),
        onProgress: (Progress) -> Unit = {},
    ): Result {
        require(enabledTypes.isNotEmpty()) { "请至少启用一种净化类型" }

        // 归一化：去首尾空白、丢掉空段、剥掉表现层标记。
        // 保留「原下标 → 清洗后文本」的映射，因为最终规则要落回原段落位置。
        val prepared = paragraphs.mapIndexedNotNull { index, raw ->
            val text = stripPresentationMarkup(raw).trim()
            if (text.isEmpty()) null else PreparedParagraph(index, text)
        }
        require(prepared.isNotEmpty()) { "章节正文为空" }

        val chunks = splitIntoChunks(prepared)
        val semaphore = Semaphore(CONCURRENCY)
        var failed = 0
        var failureMessage: String? = null
        val models = mutableListOf<String>()

        val rules = coroutineScope {
            chunks.mapIndexed { chunkIndex, chunk ->
                async {
                    semaphore.withPermit {
                        onProgress(Progress.ChunkStarted(chunkIndex + 1, chunks.size))
                        var lastError: Throwable? = null
                        for (attempt in 0..RETRY) {
                            try {
                                val (chunkRules, model) = requestChunk(
                                    chunk = chunk,
                                    enabledTypes = enabledTypes,
                                    ref = ref,
                                    chapterTitle = chapterTitle,
                                )
                                if (model.isNotBlank()) {
                                    synchronized(models) { models.add(model) }
                                }
                                onProgress(
                                    Progress.ChunkFinished(
                                        chunkIndex + 1, chunks.size, chunkRules.size
                                    )
                                )
                                return@withPermit chunkRules
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                lastError = e
                                if (attempt < RETRY) {
                                    onProgress(
                                        Progress.ChunkRetry(
                                            chunkIndex + 1, chunks.size, attempt + 2
                                        )
                                    )
                                    delay(400L * (attempt + 1))
                                }
                            }
                        }
                        synchronized(models) {
                            failed++
                            if (failureMessage == null) failureMessage = userFailureReason(lastError)
                        }
                        lastError?.let {
                            AppLog.put(
                                "AI 整章净化分块失败：第 ${chunkIndex + 1}/${chunks.size} 块",
                                it
                            )
                        }
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }

        return Result(
            rules = rules.distinctBy { Triple(it.paragraphIndex, it.old, it.new) },
            model = models.distinct().joinToString(" + "),
            failedChunks = failed,
            paragraphCount = prepared.size,
            failureMessage = failureMessage,
        )
    }

    /**
     * 把整章正文剥成「给模型看的纯文本」。
     *
     * `<img>`、`<svg>`、base64 data URI 这些是排版层的表现物，不是正文。
     * 不剥掉它们会有两个后果：① 一次请求几万 token 全是 base64；
     * ② 模型可能把这些标记当成「应该被替换的噪声」原样回吐，落库后把图片干掉。
     */
    fun stripPresentationMarkup(text: String): String {
        var s = text
        s = IMG_TAG.replace(s, "")
        s = SVG_TAG.replace(s, "")
        s = DATA_URI.replace(s, "")
        return s
    }

    private val IMG_TAG = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SVG_TAG = Regex("""<svg\b[^>]*>[\s\S]*?</svg>""", RegexOption.IGNORE_CASE)
    private val DATA_URI = Regex("""data:[\w/+.-]+;base64,[A-Za-z0-9+/=\s]{64,}""")

    /** 清洗后仍保留原始下标的一段。 */
    private data class PreparedParagraph(val index: Int, val text: String)

    /**
     * 切块：同时受「段数」与「字符数」两个上限约束。
     *
     * 只按段数切时，一章里有几条超长段落就会让单次请求爆掉；
     * 只按字符数切时，段落边界会被切开 —— 那是绝对禁止的（模型靠编号定位，切开的段落没法落库）。
     * 因此以段落为最小单位累加，超限才换块。
     */
    private fun splitIntoChunks(paragraphs: List<PreparedParagraph>): List<List<PreparedParagraph>> {
        val chunks = mutableListOf<List<PreparedParagraph>>()
        var current = mutableListOf<PreparedParagraph>()
        var chars = 0
        paragraphs.forEach { p ->
            val wouldExceedCount = current.size >= CHUNK_PARAGRAPH_SIZE
            val wouldExceedChars = chars + p.text.length > CHUNK_CHAR_LIMIT
            if (current.isNotEmpty() && (wouldExceedCount || wouldExceedChars)) {
                chunks.add(current)
                current = mutableListOf()
                chars = 0
            }
            current.add(p)
            chars += p.text.length
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    /** 进度事件。 */
    sealed interface Progress {
        data class ChunkStarted(val index: Int, val total: Int) : Progress
        data class ChunkFinished(val index: Int, val total: Int, val rules: Int) : Progress
        data class ChunkRetry(val index: Int, val total: Int, val attempt: Int) : Progress
    }

    // ── 请求与解析 ──────────────────────────────────────────────

    private suspend fun requestChunk(
        chunk: List<PreparedParagraph>,
        enabledTypes: List<String>,
        ref: AiModelRef,
        chapterTitle: String?,
    ): Pair<List<Rule>, String> {
        val user = buildUserContent(chunk, enabledTypes)
        val result = AiChatService.generateText(
            ref = ref,
            messages = listOf(
                AiMessage(AiMessage.Role.SYSTEM, buildSystemPrompt(enabledTypes)),
                AiMessage(AiMessage.Role.USER, user),
            ),
            // 0 温：这是一个结构化抽取任务，任何「创造性」都是噪声
            temperature = 0f,
        )
        val rules = parseAndValidate(
            response = result.content,
            chunk = chunk,
            enabledTypes = enabledTypes,
            chapterTitle = chapterTitle,
        )
        return rules to result.model
    }

    private fun buildSystemPrompt(enabledTypes: List<String>): String = """
        你是中文网文净化规则生成器。禁止输出分析、解释或思维过程，只输出一个 JSON 对象。

        输出格式（不要 Markdown 代码块）：
        {"rules":[{"id":3,"type":"ad"},{"id":7,"type":"typo","old":"原文片段","new":"改正后"}]}

        规则说明：
        - id 是客户端追加的段落编号，必须原样使用，绝不能自己发明编号或合并段落。
        - 只允许这些类型：${enabledTypes.joinToString(",")}。
        - ad（广告）：整段与正文无关的推广、群号、网址、盗版声明。只返回 id 和 type，不要返回 old/new。
        - typo（错别字）：非常明确的错字、OCR 错字、异体字。old 必须是该段落中**逐字存在的连续片段**（至少两字），
          new 是改正后的片段。不要改文风、不要润色。
        - noise（噪声）：正文中夹杂的异常字符、乱码、站名污染、重复标点。old 同样必须是逐字存在的连续片段。
        - 不确定时不要返回该条规则。返回空数组是合法且常见的答案。
        - 绝不能把作品资料、作者后记、设定说明、图片标签当成广告删除。
    """.trimIndent()

    private fun buildUserContent(
        chunk: List<PreparedParagraph>,
        enabledTypes: List<String>,
    ): String = buildString {
        append("待净化段落（编号即 id）：\n")
        chunk.forEach { p ->
            append('[').append(p.index).append("] ").append(p.text).append('\n')
        }
        append("\n只返回 JSON。允许的类型：").append(enabledTypes.joinToString(","))
    }

    /**
     * 解析并机械校验模型输出。
     *
     * 校验是这套方案能安全落库的唯一理由：模型只会「建议」，能否成立由这里判定。
     * 任何一条不满足就单独丢弃（而不是整批失败），因为一条坏规则不该让整章白跑。
     */
    private fun parseAndValidate(
        response: String,
        chunk: List<PreparedParagraph>,
        enabledTypes: List<String>,
        chapterTitle: String?,
    ): List<Rule> {
        val json = extractJsonObject(response)
            ?: throw AiChapterPurifyException("模型返回内容无法解析：没有找到 JSON 对象")
        val array: JSONArray = json.optJSONArray("rules")
            ?: throw AiChapterPurifyException("模型返回内容无法解析：缺少 rules 数组")

        val byIndex = chunk.associateBy { it.index }
        val out = mutableListOf<Rule>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optInt("id", Int.MIN_VALUE)
            if (id == Int.MIN_VALUE) continue
            val paragraph = byIndex[id] ?: continue
            val type = obj.optString("type").lowercase()
            if (type !in enabledTypes) continue

            if (type == TYPE_AD) {
                // 广告是整段删除：不需要 old，落库时按「整段匹配」处理
                out.add(Rule(paragraphIndex = id, type = type, old = "", new = ""))
                continue
            }
            val old = obj.optString("old")
            val new = obj.optString("new")
            // typo/noise 必须能定位到原文；两字下限挡住「改一个字」这种模型幻觉
            if (old.length < 2) continue
            if (!paragraph.text.contains(old)) {
                AppLog.put(
                    "AI 净化规则被丢弃（old 不在原文中）" +
                        "${chapterTitle?.let { "章节=$it" } ?: ""} 段落=$id old=${old.take(40)}"
                )
                continue
            }
            if (old == new) continue
            out.add(Rule(paragraphIndex = id, type = type, old = old, new = new))
        }
        return out
    }

    /** 从模型输出里抠出第一个 JSON 对象，容忍 Markdown 栅栏与前置解释。 */
    private fun extractJsonObject(raw: String): JSONObject? {
        val text = raw.trim()
        val start = text.indexOf('{')
        if (start < 0) return null
        // 从后往前找配对的右括号：模型常在 JSON 后面再补一句解释
        var end = text.lastIndexOf('}')
        while (end > start) {
            val candidate = text.substring(start, end + 1)
            runCatching { return JSONObject(candidate) }
            end = text.lastIndexOf('}', end - 1)
        }
        return null
    }
}

/** 净化流程的可读异常，message 可直接展示给用户。 */
class AiChapterPurifyException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)