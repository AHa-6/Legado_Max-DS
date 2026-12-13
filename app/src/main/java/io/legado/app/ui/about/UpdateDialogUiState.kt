package io.legado.app.ui.about

import io.legado.app.help.update.AppUpdate.UpdateInfo

/**
 * 详情和列表共享同一批只读附件。只有没有附件的详情才需要加载，加载中的请求随视图销毁。
 * Fragment 将附件和打开位置分开保存，避免重建时再次写入参数中已有的列表。
 */
internal sealed interface UpdateDialogUiState {
    val variants: List<UpdateInfo>

    data class Details(override val variants: List<UpdateInfo> = emptyList()) : UpdateDialogUiState {
        fun openPackages(): UpdateDialogUiState =
            if (variants.isEmpty()) Loading else Packages(variants)
    }

    data class Packages(override val variants: List<UpdateInfo>) : UpdateDialogUiState {
        fun backToDetails() = Details(variants)
    }

    data object Loading : UpdateDialogUiState {
        override val variants = emptyList<UpdateInfo>()

        fun complete(variants: List<UpdateInfo>): UpdateDialogUiState =
            restore(variants, listWasOpen = true)
    }

    companion object {
        /** 缓存缺失时回到可重试的详情，避免恢复出空列表或永远等待已取消的请求。 */
        fun restore(variants: List<UpdateInfo>, listWasOpen: Boolean): UpdateDialogUiState =
            if (listWasOpen && variants.isNotEmpty()) Packages(variants) else Details(variants)
    }
}
