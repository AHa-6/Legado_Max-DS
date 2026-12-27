package io.legado.app.data.repository

import io.legado.app.data.dao.BookChapterDao
import io.legado.app.domain.gateway.TocProgressGateway
import kotlinx.coroutines.flow.Flow

/** 目录窗口只需知道本书的入库进度，不需要从每次表变更中读取整本目录。 */
internal class TocProgressRepository(private val chapterDao: BookChapterDao) : TocProgressGateway {
    override fun observeChapterCount(bookUrl: String): Flow<Int> =
        chapterDao.observeChapterCount(bookUrl)
}
