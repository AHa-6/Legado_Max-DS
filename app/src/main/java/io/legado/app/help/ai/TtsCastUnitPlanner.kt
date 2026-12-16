package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSegment
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.utils.MD5Utils

/**
 * 一个可播放单元：送进播放器的一段文字 + 该用哪个音色。
 *
 * 设计参考阅读C 的 `PreparedMediaItem`：**不持 MediaItem**，只描述「这段文字
 * 属于哪个段落、在段落里的字符偏移、是否是本段最后一块」。
 * 原因有两个：
 *
 * 1. 播放器的 MediaItem 是异步 add 的（`exoPlayer.addMediaItem` 必须在主线程），
 *    而这里的规划在 IO 线程。把两者拆开，规划的产物是中性的数据，
 *    由播放端自己决定何时转成 MediaItem、塞进播放器。
 * 2. 进度回写只需要「段落 + 偏移」，不需要知道音频文件在哪。
 *    缓存命中走文件还是走实时流，对进度没有影响。
 *
 * @param text 送去合成的文本（已去掉朗读排除字符之外的原文）
 * @param speakText 实际请求 TTS 的文本（去掉了标点/空白等不需要朗读的部分）
 * @param speaker 说话人；null 表示旁白
 * @param voiceId 该单元使用的音色 id，空串表示跟随引擎默认
 * @param paragraphIndex 该单元所属的段落下标（对应 contentList 的下标）
 * @param charStartInParagraph 在所属段落内的字符起始偏移，用于回写精确进度
 * @param paragraphEnd 是否是所属段落的最后一块。只有它推进段落光标
 */
data class TtsCastUnit(
    val text: String,
    val speakText: String,
    val speaker: TtsCastSpeaker?,
    val voiceId: String,
    val paragraphIndex: Int,
    val charStartInParagraph: Int,
    val paragraphEnd: Boolean,
) {
    /** 播放器的稳定标识：同一章内由段落 + 偏移 + 音色唯一确定。 */
    val stableId: String
        get() = "$paragraphIndex:$charStartInParagraph:${voiceId.ifEmpty { "-" }}"
}

/**
 * 把「段落文本列表」展开成带音色的播放单元。
 *
 * ## 为什么要单独一层
 *
 * 蝶书现状是 `contentList: List<String>`，下标即进度。多角色需要把一段文字
 * 拆成几个不同音色的单元，而这个拆分**必须保持段落可回溯**：
 * `readAloudNumber`、`nowSpeak`、`paragraphStartPos` 全是段落级状态，
 * 拆完如果丢掉段落信息，进度条会乱跳、续读会从错误位置开始。
 *
 * 所以规划器只做纯函数式展开，输出的每个单元都带着
 * (paragraphIndex, charStartInParagraph, paragraphEnd) 三件套，
 * 播放端据此就能在「块级播放」之上还原「段落级进度」。
 *
 * ## 为什么不做静音/空段处理
 *
 * 是否播放无声音频、是否跳过空段，是播放端的策略（涉及文件缓存与错误兜底）。
 * 这里只负责「这段文字该用谁的音色」，两件事分开才能各自测试。
 */
object TtsCastUnitPlanner {

    /**
     * 规划一个段落的播放单元。
     *
     * @param text 段落原文
     * @param config 角色配置；[TtsCastConfig.enabled] 为 false 时直接返回单单元
     * @param paragraphIndex 段落下标
     * @param startOffset 从段落第几个字符开始（续读/跨页时用），会按单元边界对齐
     * @param speakFilter 把原文转成「实际朗读文本」的过滤器；返回空串表示该段无需朗读
     */
    fun planParagraph(
        text: String,
        config: TtsCastConfig,
        paragraphIndex: Int,
        startOffset: Int = 0,
        speakFilter: (String) -> String,
    ): List<TtsCastUnit> {
        if (text.isEmpty()) return emptyList()
        val offset = startOffset.coerceIn(0, text.length)
        // 未启用多角色：整段一个单元，行为与旧版完全一致
        if (!config.enabled) {
            return singleUnit(text, config, paragraphIndex, offset, speakFilter)
        }
        val segments = TtsDialogueSplitter.split(text, config, paragraphIndex)
        if (segments.none { it.isDialogue }) {
            // 纯旁白保留原文；单句对白也必须保留说话人与对白兜底音色。
            return singleUnit(text, config, paragraphIndex, offset, speakFilter)
        }
        return expandSegments(text, segments, config, paragraphIndex, offset, speakFilter)
    }

