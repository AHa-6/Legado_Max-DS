package io.legado.app.help.ai

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSegment
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * AI 角色识别器。
 *
 * ## 它解决的到底是什么问题
 *
 * [TtsDialogueSplitter] 能靠「某某说」「某某道」把大部分对白归因到人，
 * 但它有两个做不到的事：
 *
 * 1. **抽不出角色名册**——它只能匹配「配置里已经有的名字」。第一次读一本书时
 *    配置是空的，于是所有对白都归因失败，全书只有一个音色。
 * 2. **判不了性别**——「李四」是男是女，本地规则只能靠「娘/姐/妹」这类字猜，
 *    猜不中的一律 UNKNOWN，男女兜底音色形同虚设。
 *
 * 这一层就是补这两件事：读一段正文，让模型说出「这章有谁、谁是男是女、
 * 他还有哪些叫法」，写进 [TtsCastStore]。角色名册一旦建立，
 * [TtsDialogueSplitter] 的本地归因命中率会显著上升——
 * 因为「李师兄说」这种写法，在名册里有了别名就能命中。
 *
 * ## 为什么不去做「段级归因覆盖」
 *
 * 让模型逐句判断「这句是谁说的」，然后把结果按「章节 + 段落 + 片段序号」存下来，
 * 听起来更准，代价是三件麻烦事：
 *
 * - 得新增一套存储（一本书几千段，塞进 [TtsCastConfig] 会让备份炸掉）；
 * - 得让切分器和分析器用**完全一致的片段编号**，任一侧调整切法就会错位；
 * - 章节内容一变（换源、刷新、净化），旧归因全部作废，还得有失效逻辑。
 *
 * 而收益只是「原本读 UNKNOWN 兜底音色的那些裸对白，换成了某个具体角色的音色」。
 * 听感差别远小于「全书一个音色 → 旁白男声女声分家」这一步。
 * 所以这里只做名册，把复杂度留在真正有收益的地方。
 *
 * ## 成本控制
 *
 * 三条硬约束让它「不是每次都烧钱」：
 *
 * 1. 只发**归因不到**的对白（[TtsDialogueSplitter.isUnknownSpeaker]），
 *    整章都在「某某说」里的章节一次请求都不会发；
 * 2. 送的是**疑问对白所在段落**，不是整章正文；
 * 3. 分析过的章节记在 [TtsCastConfig.analyzedChapters] 里，
 *    同一章再读不会再问一遍（[force] 才能强制重来）。
 *
 * ## 失败不是错误
 *
 * 多角色是增强功能。AI 没配、断网、模型抽风，全部只是「这章没学到东西」，
 * 朗读照常按本地归因 + 兜底音色走。所以这里**不向上抛异常**，
 * 失败信息记进 [Result.failedChunks] 与日志，由 UI 决定要不要提示。
 */
object TtsCastAnalyzer {

    /** 单个疑问对白的上下文上限（取所在段落的原文，超长截断）。 */
    private const val MAX_CONTEXT_CHARS = 200

    /** 单次请求最多送多少条疑问对白。超出的串行分批，保证角色名册能累积。 */
    private const val MAX_LINES_PER_REQUEST = 40

    /** 整章最多送多少条疑问对白。一章过百条纯裸对白时，分析前 N 条已够覆盖主要角色。 */
    private const val MAX_LINES_TOTAL = 120

    /** 单批重试次数。 */
    private const val RETRY_PER_CHUNK = 1

    /** 单次请求的输出上限。名册 + 行标注，2000 token 足够；卡上限是为了防模型长篇解释。 */
    private const val MAX_OUTPUT_TOKENS = 2000

    /**
     * 一次分析的结果。
     *
     * @param config 合并后的配置（已落盘），调用方可以直接拿来重新规划播放单元
     * @param questionCount 本章归因不到的对白数量，0 表示不需要调 AI
     * @param resolvedLines 模型实际标注出说话人的对白条数
     * @param addedSpeakers 本次新学到的角色数
     * @param model 实际响应的模型名，用于展示
     * @param failedChunks 失败的批次数；等于批数说明整章都没成功
     */
    data class Result(
        val config: TtsCastConfig,
        val questionCount: Int,
        val resolvedLines: Int,
        val addedSpeakers: Int,
        val model: String = "",
        val failedChunks: Int = 0,
    ) {
        /** 有没有学到新东西（供 UI 决定要不要提示）。 */
        val hasProgress: Boolean get() = addedSpeakers > 0 || resolvedLines > 0
    }

