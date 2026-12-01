package io.legado.app.help.ai

import io.legado.app.constant.AppLog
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
 * 净化结果的类型。
 *
 * 只保留两种：真正需要动文本的场合跑不出这两类。
 * 阅读C 里的 noise/typo 二分是因为它的规则引擎要分视图比对；
 * 蝶书直接对段落做「删 / 换」，类型只用于展示与统计，不参与匹配，
 * 少一层概念就少一处对不齐的机会。
 */
enum class PurifyRuleType {
    /** 整段删除：广告、推广、求票、正文外的杂项 */
    DELETE,

    /** 段内替换：错别字、乱码、OCR 噪声 */
    REPLACE,
}

/**
 * 一条净化规则。
 *
 * @param paragraphIndex 目标段落下标（0 基），章节净化时由客户端编号下发
 * @param type 规则类型
 * @param old 原文片段，REPLACE 必填且必须是该段落的连续子串
 * @param new 替换文本，REPLACE 用；DELETE 忽略
 * @param reason 模型给的理由，仅用于预览展示
 */
data class PurifyRule(
    val paragraphIndex: Int,
    val type: PurifyRuleType,
    val old: String = "",
    val new: String = "",
    val reason: String = "",
)

/** 章节净化的进度事件，UI 用它画进度而不是干等。 */
sealed interface PurifyProgress {
    /** 开始处理第 index 个分块（1 基） */
    data class ChunkStarted(val index: Int, val total: Int) : PurifyProgress

    /** 某个分块拿到结果 */
    data class ChunkFinished(val index: Int, val total: Int, val rules: Int) : PurifyProgress

    /** 某个分块重试 */
    data class ChunkRetry(val index: Int, val total: Int, val attempt: Int) : PurifyProgress
}

/** 章节净化结果。 */
data class PurifyResult(
    val rules: List<PurifyRule>,
    val paragraphs: List<String>,
    val model: String,
    val failedChunks: Int = 0,
) {
    val deleteCount: Int get() = rules.count { it.type == PurifyRuleType.DELETE }
    val replaceCount: Int get() = rules.count { it.type == PurifyRuleType.REPLACE }

    /** 把规则应用到段落上，返回净化后的段落。 */
    fun applyTo(): List<String> {
        val deleted = rules.filter { it.type == PurifyRuleType.DELETE }
            .mapNotNull { it.paragraphIndex }
            .toSet()
        val replaces = rules.filter { it.type == PurifyRuleType.REPLACE }
            .groupBy { it.paragraphIndex }
        return paragraphs.mapIndexedNotNull { index, text ->
            if (index in deleted) return@mapIndexedNotNull null
            val rules = replaces[index] ?: return@mapIndexedNotNull text
            var output = text
            for (rule in rules) {
                if (rule.old.isNotEmpty()) {
                    output = output.replace(rule.old, rule.new)
                }
            }
            output.ifBlank { null }
        }
    }

    /** 净化的净变化字符数（可正可负），预览里给人一个直观量级。 */
    val charDelta: Int by lazy {
        val before = paragraphs.sumOf { it.length }
        val after = applyTo().sumOf { it.length }
        after - before
    }
}

/**
 * AI 净化。
 *
 * 两种入口：
 * - [purifyText]：单段/选中文本净化，直接文本进出，不涉及规则；
 * - [purifyChapter]：整章批量净化，模型返回规则数组，客户端校验后应用。
 *
 * 为什么章节净化不直接让模型「返回净化后的全文」：
 * 模型一旦改写整章，很容易顺手改标点、并段、丢内容，而用户无从察觉。
 * 让它只报「哪段删、哪个词换成什么」，再由客户端逐条校验（old 必须是原文子串、
 * 段落下标必须在范围内），改动范围就完全可控，出错也能定位到具体一条规则。
 */
object AiPurifyHelper {

    /** 单次净化输入上限（字符）。超长会被截断提示，而不是硬塞导致模型截断输出。 */
    const val MAX_TEXT_LENGTH = 6000

    /** 章节净化每块的段落数上限。 */
    private const val CHAPTER_CHUNK_SIZE = 12

    /** 章节净化并发数。 */
    private const val CHAPTER_CONCURRENCY = 2

    /** 章节净化单块重试次数。 */
    private const val CHAPTER_RETRY = 1

