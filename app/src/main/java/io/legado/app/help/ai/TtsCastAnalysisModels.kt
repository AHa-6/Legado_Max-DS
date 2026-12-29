package io.legado.app.help.ai

import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsCastSpeakerMatch
import io.legado.app.data.entities.ai.TtsSpeakerKind

internal data class TtsCastAnalysisSnapshot(val config: TtsCastConfig, val revision: Long)

/** 前后文以该句的精确坐标为界；原文中的同句重复出现时也不需要模型猜测目标位置。 */
internal data class TtsCastQuestion(
    val lineId: Int,
    val key: TtsCastSegmentKey,
    val text: String,
    val before: String,
    val after: String = "",
    val speakerCues: List<String> = emptyList(),
    val addressee: String? = null,
) {
    // 切分器只会把受限的「姓名：语气词…」作为无引号独立对白。
    val hasPlainLabel: Boolean get() = before.trimEnd().let { it.endsWith('：') || it.endsWith(':') }

    fun mentions(value: String): Boolean = value in before || value in text || value in after
}

internal data class TtsCastParsedAnalysis(val speakers: List<TtsCastSpeaker>,
    val assignments: List<TtsCastLineAttribution>, val reviewed: List<TtsCastSegmentKey>)

/** 分析状态机通过此边界测试分批、过期与取消，不依赖 Android 或真实模型。 */
internal interface TtsCastAnalysisAccess {
    fun snapshot(bookUrl: String): TtsCastAnalysisSnapshot
    fun isCurrent(bookUrl: String, revision: Long): Boolean
    fun isModelCurrent(ref: AiModelRef, fingerprint: String): Boolean = true
    fun mergeSpeakers(bookUrl: String, revision: Long, speakers: List<TtsCastSpeaker>): TtsCastConfig?
    suspend fun read(identity: TtsCastChapterIdentity): TtsCastChapterAttribution?
    suspend fun write(attribution: TtsCastChapterAttribution): Boolean
    fun markComplete(bookUrl: String, revision: Long, chapterIndex: Int): TtsCastConfig? =
        if (isCurrent(bookUrl, revision)) snapshot(bookUrl).config.withChapterAnalyzed(chapterIndex) else null
    suspend fun generate(ref: AiModelRef, messages: List<AiMessage>): AiResult
}

/** AI 扩充名册而不覆盖手工音色、人工性别或改名后保留的旧名别名。 */
internal fun TtsCastConfig.mergeAiSpeakers(incoming: List<TtsCastSpeaker>): TtsCastConfig {
    val merged = speakers.toMutableList()
    incoming.forEach { candidate ->
        val match = copy(speakers = merged).resolveSpeaker(candidate.name)
        val index = when (match) {
            is TtsCastSpeakerMatch.Unique -> merged.indexOfFirst { it.name == match.speaker.name }
            TtsCastSpeakerMatch.Ambiguous -> return@forEach
            TtsCastSpeakerMatch.None -> -1
        }
        if (index < 0) merged += candidate.copy(voiceId = "", kindManuallySet = false)
        else {
            val old = merged[index]
            merged[index] = old.copy(
                kind = if (old.kindManuallySet || candidate.kind == TtsSpeakerKind.UNKNOWN) old.kind else candidate.kind,
                aliases = (old.aliases + candidate.aliases).distinct().filter { it != old.name },
                occurrenceCount = (old.occurrenceCount.toLong() + candidate.occurrenceCount)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }
    return copy(speakers = merged.sortedByDescending { it.occurrenceCount })
}