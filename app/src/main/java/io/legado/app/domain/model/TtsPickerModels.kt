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
    val kindManuallySet: Boolean = false,
) {
    val usesFallbackVoice: Boolean get() = voiceId.isBlank()
}

@Immutable
data class TtsPickerSpeakerMergeProfile(
    val name: String,
    val aliases: List<String> = immutableStrings(),
    val kind: TtsPickerSpeakerKind = TtsPickerSpeakerKind.UNKNOWN,
    val voiceId: String = "",
    val occurrenceCount: Int = 0,
    val kindManuallySet: Boolean = false,
)

/** 一次角色合并的内存撤销凭据；书级修订不匹配时拒绝回写旧快照。 */
@Immutable
data class TtsPickerSpeakerMergeUndo(
    val bookUrl: String,
    val expectedRevision: Long,
    val source: TtsPickerSpeakerMergeProfile,
    val targetBefore: TtsPickerSpeakerMergeProfile,
    val mergedTarget: TtsPickerSpeakerMergeProfile,
    val sourceIndex: Int,
    val targetIndex: Int,
)

data class TtsPickerCast(
    val enabled: Boolean = false,
    val speakers: List<TtsPickerSpeaker> = emptyList(),
    val narratorVoiceId: String = "",
    val maleVoiceId: String = "",
    val femaleVoiceId: String = "",
    val unknownVoiceId: String = "",
    val analyzedChapters: List<Int> = emptyList(),
    /** 仅内存的书级修订；任何后续 Store 保存都会使旧换声或合并撤销失效。 */
    val revision: Long = 0L,
    /** 仅成功换声的返回值携带；普通读取和撤销成功不提供 redo。 */
    val voiceUndo: TtsPickerVoiceUndo? = null,
    /** 本快照实际引擎上的书级单人覆盖；空表示跟随该引擎默认。 */
    val singleVoiceId: String = "",
    /** 仅成功角色合并的返回值携带；书级配置发生后续变化即失效。 */
    val speakerMergeUndo: TtsPickerSpeakerMergeUndo? = null,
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

/** 仅约束本书听书角色模型，不控制本地规则、配音或语音引擎。 */
enum class TtsCastAiMode { OFF, MANUAL, AUTO }

/** 页面只持有不透明的目标指纹和授权代次；配置模型不产生授权。 */
data class TtsCastAiPermission(
    val mode: TtsCastAiMode = TtsCastAiMode.OFF,
    val targetId: String = "",
    val grantId: String = "",
) {
    /** 自动识别额外要求本书处于多人模式；主动识别可以在配声之前使用。 */
    fun allows(automatic: Boolean, enabled: Boolean): Boolean =
        targetId.isNotBlank() && grantId.isNotBlank() && mode != TtsCastAiMode.OFF &&
            (!automatic || (mode == TtsCastAiMode.AUTO && enabled))
}

data class TtsPickerCastSnapshot(
    val cast: TtsPickerCast = TtsPickerCast(),
    val kind: TtsPickerEngineKind = TtsPickerEngineKind.SYSTEM,
    val voices: List<TtsPickerVoice> = emptyList(),
    val modelConfigured: Boolean = false,
    val modelName: String = "",
    val engineKey: String = "",
    val singleVoiceId: String = "",
    val effectiveSingleVoiceId: String = "",
    val singleVoiceSupported: Boolean = false,
    val aiPermission: TtsCastAiPermission = TtsCastAiPermission(),
)

/** 不透出分析器的 Entity；只带页面需要的结果和最新配置。 */
data class TtsPickerAnalysisResult(
    val addedSpeakers: Int,
    val resolvedLines: Int,
    val failedChunks: Int = 0,
    val complete: Boolean = true,
    val remainingLines: Int = 0,
    val superseded: Boolean = false,
    val assignedLines: Int = resolvedLines,
    val unknownLines: Int = 0,
    val fromCache: Boolean = false,
) {
    val hasProgress: Boolean get() = addedSpeakers > 0 || resolvedLines > 0
}

data class TtsPickerAnalysis(val cast: TtsPickerCast, val result: TtsPickerAnalysisResult?)

/** 本地规则识别的统计；不携带正文，也不改变 AI 分析完成标记。 */
data class TtsPickerLocalAnalysisResult(
    val recognizedSpeakers: Int,
    val addedSpeakers: Int,
    val dialogueCount: Int,
    val attributedDialogueCount: Int,
)

data class TtsPickerLocalAnalysis(
    val cast: TtsPickerCast,
    val result: TtsPickerLocalAnalysisResult,
)

enum class TtsPickerVoiceUndoTarget { CAST, SINGLE }

/**
 * 一次成功换声的内存凭据；旧值由 Store 在写入锁内捕获，不从页面快照推算。
 *
 * CAST 的 speakerName 与 kind 恰好一个非空；SINGLE 两者均空。空旧值表示恢复跟随。
 * 修订是书级而非目标级：同书任何后续保存都保守拒绝，避免覆盖后来修改。
 */
@Immutable
data class TtsPickerVoiceUndo(
    val bookUrl: String,
    val expectedRevision: Long,
    val expectedEngineKey: String,
    val expectedVoiceId: String,
    val previousVoiceId: String,
    val speakerName: String? = null,
    val kind: TtsPickerSpeakerKind? = null,
    val target: TtsPickerVoiceUndoTarget = TtsPickerVoiceUndoTarget.CAST,
) {
    init {
        require(when (target) {
            TtsPickerVoiceUndoTarget.CAST -> (speakerName != null) != (kind != null)
            TtsPickerVoiceUndoTarget.SINGLE -> speakerName == null && kind == null
        }) { "撤销目标与换声类型不符" }
    }
}

/** 按书的配置命令；Repository 在现有 Store 的最新配置上应用，避免旧快照整包回写。 */
sealed interface TtsPickerCastChange {
    data class EditSpeaker(val oldName: String?, val name: String, val aliases: List<String>) : TtsPickerCastChange
    data class MergeSpeaker(val sourceName: String, val targetName: String) : TtsPickerCastChange
    data class UndoSpeakerMerge(val receipt: TtsPickerSpeakerMergeUndo) : TtsPickerCastChange
    data class Enabled(val value: Boolean) : TtsPickerCastChange
    data class SpeakerVoice(val name: String, val voiceId: String) : TtsPickerCastChange
    data class FallbackVoice(val kind: TtsPickerSpeakerKind, val voiceId: String) : TtsPickerCastChange
    data class SingleVoice(val engineKey: String, val voiceId: String) : TtsPickerCastChange
    data class UndoVoice(val receipt: TtsPickerVoiceUndo) : TtsPickerCastChange
    data class SpeakerKind(val name: String, val kind: TtsPickerSpeakerKind) : TtsPickerCastChange
    data class RemoveSpeaker(val name: String) : TtsPickerCastChange
    data object Clear : TtsPickerCastChange
    data object AssignVoices : TtsPickerCastChange
}


/** 书级单人声音的纯校验；选择键不带缓存版本，目录只验证当前实际引擎。 */
object TtsBookVoicePolicy {
    fun supportsEngine(engineKey: String): Boolean = engineKey == "builtin" ||
        (engineKey.startsWith("script:") && engineKey.removePrefix("script:").isNotBlank())

    fun effectiveId(bookVoiceId: String?, defaultVoiceId: String?, firstVoiceId: String? = null): String =
        bookVoiceId?.takeIf { it.isNotBlank() }
            ?: defaultVoiceId?.takeIf { it.isNotBlank() }
            ?: firstVoiceId?.takeIf { it.isNotBlank() }.orEmpty()

    /** 清除也要求当前引擎有目录，避免无效入口伪装支持；不切换引擎。 */
    fun requireAvailable(engineKey: String, voiceId: String, availableIds: List<String>) {
        require(supportsEngine(engineKey)) { "当前引擎不支持本书声音" }
        require(availableIds.any { it.isNotBlank() }) { "当前引擎没有可选声音" }
        require(voiceId.isEmpty() || (voiceId.isNotBlank() && voiceId in availableIds)) {
            "声音不属于当前引擎，请刷新后重试"
        }
    }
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
