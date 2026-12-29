package io.legado.app.ui.book.info

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.ui.theme.AppDimens

/** 正文与头部共用宿主色板；成熟的 HTML、Markdown、WebView 简介仍通过 AndroidView 渲染。 */
@Composable
fun BookInfoBody(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    introView: View,
    authorWorksView: View,
    onShelfClick: () -> Unit = {},
    onTocClick: () -> Unit = {},
    onGroupClick: () -> Unit = {},
    onTagLongClick: () -> Unit = {},
    onChangeSourceClick: () -> Unit = {},
    onReadRecordClick: () -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        BookInfoActions(
            inBookshelf = state.inBookshelf,
            onShelfClick = onShelfClick,
            onTocClick = onTocClick,
            onGroupClick = onGroupClick,
            onTagLongClick = onTagLongClick,
            onChangeSourceClick = onChangeSourceClick,
        )
        BookInfoSummary(state = state, onReadRecordClick = onReadRecordClick)
        AndroidView(
            modifier = Modifier.fillMaxWidth().padding(horizontal = AppDimens.bookInfoSectionSpacing),
            factory = { introView },
        )
        if (state.showAuthorOtherWorks) {
            AndroidView(modifier = Modifier.fillMaxWidth(), factory = { authorWorksView })
        }
        Spacer(Modifier.height(AppDimens.bookInfoFabSpacer))
    }
}