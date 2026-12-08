package io.legado.app.ui.widget.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.ColorUtils
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 共用两级外观、显隐与无障碍入口；列表/网格/瀑布流/普通滚动只提供进度适配。 */
@Composable
internal fun ScrollbarHandle(
    modifier: Modifier = Modifier,
    scrollFraction: Float,
    canScroll: Boolean,
    isScrollInProgress: Boolean,
    onScrollFractionChange: (Float) -> Unit,
    bottomInset: Dp = 0.dp,
) {
    val interaction = remember { ScrollbarInteractionState() }
    var railHeightPx by remember { mutableStateOf(0f) }
    val density = LocalDensity.current
    val geometry = with(density) {
        ScrollbarGeometry(
            railHeightPx = railHeightPx,
            touchTargetPx = AppDimens.scrollbarTouchTarget.toPx(),
            paddingPx = AppDimens.scrollbarVerticalPadding.toPx(),
        )
    }
    val enabled = canScroll && geometry.hasSpace
    LaunchedEffect(geometry) { interaction.reset() }
    LaunchedEffect(
        geometry, enabled, isScrollInProgress, interaction.pressed, interaction.expanded, interaction.activity,
    ) {
        if (!enabled) {
            interaction.reset()
        } else {
            interaction.reveal()
            when {
                interaction.pressed -> Unit
                interaction.expanded -> {
                    delay(ScrollbarExpandedHoldMillis)
                    interaction.collapse()
                }
                !isScrollInProgress -> {
                    delay(ScrollbarIndicatorHideDelayMillis)
                    interaction.hide()
                }
            }
        }
    }
    val isDark = AppConfig.isNightTheme
    val isEInk = AppConfig.isEInkMode
    val alpha by animateFloatAsState(
        targetValue = if (enabled && interaction.visible) 1f else 0f,
        animationSpec = if (isEInk) snap() else tween(
            durationMillis = ScrollbarFadeDurationMillis,
            easing = FastOutSlowInEasing,
        ),
        label = "TwoStageScrollbarAlpha",
    )
    val currentOnScrollFractionChange by rememberUpdatedState(onScrollFractionChange)
    val haptic = LocalHapticFeedback.current
    val colors = scrollbarColors(isDark, isEInk)
    val displayFraction = interaction.dragFraction ?: scrollFraction

    Box(
        modifier = modifier
            .width(AppDimens.scrollbarRailWidth)
            .fillMaxHeight()
            .padding(bottom = bottomInset)
            // 测量节点始终存在；小弹窗高度不足时只停用交互，不跳过测量。
            .onSizeChanged { railHeightPx = it.height.toFloat() }
            .scrollbarGestures(
                config = ScrollbarGestureConfig(
                    enabled, interaction.visible, interaction.expanded, displayFraction, geometry,
                ),
                onPress = interaction::beginPress,
                onActivate = {
                    if (!interaction.expanded) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    interaction.expand()
                },
                onDrag = { fraction ->
                    interaction.dragTo(fraction)
                    currentOnScrollFractionChange(fraction)
                },
                onFinish = interaction::endPress,
            )
    ) {
        if (enabled) {
            ScrollbarThumb(
                modifier = Modifier.align(Alignment.TopEnd),
                interaction = interaction,
                geometry = geometry,
                scrollFraction = scrollFraction,
                colors = colors,
                alpha = alpha,
                onScrollFractionChange = { currentOnScrollFractionChange(it) },
            )
        }
    }
}

