package io.legado.app.ui.source

import android.view.MenuItem
import androidx.activity.compose.BackHandler
import androidx.annotation.MenuRes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.legado.app.ui.theme.pageCardElevatedContainerColor
import io.legado.app.ui.widget.components.VerticalScrollbar
import kotlinx.coroutines.isActive

/** 列表、滚动条、行菜单和批量操作共用同一个选择集。 */
@Composable
internal fun <T> SourceManagementScreen(
    state: SourceListState<T>,
    hostOf: (String) -> String,
    @MenuRes selectionMenu: Int,
    onAction: (MenuItem) -> Unit,
    onDeleteSelection: () -> Unit,
    slideSelection: Boolean,
    row: @Composable (T, Boolean, () -> Unit) -> Unit,
) {
    val scroll = rememberLazyListState()
    val items = state.items
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val manual = state.canReorder
    var gesture by remember(items, manual) { mutableStateOf<SourceDrag?>(null) }
    val current = gesture
    val target = current?.target
    // 只预览移动后的排列，取消时丢弃预览。手指松开前不写库，也不改变批量操作的顺序。
    val displayed = if (current != null && !current.selecting && current.start != target) {
        remember(current, target) {
            items.toMutableList().apply { add(current.target, removeAt(current.start)) }
        }
    } else items

    BackHandler(enabled = state.selectedCount > 0) { state.selectAll(false) }
    LaunchedEffect(state.scrollToUrl) {
        val url = state.scrollToUrl ?: return@LaunchedEffect
        val index = state.items.indexOfFirst { state.keyOf(it) == url }
        if (index >= 0) {
            val offset = if (slideSelection) with(density) { -72.dp.roundToPx() } else 0
            scroll.scrollToItem(index, offset)
        }
        state.consumeLocation()
    }
    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        // 滑选和排序都允许停在边缘跨屏，指针静止时也按实际滚动量重新命中。
        val edge = with(density) { 48.dp.toPx() }
        val step = with(density) { 6.dp.toPx() }
        while (isActive) {
            withFrameNanos { }
            // 仅点按复选框或原地长按时不应把列表带走。
            if (!current.hasMoved) continue
            val height = scroll.layoutInfo.viewportSize.height
            val amount = when {
                current.y < edge && scroll.canScrollBackward -> -step
                current.y > height - edge && scroll.canScrollForward -> step
                else -> continue
            }
            if (scroll.scrollBy(amount) != 0f) current.update(scroll, state)
        }
    }

    val colors = MaterialTheme.colorScheme
    val dragShape = MaterialTheme.shapes.medium
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
            val cardColor = pageCardElevatedContainerColor()
            // 只把底面画到底栏背后；列表、拖动和快速滚动条的视口仍止于底栏上沿。
            val panel = Modifier.fillMaxSize().padding(horizontal = 12.dp)
                .drawBehind {
                    drawRoundRect(
                        color = cardColor,
                        size = Size(size.width, size.height + 20.dp.toPx()),
                        cornerRadius = CornerRadius(16.dp.toPx()),
                    )
                }
                .sourceEdgeFade(scroll)
            LazyColumn(
                state = scroll,
                modifier = panel.pointerInput(items, manual, rtl) {
                    val actionsWidth = SourceActionSize.roundToPx() * 2
                    // 把手势挂在列表而非被拖的行上，跨出可见区时不随行回收而中断。
                    awaitEachGesture {
                        // 等子项在 Main 处理完 DOWN 再计时。若从 Initial 直接等长按，
                        // 行的 toggleable 消费同一帧的 DOWN 就会被识别为手势取消。
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                        val x = if (rtl) size.width - down.position.x else down.position.x
                        val slide = slideSelection && x in 16.dp.toPx()..50.dp.toPx()
                        if (!slide && (!manual || x >= size.width - actionsWidth)) return@awaitEachGesture
                        val first = scroll.layoutInfo.visibleItemsInfo.firstOrNull {
                            down.position.y >= it.offset && down.position.y < it.offset + it.size
                        } ?: return@awaitEachGesture
                        val start = first.index
                        if (start !in state.items.indices) return@awaitEachGesture
                        val key = state.keyOf(state.items[start])
                        if (slide) {
                            down.consume()
                            state.toggle(key)
                        } else {
                            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            if (press.id != down.id || currentEvent.changes.size != 1) return@awaitEachGesture
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        val drag = SourceDrag(start, down.position.y, first.offset, first.size, slide, state.isSelected(key))
                        gesture = drag
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed || event.changes.size > 1) break
                                change.consume()
                                if (!change.pressed) {
                                    if (!slide && start in state.items.indices && state.keyOf(state.items[start]) == key) {
                                        state.move(start, drag.target)
                                    }
                                    break
                                }
                                // 长按后立即跟手；滑选和边缘自动滚动仍需超过抖动阈值。
                                drag.y = change.position.y
                                if (!drag.hasMoved) {
                                    if (kotlin.math.abs(change.position.y - down.position.y) < viewConfiguration.touchSlop) {
                                        continue
                                    }
                                    drag.hasMoved = true
                                }
                                drag.update(scroll, state)
                            }
                        } finally {
                            gesture = null
                        }
                    }
                },
            ) {
                itemsIndexed(displayed, key = { _, item -> state.keyOf(item) }) { index, item ->
                    val key = state.keyOf(item)
                    val moving = current != null && !current.selecting && target == index
                    val lift = if (moving && current != null) {
                        Modifier.zIndex(1f).graphicsLayer {
                            val offset = scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset
                            translationY = if (offset != null) current.top - offset else 0f
                            shape = dragShape
                            clip = true
                            shadowElevation = 4.dp.toPx()
                        }
                    } else {
                        // 拖起的行直接跟手，其余行和菜单「上移 / 下移」按 URL 做位置过渡。
                        Modifier.animateItem(
                            fadeInSpec = null,
                            placementSpec = tween(durationMillis = 200),
                            fadeOutSpec = null,
                        )
                    }
                    val selected = state.isSelected(key)
                    val rowColor = when {
                        moving -> colors.surface
                        selected -> colors.primary.copy(alpha = 0.08f)
                        else -> Color.Transparent
                    }
                    Column(lift.background(rowColor)) {
                        if (state.showSourceHost) {
                            val host = hostOf(key)
                            if (index == 0 || host != hostOf(state.keyOf(displayed[index - 1]))) {
                                Text(
                                    text = host,
                                    color = colors.primary,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 20.dp, top = 10.dp, end = 16.dp),
                                )
                            }
                        }
                        row(item, selected) { state.toggle(key) }
                        if (index < displayed.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 48.dp, end = 16.dp),
                                thickness = Dp.Hairline,
                                color = colors.outlineVariant,
                            )
                        }
                    }
                }
            }
            VerticalScrollbar(state = scroll, modifier = Modifier.align(Alignment.CenterEnd))
        }
        SourceSelectionBar(state, selectionMenu, onAction, onDeleteSelection)
    }
}

