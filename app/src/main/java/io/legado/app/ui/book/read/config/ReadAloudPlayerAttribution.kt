package io.legado.app.ui.book.read.config

import androidx.compose.runtime.Immutable
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSegment
import io.legado.app.domain.model.ReadAloudParagraph
import io.legado.app.help.ai.TtsCastChapterAttribution
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastManualChapterAttribution
import io.legado.app.help.ai.TtsCastManualChapterIdentity
import io.legado.app.help.ai.TtsCastManualKind
import io.legado.app.help.ai.TtsCastSegmentKey
import io.legado.app.help.ai.TtsDialogueSplitter
import io.legado.app.service.ReadAloudProgress

internal enum class ReadAloudPlayerAttributionSource { LOCAL, AUTOMATIC, MANUAL, UNKNOWN }

@Immutable
internal data class ReadAloudPlayerTextSegment(
    val key: TtsCastSegmentKey,
    val text: String,
    val isDialogue: Boolean,
    val speakerName: String?,
    val source: ReadAloudPlayerAttributionSource,
    val voiceId: String,
    val manualKind: TtsCastManualKind? = null,
)

/** Build transcript labels from the exact paragraph units that the read-aloud service uses. */
internal fun readAloudPlayerTranscript(
    paragraphs: List<ReadAloudParagraph>,
    config: TtsCastConfig,
    automatic: TtsCastChapterAttribution?,
    automaticIdentity: TtsCastChapterIdentity,
    manual: TtsCastManualChapterAttribution?,
    manualIdentity: TtsCastManualChapterIdentity,
    defaultVoiceLabel: String,
): List<ReadAloudPlayerParagraph> {
    val sourceText = paragraphs.map { it.text }
    val split = TtsDialogueSplitter.splitChapter(sourceText, config)
    val autoApplied = automatic?.applyTo(split, config, automaticIdentity) ?: split
    val manualApplied = manual?.applyTo(autoApplied, config, manualIdentity) ?: autoApplied
    val automaticKeys = automatic?.takeIf { it.matches(automaticIdentity) }
        ?.assignments.orEmpty().groupBy { it.key }.filterValues { it.size == 1 }.keys
    val manualChoices = manual?.takeIf { it.identity.matches(manualIdentity) }
        ?.assignments.orEmpty().groupBy { it.key }.filterValues { it.size == 1 }
        .mapValues { it.value.single().override }
    val byParagraph = manualApplied.groupBy { it.paragraphIndex }
    return paragraphs.map { paragraph ->
        val segments = byParagraph[paragraph.index].orEmpty().map { segment ->
            segment.toPlayerSegment(
                config = config,
                automatic = TtsCastSegmentKey.of(segment) in automaticKeys,
                manualKind = manualChoices[TtsCastSegmentKey.of(segment)]?.kind,
                defaultVoiceLabel = defaultVoiceLabel,
            )
        }
        ReadAloudPlayerParagraph(
            id = paragraph.index,
            text = paragraph.text,
            chapterPosition = paragraph.chapterPosition,
            segments = segments,
        )
    }
}

private fun TtsCastSegment.toPlayerSegment(
    config: TtsCastConfig,
    automatic: Boolean,
    manualKind: TtsCastManualKind?,
    defaultVoiceLabel: String,
): ReadAloudPlayerTextSegment {
    val source = when {
        manualKind != null -> ReadAloudPlayerAttributionSource.MANUAL
        automatic -> ReadAloudPlayerAttributionSource.AUTOMATIC
        isDialogue && speaker != null -> ReadAloudPlayerAttributionSource.LOCAL
        isDialogue -> ReadAloudPlayerAttributionSource.UNKNOWN
        else -> ReadAloudPlayerAttributionSource.LOCAL
    }
    val configuredVoice = if (isDialogue && speaker == null) {
        config.fallbackVoice(io.legado.app.data.entities.ai.TtsSpeakerKind.UNKNOWN)
    } else config.voiceFor(speaker)
    val voiceId = configuredVoice.takeIf { it.isNotBlank() } ?: defaultVoiceLabel
    return ReadAloudPlayerTextSegment(
        key = TtsCastSegmentKey.of(this),
        text = text,
        isDialogue = isDialogue,
        speakerName = speaker?.name,
        source = source,
        voiceId = voiceId,
        manualKind = manualKind,
    )
}

/** Resolve only a service-published character position; gaps and stale snapshots stay unhighlighted. */
internal fun readAloudPlayerCurrentSegment(
    paragraphs: List<ReadAloudPlayerParagraph>,
    progress: ReadAloudProgress?,
    displayedChapterIndex: Int,
): TtsCastSegmentKey? {
    if (progress?.kind != ReadAloudProgress.Kind.PARAGRAPH ||
        progress.chapterIndex != displayedChapterIndex || progress.total != paragraphs.size
    ) return null
    val paragraph = paragraphs.singleOrNull { it.id == progress.position } ?: return null
    val chapterPosition = paragraph.chapterPosition ?: return null
    if (chapterPosition < 0) return null
    val characterOffset = progress.characterPosition - chapterPosition - 1
    if (characterOffset !in paragraph.text.indices) return null
    return paragraph.segments.filter { characterOffset >= it.key.charStart &&
        characterOffset < it.key.charStart + it.text.length
    }.singleOrNull()?.key
}
