package io.legado.app.ui.widget.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class ScrollbarGestureConfig(
    val enabled: Boolean,
    val visible: Boolean,
    val expanded: Boolean,
    val fraction: Float,
    val geometry: ScrollbarGeometry,
)

/** 让未激活的边缘手势可继续交给同层内容，而不是被覆盖层的命中测试截断。 */
internal fun Modifier.scrollbarGestures(
    config: ScrollbarGestureConfig,
    onPress: (Float) -> Unit,
    onActivate: () -> Unit,
    onDrag: (Float) -> Unit,
    onFinish: (Boolean) -> Unit,
): Modifier = then(ScrollbarGestureElement(config, onPress, onActivate, onDrag, onFinish))

private data class ScrollbarGestureElement(
    val config: ScrollbarGestureConfig,
    val onPress: (Float) -> Unit,
    val onActivate: () -> Unit,
    val onDrag: (Float) -> Unit,
    val onFinish: (Boolean) -> Unit,
) : ModifierNodeElement<ScrollbarGestureNode>() {
    override fun create() = ScrollbarGestureNode(this)

    override fun update(node: ScrollbarGestureNode) = node.update(this)

    override fun InspectorInfo.inspectableProperties() {
        name = "twoStageScrollbarGestures"
        properties["expanded"] = config.expanded
    }
}

/**
 * pending 时只屏蔽可见指示块上的点击/条目长按，不消费隐藏状态的 down；越过 touchSlop 后由下层
 * scrollable 接管。长按成功才消费移动。锚点在激活时固定，重组和列表估算变化不能反向移动手指锚点。
 *
 * 隐藏状态仍监听当前进度位置，但在长按成功前不消费任何事件。这样指示条淡出后，短点和普通滑动
 * 仍然穿透到目录内容，按住当前位置达到进入时长则可以把二层唤回。
 */
private class ScrollbarGestureNode(
    private var element: ScrollbarGestureElement,
) : Modifier.Node(), PointerInputModifierNode, CompositionLocalConsumerModifierNode {
    private var pointerId: PointerId? = null
    private var downPosition = Offset.Zero
    private var lastPosition = Offset.Zero
    private var anchorY = 0f
    private var anchorFraction = 0f
    private var touchSlop = 0f
    private var dragging = false
    private var consumesPointer = false
    private var ignoreUntilUp = false
    private var consumedInInitial = false
    private var holdJob: Job? = null

    fun update(updated: ScrollbarGestureElement) {
        val previous = element.config
        element = updated
        if (!updated.config.enabled ||
            previous.geometry != updated.config.geometry ||
            (previous.expanded && !updated.config.expanded)
        ) {
            finish(cancelled = true)
        }
    }

    // 必须在轨道这一层共享，只有内层 thumb 共享不足以穿过外层兄弟的命中测试。
    override fun sharePointerInputWithSiblings(): Boolean = true

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (pass == PointerEventPass.Final) {
            // pending移动不由本节点消费；下层/同层在Main接管后，及时撤销长按候选。
            // 隐藏状态的 down 可以被条目 clickable 消费，这本身不应取消候选；移动或抬手之后
            // 的消费才表示下层已经接管了这次手势。
            val change = pointerEvent.changes.firstOrNull { it.id == pointerId }
            if (!consumedInInitial && change?.isConsumed == true && change.previousPressed) {
                finish(cancelled = true)
                ignoreUntilUp = pointerEvent.changes.any { it.pressed }
            }
            return
        }
        if (pass != PointerEventPass.Initial) return
        consumedInInitial = false
        if (ignoreUntilUp) {
            if (pointerEvent.changes.none { it.pressed }) ignoreUntilUp = false
            return
        }
        if (pointerEvent.changes.count { it.pressed } > 1) {
            finish(cancelled = true)
            ignoreUntilUp = true
            return
        }
        val config = element.config
        if (!config.enabled) return
        val activeId = pointerId
        if (activeId == null) {
            val down = pointerEvent.changes.firstOrNull {
                it.pressed && !it.previousPressed && !it.isConsumed
            } ?: return
            val top = config.geometry.targetTop(config.fraction)
            // 调用modifier可能fillMaxSize；命中仍限定在与TopEnd外观一致的48dp贴边框。
            val targetLeft = if (currentValueOf(LocalLayoutDirection) == LayoutDirection.Rtl) 0f
            else (bounds.width - config.geometry.touchTargetPx).coerceAtLeast(0f)
            val targetRight = (targetLeft + config.geometry.touchTargetPx).coerceAtMost(bounds.width.toFloat())
            if (down.position.x !in targetLeft..targetRight ||
                down.position.y !in top..(top + config.geometry.touchTargetPx)
            ) return
            pointerId = down.id
            downPosition = down.position
            lastPosition = down.position
            val viewConfiguration = currentValueOf(LocalViewConfiguration)
            touchSlop = viewConfiguration.touchSlop
            // 可见指示块优先抑制条目点击；淡出后先让短点/普通滑动穿透，只有长按成功才接管。
            consumesPointer = config.visible
            if (consumesPointer) {
                down.consume()
                consumedInInitial = true
            }
            element.onPress(config.fraction)
            if (config.expanded) {
                activate()
            } else {
                val expectedId = down.id
                holdJob = coroutineScope.launch {
                    delay(ScrollbarEnterHoldMillis)
                    if (pointerId == expectedId && !dragging) activate()
                }
            }
            return
        }
        val change = pointerEvent.changes.firstOrNull { it.id == activeId }
        if (change == null || change.isConsumed) {
            finish(cancelled = true)
            return
        }
        if (!change.pressed) {
            if (consumesPointer) {
                change.consume()
                consumedInInitial = true
            }
            finish(cancelled = false)
            return
        }
        lastPosition = change.position
        if (!dragging) {
            if ((change.position - downPosition).getDistance() > touchSlop) {
                finish(cancelled = true)
                ignoreUntilUp = true
            }
            return
        }
        change.consume()
        consumedInInitial = true
        if (change.position.y != change.previousPosition.y) {
            element.onDrag(config.geometry.fractionAt(anchorFraction, anchorY, change.position.y))
        }
    }

    private fun activate() {
        holdJob?.cancel()
        holdJob = null
        dragging = true
        consumesPointer = true
        anchorY = lastPosition.y
        anchorFraction = element.config.fraction
        // 激活只改变交互状态；这里绝不触发 onDrag，以免展开瞬间跳页。
        element.onActivate()
    }

    private fun finish(cancelled: Boolean) {
        holdJob?.cancel()
        holdJob = null
        val hadPointer = pointerId != null
        pointerId = null
        dragging = false
        consumesPointer = false
        if (hadPointer) element.onFinish(cancelled)
    }

    override fun onCancelPointerInput() {
        finish(cancelled = true)
        ignoreUntilUp = false
    }

    override fun onDetach() {
        finish(cancelled = true)
        ignoreUntilUp = false
    }
}
