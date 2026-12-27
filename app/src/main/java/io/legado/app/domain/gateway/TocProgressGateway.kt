package io.legado.app.domain.gateway

import kotlinx.coroutines.flow.Flow

/** 当前书已入库的目录行数，包括卷头，不受搜索关键字影响。 */
internal interface TocProgressGateway {
    fun observeChapterCount(bookUrl: String): Flow<Int>
}
