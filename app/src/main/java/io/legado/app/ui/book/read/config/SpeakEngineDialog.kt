package io.legado.app.ui.book.read.config

import android.os.Bundle
import io.legado.app.data.entities.Book

/** 保留旧入口及回调的类名，所有调用统一呈现升级后的 Compose 管理器。 */
class SpeakEngineDialog() : TtsEnginePickerDialog() {
    constructor(book: Book) : this() {
        arguments = Bundle().apply { putParcelable("book", book) }
    }

    interface CallBack {
        fun upSpeakEngineSummary()
    }
}
