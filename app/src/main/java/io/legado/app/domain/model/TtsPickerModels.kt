package io.legado.app.domain.model

import androidx.compose.runtime.Immutable

/** 听书配置页面的值对象；旧选择串和 Store Entity 只在数据层转换。 */

/**
 * 构造真正不可变的字符串列表。
 *
 * `toList()` 在元素 >= 2 时返回 ArrayList，不能拿来给 `@Immutable` 背书；
 * 这里显式包一层只读视图，保证标注不是空头承诺。
 */
internal fun immutableStrings(source: Iterable<String> = emptyList()): List<String> =
    java.util.Collections.unmodifiableList(ArrayList(source.toList()))

enum class TtsPickerEngineKind { SYSTEM, HTTP, BUILTIN, SCRIPT }

data class TtsPickerBook(val bookUrl: String, val name: String)

@Immutable
data class TtsPickerEngine(
    val key: String,
    val name: String,
    val detail: String,
    val kind: TtsPickerEngineKind,
    val value: String? = null,
    val loginId: Long? = null,
    val enabled: Boolean = true,
)

@Immutable
data class TtsPickerVoice(
    val id: String,
    val name: String,
    val language: String? = null,
    val gender: String? = null,
    val tags: List<String> = immutableStrings(),
    val style: String? = null,
    val sampleText: String? = null,
    val extraJson: String? = null,
)

data class TtsPickerVoiceSnapshot(val engineKey: String = "",
    val voices: List<TtsPickerVoice> = emptyList(), val selectedId: String = "")

data class TtsPickerEngineSnapshot(
    val entries: List<TtsPickerEngine> = emptyList(),
    val selectedKey: String = "system",
    val bookOverride: Boolean = false,
    val voices: List<TtsPickerVoice> = emptyList(),
    val voiceId: String = "",
)

enum class TtsPickerSpeakerKind { NARRATOR, MALE, FEMALE, UNKNOWN }

@Immutable
data class TtsPickerSpeaker(
    val name: String,
    val aliases: List<String> = immutableStrings(),
    val kind: TtsPickerSpeakerKind = TtsPickerSpeakerKind.UNKNOWN,
    val voiceId: String = "",
) {
    val usesFallbackVoice: Boolean get() = voiceId.isBlank()
}

data class TtsPickerCast(
    val enabled: Boolean = false,
    val speakers: List<TtsPickerSpeaker> = emptyList(),
    val narratorVoiceId: String = "",
    val maleVoiceId: String = "",
    val femaleVoiceId: String = "",
    val unknownVoiceId: String = "",
    val analyzedChapters: List<Int> = emptyList(),
) {
    fun speaker(name: String): TtsPickerSpeaker? = speakers.firstOrNull { it.name == name }

    fun fallbackVoice(kind: TtsPickerSpeakerKind): String = when (kind) {
        TtsPickerSpeakerKind.NARRATOR -> narratorVoiceId
        TtsPickerSpeakerKind.MALE -> maleVoiceId
        TtsPickerSpeakerKind.FEMALE -> femaleVoiceId
        TtsPickerSpeakerKind.UNKNOWN -> unknownVoiceId
    }

    fun voiceFor(speaker: TtsPickerSpeaker): String =
        speaker.voiceId.takeIf { it.isNotBlank() } ?: fallbackVoice(speaker.kind)
}

data class TtsPickerCastSnapshot(
    val cast: TtsPickerCast = TtsPickerCast(),
    val kind: TtsPickerEngineKind = TtsPickerEngineKind.SYSTEM,
    val voices: List<TtsPickerVoice> = emptyList(),
    val modelConfigured: Boolean = false,
    val modelName: String = "",
    val engineKey: String = "",
)

/** 不透出分析器的 Entity；只带页面需要的结果和最新配置。 */
data class TtsPickerAnalysisResult(
    val addedSpeakers: Int,
    val resolvedLines: Int,
    val failedChunks: Int = 0,
) {
    val hasProgress: Boolean get() = addedSpeakers > 0 || resolvedLines > 0
}