/** 只遮罩列表内容。首末项进入视口后按实际溢出量收窄渐隐，不用平均行高估算。 */
private fun Modifier.sourceEdgeFade(scroll: LazyListState): Modifier = graphicsLayer {
    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    clip = true
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    // 渐变按绘制范围取高，用 inset 将范围缩到渐隐带内；两端各自缓存画刷。
    fun mask() = Brush.verticalGradient(
        0f to Color.Transparent,
        0.25f to Color.Black.copy(alpha = 0.16f),
        0.75f to Color.Black.copy(alpha = 0.84f),
        1f to Color.Black,
    )
    val topMask = mask()
    val bottomMask = mask()
    val topLimit = minOf(26.dp.toPx(), size.height / 4f)
    val bottomLimit = minOf(32.dp.toPx(), size.height / 4f)
    val cutoff = 1.dp.toPx()
    onDrawWithContent {
        drawContent()
        val layout = scroll.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull() ?: return@onDrawWithContent
        if (scroll.canScrollBackward) {
            val height = if (first.index == 0) {
                minOf(topLimit, (layout.viewportStartOffset - first.offset).toFloat())
            } else topLimit
            if (height > cutoff) {
                inset(0f, 0f, 0f, size.height - height) {
                    drawRect(topMask, blendMode = BlendMode.DstIn)
                }
            }
        }
        if (scroll.canScrollForward) {
            val last = layout.visibleItemsInfo.last()
            val height = if (last.index == layout.totalItemsCount - 1) {
                minOf(bottomLimit, (last.offset + last.size - layout.viewportEndOffset).toFloat())
            } else bottomLimit
            if (height > cutoff) {
                inset(0f, size.height - height, 0f, 0f) {
                    scale(scaleX = 1f, scaleY = -1f) {
                        drawRect(bottomMask, blendMode = BlendMode.DstIn)
                    }
                }
            }
        }
    }
}

/** 滑选按指尖命中；拖动以卡片前沿越过相邻项中线为准，不同行高换位后不会立即反跳。 */
private class SourceDrag(
    val start: Int,
    downY: Float,
    offset: Int,
    private val height: Int,
    val selecting: Boolean,
    private val checked: Boolean,
) {
    private val grab = downY - offset
    var hasMoved = false
    var y by mutableFloatStateOf(downY)
    val top get() = y - grab
    var target by mutableIntStateOf(start)
        private set

    fun <T> update(scroll: LazyListState, state: SourceListState<T>) {
        val visible = scroll.layoutInfo.visibleItemsInfo
        if (visible.isEmpty() || target !in state.items.indices) return
        val next = if (selecting) {
            (visible.firstOrNull { y < it.offset + it.size } ?: visible.last()).index
        } else {
            val above = visible.firstOrNull { it.index < target && top < it.offset + it.size / 2f }
            val below = visible.lastOrNull { it.index > target && top + height > it.offset + it.size / 2f }
            above?.index ?: below?.index ?: return
        }
        if (next == target || next !in state.items.indices) return
        if (selecting) {
            state.slideSelect(start, target, next, checked)
        } else if (minOf(target, next) <= scroll.firstVisibleItemIndex) {
            // 首个可见项换位时保持视口，避免 LazyColumn 按原 key 追随它滚动。
            scroll.requestScrollToItem(scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset)
        }
        target = next
    }
}
