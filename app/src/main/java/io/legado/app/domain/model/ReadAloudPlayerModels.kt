package io.legado.app.domain.model

/**
 * 播放器页面需要的听书配置快照。
 *
 * 这里刻意不带 `Book`/`BookChapter`：UI 只需要书名、来源和引擎标签等展示值，
 * 实体一旦外泄，页面就会重新长出 DAO 调用。书籍身份单列成 [bookUrl]。
 */
data class ReadAloudBookSnapshot(
    val bookUrl: String,
    val name: String,
    val author: String,
    val origin: String?,
)

/** 一次播放器会话的配置视图；字段与原 [io.legado.app.ui.book.read.config.ReadAloudPlayerSession] 一一对应。 */
data class ReadAloudPlayerSnapshot(
    val book: ReadAloudBookSnapshot,
    val chapterCount: Int,
    val engineKey: String,
    val engineLabel: String,
    val voiceLabel: String,
    val multiVoice: Boolean,
    val multiVoiceSupported: Boolean,
    val speakerCount: Int,
    /** 书级声音命令的实际选择键；engineKey 仍是带脚本版本的音频缓存键。 */
    val selectionEngineKey: String = "",
)

/** 正文朗读单元；[index] 是段落下标，与服务端进度用同一坐标系。 */
data class ReadAloudParagraph(val index: Int, val text: String)
