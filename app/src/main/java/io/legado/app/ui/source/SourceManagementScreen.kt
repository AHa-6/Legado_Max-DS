package io.legado.app.ui.source

import android.view.MenuItem
import androidx.activity.compose.BackHandler
import androidx.annotation.MenuRes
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.legado.app.ui.theme.pageCardElevatedContainerColor
import io.legado.app.ui.widget.components.VerticalScrollbar
import kotlinx.coroutines.isActive

/** 顶部继续使用应用的可定制 TitleBar；列表、滚动条、行菜单和批量操作共用同一个选择集。 */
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
    Column(Modifier.fillMaxSize().background(colors.surfaceVariant.copy(alpha = 0.65f)).padding(top = 8.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // 圆角包住列表视口，手势坐标仍相对于列表本身；快速滚动条保留在屏幕边缘。
            val panel = Modifier.fillMaxSize().padding(horizontal = 12.dp)
                .clip(MaterialTheme.shapes.large)
                .background(pageCardElevatedContainerColor())
            LazyColumn(
                state = scroll,
                modifier = panel.pointerInput(items, manual, rtl) {
                    val actionsWidth = SourceActionSize.roundToPx() * 2
                    // 把手势挂在列表而非被拖的行上，跨出可见区时不随行回收而中断。
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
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
                            awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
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
                                if (!drag.hasMoved) {
                                    if (kotlin.math.abs(change.position.y - down.position.y) < viewConfiguration.touchSlop) {
                                        continue
                                    }
                                    drag.hasMoved = true
                                }
                                drag.y = change.position.y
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
                            shadowElevation = 4.dp.toPx()
                        }
                    } else Modifier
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

/** 滑选按指尖命中，拖动按原行中心命中；分组标题和校验消息会让每行高度不同。 */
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
        val hit = if (selecting) y else top + height / 2f
        val next = (visible.firstOrNull { hit < it.offset + it.size } ?: visible.last()).index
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