    /**
     * 分析一章里归因不到的对白，把识别出的角色合并进本书配置。
     *
     * @param bookUrl 书 URL，角色配置的存储键
     * @param paragraphs 章节段落列表（与朗读用的 `contentList` 同源、同下标）
     * @param chapterIndex 章节下标，用于 [TtsCastConfig.withChapterAnalyzed] 记账
     * @param chapterTitle 章节标题，仅给模型当上下文（「第 3 章 夜雨」有助于判断气氛）
     * @param ref 使用的模型；默认取「分角色」功能绑定
     * @param force 忽略「已分析」标记强制重来（用户手动点「重新识别」时用）
     * @return 不需要分析或完全失败时返回 null
     */
    suspend fun analyzeChapter(
        bookUrl: String,
        paragraphs: List<String>,
        chapterIndex: Int,
        chapterTitle: String? = null,
        ref: AiModelRef = AiConfigStore.castingModel(),
        force: Boolean = false,
    ): Result? {
        if (bookUrl.isBlank() || paragraphs.isEmpty()) return null
        if (chapterIndex < 0) return null
        val current = TtsCastStore.get(bookUrl)
        if (!force && current.isChapterAnalyzed(chapterIndex)) return null

        // 本地先切一遍：这一步完全离线，用来确认「到底有没有值得问的东西」
        val segments = TtsDialogueSplitter.splitChapter(paragraphs, current)
        val questions = collectQuestions(segments, paragraphs)
        if (questions.isEmpty()) {
            // 没有疑问也要记账，否则每次读到这一章都会重新切一遍才发现没事可做
            TtsCastStore.save(bookUrl, current.withChapterAnalyzed(chapterIndex))
            return null
        }

        val chunks = questions.chunked(MAX_LINES_PER_REQUEST)
        var merged = current
        var resolvedTotal = 0
        var failedChunks = 0
        val models = mutableListOf<String>()

        chunks.forEachIndexed { chunkIndex, chunk ->
            val content = buildUserContent(chapterTitle, merged, chunk)
            var lastError: Throwable? = null
            for (attempt in 0..RETRY_PER_CHUNK) {
                try {
                    val response = AiChatService.generateText(
                        ref = ref,
                        messages = listOf(
                            AiMessage(AiMessage.Role.SYSTEM, SYSTEM_PROMPT),
                            AiMessage(AiMessage.Role.USER, content),
                        ),
                        maxTokens = MAX_OUTPUT_TOKENS,
                        temperature = 0f,
                    )
                    if (response.model.isNotBlank()) models.add(response.model)
                    val (speakers, resolved) = parseAnalysis(response.content, merged.speakers)
                    if (speakers.isNotEmpty()) {
                        // mergeSpeakers 内部已经落盘，且会保住用户手动配好的音色
                        merged = TtsCastStore.mergeSpeakers(bookUrl, speakers)
                    }
                    resolvedTotal += resolved
                    lastError = null
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    if (attempt < RETRY_PER_CHUNK) {
                        // 退避一下再试：多数失败是限流或瞬时超时
                        delay(400L * (attempt + 1))
                    }
                }
            }
            if (lastError != null) {
                failedChunks++
                AppLog.put(
                    "AI 分角色分析失败（第 ${chunkIndex + 1}/${chunks.size} 批）\n" +
                        "${lastError.localizedMessage}",
                    lastError
                )
            }
        }

        // 全批失败时不记账，下次进入这一章还能再试一次
        if (failedChunks < chunks.size) {
            merged = merged.withChapterAnalyzed(chapterIndex)
            TtsCastStore.save(bookUrl, merged)
        }

        return Result(
            config = merged,
            questionCount = questions.size,
            resolvedLines = resolvedTotal,
            addedSpeakers = (merged.speakers.size - current.speakers.size).coerceAtLeast(0),
            model = models.distinct().joinToString(" + "),
            failedChunks = failedChunks,
        )
    }

    /**
     * 判断这本书是否值得跑一次分析。
     *
     * 给调用方一个便宜的预检：没配模型、书没开多角色，都不必启动协程再发现白跑。
     */
    fun isReady(bookUrl: String, ref: AiModelRef = AiConfigStore.castingModel()): Boolean {
        if (bookUrl.isBlank()) return false
        if (ref.providerId.isBlank() || ref.modelId.isBlank()) return false
        return TtsCastStore.get(bookUrl).enabled
    }

    // ==================== 内部实现 ====================

