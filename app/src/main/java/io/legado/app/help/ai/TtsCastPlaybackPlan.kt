package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind

/**
 * 一个播放单元（MediaItem）在「段落坐标」中的位置。
 *
 * 这是把「多角色拆分」接进播放端的关键结构：蝶书原有播放状态
 * （`contentList` / `nowSpeak` / `paragraphStartPos` / `readAloudNumber`）
 * 全部是**段落级**的，而一段对白可能因为换人说话被拆成多个音频文件。
 * 两者之间必须有一层显式映射，否则：
 *
 * - 每个 MediaItem 结束都调 `updateNextPos()` 会让 `nowSpeak` 一段跳好几次，
 *   进度条飞出去；
 * - seek 只能用段落下标，找不到「第 3 段的第 2 块」；
 * - 出错重试时无法知道该从哪个音频继续。
 *
 * @param mediaId MediaItem 的稳定 id，等于 [TtsCastUnitPlanner.unitMediaId]
 * @param paragraphIndex 所属段落下标，对应 `contentList` 的下标
 * @param charStartInParagraph 在段落内第几个字符开始
 * @param textLength 该单元覆盖的段落内字符数（用于精确推算 readAloudNumber）
 * @param paragraphEnd 是否是段落的最后一块。**只有它为 true 时才推进 nowSpeak**
 * @param voiceId 该单元使用的音色 id；空串表示跟随引擎默认
 * @param speakerName 说话人名字，null 表示旁白
 * @param speakText 实际送去合成的文本
 */
data class TtsCastPlayUnit(
    val mediaId: String,
    val paragraphIndex: Int,
    val charStartInParagraph: Int,
    val textLength: Int,
    val paragraphEnd: Boolean,
    val voiceId: String,
    val speakerName: String?,
    val speakText: String,
) {
    /** 该单元是否是所属段落的开头块（续读定位用）。 */
    val paragraphStart: Boolean get() = charStartInParagraph == 0
}

/**
 * 一章的多角色播放计划。
 *
 * 由 [TtsCastPlaybackPlanner.plan] 生成，播放服务持有它，
 * 并在「添加媒体项」「媒体项切换」「seek」「切章」时查询它。
 *
 * ## 为什么不直接把 `List<TtsCastUnit>` 塞给播放端
 *
 * [TtsCastUnitPlanner.planChapter] 的产物是「所有段落展开后的扁平列表」，
 * 而播放端需要一个能**按段落下标快速定位**的结构（seek 到第 N 段要能拿到
 * 该段的第一个媒体项下标）。每段块数分布不均，线性扫描在最坏情况下
 * 是 O(段落数 × 块数)，一章几百段时代价不值得。所以这里预建索引。
 *
 * @param units 扁平单元列表，顺序与播放顺序一致
 * @param firstItemIndexByParagraph 段落下标 → 该段第一个单元的 [units] 下标
 */
class TtsCastPlayPlan private constructor(
    val units: List<TtsCastPlayUnit>,
    private val firstItemIndexByParagraph: Map<Int, Int>,
) {

    val isEmpty: Boolean get() = units.isEmpty()

    /** 是否真的发生了拆分（有任一段落不是单块）。全部单块时播放端走原路径。 */
    val hasSplit: Boolean by lazy {
        val seen = HashSet<Int>(units.size)
        units.any { !seen.add(it.paragraphIndex) }
    }

    /**
     * 按段落下标 + 段内字符偏移找最合适的单元下标。
     *
     * 语义与 `paragraphStartPos` 一致：取「覆盖该偏移」的块，
     * 若偏移正好落在某块的起点之后，从该块开始播即可——
     * 不做块内截断，避免为了几十个字符重新合成一个音频。
     *
     * @return 单元下标；段落不存在时返回 null
     */
    fun itemIndexFor(paragraphIndex: Int, charInParagraph: Int = 0): Int? {
        val first = firstItemIndexByParagraph[paragraphIndex] ?: return null
        var index = first
        while (index < units.size) {
            val unit = units[index]
            if (unit.paragraphIndex != paragraphIndex) break
            val end = unit.charStartInParagraph + unit.textLength
            if (unit.charStartInParagraph >= charInParagraph || end > charInParagraph) {
                return index
            }
            index++
        }
        // 偏移超过段末：落到该段最后一块
        return (index - 1).takeIf { it >= first && units[it].paragraphIndex == paragraphIndex }
    }

    fun unitAt(itemIndex: Int): TtsCastPlayUnit? = units.getOrNull(itemIndex)

    /** 从某个媒体项下标起，本段还剩几块（含自己）。 */
    fun remainingInParagraph(itemIndex: Int): Int {
        val unit = units.getOrNull(itemIndex) ?: return 0
        var count = 0
        var index = itemIndex
        while (index < units.size && units[index].paragraphIndex == unit.paragraphIndex) {
            count++
            index++
        }
        return count
    }

    companion object {

        val EMPTY = TtsCastPlayPlan(emptyList(), emptyMap())

        /**
         * 从规划器产物构建播放计划。
         *
         * 直通模式（未启用多角色 / 没有对白）下，[TtsCastUnitPlanner.planChapter]
         * 每段产出一个单元，此时本计划与旧的「一段一个媒体项」行为完全等价。
         */
        fun from(units: List<TtsCastUnit>): TtsCastPlayPlan {
            if (units.isEmpty()) return EMPTY
            val playUnits = ArrayList<TtsCastPlayUnit>(units.size)
            val firstIndex = HashMap<Int, Int>()
            units.forEachIndexed { index, unit ->
                firstIndex.putIfAbsent(unit.paragraphIndex, index)
                playUnits.add(
                    TtsCastPlayUnit(
                        mediaId = TtsCastUnitPlanner.unitMediaId(unit),
                        paragraphIndex = unit.paragraphIndex,
                        charStartInParagraph = unit.charStartInParagraph,
                        textLength = unit.text.length,
                        paragraphEnd = unit.paragraphEnd,
                        voiceId = unit.voiceId,
                        speakerName = unit.speaker?.name,
                        speakText = unit.speakText,
                    )
                )
            }
            return TtsCastPlayPlan(playUnits, firstIndex)
        }
    }
}

