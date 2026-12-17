package io.legado.app.ui.book.read.config

import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget

/**
 * 播放器撤销提示只属于书与实际引擎，章节推进不改变身份。
 *
 * 保存回调可以早于播放器配置读取：先接受凭据的选择键，首次新快照再补缓存版本键。
 * 操作代次使跨书、引擎往返及后续保存后的异步反馈失效；Store 仍负责原子写入校验。
 */
internal class ReadAloudPlayerVoiceUndo {
    internal data class Attempt(
        val receipt: TtsPickerVoiceUndo,
        val generation: Long,
        val cacheEngineKey: String?,
    )

    var receipt: TtsPickerVoiceUndo? = null
        private set
    private var generation = 0L
    private var bookUrl = ""
    private var selectionEngineKey: String? = null
    private var cacheEngineKey: String? = null
    private var attempt: Attempt? = null

    fun offer(saved: TtsPickerVoiceUndo, currentBookUrl: String): Boolean {
        if (saved.target != TtsPickerVoiceUndoTarget.SINGLE || saved.bookUrl != currentBookUrl) return false
        clear()
        bookUrl = currentBookUrl
        selectionEngineKey = saved.expectedEngineKey
        receipt = saved
        return true
    }

    fun bindBook(currentBookUrl: String) {
        if (bookUrl == currentBookUrl) return
        clear()
        bookUrl = currentBookUrl
    }

    fun observe(currentBookUrl: String, selectionKey: String, cacheKey: String) {
        bindBook(currentBookUrl)
        if ((selectionEngineKey != null && selectionEngineKey != selectionKey) ||
            (cacheEngineKey != null && cacheEngineKey != cacheKey)) clear()
        selectionEngineKey = selectionKey
        cacheEngineKey = cacheKey
    }

    fun dismiss(saved: TtsPickerVoiceUndo) {
        if (receipt === saved) receipt = null
    }

    fun consume(saved: TtsPickerVoiceUndo): Attempt? {
        if (receipt !== saved) return null
        receipt = null
        return Attempt(saved, generation, cacheEngineKey).also { attempt = it }
    }

    fun isCurrent(value: Attempt): Boolean = attempt === value && value.generation == generation &&
        bookUrl == value.receipt.bookUrl && selectionEngineKey == value.receipt.expectedEngineKey &&
        (value.cacheEngineKey == null || value.cacheEngineKey == cacheEngineKey)

    fun matches(value: Attempt, currentBookUrl: String, selectionKey: String, cacheKey: String): Boolean =
        isCurrent(value) && currentBookUrl == value.receipt.bookUrl &&
            selectionKey == value.receipt.expectedEngineKey &&
            (cacheEngineKey == null || cacheEngineKey == cacheKey)

    fun clear() {
        ++generation
        receipt = null
        attempt = null
        selectionEngineKey = null
        cacheEngineKey = null
    }
}
