package io.legado.app.ui.book.read.config

import io.legado.app.data.entities.Book

/** 旧入口兼容桥：人物配置直接进入统一抽屉，不再创建角色→引擎的第二个窗口。 */
class TtsCastConfigDialog : TtsEnginePickerDialog {
    constructor() : super()
    constructor(book: Book, chapterIndex: Int) : super(book, ReadAloudDrawerPage.CAST, chapterIndex)

    // 旧实例恢复的 arguments 只有 book/chapterIndex，也必须恢复到人物页。
    override val defaultInitialPage: ReadAloudDrawerPage get() = ReadAloudDrawerPage.CAST
}
