package io.legado.app.ui.book.cacheSelector

/** 文案在 UI 层按阶段资源化，导出仍沿用原有 ZIP 内容和命名。 */
sealed class BookCacheSelectorUiState {
    object Loading : BookCacheSelectorUiState()
    object Saving : BookCacheSelectorUiState()
    object Idle : BookCacheSelectorUiState()
    object ExportComplete : BookCacheSelectorUiState()
    data class Exporting(
        val stage: BookCacheExportStage = BookCacheExportStage.Preparing,
        val current: Int = 0,
        val total: Int = 0,
        val bookName: String = "",
        val isCancelling: Boolean = false
    ) : BookCacheSelectorUiState()
    data class Error(val operation: BookCacheOperation) : BookCacheSelectorUiState()

    val canEditSelection: Boolean
        get() = this is Idle || this is ExportComplete || this is Error && operation != BookCacheOperation.Load
}

enum class BookCacheOperation { Load, Save, Export }
enum class BookCacheExportStage { Preparing, Copying, Packing, Writing }
