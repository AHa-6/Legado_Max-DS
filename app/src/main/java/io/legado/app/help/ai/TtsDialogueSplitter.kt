package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSegment
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsCastSpeakerMatch
import io.legado.app.data.entities.ai.TtsSpeakerKind

/**
 * 把段落切成「旁白 / 对白」片段，并尽量判断每段对白是谁说的。
 *
 * 模型提问、配音与人工纠正按同一份原文定位。边界不依赖名册，分析补入新姓名也不会改变键。
 * 1. 按引号切分，仅在整段结构明确时恢复同向左引号或无引号的姓名发言；
 * 2. 用本地规则猜说话人（「某某说」「某某道」后置/前置归因、上一句说话人延续）；
 * 3. [TtsCastAnalyzer] 按需分批核对尚未检查的对白，并携带有限上下文；
 *    精确归属覆盖本地猜测。模型缺行或批次失败时仍可继续补齐。
 *
 * 这条链路的关键性质：**AI 不可用时功能仍然可用**，继续使用本地归因与兜底音色。
 * 多角色是增强，不是前置依赖。
 */
object TtsDialogueSplitter {

    /** 成对引号。顺序有意义：三引号/书名号在中文小说里极少用于对白，不收。 */
    private val QUOTE_PAIRS = listOf(
        '\u201C' to '\u201D', // “ ”
        '\u300C' to '\u300D', // 「 」
        '\u2018' to '\u2019', // ‘ ’
        '"' to '"',
    )

    // 只接收有明确口语起始的独立发言，不把普通「标题：内容」、混排引号或多个标签当作一整句。
    private val PLAIN_LINE = Regex(
        """[\s　]*([\u3400-\u9FFF]{2,6})[：:][\s　]*([嗯啊哦哎唉诶欸][！？!?…][^“”「」‘’"『』：:\r\n]*)"""
    )
    private val NON_SPEAKER_LABELS = setOf(
        "标题", "章节", "正文", "旁白", "作者", "提示", "公告", "系统", "面板", "属性", "状态", "任务", "当前位置",
        "姓名", "力量", "体质", "速度", "理智", "天赋", "技能", "描述", "等级", "生命", "血量", "专注", "记忆",
        "聊天", "交易", "背包", "地图", "消息", "通知", "奖励", "耐久", "建筑",
    )
    private val LABEL_CONNECTORS = listOf("和", "与", "跟", "以及", "并且")

    /** 说话动词。用于「XXX 说道」这种归因。 */
    private const val SPEECH_VERBS =
        "说|道|问|答|喊|叫|吼|嚷|嘀咕|嘟囔|笑道|冷笑|怒道|低声道|沉声道|" +
            "开口|回答|反问|追问|插嘴|接话|叹道|轻声道|喝道|骂道|念叨|喃喃"

    /**
     * 后置归因：`"……"某某说` / `"……"他说着`。
     *
     * 用 `[^，。！？\n]{1,8}` 限定名字长度：中文人名很少超过 8 字，
     * 放宽会把整句旁白吃进来（比如「他说完就走了，众人面面相觑」）。
     */
    private val POST_ATTRIBUTION = Regex(
        "[，,]?\\s*([^，。！？；：\\n]{1,8}?)(?:又|才|便|就|则)?(?:$SPEECH_VERBS)(?:道|着|了|：|,|，|。|！|？)?\\s*$"
    )

    /**
     * 前置归因：`某某说："……"` 已被前一段末尾捕获，这里处理
     * `某某：`"……"` / `某某说道：`"……"` 的冒号形态。
     */
    private val PRE_ATTRIBUTION = Regex(
        "([^，。！？；：\\n]{1,8}?)(?:$SPEECH_VERBS)?(?:道)?[：:]\\s*$"
    )

    /** 本地规则识别出的角色候选及对白统计，不执行网络请求。 */
    data class LocalDiscovery(
        val speakers: List<TtsCastSpeaker>,
        val dialogueCount: Int,
        val attributedDialogueCount: Int,
    )

