package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSegment
import java.security.MessageDigest

/** 只保存指纹，不把书籍原文、来源地址或凭据放入角色归属缓存。 */
internal object TtsCastFingerprint {
    fun text(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun chapter(paragraphs: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        paragraphs.forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
            digest.update(0.toByte())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

/** 身份覆盖书、章、来源、正文、模型配置和人工重置；切分/提示升级显式失效。 */
data class TtsCastChapterIdentity(
    val bookFingerprint: String,
    val chapterIndex: Int,
    val contentFingerprint: String,
    val sourceFingerprint: String,
    val modelFingerprint: String,
    val castRevision: String,
    val splitterVersion: Int = 2,
    val promptVersion: Int = 2,
) {
    companion object {
        fun create(bookUrl: String, chapterIndex: Int, paragraphs: List<String>,
            sourceIdentity: String, modelFingerprint: String, castRevision: String?): TtsCastChapterIdentity =
            TtsCastChapterIdentity(TtsCastFingerprint.text(bookUrl), chapterIndex,
                TtsCastFingerprint.chapter(paragraphs), TtsCastFingerprint.text(sourceIdentity),
                TtsCastFingerprint.text(modelFingerprint), castRevision.orEmpty())
    }
}

/** 同句文字也按段落、对白序号和原文偏移区分。 */
data class TtsCastSegmentKey(val paragraphIndex: Int, val dialogueIndex: Int, val charStart: Int,
    val textFingerprint: String) {
    companion object {
        fun of(segment: TtsCastSegment) = TtsCastSegmentKey(segment.paragraphIndex,
            segment.dialogueIndex, segment.charStartInParagraph, TtsCastFingerprint.text(segment.text))
    }
}

data class TtsCastLineAttribution(val key: TtsCastSegmentKey, val speakerName: String)

data class TtsCastChapterAttribution(
    val identity: TtsCastChapterIdentity,
    val assignments: List<TtsCastLineAttribution> = emptyList(),
    val reviewed: List<TtsCastSegmentKey> = emptyList(),
    val complete: Boolean = false,
) {
    fun matches(expected: TtsCastChapterIdentity): Boolean = identity == expected
    fun covers(keys: List<TtsCastSegmentKey>): Boolean = reviewed.toSet().containsAll(keys)

    /** 只给对白绑定当前名册内仍存在的角色，音色始终取最新人工配置。 */
    fun applyTo(segments: List<TtsCastSegment>, config: TtsCastConfig,
        expected: TtsCastChapterIdentity): List<TtsCastSegment> {
        if (!config.enabled || !matches(expected)) return segments
        val unique = assignments.groupBy { it.key }.filterValues { it.size == 1 }
        val checked = reviewed.toSet()
        return segments.map { segment ->
            val key = TtsCastSegmentKey.of(segment)
            val name = unique[key]?.singleOrNull()?.speakerName
            val speaker = name?.let(config::matchSpeaker)
            when {
                !segment.isDialogue -> segment
                speaker != null -> segment.copy(speaker = speaker, inheritedSpeaker = false)
                key in checked -> segment.copy(speaker = null, inheritedSpeaker = false)
                else -> segment
            }
        }
    }
}