package io.legado.app.ui.book.read.config

import androidx.compose.runtime.Immutable
import io.legado.app.service.ReadAloudProgress
import io.legado.app.ui.book.read.page.provider.ChapterProvider.reviewChar
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceChar

private const val PLAYER_PREVIEW_TEXT_LIMIT = 160
private val playerPreviewWhitespace = Regex("\\s+")

/** 与 NG 的摘要文本规则一致；正文页仍保留原段全文，摘要不参与播放光标计算。 */
internal fun readAloudPlayerPreviewText(text: String): String = text
    .replace(reviewChar, ' ')
    .replace(srcReplaceChar, ' ')
    .replace(playerPreviewWhitespace, " ")
    .trim()
    .take(PLAYER_PREVIEW_TEXT_LIMIT)

internal enum class ReadAloudPlayerPage { COVER, TEXT }

/** The transcript may browse independently; only this state decides whether playback moves the view. */
internal data class ReadAloudPlayerTextViewState(
    val chapterIndex: Int = -1,
    val followsPlayback: Boolean = true,
) {
    fun browseTo(chapterIndex: Int) = copy(chapterIndex = chapterIndex, followsPlayback = false)

    fun returnToPlayback(chapterIndex: Int) = copy(chapterIndex = chapterIndex, followsPlayback = true)

    fun onPlaybackChapterChanged(chapterIndex: Int) =
        if (followsPlayback) copy(chapterIndex = chapterIndex) else this
}

@Immutable
internal data class ReadAloudPlayerParagraph(
    val id: Int,
    val text: String,
    val chapterPosition: Int? = null,
    val segments: List<ReadAloudPlayerTextSegment> = emptyList(),
)

/** 封面页的相邻段落摘要；缺失的首尾邻段用 null 表示，不复制或推测正文。 */
internal data class ReadAloudPlayerParagraphWindow(
    val previous: String?,
    val current: String?,
    val next: String?,
)

/** 按服务当前段落 id 从正文列表取邻段；正文尚未载入时保留播放服务提供的当前文本。 */
internal fun readAloudPlayerParagraphWindow(
    paragraphs: List<ReadAloudPlayerParagraph>,
    currentParagraph: Int,
    fallbackText: String,
): ReadAloudPlayerParagraphWindow {
    val currentIndex = paragraphs.indexOfFirst { it.id == currentParagraph }
    if (currentIndex < 0) {
        return ReadAloudPlayerParagraphWindow(
            previous = null,
            current = fallbackText.takeIf { it.isNotBlank() },
            next = null,
        )
    }
    return ReadAloudPlayerParagraphWindow(
        previous = paragraphs.getOrNull(currentIndex - 1)?.text,
        current = paragraphs[currentIndex].text,
        next = paragraphs.getOrNull(currentIndex + 1)?.text,
    )
}

/** 把服务的朗读单元下标转换为正文 id；文本回退只接受唯一匹配，避免重复对白错位。 */
internal fun readAloudPlayerCurrentParagraph(
    paragraphs: List<ReadAloudPlayerParagraph>,
    progress: ReadAloudProgress?,
    previewText: String,
    displayedChapterIndex: Int? = null,
): Int {
    if (progress != null && displayedChapterIndex != null && progress.chapterIndex != displayedChapterIndex) {
        return -1
    }
    if (progress?.kind == ReadAloudProgress.Kind.PARAGRAPH && progress.total == paragraphs.size) {
        return paragraphs.getOrNull(progress.position)?.id ?: -1
    }
    return if (previewText.isNotBlank()) {
        paragraphs.filter { it.text.contains(previewText) }.singleOrNull()?.id ?: -1
    } else -1
}

/** 滚动坐标属于列表；段落 id 不保证连续，不能直接作为 LazyColumn 的下标。 */
internal fun readAloudPlayerParagraphListIndex(
    paragraphs: List<ReadAloudPlayerParagraph>,
    paragraphId: Int,
): Int = paragraphs.indexOfFirst { it.id == paragraphId }