    /**
     * 只用章节原文中的明确归因收集角色名。
     *
     * 只收集说话动词或冒号明确标出的姓名，过滤代词与旁白短语；其余归属留给 AI。
     * 收集结果只包含名字和计数，不保存原文。
     */
    fun discoverChapter(
        paragraphs: List<String>,
        config: TtsCastConfig,
    ): LocalDiscovery {
        if (paragraphs.isEmpty()) return LocalDiscovery(emptyList(), 0, 0)
        val occurrences = linkedMapOf<String, Int>()
        var dialogueCount = 0
        paragraphs.forEachIndexed { index, paragraph ->
            val segments = splitWithContext(
                text = paragraph,
                config = config,
                paragraphIndex = index,
                previousSpeaker = null,
                onExplicitSpeaker = { rawName ->
                    val canonicalName = config.matchSpeaker(rawName)?.name ?: rawName
                    occurrences[canonicalName] = (occurrences[canonicalName] ?: 0) + 1
                },
            )
            dialogueCount += segments.count { it.isDialogue }
        }
        return LocalDiscovery(
            speakers = occurrences.map { (name, count) ->
                TtsCastSpeaker(name = name, kind = guessKindFromName(name), occurrenceCount = count)
            },
            dialogueCount = dialogueCount,
            attributedDialogueCount = occurrences.values.sum(),
        )
    }

    /**
     * @param text 原始段落（不含换行）
     * @param config 角色配置，用于把归因文本映射到已知角色
     * @param paragraphIndex 段落下标，写进每个片段
     * @return 按原顺序排列的片段；没有对白时返回单个旁白片段
     */
    fun split(
        text: String,
        config: TtsCastConfig,
        paragraphIndex: Int = 0,
    ): List<TtsCastSegment> = splitWithContext(text, config, paragraphIndex, null)

    /** null 表示没有归因；实例内 speaker 为 null 表示有显式归因但角色未知。 */
    private data class Attribution(
        val rawName: String?,
        val speaker: TtsCastSpeaker?,
    )

    private fun splitWithContext(
        text: String,
        config: TtsCastConfig,
        paragraphIndex: Int,
        previousSpeaker: TtsCastSpeaker?,
        onExplicitSpeaker: ((String) -> Unit)? = null,
    ): List<TtsCastSegment> {
        if (text.isBlank()) return emptyList()
        val segments = mutableListOf<TtsCastSegment>()
        val label = PLAIN_LINE.matchEntire(text)
        if (label != null && isSpeakerLabel(label.groupValues[1])) {
            val body = requireNotNull(label.groups[2])
            val name = normalizeName(label.groupValues[1], config)
            if (name != null) onExplicitSpeaker?.invoke(name)
            appendNarration(segments, text.substring(0, body.range.first), paragraphIndex, 0)
            segments.add(TtsCastSegment(
                text = body.value.trimEnd(),
                speaker = name?.let(config::matchSpeaker),
                paragraphIndex = paragraphIndex,
                isDialogue = true,
                charStartInParagraph = body.range.first,
                dialogueIndex = 0,
            ))
            return segments
        }
        val sameDirection = hasPairedLeftQuotes(text)
        var cursor = 0
        // 上一段对白的说话人。「他说完就沉默了。“……”」这种连续对白靠它归因
        var lastSpeaker: TtsCastSpeaker? = previousSpeaker

        while (cursor < text.length) {
            val open = findNextOpenQuote(text, cursor)
            if (open < 0) {
                val tail = text.substring(cursor)
                appendNarration(segments, tail, paragraphIndex, cursor)
                break
            }
            // 引号前的旁白，可能带前置归因
            val beforeQuote = text.substring(cursor, open)
            val preSpeaker = guessPreAttribution(beforeQuote, config)
            appendNarration(segments, beforeQuote, paragraphIndex, cursor)

            val close = if (sameDirection) text.indexOf('“', open + 1)
                else findCloseQuote(text, open + 1, text[open])
            val quoteEnd = if (close < 0) text.length else close
            val dialogue = text.substring(open + 1, quoteEnd)
            // 引号后的旁白（可能带后置归因，且可能紧接下一个引号）
            val afterStart = if (close < 0) text.length else close + 1
            val afterEnd = findNextOpenQuote(text, afterStart).let {
                if (it < 0) text.length else it
            }
            val afterQuote = text.substring(afterStart, afterEnd)
            // 冒号前缀属于下一个引号，不能拿它给当前对白做后置归因。
            val nextPreAttribution = if (afterEnd < text.length) {
                PRE_ATTRIBUTION.find(afterQuote.trim())
            } else null
            val postText = nextPreAttribution?.let {
                afterQuote.trim().substring(0, it.range.first)
            } ?: afterQuote
            val postSpeaker = guessPostAttribution(postText, config)

            // 显式未知（新名字/代词）阻断上下文继承，留给 AI 补识别。
            val speaker = when {
                postSpeaker != null -> postSpeaker.speaker
                preSpeaker != null -> preSpeaker.speaker
                else -> if (sameDirection) null else lastSpeaker
            }
            if (dialogue.isNotBlank()) {
                (postSpeaker ?: preSpeaker)?.rawName?.let { onExplicitSpeaker?.invoke(it) }
                segments.add(
                    TtsCastSegment(
                        text = dialogue.trim(),
                        speaker = speaker,
                        paragraphIndex = paragraphIndex,
                        isDialogue = true,
                        charStartInParagraph = open + 1 + dialogue.indexOf(dialogue.trim()),
                        inheritedSpeaker = preSpeaker == null && postSpeaker == null && speaker != null,
                    )
                )
                lastSpeaker = speaker
            }
            // 下轮再处理引号后的旁白，保留其对下句的前置归因且避免重复输出。
            cursor = afterStart
        }

        var dialogueIndex = 0
        return segments.filter { it.text.isNotBlank() }.map { segment ->
            if (segment.isDialogue) segment.copy(dialogueIndex = dialogueIndex++) else segment
        }
    }