    /**
     * 规划整章。
     *
     * 段落之间共享说话人上下文（[TtsDialogueSplitter.splitChapter] 的行为），
     * 因此整章规划时优先用它，连续对白才能正确归因到同一人。
     */
    fun planChapter(
        paragraphs: List<String>,
        config: TtsCastConfig,
        startParagraph: Int = 0,
        startOffset: Int = 0,
        attribution: TtsCastChapterAttribution? = null,
        identity: TtsCastChapterIdentity? = null,
        speakFilter: (String) -> String,
    ): List<TtsCastUnit> {
        if (paragraphs.isEmpty()) return emptyList()
        if (!config.enabled) {
            // 必须跳过 startParagraph 之前的段落：播放队列从当前朗读位置开始，
            // 把前面的段落也塞进去，续读时会从本章第一段重新播一遍
            return paragraphs.mapIndexedNotNull { index, paragraph ->
                if (index < startParagraph) return@mapIndexedNotNull null
                val from = if (index == startParagraph) startOffset else 0
                planParagraph(paragraph, config, index, from, speakFilter).firstOrNull()
            }
        }
        // 即使从半章续读，也先看前文，保留连续对白的说话人上下文。
        val split = TtsDialogueSplitter.splitChapter(paragraphs, config)
        val assigned = if (attribution != null && identity != null)
            attribution.applyTo(split, config, identity) else split
        val segmentsByParagraph = assigned.groupBy { it.paragraphIndex }
        val output = mutableListOf<TtsCastUnit>()
        paragraphs.forEachIndexed { index, paragraph ->
            if (index < startParagraph) return@forEachIndexed
            val from = (if (index == startParagraph) startOffset else 0)
                .coerceIn(0, paragraph.length)
            val segments = segmentsByParagraph[index].orEmpty()
            output.addAll(
                if (segments.none { it.isDialogue }) {
                    singleUnit(paragraph, config, index, from, speakFilter)
                } else {
                    expandSegments(paragraph, segments, config, index, from, speakFilter)
                }
            )
        }
        return output
    }

    /** 整段一个单元。音色取旁白——未启用多角色时所有文字都按旁白读。 */
    private fun singleUnit(
        text: String,
        config: TtsCastConfig,
        paragraphIndex: Int,
        startOffset: Int,
        speakFilter: (String) -> String,
    ): List<TtsCastUnit> {
        val body = if (startOffset > 0) text.substring(startOffset) else text
        if (body.isEmpty()) return emptyList()
        return listOf(
            TtsCastUnit(
                text = body,
                speakText = speakFilter(body),
                speaker = null,
                // 未启用多角色时不要带音色：带上会让缓存的 voiceKey 维度凭空多一层，
                // 且老用户升级后原有缓存会全部失效
                voiceId = if (config.enabled) config.voiceFor(null) else "",
                paragraphIndex = paragraphIndex,
                charStartInParagraph = startOffset,
                paragraphEnd = true,
            )
        )
    }