data class TtsPickerAnalysis(val cast: TtsPickerCast, val result: TtsPickerAnalysisResult?)

/** 按书的配置命令；Repository 在现有 Store 的最新配置上应用，避免旧快照整包回写。 */
sealed interface TtsPickerCastChange {
    data class EditSpeaker(val oldName: String?, val name: String, val aliases: List<String>) : TtsPickerCastChange
    data class Enabled(val value: Boolean) : TtsPickerCastChange
    data class SpeakerVoice(val name: String, val voiceId: String) : TtsPickerCastChange
    data class FallbackVoice(val kind: TtsPickerSpeakerKind, val voiceId: String) : TtsPickerCastChange
    data class SpeakerKind(val name: String, val kind: TtsPickerSpeakerKind) : TtsPickerCastChange
    data class RemoveSpeaker(val name: String) : TtsPickerCastChange
    data object Clear : TtsPickerCastChange
    data object AssignVoices : TtsPickerCastChange
}


/**
 * 引擎保存的纯决策结果：把"选了什么"翻译成"要写什么"。
 *
 * 从 Repository 抽出只为可测：书级覆盖与全局值、内置哨兵串、旧选择串的取舍
 * 都在这里，Repository 只负责落库。pref key 与持久化格式完全不变。
 */
@Immutable
data class TtsPickerEngineDecision(
    /** 写入 Book.ttsEngine 的值；null 表示清除本书覆盖、跟随全局。 */
    val bookSelection: String?,
    /** 是否改动全局开关（TtsEngineStore.setBuiltinEnabled）。 */
    val writeGlobal: Boolean,
    /** 全局是否为内置引擎。 */
    val globalBuiltin: Boolean,
    /** 写入全局 AppConfig.ttsEngine 的值；null 表示保持/交给内置开关。 */
    val globalSelection: String?,
    /** 只有内置引擎才有"默认音色"这一层。 */
    val applyVoice: Boolean,
) {
    companion object {
        fun of(
            selection: String?,
            builtin: Boolean,
            global: Boolean,
        ): TtsPickerEngineDecision = TtsPickerEngineDecision(
            // 全局保存同时清除本书覆盖，这是原页面的既有语义。
            bookSelection = if (global) null else selection,
            writeGlobal = global,
            globalBuiltin = global && builtin,
            globalSelection = if (global && !builtin) selection else null,
            applyVoice = builtin,
        )
    }
}


/**
 * 角色音色自动补齐的纯规则。
 *
 * 不碰存储：输入是可选音色表与"已占用"集合，输出下一个音色 id。
 * 规则保持与原实现一致——中文优先、性别匹配、尽量不重复；调用方负责只对
 * 空音色调用本函数，因此用户已选手动音色的不被覆盖。
 */
object TtsPickerVoiceAllocator {

    /** 中文优先，其次是全部音色；语言字段缺失时按非中文处理。 */
    fun preferred(voices: List<TtsPickerVoice>): List<TtsPickerVoice> =
        voices.filter { it.language?.startsWith("zh", true) == true }.ifEmpty { voices }

    /**
     * 为 [kind] 挑一个尚未占用的音色 id。
     *
     * @param used 已占用音色 id，本函数会就地登记新选择，避免同一角色重复。
     */
    fun next(
        preferred: List<TtsPickerVoice>,
        kind: TtsPickerSpeakerKind,
        used: MutableSet<String>,
    ): String? {
        if (preferred.isEmpty()) return null
        val gender = when (kind) {
            TtsPickerSpeakerKind.MALE -> "Male"
            TtsPickerSpeakerKind.FEMALE -> "Female"
            else -> null
        }
        val candidates = preferred
            .filter { gender == null || it.gender.equals(gender, true) }
            .ifEmpty { preferred }
        val voice = candidates.firstOrNull { it.id !in used } ?: candidates.first()
        used.add(voice.id)
        return voice.id
    }
}