    /**
     * 批量切分整章的段落列表。
     *
     * 段落之间共享 `lastSpeaker`：一章里连续几段对白往往是同一个人在说，
     * 每段都重新归因会丢掉这个上下文。
     */
    fun splitChapter(
        paragraphs: List<String>,
        config: TtsCastConfig,
    ): List<TtsCastSegment> {
        val output = mutableListOf<TtsCastSegment>()
        var lastSpeaker: TtsCastSpeaker? = null
        paragraphs.forEachIndexed { index, paragraph ->
            val segments = splitWithContext(paragraph, config, index, lastSpeaker)
            output.addAll(segments)
            segments.lastOrNull { it.isDialogue }?.let { lastSpeaker = it.speaker }
        }
        return output
    }

    private fun isSpeakerLabel(name: String): Boolean =
        name !in NON_SPEAKER_LABELS && name !in PRONOUNS &&
            !name.startsWith("系统") && !name.startsWith("公告") &&
            LABEL_CONNECTORS.none { it in name } && ATTRIBUTION_NOISE.none { it in name } &&
            !name.endsWith("说") && !name.endsWith("问") && !name.endsWith("道")

    /** 只有整段每一对都成立才使用同向引号，不能修到一半改变后续片段的坐标。 */
    private fun hasPairedLeftQuotes(text: String): Boolean {
        if (!text.trimEnd().endsWith('“')) return false
        if (text.any { c -> c != '“' && QUOTE_PAIRS.any { c == it.first || c == it.second } }) return false
        val marks = text.indices.filter { text[it] == '“' }
        if (marks.size < 2 || marks.size % 2 != 0) return false
        val prefix = text.substring(0, marks.first()).trimEnd()
        if (prefix.isNotEmpty() && prefix.last() !in "：:") return false
        for (i in marks.indices step 2) {
            val body = text.substring(marks[i] + 1, marks[i + 1]).trimEnd()
            if (body.isEmpty() || body.last() !in "，,。！？!?；;…") return false
        }
        return true
    }

    private fun findNextOpenQuote(text: String, from: Int): Int {
        for (i in from until text.length) {
            val c = text[i]
            if (QUOTE_PAIRS.any { it.first == c }) return i
        }
        return -1
    }

    private fun findCloseQuote(text: String, from: Int, open: Char): Int {
        val close = QUOTE_PAIRS.firstOrNull { it.first == open }?.second ?: return -1
        // 直引号是同一个字符：从 open+1 往后找第一个即可
        for (i in from until text.length) {
            if (text[i] == close) return i
        }
        return -1
    }

