package io.legado.app.ui.book.read.config

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.ReadAloudBookHint
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService

/** 旧弹窗的 Book 参数边界；后台书籍与阅读页不一致时禁止回退到阅读页的书。 */
internal suspend fun currentReadAloudSettingsBook(gateway: ReadAloudSettingsGateway): Book? {
    val reader = ReadBook.book
    val activeUrl = BaseReadAloudService.activeBookUrl?.takeIf {
        BaseReadAloudService.isRun && it.isNotBlank()
    } ?: return reader
    if (reader?.bookUrl == activeUrl) return reader
    val fallback = ReadAloudBookHint(
        bookUrl = activeUrl,
        name = BaseReadAloudService.activeBookName.orEmpty(),
        author = BaseReadAloudService.activeBookAuthor.orEmpty(),
        origin = null,
    )
    val snapshot = gateway.loadBookSnapshot(activeUrl, fallback) ?: return null
    return Book(
        bookUrl = snapshot.bookUrl,
        name = snapshot.name,
        author = snapshot.author,
        origin = snapshot.origin ?: BookType.localTag,
    )
}

/** 异步读取后复核身份，拒绝服务已换书的旧摘要与旧入口。 */
internal fun readAloudSettingsBookUrl(): String? =
    BaseReadAloudService.activeBookUrl?.takeIf { BaseReadAloudService.isRun && it.isNotBlank() }
        ?: ReadBook.book?.bookUrl
