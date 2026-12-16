package io.legado.app.ui.widget.components

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal const val ScrollbarIndicatorHideDelayMillis = 1_200L
/** 进入二层使用独立于系统长按阈值的项目交互时长；比系统长按更短但不依赖 MD3。 */
internal const val ScrollbarEnterHoldMillis = 300L
internal const val ScrollbarExpandedHoldMillis = 1_800L
internal const val ScrollbarFadeDurationMillis = 150
internal const val ScrollbarExpansionDurationMillis = 300
internal const val ScrollbarCollapseDurationMillis = 150

/** 两级滚动条的瞬态；不持久化按压、展开或拖拽状态。 */
@Stable
internal class ScrollbarInteractionState {
    var visible by mutableStateOf(false)
        private set
    var expanded by mutableStateOf(false)
        private set
    var pressed by mutableStateOf(false)
        private set
    var dragFraction by mutableStateOf<Float?>(null)
        private set
    var activity by mutableStateOf(0)
        private set

    fun reveal() {
        visible = true
    }

    fun hide() {
        visible = false
    }

    fun beginPress(fraction: Float) {
        pressed = true
        dragFraction = fraction.coerceIn(0f, 1f)
        reveal()
    }

    fun expand() {
        expanded = true
        activity++
        reveal()
    }

    fun dragTo(fraction: Float) {
        dragFraction = fraction.coerceIn(0f, 1f)
        activity++
    }

    fun endPress(cancelled: Boolean) {
        pressed = false
        dragFraction = null
        if (cancelled) expanded = false
        activity++
    }

    fun collapse() {
        expanded = false
        dragFraction = null
    }

    fun reset() {
        visible = false
        expanded = false
        pressed = false
        dragFraction = null
    }
}

/** 命中框与拖动映射共用几何，避免外观缩小后指针映射跳位。 */
internal data class ScrollbarGeometry(
    val railHeightPx: Float,
    val touchTargetPx: Float,
    val paddingPx: Float,
) {
    val hasSpace: Boolean
        get() = railHeightPx >= touchTargetPx + paddingPx * 2f
    val travelPx: Float
        get() = (railHeightPx - paddingPx * 2f - touchTargetPx).coerceAtLeast(0f)

    fun targetTop(fraction: Float): Float =
        paddingPx + travelPx * fraction.coerceIn(0f, 1f)

    fun fractionAt(anchorFraction: Float, anchorY: Float, pointerY: Float): Float =
        (anchorFraction + (pointerY - anchorY) / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
}
