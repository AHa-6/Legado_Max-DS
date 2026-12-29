package io.legado.app.data.entities.ai

import com.google.gson.annotations.SerializedName

/**
 * 听书分角色的说话人类型。
 *
 * 只分四类而不是「每个角色一个枚举」：朗读时的音色差异主要来自
 * 「旁白 / 男 / 女 / 其他」，具体是谁由 [TtsCastSpeaker.name] 区分。
 * 类型决定兜底音色，名字决定同一个角色在全书中保持一致。
 */
enum class TtsSpeakerKind {
    /** 旁白，非对白文本 */
    NARRATOR,

    /** 对白，明确为男性角色 */
    MALE,

    /** 对白，明确为女性角色 */
    FEMALE,

    /** 对白，性别不明（多人、群演、未识别） */
    UNKNOWN,
}

/**
 * 一个说话人（角色）。
 *
 * @param name 角色名，全书唯一键。旁白用固定空串以外的哨兵值
 * @param aliases 别名（「他」「那少年」「李师兄」等指向同一人）
 * @param kind 类型，决定兜底音色
 * @param voiceId 手动指定的音色 id，空表示跟随类型兜底
 * @param occurrenceCount 出现次数，用于 UI 排序（主要角色排前面）
 */
data class TtsCastSpeaker(
    @SerializedName("name") val name: String,
    @SerializedName("aliases") val aliases: List<String> = emptyList(),
    @SerializedName("kind") val kind: TtsSpeakerKind = TtsSpeakerKind.UNKNOWN,
    @SerializedName("voiceId") val voiceId: String = "",
    @SerializedName("occurrenceCount") val occurrenceCount: Int = 0,
    @SerializedName("kindManuallySet") val kindManuallySet: Boolean = false,
) {
    /** 是否使用类型兜底音色（用户没单独指定）。 */
    val usesFallbackVoice: Boolean get() = voiceId.isBlank()

    companion object {
        /** 旁白的固定名字。用不可见字符避免与真实角色重名。 */
        const val NARRATOR_NAME = "\u0000narrator"
    }
}

/** 角色名称解析结果；共享别名必须显式保持歧义，不能按列表顺序选人。 */
internal sealed interface TtsCastSpeakerMatch {
    data class Unique(val speaker: TtsCastSpeaker) : TtsCastSpeakerMatch
    data object Ambiguous : TtsCastSpeakerMatch
    data object None : TtsCastSpeakerMatch
}

/**
 * 分角色配置（按书存）。
 *
 * 只存「角色 → 音色」与兜底音色映射，不存任何原文：
 * 角色信息可能来自 AI 分析，重建的成本远高于重算一次章节，
 * 但如果把章节文本也存进来，一本书就是几 MB，备份会炸。
 *
 * @param enabled 本书是否启用多角色
 * @param speakers 已识别的角色
 * @param narratorVoiceId 旁白音色
 * @param maleVoiceId 男性对白兜底音色
 * @param femaleVoiceId 女性对白兜底音色
 * @param unknownVoiceId 未知性别对白兜底音色
 * @param analyzedChapters 已完成角色分析的章节下标，避免重复调 AI
 */
