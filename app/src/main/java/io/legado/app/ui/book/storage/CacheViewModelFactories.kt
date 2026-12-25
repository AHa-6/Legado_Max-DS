package io.legado.app.ui.book.storage

import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.legado.app.data.appDb
import io.legado.app.data.repository.CacheQualityRepository
import io.legado.app.help.book.isLocal
import io.legado.app.model.CacheBook
import io.legado.app.service.ExportBookService
import splitties.init.appCtx

// 两个页面的章节重试沿用同一缓存服务。ViewModel 可跨页面重建，不捕获 Activity。
private val cacheTaskStarter = CacheTaskStarter { book, chapters ->
    val indexes = chapters.asSequence()
        .filterNot { it.isVolume }
        .map { it.index }
        .distinct()
        .sorted()
        .toList()
    if (indexes.isEmpty() || book.isLocal) {
        0
    } else {
        indexes.toRanges().forEach { (start, end) ->
            CacheBook.start(appCtx, book, start, end)
        }
        indexes.size
    }
}

internal val cacheManageFactory = CacheManageViewModel.Factory(cacheTaskStarter)

internal val cacheQualityFactory = viewModelFactory {
    initializer {
        CacheQualityViewModel(
            CacheQualityRepository(
                appDb.bookDao,
                appDb.bookChapterDao,
                cacheTaskStarter::start,
                isExporting = { ExportBookService.exportProgress.containsKey(it) },
            ),
        )
    }
}
