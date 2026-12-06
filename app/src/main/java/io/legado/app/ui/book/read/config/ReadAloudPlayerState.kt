package io.legado.app.ui.book.read.config

import androidx.compose.runtime.Immutable
import io.legado.app.service.ReadAloudProgress

internal enum class ReadAloudPlayerPage { COVER, TEXT }

@Immutable
internal data class ReadAloudPlayerParagraph(val id: Int, val text: String)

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
    val previewText: String = "",
    val page: ReadAloudPlayerPage = ReadAloudPlayerPage.COVER,
    val paragraphs: List<ReadAloudPlayerParagraph> = emptyList(),
    val textLoading: Boolean = false,
    val textFailed: Boolean = false,
    val currentParagraph: Int = -1,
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
}