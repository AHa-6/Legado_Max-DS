package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import io.legado.app.ui.theme.AppDimens

/**
 * 深色柔雾面：语义表面渐变、细边线与背景模糊共同提供层次。
 *
 * 这里不读取/实时模糊下方图层；模糊只由背景的有界 Glide 请求承担。
 * 容器叠加暗色而不是透明白，避免亮封面使正文面板变成一块发白的灰卡。
 */
@Composable
internal fun PlayerGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    containerAlpha: Float = AppDimens.PLAYER_GLASS_ALPHA,
    elevation: Dp = AppDimens.playerQuickActionElevation,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalReadAloudImmersiveColors.current
    val opacity = containerAlpha.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .shadow(elevation, shape)
            .clip(shape)
            .background(
                Brush.verticalGradient(listOf(
                    colors.glassTop.copy(alpha = opacity),
                    colors.glassBottom.copy(alpha = (opacity + 0.18f).coerceAtMost(0.88f)),
                ))
            )
            .border(AppDimens.manageCardBorderWidth, colors.outline.copy(alpha = 0.48f), shape),
        content = content,
    )
}

/** 视觉圆保持既有尺寸，外层命中框由调用方保留 48dp。 */
@Composable
internal fun PlayerCircleGlass(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PlayerGlassSurface(
        modifier = modifier.size(AppDimens.playerTopBarButtonSize),
        shape = CircleShape,
        containerAlpha = AppDimens.PLAYER_TOPBAR_ALPHA,
        elevation = AppDimens.playerVoicePillElevation,
        content = content,
    )
}

/**
 * 准备状态保留音柱标记；采用静态三柱，避免每帧重画、墨水屏闪烁与减少动态效果失效。
 * 真正的播放/暂停状态与无障碍文案仍由调用方提供。
 */
@Composable
internal fun PlayerLoadingBars(
    modifier: Modifier = Modifier,
    color: Color = ReadAloudPlayerColors.onSurface,
) {
    Canvas(modifier = modifier.size(
        width = AppDimens.playerQuickActionButtonSize,
        height = AppDimens.playerDockPlayIconSize,
    )) {
        val barWidth = AppDimens.bookInfoSmallSpacing.toPx()
        val gap = AppDimens.playerQuickActionLabelSpacing.toPx()
        val totalWidth = barWidth * 3 + gap * 2
        repeat(3) { index ->
            val barHeight = size.height * if (index == 1) 0.90f else 0.52f
            drawRoundRect(
                color = color,
                topLeft = Offset((size.width - totalWidth) / 2f + index * (barWidth + gap),
                    (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}
