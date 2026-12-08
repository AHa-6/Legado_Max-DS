package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageCardContainerColor

/** 在当前卡片底色上合成轻量选中底色，日夜与自定义主题共用同一口径。 */
@Composable
internal fun bookCacheSelectionColor(): Color = pageAccentColor()
    .copy(alpha = AppDimens.CACHE_SELECTOR_SELECTED_ALPHA)
    .compositeOver(pageCardContainerColor())