@Composable
private fun ScrollbarThumb(
    modifier: Modifier,
    interaction: ScrollbarInteractionState,
    geometry: ScrollbarGeometry,
    scrollFraction: Float,
    colors: ScrollbarColors,
    alpha: Float,
    onScrollFractionChange: (Float) -> Unit,
) {
    val primary = colors.primary
    val indicatorColor = colors.indicator
    val containerColor = colors.container
    val borderColor = colors.border
    val shadowColor = colors.shadow
    val isEInk = colors.isEInk
    val handleShape = RoundedCornerShape(AppDimens.scrollbarHandleCornerRadius)
    val displayFraction = interaction.dragFraction ?: scrollFraction
    val controlLabel = stringResource(R.string.fast_scroll_control)
    val expandLabel = stringResource(R.string.fast_scroll_expand)
    val collapseLabel = stringResource(R.string.fast_scroll_collapse)
    val stateLabel = stringResource(
        if (interaction.expanded) R.string.fast_scroll_expanded_state else R.string.fast_scroll_collapsed_state
    )

    Box(
        modifier = modifier
            .offset { IntOffset(0, geometry.targetTop(displayFraction).roundToInt()) }
            .size(AppDimens.scrollbarTouchTarget)
            // 读屏可直接展开/调节，不强迫用户完成长按；闲置淡出也保留该入口。
            .semantics {
                contentDescription = controlLabel
                stateDescription = stateLabel
                progressBarRangeInfo = ProgressBarRangeInfo(scrollFraction, 0f..1f)
                onClick(label = expandLabel) {
                    interaction.expand()
                    true
                }
                setProgress { fraction ->
                    if (!fraction.isFinite()) return@setProgress false
                    interaction.expand()
                    onScrollFractionChange(fraction.coerceIn(0f, 1f))
                    true
                }
                customActions = if (interaction.expanded) listOf(
                    CustomAccessibilityAction(collapseLabel) {
                        interaction.collapse()
                        true
                    }
                ) else emptyList()
            }
    ) {
        // 仅绘制层淡出，外层48dp语义节点不透明，读屏入口始终可到达。
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { this.alpha = alpha }
                .padding(end = AppDimens.scrollbarEdgeInset)
        ) {
            if (interaction.expanded) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(AppDimens.scrollbarHandleWidth)
                        .height(AppDimens.scrollbarHandleHeight)
                        .shadow(
                            elevation = if (isEInk) AppDimens.scrollbarHandleShadowElevationEInk
                            else AppDimens.scrollbarHandleShadowElevation,
                            shape = handleShape,
                            clip = false,
                            ambientColor = shadowColor,
                            spotColor = shadowColor,
                        )
                        .clip(handleShape)
                        .background(containerColor)
                        .border(AppDimens.scrollbarHandleBorderWidth, borderColor, handleShape),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Image(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = null,
                        modifier = Modifier.size(AppDimens.scrollbarChevronSize),
                        colorFilter = ColorFilter.tint(primary.copy(alpha = AppDimens.SCROLLBAR_HANDLE_ICON_ALPHA)),
                    )
                    Box(Modifier.height(AppDimens.scrollbarChevronSpacing))
                    Image(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(AppDimens.scrollbarChevronSize),
                        colorFilter = ColorFilter.tint(primary.copy(alpha = AppDimens.SCROLLBAR_HANDLE_ICON_ALPHA)),
                    )
                }
            } else {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .width(AppDimens.scrollbarIndicatorWidth)
                        .height(AppDimens.scrollbarIndicatorHeight)
                        .clip(handleShape)
                        .background(indicatorColor)
                )
            }
        }
    }
}

private data class ScrollbarColors(
    val primary: Color,
    val indicator: Color,
    val container: Color,
    val border: Color,
    val shadow: Color,
    val isEInk: Boolean,
)

@Composable
private fun scrollbarColors(isDark: Boolean, isEInk: Boolean): ScrollbarColors {
    val primary = MaterialTheme.colorScheme.primary
    val neutral = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
    val indicatorColor = Color(
        ColorUtils.blendColors(neutral.toArgb(), primary.toArgb(), AppDimens.SCROLLBAR_INDICATOR_BLEND)
    ).copy(alpha = when {
        isEInk -> 1f
        isDark -> AppDimens.SCROLLBAR_INDICATOR_ALPHA_DARK
        else -> AppDimens.SCROLLBAR_INDICATOR_ALPHA_LIGHT
    })
    val baseColor = if (isDark) MaterialTheme.colorScheme.surfaceVariant else Color.White
    val containerColor = Color(
        ColorUtils.blendColors(
            baseColor.toArgb(), primary.toArgb(),
            if (isDark) AppDimens.SCROLLBAR_HANDLE_BLEND_DARK else AppDimens.SCROLLBAR_HANDLE_BLEND_LIGHT,
        )
    ).copy(alpha = when {
        isEInk -> 1f
        isDark -> AppDimens.SCROLLBAR_HANDLE_ALPHA_DARK
        else -> AppDimens.SCROLLBAR_HANDLE_ALPHA_LIGHT
    })
    val borderColor = primary.copy(alpha = if (isEInk) {
        AppDimens.SCROLLBAR_HANDLE_BORDER_ALPHA_EINK
    } else {
        AppDimens.SCROLLBAR_HANDLE_BORDER_ALPHA
    })
    val shadowColor = Color.Black.copy(alpha = if (isDark) {
        AppDimens.SCROLLBAR_HANDLE_SHADOW_ALPHA_DARK
    } else {
        AppDimens.SCROLLBAR_HANDLE_SHADOW_ALPHA_LIGHT
    })
    return ScrollbarColors(primary, indicatorColor, containerColor, borderColor, shadowColor, isEInk)
}
