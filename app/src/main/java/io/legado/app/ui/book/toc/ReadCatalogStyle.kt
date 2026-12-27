package io.legado.app.ui.book.toc

import androidx.annotation.StringRes
import io.legado.app.R

/** 仅正文阅读页可选浮窗，偏好缺失或值未知时沿用全屏目录。 */
internal enum class ReadCatalogStyle(val value: String, @StringRes val label: Int) {
    PAGE("page", R.string.read_catalog_page),
    CARD("card", R.string.read_catalog_card),
    COMPACT_SIDE("compactSide", R.string.read_catalog_side),
    COMPACT_LIST("compactList", R.string.read_catalog_list);

    companion object {
        fun fromValue(value: String?) = entries.firstOrNull { it.value == value } ?: PAGE
    }
}