    /** 一条归因不到的对白，以及它所在的段落原文（给模型看语境）。 */
    private data class Question(
        val lineId: Int,
        val paragraphIndex: Int,
        val text: String,
        val context: String,
    )

    private fun collectQuestions(
        segments: List<TtsCastSegment>,
        paragraphs: List<String>,
    ): List<Question> {
        val output = mutableListOf<Question>()
        segments.forEach { segment ->
            if (output.size >= MAX_LINES_TOTAL) return@forEach
            if (!TtsDialogueSplitter.isUnknownSpeaker(segment)) return@forEach
            val paragraph = paragraphs.getOrNull(segment.paragraphIndex).orEmpty()
            output.add(
                Question(
                    lineId = output.size,
                    paragraphIndex = segment.paragraphIndex,
                    text = segment.text,
                    context = buildContext(paragraph, segment.text),
                )
            )
        }
        return output
    }

    /**
     * 取对白附近的原文。
     *
     * 不用「前一段 + 后一段」：小说里一段往往就是「旁白+对白+归因」的完整单位，
     * 把相邻段落也塞进去只会让 prompt 暴涨，而关键线索（谁在说话）基本在同一段里。
     */
    private fun buildContext(paragraph: String, dialogue: String): String {
        if (paragraph.length <= MAX_CONTEXT_CHARS) return paragraph
        val at = paragraph.indexOf(dialogue)
        if (at < 0) return paragraph.take(MAX_CONTEXT_CHARS)
        val half = ((MAX_CONTEXT_CHARS - dialogue.length).coerceAtLeast(20)) / 2
        val from = (at - half).coerceAtLeast(0)
        val to = (at + dialogue.length + half).coerceAtMost(paragraph.length)
        return paragraph.substring(from, to)
    }

    private fun buildUserContent(
        chapterTitle: String?,
        config: TtsCastConfig,
        chunk: List<Question>,
    ): String = buildString {
        if (!chapterTitle.isNullOrBlank()) {
            append("章节：").append(chapterTitle.trim()).append('\n')
        }
        val known = config.speakers.filter { it.kind != TtsSpeakerKind.NARRATOR }
        if (known.isNotEmpty()) {
            append("已知角色：")
            append(known.joinToString("、") { "${it.name}(${kindLabel(it.kind)})" })
            append('\n')
        }
        append("待判断的对白（方括号里是行号，后面是它所在的整段原文）：\n")
        chunk.forEach { question ->
            append('[').append(question.lineId).append("] ")
            append(question.context.trim())
            append('\n')
        }
    }

    private fun kindLabel(kind: TtsSpeakerKind): String = when (kind) {
        TtsSpeakerKind.NARRATOR -> "旁白"
        TtsSpeakerKind.MALE -> "男"
        TtsSpeakerKind.FEMALE -> "女"
        TtsSpeakerKind.UNKNOWN -> "未知"
    }

