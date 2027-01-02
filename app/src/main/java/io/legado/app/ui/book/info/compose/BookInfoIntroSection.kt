package io.legado.app.ui.book.info.compose

import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.ui.book.info.BookInfoHostedView
import io.legado.app.ui.theme.AppDimens

/** 与宿主绑定使用同一格式判定，切换为纯文本时不再保留隐藏的网页。 */
internal fun isBookInfoComplexIntro(intro: String?): Boolean =
    intro != null && (intro.startsWith("<useweb>") ||
        intro.startsWith("<usehtml>") || intro.startsWith("<md>"))

/**
 * 经典简介对齐 Max：纯文本走可选中的 Compose Text，复杂格式复用原渲染管线。
 *
 * [introText] 是独立字符串快照，不依赖仅比较 bookUrl 的 Book.equals。
 * 默认保留上游竖屏 16/8、横屏 8/0 的纯文本边距；自定义容器边距仍优先。
 */
@Composable
internal fun BookInfoIntroSection(
    modifier: Modifier = Modifier,
    template: DetailPageTemplate,
    introText: String?,
    introView: View,
    landscape: Boolean = false,
) {
    val defaultInset = AppDimens.bookInfoClassicIntroInset
    val horizontalPadding = template.horizontalPadding?.dp ?:
        if (landscape) 0.dp else defaultInset
    if (isBookInfoComplexIntro(introText)) {
        BookInfoHostedView(introView, modifier.padding(horizontal = horizontalPadding))
    } else {
        val fontSize = template.introFontSize.sp
        val extraLineHeight = with(LocalDensity.current) { template.introLineSpacing.dp.toSp() }
        SelectionContainer {
            Text(
                text = introText ?: stringResource(R.string.book_intro),
                modifier = modifier
                    .padding(
                        start = horizontalPadding +
                            if (template.horizontalPadding == null) defaultInset else 0.dp,
                        end = horizontalPadding,
                        top = defaultInset,
                        bottom = defaultInset,
                    )
                    .fillMaxWidth()
                    .heightIn(min = AppDimens.bookInfoClassicIntroMinHeight),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = fontSize,
                    lineHeight = (fontSize.value * AppDimens.CLASSIC_INTRO_LINE_HEIGHT + extraLineHeight.value).sp,
                    letterSpacing = 0.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