    private fun appendNarration(
        segments: MutableList<TtsCastSegment>,
        raw: String,
        paragraphIndex: Int,
        rawStartInParagraph: Int,
    ) {
        var start = raw.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return
        var end = raw.indexOfLast { !it.isWhitespace() } + 1
        val boundaryPunctuation = charArrayOf(',', '，', '。', '：', ':')
        while (start < end && raw[start] in boundaryPunctuation) start++
        while (end > start && raw[end - 1] in boundaryPunctuation) end--
        while (start < end && raw[start].isWhitespace()) start++
        while (end > start && raw[end - 1].isWhitespace()) end--
        if (start >= end) return
        segments.add(
            TtsCastSegment(
                text = raw.substring(start, end),
                speaker = null,
                paragraphIndex = paragraphIndex,
                charStartInParagraph = rawStartInParagraph + start,
            )
        )
    }

    private fun guessPostAttribution(
        afterQuote: String,
        config: TtsCastConfig,
    ): Attribution? {
        if (afterQuote.isBlank()) return null
        val match = POST_ATTRIBUTION.find(afterQuote.trim()) ?: return null
        val rawName = normalizeName(match.groupValues[1], config)
        return Attribution(rawName, rawName?.let(config::matchSpeaker))
    }

    private fun guessPreAttribution(
        beforeQuote: String,
        config: TtsCastConfig,
    ): Attribution? {
        if (beforeQuote.isBlank()) return null
        val match = PRE_ATTRIBUTION.find(beforeQuote.trim()) ?: return null
        val rawName = normalizeName(match.groupValues[1], config)
        return Attribution(rawName, rawName?.let(config::matchSpeaker))
    }

    /**
     * 代词无法可靠映射到具体角色，旁白短语也不能作为姓名收录。
     * 未确认的归属交给 [TtsCastAnalyzer] 判断，或继续使用兜底音色。
     */
    private fun normalizeName(raw: String, config: TtsCastConfig): String? {
        val name = raw.trim().trim('，', ',', '。', '：', ':', ' ')
        if (name.isEmpty() || name in PRONOUNS) return null
        when (config.resolveSpeaker(name)) {
            is TtsCastSpeakerMatch.Unique -> return name
            TtsCastSpeakerMatch.Ambiguous -> return null
            TtsCastSpeakerMatch.None -> Unit
        }
        // 只把不在现有名册中的明确姓名作为候选；共享别名保留未知归属。
        if (name.length !in 1..8) return null
        if (name in ATTRIBUTION_NOISE || ATTRIBUTION_NOISE.any { it in name }) return null
        if (!name.any(Char::isLetter)) return null
        if (name.any { it.isWhitespace() || it.isISOControl() }) return null
        if (name.any { !it.isLetter() && it != '·' && it != '\'' }) return null
        return name
    }

    private val ATTRIBUTION_NOISE = setOf(
        "忽然", "突然", "连忙", "急忙", "连声", "低声", "轻声", "沉声", "高声", "大声", "小声",
        "默默", "冷冷", "淡淡", "笑着", "哭着", "怒气冲冲",
    )

    /** 代词集合：这些词出现在归因位置时不算角色名。 */
    private val PRONOUNS = setOf(
        "我", "你", "您", "他", "她", "它", "他们", "她们", "它们", "我们", "你们", "咱们", "众人", "大家",
        "有人", "那人", "此人", "对方", "两人", "三人", "二人",
    )

    /**
     * 判断一个片段是否需要 AI 帮忙定说话人。
     *
     * 未识别或仅继承前句的对白仍可疑；旁白不需要说话人。
     */
    fun isUnknownSpeaker(segment: TtsCastSegment): Boolean {
        return (segment.speaker == null || segment.inheritedSpeaker) && segment.text.isNotBlank() && segment.isDialogue
    }
}

/** 音色类型的默认猜测：名字里有「娘/姐/妹/女/妃/母」等按女性。 */
internal fun guessKindFromName(name: String): TtsSpeakerKind {
    val femaleHints = listOf("娘", "姐", "妹", "女", "妃", "母", "姑", "姨", "婆", "嫂", "后")
    val maleHints = listOf("爷", "哥", "弟", "父", "叔", "伯", "兄", "公", "郎", "僧", "道")
    if (femaleHints.any { name.contains(it) }) return TtsSpeakerKind.FEMALE
    if (maleHints.any { name.contains(it) }) return TtsSpeakerKind.MALE
    return TtsSpeakerKind.UNKNOWN
}