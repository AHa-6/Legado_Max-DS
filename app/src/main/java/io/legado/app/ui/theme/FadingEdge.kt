package io.legado.app.ui.theme

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithContent

/**
 * 横向滚动列表的「边缘渐隐」：内容滑到某侧边界时，那一侧的 24dp 内逐渐淡出。
 *
 * 逐项对齐 md3 的 `Modifier.fadingEdge(state)`（`io.legado.app.ui.theme`，md3 在
 * `BookInfoHeader` 的分类胶囊行与 `AppTabRow` 的页签行上都挂它）。本仓此前没有这个扩展，
 * 所以胶囊行滑到边界时是被**硬切**的 —— 半个胶囊突兀地贴在屏幕边缘，
 * 用户说的「照抄 md3 不全面」里这一处属于看得见的差别（主清单第 6、11 条）。
 *
 * 实现方式：`CompositingStrategy.Offscreen` 把本层内容先画进离屏层，再用
 * `BlendMode.DstIn` 叠一条「透明 → 不透明」的横向渐变作为**遮罩**。
 * `DstIn` 的语义是「保留目标像素中与源 alpha 重叠的部分」，因此渐变不透明的一端
 * 内容原样保留、透明的一端被抹掉，中间平滑过渡。这样不需要知道底色是什么颜色，
 * 也不受 `surfaceContainer` / 跟随封面取色等动态配色影响 —— 这是不能用
 * 「叠一个底色渐变」来做的原因：底色一旦算错就会在边缘露一条色带。
 *
 * 只在**确实还能继续滚**的那一侧画：已经在最左时左侧不淡出，
 * 否则内容会被无端削掉一角（列表短到不用滚时两侧都不画）。
 *
 * @param state 该 LazyRow 的滚动状态，用来判断两侧是否还能滚
 * @param gradientWidth 渐隐带宽度，md3 取 24dp，这里给同一个默认值
 */
fun Modifier.fadingEdge(
    state: LazyListState,
    gradientWidth: Dp = 24.dp,
): Modifier = composed {
    val density = LocalDensity.current
    // 渐变宽度换算成像素：draw 阶段只做几何运算，不能再取 Dp 值
    val widthPx = remember(density, gradientWidth) {
        with(density) { gradientWidth.toPx() }.coerceAtLeast(0f)
    }
    // canScrollBackward / canScrollForward 是 LazyListState 的可观察属性，
    // 直接读就会在滚动位置跨过边界时触发重组（不需要 derivedStateOf 包一层）
    val canScrollBackward = state.canScrollBackward
    val canScrollForward = state.canScrollForward
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    this
        // 必须离屏：BlendMode.DstIn 作用的是「本层已经画出来的内容」，
        // 直接作用在窗口层会把下面的页面背景一起抹掉
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            // 两侧都不能滚 = 内容短到不需要滚动，不画任何渐隐
            if (!canScrollBackward && !canScrollForward) return@drawWithContent
            // 夹一半宽度：极窄的容器（如横屏窄栏）里 24dp 会盖掉整行内容
            val width = widthPx.coerceAtMost(size.width / 2f)
            if (width <= 0f) return@drawWithContent
            if (canScrollBackward) {
                // 左端起笔（RTL 下视觉上在右侧）
                val startX = if (isRtl) size.width - width else 0f
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black,
                        startX = startX,
                        endX = startX + width,
                    ),
                    topLeft = Offset(startX, 0f),
                    size = Size(width, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
            if (canScrollForward) {
                // 右端收笔（RTL 下视觉上在左侧）
                val startX = if (isRtl) 0f else size.width - width
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black,
                        1f to Color.Transparent,
                        startX = startX,
                        endX = startX + width,
                    ),
                    topLeft = Offset(startX, 0f),
                    size = Size(width, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}