    /**
     * 把切分好的片段落地成单元。
     *
     * 关键难点是**偏移定位**：切分器返回的片段是 trim 过的，
     * 原文里可能带引号、前后空白。这里用「顺序查找」逐个定位：
     * 从上一个片段结束的位置往后找，找到就记下偏移，找不到就退化成
     * 「不精确但顺序正确」的累加偏移。
     *
     * 为什么不用 indexOf 全局搜：同一句话在一段里可能重复出现
     * （「“好。”“好。”」），全局搜会让第二句定位到第一句的位置，
     * 播放时进度会往回跳。
     */
    private fun expandSegments(
        text: String,
        segments: List<TtsCastSegment>,
        config: TtsCastConfig,
        paragraphIndex: Int,
        startOffset: Int,
        speakFilter: (String) -> String,
    ): List<TtsCastUnit> {
        val units = mutableListOf<TtsCastUnit>()
        var cursor = 0
        segments.forEachIndexed { index, segment ->
            val speakText = speakFilter(segment.text)
            val exact = segment.charStartInParagraph.takeIf { it >= cursor &&
                it + segment.text.length <= text.length && text.startsWith(segment.text, it) }
            val located = exact ?: locate(text, segment.text, cursor)
            val charStart = located ?: cursor
            if (located != null) {
                cursor = located + segment.text.length
            }
            // 落在起始偏移之前、且整块都在的片段直接跳过（续读场景）
            val segmentEnd = charStart + segment.text.length
            if (segmentEnd <= startOffset) {
                return@forEachIndexed
            }
            // 部分重叠：从片段中间开始
            val cut = (startOffset - charStart).coerceAtLeast(0)
            val body = if (cut > 0) segment.text.substring(cut) else segment.text
            if (body.isBlank() || speakText.isBlank()) {
                return@forEachIndexed
            }
            val isLast = index == segments.lastIndex
            units.add(
                TtsCastUnit(
                    text = body,
                    speakText = if (cut > 0) speakFilter(body) else speakText,
                    speaker = segment.speaker,
                    voiceId = if (segment.isDialogue && segment.speaker == null) {
                        config.fallbackVoice(TtsSpeakerKind.UNKNOWN)
                    } else config.voiceFor(segment.speaker),
                    paragraphIndex = paragraphIndex,
                    charStartInParagraph = charStart + cut,
                    // 最后一块才算段尾。中间的块不推进段落光标，
                    // 否则播放到第二块就会把进度记成「整段已读完」
                    paragraphEnd = isLast,
                )
            )
        }
        if (units.isEmpty()) {
            return singleUnit(text, config, paragraphIndex, startOffset, speakFilter)
        }
        // 末尾可能是过滤掉的标点片段，仍由最后一个可播放单元结算段落。
        units[units.lastIndex] = units.last().copy(paragraphEnd = true)
        return units
    }

    /** 从 [from] 开始找 [needle] 的位置；找不到返回 null。 */
    private fun locate(text: String, needle: String, from: Int): Int? {
        if (needle.isEmpty()) return null
        if (from > text.length) return null
        val index = text.indexOf(needle, from)
        return if (index >= 0) index else null
    }

    /**
     * 角色的兜底类型判定辅助：给 AI 分析结果补 kind。
     *
     * 放在这里是因为播放端只关心「有没有音色」，
     * 而「这个角色该算男的还是女的」属于语音层面的知识。
     */
    fun resolveKind(speaker: TtsCastSpeaker?): TtsSpeakerKind =
        speaker?.kind ?: TtsSpeakerKind.NARRATOR

    /**
     * 播放单元的缓存标识：段落 + 偏移 + 音色 + 文本指纹。
     *
     * 与 [TtsCacheStore.chapterKey] 分开算，因为这里是「章内唯一」，
     * 缓存层还要再叠引擎/语速维度。用 md5 而不是字符串拼接，
     * 避免把整段文本塞进 MediaItem 的 mediaId 里（可能几百字符）。
     */
    fun unitMediaId(unit: TtsCastUnit): String {
        val raw = buildString {
            append(unit.paragraphIndex).append('|')
            append(unit.charStartInParagraph).append('|')
            append(unit.voiceId).append('|')
            append(unit.text)
        }
        return "tts:" + MD5Utils.md5Encode16(raw)
    }
}