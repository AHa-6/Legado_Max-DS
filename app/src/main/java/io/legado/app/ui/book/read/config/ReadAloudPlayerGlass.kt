package io.legado.app.ui.book.read.config

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.AppDimens
import kotlin.math.PI
import kotlin.math.sin

/**
 * 播放器的半透明面板。
 *
 * 之所以不用 `Surface(color = ...)`：Material3 的 Surface 会按自身色板做 tonal elevation，
 * 在纯黑背景上叠出来是一块「灰卡」，而播放器要的是「毛玻璃浮在封面上」——
 * 上浅下深的竖向渐变 + 一道极淡描边，才像浮起来的玻璃片。
 * 模糊本身由底层背景承担（背景已经是模糊封面），这里不再叠 blur，
 * 省掉一个需要 API 31 的 RenderEffect。
 */
@Composable
internal fun PlayerGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(AppDimens.playerGlassCornerRadius),
    containerAlpha: Float = AppDimens.PLAYER_GLASS_ALPHA,
    elevation: Dp = 4.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.30f),
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (containerAlpha * 0.42f).coerceAtMost(0.24f)),
                        Color.White.copy(alpha = (containerAlpha * 0.16f).coerceAtMost(0.10f)),
                    )
                )
            ),
        content = content,
    )
}

/** 顶栏圆形按钮底板：38dp 的玻璃圆，外圈命中区由调用方给 48dp。 */
@Composable
internal fun PlayerCircleGlass(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PlayerGlassSurface(
        modifier = modifier.size(AppDimens.playerTopBarButtonSize),
        shape = RoundedCornerShape(percent = 50),
        containerAlpha = AppDimens.PLAYER_TOPBAR_ALPHA,
        elevation = 3.dp,
        content = content,
    )
}

/**
 * 播放/准备指示：三根高低起伏的竖条，替代转圈。
 *
 * 转圈会把"正在合成音频"和"网络加载"混为一谈；NG 用音柱表达"在发声之前先准备"，
 * 用户能看出这是听书而不是普通加载。
 */
@Composable
internal fun PlayerLoadingBars(
    modifier: Modifier = Modifier,
    color: Color = ReadAloudPlayerColors.onSurface,
) {
    val transition = rememberInfiniteTransition(label = "readAloudLoading")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "readAloudLoadingPhase",
    )
    Canvas(modifier = modifier.size(width = 32.dp, height = 28.dp)) {
        val barWidth = 4.dp.toPx()
        val gap = 5.dp.toPx()
        val totalWidth = barWidth * 3 + gap * 2
        repeat(3) { index ->
            val wave = (sin(phase + index * 1.3f) + 1f) / 2f
            val barHeight = 9.dp.toPx() + 13.dp.toPx() * wave
            val left = (size.width - totalWidth) / 2f + index * (barWidth + gap)
            drawRoundRect(
                color = color,
                topLeft = Offset(left, (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}