data class TtsCastConfig(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("speakers") val speakers: List<TtsCastSpeaker> = emptyList(),
    @SerializedName("narratorVoiceId") val narratorVoiceId: String = "",
    @SerializedName("maleVoiceId") val maleVoiceId: String = "",
    @SerializedName("femaleVoiceId") val femaleVoiceId: String = "",
    @SerializedName("unknownVoiceId") val unknownVoiceId: String = "",
    @SerializedName("analyzedChapters") val analyzedChapters: List<Int> = emptyList(),
    @SerializedName("attributionRevision") val attributionRevision: String = "",
    /** 按实际选择键隔离；可空以兼容 Gson 读取旧备份缺字段/显式 null。 */
    @SerializedName("singleVoiceIds") val singleVoiceIds: Map<String, String?>? = null,
) {
    /** 本书在该实际脚本引擎的覆盖；不接受带版本的缓存键。 */
    fun singleVoiceId(engineKey: String): String = singleVoiceIds?.get(engineKey).orEmpty()

    /** 空 id 清除本引擎覆盖；归一化空 map 为 null，旧配置写回保持缺字段语义。 */
    fun withSingleVoice(engineKey: String, voiceId: String): TtsCastConfig {
        val next = singleVoiceIds.orEmpty().toMutableMap()
        if (voiceId.isEmpty()) next.remove(engineKey) else next[engineKey] = voiceId
        return copy(singleVoiceIds = next.takeIf { it.isNotEmpty() }?.toMap())
    }

    /** 该章节是否已分析过。 */
    fun isChapterAnalyzed(chapterIndex: Int): Boolean = chapterIndex in analyzedChapters

    fun speaker(name: String): TtsCastSpeaker? = speakers.firstOrNull { it.name == name }

    /**
     * 统一角色名称解析：先精确匹配正名，再接受唯一别名；共享别名保持歧义。
     *
     * 角色归属、名册合并和播放回放都必须通过这个顺序，避免靠列表顺序
     * 把同一个别名静默分给错误角色。
     */
    internal fun resolveSpeaker(text: String): TtsCastSpeakerMatch {
        if (text.isBlank()) return TtsCastSpeakerMatch.None
        speakers.firstOrNull { it.name == text }?.let { return TtsCastSpeakerMatch.Unique(it) }
        val aliases = speakers.filter { text in it.aliases }.distinctBy { it.name }
        return when (aliases.size) {
            0 -> TtsCastSpeakerMatch.None
            1 -> TtsCastSpeakerMatch.Unique(aliases.single())
            else -> TtsCastSpeakerMatch.Ambiguous
        }
    }

    /**
     * 按名字或别名找角色。
     *
     * 别名只有在唯一归属时才可用于播放；共享别名返回 null，交给待核对流程，
     * 不按角色列表顺序猜测。
     */
    fun matchSpeaker(text: String): TtsCastSpeaker? =
        (resolveSpeaker(text) as? TtsCastSpeakerMatch.Unique)?.speaker

    /**
     * 某类型的兜底音色；全空时返回空串，由引擎默认音色接手。
     */
    fun fallbackVoice(kind: TtsSpeakerKind): String = when (kind) {
        TtsSpeakerKind.NARRATOR -> narratorVoiceId
        TtsSpeakerKind.MALE -> maleVoiceId
        TtsSpeakerKind.FEMALE -> femaleVoiceId
        TtsSpeakerKind.UNKNOWN -> unknownVoiceId
    }

    /**
     * 解析某个说话人该用哪个音色。
     *
     * 优先级：角色指定 → 类型兜底 → 空（由播放准备接本书单人声音，再接引擎默认）。
     * 中间这一层是为了「用户只配了男女音色，没逐个配角色」时也能生效。
     */
    fun voiceFor(speaker: TtsCastSpeaker?): String {
        val kind = speaker?.kind ?: TtsSpeakerKind.NARRATOR
        return speaker?.voiceId?.takeIf { it.isNotBlank() }
            ?: fallbackVoice(kind)
    }

    /** 把章节标记为已分析，同时去重并限制长度（只需知道「最近分析过哪些」）。 */
    fun withChapterAnalyzed(chapterIndex: Int): TtsCastConfig {
        if (chapterIndex in analyzedChapters) return this
        val next = (analyzedChapters + chapterIndex).takeLast(MAX_ANALYZED_CHAPTERS)
        return copy(analyzedChapters = next)
    }

    private companion object {
        /** 记住最近 300 章足够——一本网文重读概率远低于此。 */
        const val MAX_ANALYZED_CHAPTERS = 300
    }
}

/**
 * 一段朗读内容被切出来的「说话单元」。
 *
 * @param text 要送去合成的文本
 * @param speaker 说话人；null 表示未知，按旁白处理
 * @param paragraphIndex 该单元来自章节的第几段，回写进度用
 * @param isDialogue 是否来自引号内的对白。旁白与「未归因的对白」都可能是
 *        speaker=null，靠这个字段区分，否则 AI 补归因时会把旁白也发出去
 */
data class TtsCastSegment(
    @SerializedName("text") val text: String,
    @SerializedName("speaker") val speaker: TtsCastSpeaker? = null,
    @SerializedName("paragraphIndex") val paragraphIndex: Int = 0,
    @SerializedName("isDialogue") val isDialogue: Boolean = false,
    @SerializedName("charStartInParagraph") val charStartInParagraph: Int = -1,
    @SerializedName("dialogueIndex") val dialogueIndex: Int = -1,
    @SerializedName("inheritedSpeaker") val inheritedSpeaker: Boolean = false,
) {
    val voiceKey: String get() = speaker?.name ?: TtsCastSpeaker.NARRATOR_NAME
}