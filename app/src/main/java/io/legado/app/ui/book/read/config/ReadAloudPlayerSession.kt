package io.legado.app.ui.book.read.config

import io.legado.app.domain.gateway.ReadAloudBookHint
import io.legado.app.domain.gateway.ReadAloudPlayerGateway
import io.legado.app.domain.model.ReadAloudParagraph
import io.legado.app.domain.model.ReadAloudPlayerSnapshot
import io.legado.app.domain.model.ReadAloudTextChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 播放器页面的读取入口。
 *
 * 这里不再直接查询数据库，也不再向页面交出 `Book` 实体：读取全部由
 * [ReadAloudPlayerGateway] 实现，本文件只把 UI 的 `ReadAloudPlayerParagraph`
 * 与领域模型对一次名。挂载与未入架书的兜底仍由调用方提供 hint。
 */

/** 兼容旧签名：把宿主提供的 Book 折成 hint，避免调用点同时改两处。 */
internal fun io.legado.app.data.entities.Book.toReadAloudHint() = ReadAloudBookHint(
    bookUrl = bookUrl,
    name = name,
    author = author,
    origin = origin,
)

internal suspend fun readAloudPlayerSession(
    gateway: ReadAloudPlayerGateway,
    bookUrl: String,
    fallback: ReadAloudBookHint?,
): ReadAloudPlayerSnapshot? = withContext(Dispatchers.IO) {
    currentCoroutineContext().ensureActive()
    gateway.loadSession(bookUrl, fallback)
}

internal suspend fun readAloudPlayerTextChapter(
    gateway: ReadAloudPlayerGateway,
    bookUrl: String,
    chapterIndex: Int,
    fallback: ReadAloudBookHint? = null,
): ReadAloudTextChapter? = withContext(Dispatchers.IO) {
    currentCoroutineContext().ensureActive()
    gateway.loadTextChapter(bookUrl, chapterIndex, fallback)
}

internal suspend fun readAloudPlayerParagraphs(
    gateway: ReadAloudPlayerGateway,
    bookUrl: String,
    chapterIndex: Int,
    fallback: ReadAloudBookHint? = null,
): List<ReadAloudPlayerParagraph> = withContext(Dispatchers.IO) {
    currentCoroutineContext().ensureActive()
    gateway.loadParagraphs(bookUrl, chapterIndex, fallback).map { it.toUi() }
}

private fun ReadAloudParagraph.toUi() = ReadAloudPlayerParagraph(id = index, text = text, chapterPosition = chapterPosition)