    /**
     * 净化一段文本。
     *
     * @throws AiChatException 模型调用失败
     * @throws IllegalArgumentException 输入为空或超长
     */
    suspend fun purifyText(text: String, ref: AiModelRef = AiConfigStore.purifyModel()): String {
        val source = normalize(text)
        require(source.isNotEmpty()) { "待净化文本为空" }
        require(source.length <= MAX_TEXT_LENGTH) {
            "文本过长（${source.length} 字），单次上限 $MAX_TEXT_LENGTH 字，请分段选择"
        }
        val result = AiChatService.generateText(
            ref = ref,
            messages = listOf(
                AiMessage(AiMessage.Role.SYSTEM, TEXT_PURIFY_SYSTEM),
                AiMessage(AiMessage.Role.USER, source),
            ),
            temperature = 0f,
        )
        val cleaned = normalize(result.content)
        check(cleaned.isNotEmpty()) { "模型返回了空内容" }
        return cleaned
    }

    /**
     * 净化整章。
     *
     * @param paragraphs 原始段落（不含空段）
     * @param chapterTitle 章节标题，仅用于日志与提示，不参与净化
     * @param onProgress 进度回调，在 IO 线程调用
     */
    suspend fun purifyChapter(
        paragraphs: List<String>,
        chapterTitle: String? = null,
        ref: AiModelRef = AiConfigStore.purifyModel(),
        onProgress: (PurifyProgress) -> Unit = {},
    ): PurifyResult {
        val source = paragraphs.map { normalize(it) }.filter { it.isNotEmpty() }
        require(source.isNotEmpty()) { "章节正文为空" }

        // 按下标切片，切片之间互不影响，模型也不可能跨块合并改动
        val chunks = source.chunked(CHAPTER_CHUNK_SIZE)
        val semaphore = Semaphore(CHAPTER_CONCURRENCY)
        var failedChunks = 0
        val models = mutableListOf<String>()

        val results = coroutineScope {
            chunks.mapIndexed { chunkIndex, chunk ->
                async {
                    semaphore.withPermit {
                        onProgress(PurifyProgress.ChunkStarted(chunkIndex + 1, chunks.size))
                        // 该块在整章里的起始段落下标，用它把模型返回的块内编号还原成全局编号
                        val offset = chunkIndex * CHAPTER_CHUNK_SIZE
                        var lastError: Throwable? = null
                        for (attempt in 0..CHAPTER_RETRY) {
                            try {
                                val result = requestChunk(
                                    chunk = chunk,
                                    offset = offset,
                                    chapterTitle = chapterTitle,
                                    ref = ref,
                                )
                                synchronized(models) {
                                    if (result.model.isNotBlank()) models.add(result.model)
                                }
                                onProgress(
                                    PurifyProgress.ChunkFinished(
                                        chunkIndex + 1, chunks.size, result.rules.size
                                    )
                                )
                                return@withPermit result.rules
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                lastError = e
                                if (attempt < CHAPTER_RETRY) {
                                    onProgress(
                                        PurifyProgress.ChunkRetry(
                                            chunkIndex + 1, chunks.size, attempt + 2
                                        )
                                    )
                                    delay(400L * (attempt + 1))
                                }
                            }
                        }
                        // 单块彻底失败不拖垮整章：记下来，最终结果里告知用户
                        synchronized(models) { failedChunks++ }
                        if (lastError != null) {
                            AppLog.put(
                                "AI 章节净化分块失败：第 ${chunkIndex + 1}/${chunks.size} 块",
                                lastError
                            )
                        }
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }

        return PurifyResult(
            rules = results,
            paragraphs = source,
            model = models.distinct().joinToString(" + "),
            failedChunks = failedChunks,
        )
    }

    private suspend fun requestChunk(
        chunk: List<String>,
        offset: Int,
        chapterTitle: String?,
        ref: AiModelRef,
    ): PurifyResult {
        val userContent = buildString {
            if (!chapterTitle.isNullOrBlank()) {
                append("章节：").append(normalize(chapterTitle)).append('\n')
            }
            append("正文段落（编号为段落下标）：\n")
            chunk.forEachIndexed { localIndex, text ->
                append('[').append(offset + localIndex).append("] ").append(text).append('\n')
            }
        }
        val result = AiChatService.generateText(
            ref = ref,
            messages = listOf(
                AiMessage(AiMessage.Role.SYSTEM, CHAPTER_PURIFY_SYSTEM),
                AiMessage(AiMessage.Role.USER, userContent),
            ),
            temperature = 0f,
        )
        val rules = parseRules(result.content, offset, chunk)
        return PurifyResult(
            rules = rules,
            paragraphs = chunk,
            model = result.model,
        )
    }

    /**
     * 解析并逐条校验模型返回的规则。
     *
     * 校验是不信任模型的那一半：编号越界、old 不是原文子串、new 与 old 相同，
     * 一律丢弃。宁可少净化几处，也不能把正文改坏。
     */
    private fun parseRules(raw: String, offset: Int, chunk: List<String>): List<PurifyRule> {
        val json = extractJsonObject(raw) ?: run {
            AppLog.put("AI 净化返回非 JSON：${raw.take(300)}")
            return emptyList()
        }
        val array: JSONArray = json.optJSONArray("rules") ?: return emptyList()
        val rules = mutableListOf<PurifyRule>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val index = item.optInt("id", -1)
            if (index < offset || index >= offset + chunk.size) continue
            val localIndex = index - offset
            val sourceText = chunk.getOrNull(localIndex)
            val typeText = item.optString("type").lowercase()
            when {
                typeText == "delete" || typeText == "ad" -> {
                    rules.add(PurifyRule(index, PurifyRuleType.DELETE, reason = item.optString("reason")))
                }

                typeText == "replace" || typeText == "typo" || typeText == "noise" -> {
                    val old = item.optString("old")
                    val new = item.optString("new")
                    if (old.isEmpty() || old == new) continue
                    // old 必须是该段落原文的连续子串，否则这条规则是模型臆造的
                    if (sourceText != null && !sourceText.contains(old)) continue
                    rules.add(
                        PurifyRule(
                            paragraphIndex = index,
                            type = PurifyRuleType.REPLACE,
                            old = old,
                            new = new,
                            reason = item.optString("reason"),
                        )
                    )
                }
            }
        }
        return rules
    }

    /** 从模型输出里抠出第一个 JSON 对象，容忍 Markdown 栅栏和前置解释。 */
    private fun extractJsonObject(raw: String): JSONObject? {
        val text = AiChatService.stripReasoningBlocks(raw).trim()
        if (text.startsWith("{")) {
            runCatching { return JSONObject(text) }
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }

    private fun normalize(text: String): String {
        return text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }

    /**
     * 单段净化系统提示。
     *
     * 写死的部分是「协议」：只输出正文、不解释、不套 Markdown。
     * 这类约束必须放在 system 而不是 user，否则模型很容易在回答里加一句
     * 「好的，以下是净化后的内容：」，那句话会被当成正文念出来。
     */
    private val TEXT_PURIFY_SYSTEM = """
        你是正文净化器。任务：删掉广告、推广、求票、作者的话、站点水印、乱码与 OCR 噪声，纠正明显错别字。
        硬性要求：
        1. 只输出净化后的正文，不要任何解释、前言、后记。
        2. 不要输出 Markdown、代码块、JSON 或标签。
        3. 不要改写文风，不要合并或拆分段落，不要增删情节内容。
        4. 若原文已经干净，原样返回。
    """.trimIndent()

    /**
     * 章节净化系统提示。
     *
     * 输出是规则数组而不是全文，理由见类注释。
     * `id` 用客户端下发的段落下标，模型只负责指出「哪段有问题」，不负责重新排版。
     */
    private val CHAPTER_PURIFY_SYSTEM = """
        你是正文净化规则生成器。禁止输出分析、解释或思维过程，只输出一个 JSON 对象。
        输出格式（不要 Markdown 栅栏）：
        {"rules":[{"id":12,"type":"delete","reason":"广告"},{"id":15,"type":"replace","old":"错字原文","new":"正确写法"}]}
        规则说明：
        1. id 必须使用用户输入里方括号中的段落下标，不得合并段落，不得编造不存在的编号。
        2. type=delete 表示整段删除（广告、推广、求票、作者的话、站点水印）。此类型不需要 old/new。
        3. type=replace 表示段内替换。old 必须是该段落里逐字存在的连续片段，new 是替换后的文本。
        4. 只处理明显问题：错别字、乱码、OCR 噪声、插入的广告词。不要润色文风，不要改写剧情。
        5. 不确定就不要返回该条规则。没有问题时返回 {"rules":[]}。
        6. 禁止把 HTML 标签、图片地址、base64、SVG 当作规则内容。
    """.trimIndent()
}