/** ViewBinding 宿主把服务快照提升到这里；Compose 不另起播放光标或读写偏好。 */
internal data class ReadAloudPlayerState(
    val bookUrl: String = "",
    val bookName: String = "",
    val bookAuthor: String = "",
    val coverPath: String? = null,
    val sourceOrigin: String? = null,
    val chapterIndex: Int = -1,
    val chapterCount: Int = 0,
    val chapterTitle: String = "",
    val hasActiveSession: Boolean = false,
    val textView: ReadAloudPlayerTextViewState = ReadAloudPlayerTextViewState(),
    val textChapterTitle: String = "",
    val previewText: String = "",
    val page: ReadAloudPlayerPage = ReadAloudPlayerPage.COVER,
    val paragraphs: List<ReadAloudPlayerParagraph> = emptyList(),
    val textLoading: Boolean = false,
    val textFailed: Boolean = false,
    val currentParagraph: Int = -1,
    val currentSegmentKey: io.legado.app.help.ai.TtsCastSegmentKey? = null,
    val manualAttributionIdentity: io.legado.app.help.ai.TtsCastManualChapterIdentity? = null,
    val castSpeakers: List<io.legado.app.data.entities.ai.TtsCastSpeaker> = emptyList(),
    val progress: ReadAloudProgress? = null,
    val canSeek: Boolean = false,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val skipByChapter: Boolean = false,
    val multiVoice: Boolean = false,
    val multiVoiceSupported: Boolean = false,
    val modeChanging: Boolean = false,
    val speakerCount: Int = 0,
    val engineKey: String = "",
    val engineLabel: String = "",
    val voiceLabel: String = "",
    val speed: Float = 1f,
    val followsSystemSpeed: Boolean = false,
    val timerMinutes: Int = 0,
    val timerChapters: Int = 0,
    val cacheRunning: Boolean = false,
    val cacheBookName: String = "",
    val cachedUnits: Int = 0,
    val cacheTotalUnits: Int = 0,
) {
    val hasBook: Boolean get() = bookUrl.isNotBlank()
    val hasPreviousChapter: Boolean get() = chapterIndex > 0
    val hasNextChapter: Boolean get() = chapterIndex >= 0 && chapterIndex < chapterCount - 1
}

/** 拖动开始时冻结身份与单位，避免切章/切引擎期间把旧坐标传给新会话。 */
internal data class ReadAloudPlayerSeek(
    val bookUrl: String,
    val engineKey: String,
    val snapshot: ReadAloudProgress,
    val position: Int,
    val multiVoice: Boolean = false,
)

internal sealed interface ReadAloudPlayerAction {
    enum class Command : ReadAloudPlayerAction {
        MINIMIZE, MORE, PLAY_PAUSE, PREVIOUS, NEXT, PREVIOUS_CHAPTER, NEXT_CHAPTER,
        CATALOG, TIMER, SPEED, ENGINE, VOICE, CAST, CACHE, STOP, RETRY_TEXT, MODE,
    }
    data class SelectPage(val page: ReadAloudPlayerPage) : ReadAloudPlayerAction
    data class SelectMode(val multiVoice: Boolean) : ReadAloudPlayerAction
    data class Seek(val target: ReadAloudPlayerSeek) : ReadAloudPlayerAction
    data class BrowseTextChapter(val chapterIndex: Int) : ReadAloudPlayerAction
    data object StopFollowingText : ReadAloudPlayerAction
    data object ReturnToPlaybackText : ReadAloudPlayerAction
    data class PlayFromTextParagraph(val chapterIndex: Int, val paragraphIndex: Int) : ReadAloudPlayerAction
    data class CorrectDialogueAttribution(
        val identity: io.legado.app.help.ai.TtsCastManualChapterIdentity,
        val key: io.legado.app.help.ai.TtsCastSegmentKey,
        val override: io.legado.app.help.ai.TtsCastManualOverride?,
        val createSpeaker: Boolean = false,
    ) : ReadAloudPlayerAction
}

/** Browsing is view-only; this action exists only after an explicit paragraph selection. */
internal fun readAloudPlayerStartAction(
    textView: ReadAloudPlayerTextViewState,
    paragraphs: List<ReadAloudPlayerParagraph>,
    paragraphId: Int,
): ReadAloudPlayerAction.PlayFromTextParagraph? {
    if (textView.chapterIndex < 0 || paragraphs.none { it.id == paragraphId }) return null
    return ReadAloudPlayerAction.PlayFromTextParagraph(textView.chapterIndex, paragraphId)
}
