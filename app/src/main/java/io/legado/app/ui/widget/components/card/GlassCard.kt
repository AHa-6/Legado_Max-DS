package io.legado.app.ui.widget.components.card

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 玻璃卡片容器。
 *
 * @param onLongClick 长按回调。为 null 时行为与旧版完全一致（走 `Card(onClick=)` 的原生
 *   点击重载，自带水波纹与 `Role.Button` 语义）。**非 null 时**改用无点击的 `Card` 重载 +
 *   自挂 `combinedClickable`：`Card(onClick=)` 只接受单击，没有长按入口，而详情页的
 *   「分组·标签」一格需要点按改分组、长按改标签。此时水波纹与语义由 `combinedClickable`
 *   自己提供（点击语义仍等价），视觉差异仅是水波纹裁剪由 Card 内部改到外层 `clip`。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    cornerRadius: Dp = 16.dp,
    elevation: Dp = 0.dp,
    border: BorderStroke? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val colors = CardDefaults.cardColors(
        containerColor = containerColor,
        contentColor = contentColor
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = elevation)
    if (onLongClick != null) {
        Card(
            modifier = modifier
                .clip(shape)
                .combinedClickable(
                    onClick = onClick ?: {},
                    onLongClick = onLongClick,
                    onLongClickLabel = onLongClickLabel,
                ),
            shape = shape,
            colors = colors,
            elevation = cardElevation,
            border = border,
        ) {
            content()
        }
    } else {
        Card(
            modifier = modifier,
            shape = shape,
            colors = colors,
            elevation = cardElevation,
            border = border,
            onClick = onClick ?: {}
        ) {
            content()
        }
    }
}