/**
 * 把「句子片段」变成「带音色的播放计划」，供朗读服务消费。
 *
 * ## 为什么这一层不直接调 TTS
 *
 * 合成由播放服务自己做（它持有引擎、缓存、错误重试），
 * 这里只回答「这段文字该用什么音色、属于哪一段」。分开后：
 * 本类可以用纯 JVM 单测覆盖（无 Android 依赖），
 * 播放服务的改动保持最小。
 */
object TtsCastPlaybackPlanner {

    /**
     * 构建一章的播放计划。
     *
     * @param paragraphs 章节的朗读单元（即 `contentList`，段落级）
     * @param config 该书的分角色配置
     * @param startParagraph 从第几段开始（续读）；之前的段落不参与
     * @param startOffset 起始段内的字符偏移
     * @param speakFilter 把原文转成实际朗读文本（去掉不朗读的标记）
     */
    fun plan(
        paragraphs: List<String>,
        config: TtsCastConfig,
        startParagraph: Int = 0,
        startOffset: Int = 0,
        attribution: TtsCastChapterAttribution? = null,
        identity: TtsCastChapterIdentity? = null,
        manualAttribution: TtsCastManualChapterAttribution? = null,
        manualIdentity: TtsCastManualChapterIdentity? = null,
        speakFilter: (String) -> String,
    ): TtsCastPlayPlan {
        if (paragraphs.isEmpty() || !config.enabled) return TtsCastPlayPlan.EMPTY
        val units = TtsCastUnitPlanner.planChapter(
            paragraphs = paragraphs,
            config = config,
            startParagraph = startParagraph,
            startOffset = startOffset,
            attribution = attribution,
            identity = identity,
            manualAttribution = manualAttribution,
            manualIdentity = manualIdentity,
            speakFilter = speakFilter,
        )
        if (units.isEmpty()) return TtsCastPlayPlan.EMPTY
        return TtsCastPlayPlan.from(units)
    }

    /**
     * 该单元实际应该请求的音色。
     *
     * 关键取舍：**未启用多角色时必须返回空串**。
     * 一旦给普通旁白也带上音色，缓存 key 会多出一个维度，
     * 老用户升级后原有音频缓存全部失效（要重下整本书）。
     *
     * 另一个取舍：只有「旁白」在用户显式配置了旁白音色时才带上，
     * 否则空串让引擎用它自己的默认音色——这样「只开开关不配音色」
     * 的用户听到的声音与升级前一致，不会有突兀变化。
     */
    fun voiceFor(unit: TtsCastPlayUnit, config: TtsCastConfig): String {
        if (!config.enabled) return ""
        return unit.voiceId
    }

    /**
     * 缓存的 voiceKey 维度。
     *
     * 与 [TtsCacheParams.voiceKey] 同源语义，但这里额外保证：
     * 空音色必须归一成「默认」，否则「暂停后续读」时会因为
     * 一次空、一次 null 而生成两个只差一个空串的缓存文件。
     */
    fun cacheVoiceKey(unit: TtsCastPlayUnit, config: TtsCastConfig): String? {
        val voice = voiceFor(unit, config)
        return voice.takeIf { it.isNotBlank() }
    }

    /** 说话人类型，供日志与调试面板展示。 */
    fun kindOf(unit: TtsCastPlayUnit): TtsSpeakerKind {
        val name = unit.speakerName ?: return TtsSpeakerKind.NARRATOR
        if (name == TtsCastSpeaker.NARRATOR_NAME) return TtsSpeakerKind.NARRATOR
        return TtsSpeakerKind.UNKNOWN
    }
}
