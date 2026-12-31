package io.legado.app.ui.book.info

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailSectionKey
import io.legado.app.help.config.visibleKeys
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.key
import io.legado.app.ui.theme.AppDimens

/** 正文与头部共用宿主色板；成熟的 HTML、Markdown、WebView 简介仍通过 AndroidView 渲染。 */
@Composable
fun BookInfoBody(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    template: DetailPageTemplate,
    introView: View,
    authorWorksView: View,
    onShelfClick: () -> Unit = {},
    onTocClick: () -> Unit = {},
    onGroupClick: () -> Unit = {},
    onTagLongClick: () -> Unit = {},
    onChangeSourceClick: () -> Unit = {},
    onReadRecordClick: () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface),
        verticalArrangement = Arrangement.spacedBy(template.sectionSpacing.dp),
    ) {
        template.visibleKeys().forEach { section ->
            key(section) {
                when (section) {
                    DetailSectionKey.ACTIONS -> BookInfoActions(
                        template = template,
                        inBookshelf = state.inBookshelf,
                        onShelfClick = onShelfClick,
                        onTocClick = onTocClick,
                        onGroupClick = onGroupClick,
                        onTagLongClick = onTagLongClick,
                        onChangeSourceClick = onChangeSourceClick,
                    )
                    DetailSectionKey.SUMMARY -> BookInfoSummary(
                        state = state,
                        template = template,
                        onReadRecordClick = onReadRecordClick,
                    )
                    DetailSectionKey.INTRO -> BookInfoHostedView(
                        introView, Modifier.padding(horizontal = template.horizontalPadding?.dp ?: AppDimens.bookInfoSectionSpacing),
                    )
                    DetailSectionKey.AUTHOR_WORKS -> {
                        if (state.showAuthorOtherWorks) BookInfoHostedView(authorWorksView)
                        Unit
                    }
                    else -> Unit
                }
            }
        }
        Spacer(Modifier.height(AppDimens.bookInfoFabSpacer))
    }
}

/** 两套原生布局只挂载同一份简介和作者作品，切换时先解除旧容器的父子关系。 */
@Composable
internal fun BookInfoHostedView(view: View, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { context ->
            FrameLayout(context).apply {
                (view.parent as? ViewGroup)?.removeView(view)
                addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        },
        onReset = null,
        onRelease = { it.removeAllViews() },
    )
}