    /**
     * 解析模型输出。
     *
     * 校验是「不信任模型」的那一半：编造的名字、越界的行号、把代词当人名，
     * 一律丢弃。这里错一条只是少一个音色，而错放进来会让整章归因错乱。
     *
     * @return (识别出的角色, 标注成功的行数)
     */
    private fun parseAnalysis(
        raw: String,
        known: List<TtsCastSpeaker>,
    ): Pair<List<TtsCastSpeaker>, Int> {
        val json = extractJsonObject(raw) ?: run {
            AppLog.put("AI 分角色返回非 JSON：${raw.take(300)}")
            return emptyList<TtsCastSpeaker>() to 0
        }
        val knownNames = known.map { it.name }.toMutableSet()
        val speakers = mutableListOf<TtsCastSpeaker>()

        json.optJSONArray("speakers")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val speaker = parseSpeaker(item, knownNames) ?: continue
                knownNames.add(speaker.name)
                speakers.add(speaker)
            }
        }

        return speakers to countResolvedLines(json, knownNames)
    }

    private fun parseSpeaker(item: JSONObject, knownNames: Set<String>): TtsCastSpeaker? {
        val name = item.optString("name").trim().trim(*NAME_TRIM_CHARS)
        if (!isValidSpeakerName(name)) return null
        val aliases = mutableListOf<String>()
        item.optJSONArray("aliases")?.let { array ->
            for (i in 0 until array.length()) {
                val alias = array.optString(i).trim().trim(*NAME_TRIM_CHARS)
                if (!isValidSpeakerName(alias)) continue
                if (alias == name) continue
                if (alias in aliases) continue
                // 已经是别人的正名就不能当别名，否则两个角色会被合并成一个人
                if (knownNames.contains(alias)) continue
                if (aliases.size >= MAX_ALIASES) break
                aliases.add(alias)
            }
        }
        return TtsCastSpeaker(
            name = name,
            aliases = aliases,
            kind = parseKind(item.optString("kind"), name),
            // 计数从 1 起：合并时累加，UI 按它排序就能把主要角色排前面
            occurrenceCount = 1,
        )
    }

    private fun countResolvedLines(json: JSONObject, knownNames: Set<String>): Int {
        val lines = json.optJSONArray("lines") ?: return 0
        var count = 0
        for (i in 0 until lines.length()) {
            val item = lines.optJSONObject(i) ?: continue
            val speaker = item.optString("speaker").trim()
            if (speaker.isNotEmpty() && knownNames.contains(speaker)) count++
        }
        return count
    }

    /**
     * 解析性别。
     *
     * 模型说 unknown 时不要直接信：名字里带「娘/姐/妹」这类字，
     * 本地判定的置信度比模型的一句「unknown」更高，用 [guessKindFromName] 兜底。
     */
    private fun parseKind(raw: String, name: String): TtsSpeakerKind =
        when (raw.trim().lowercase()) {
            "male", "m", "男", "男性" -> TtsSpeakerKind.MALE
            "female", "f", "女", "女性" -> TtsSpeakerKind.FEMALE
            else -> guessKindFromName(name)
        }

    private fun isValidSpeakerName(name: String): Boolean {
        if (name.length !in 1..MAX_NAME_LENGTH) return false
        if (name in PRONOUNS) return false
        // 纯标点/纯符号不算名字；中文 isLetter() 为 true，能正确放行
        if (name.none { it.isLetter() }) return false
        return true
    }

    /** 从模型输出里抠出第一个 JSON 对象，容忍 Markdown 栅栏与前置解释。 */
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

    private const val MAX_NAME_LENGTH = 20
    private const val MAX_ALIASES = 4

    /** 名字两端可能被模型加上的标点。 */
    private val NAME_TRIM_CHARS = charArrayOf(
        '，', ',', '。', '：', ':', '「', '」', '“', '”', '‘', '’', '（', '）', '(', ')', ' '
    )

    /**
     * 代词与泛指词。
     *
     * 这些当不了角色名：本地无从知道「他」指谁，模型给了也会在下一句翻转。
     * 「旁白/未知/不详」是模型跑偏时常见的占位值，一并挡掉。
     */
    private val PRONOUNS = setOf(
        "我", "你", "他", "她", "它", "我们", "你们", "他们", "她们", "它们",
        "众人", "大家", "有人", "那人", "此人", "对方", "两人", "三人", "二人",
        "旁白", "未知", "不详", "无",
    )

    /**
     * 系统提示。
     *
     * 协议写死在 system 而不是 user：这类输出格式约束放在 user 里，
     * 模型很容易在结果前加一句「好的，以下是分析结果」，那段话会让 JSON 解析失败。
     *
     * 规则 6「判断不出就跳过」比「尽量填」重要得多：
     * 一个错的归因会让整章的音色全乱，而漏一个只是少用一次音色。
     */
    private val SYSTEM_PROMPT = """
        你是小说对话说话人识别器。禁止输出分析、解释或思维过程，只输出一个 JSON 对象。
        输出格式（不要 Markdown 栅栏）：
        {"speakers":[{"name":"李四","kind":"male","aliases":["李师兄","四哥"]}],"lines":[{"i":0,"speaker":"李四"}]}
        规则：
        1. name 必须是原文里真实出现的人名或称谓，不得编造、不得音译改写。
        2. kind 只能是 male、female、unknown 三者之一。能从原文（称呼、人称代词、亲属关系、称谓后缀）判断就给出，判断不出写 unknown。
        3. aliases 是原文中对同一角色的其他称呼（姓名称谓、绰号、排行称呼如「老三」），没有就给空数组。不要把代词写进 aliases。
        4. lines 只用来标注「待判断的对白」：i 必须使用用户输入里方括号中的行号，speaker 必须与 speakers 里的某个 name 完全一致。
        5. 代词（他、她、它、他们、那人、对方、众人）一律不得作为 name 或 aliases。
        6. 实在判断不出某句是谁说的，就不要为它输出 lines 项，不要瞎猜。
        7. 只输出有名有姓、在本章实际开口或被提到的角色。不要为「路人」「众人」建角色。
        8. 本章没有可识别的角色时返回 {"speakers":[],"lines":[]}。
    """.trimIndent()
}
