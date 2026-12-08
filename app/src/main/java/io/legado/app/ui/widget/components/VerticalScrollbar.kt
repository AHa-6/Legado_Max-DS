package io.legado.app.ui.widget.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridItemInfo
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

// ==================== LazyListState ====================

/**
 * 通用的可拖拽垂直滚动条。
 *
 * 默认显示贴边细进度条，长按当前指示条才展开带上下箭头的拖柄。
 * 点击或划过不会直接跳页；松手后收回细条并在闲置时淡出。
 * 共用外观与手势见 [ScrollbarHandle]，底部避让和各类内容进度适配保持独立。
 *
 * 用法：将滚动条和内容放在同一个 Box 中，滚动条对齐右侧。
 *
 * ```
 * Box(Modifier.fillMaxSize()) {
 *     val state = rememberLazyListState()
 *     LazyColumn(state = state, modifier = Modifier.fillMaxSize()) { ... }
 *     VerticalScrollbar(state = state, modifier = Modifier.align(Alignment.CenterEnd))
 * }
 * ```
 *
 * 另有 [LazyGridState]、[LazyStaggeredGridState] 与 [ScrollState] 重载，行为一致。
 *
 * @param state 被控制内容的滚动状态，拖拽按比例反过来驱动它
 * @param modifier 施加在拖拽感应区上的修饰符，调用点通常只做 `align(Alignment.CenterEnd)`
 * @param bottomInset 轨道底部内缩。主界面 Tab 页的底栏是浮在内容之上的，
 *   传底栏高度（`MainActivity.mainContentBottomPadding()` 下发的 px 换算成 dp）可让拖柄行程止于底栏之上；
 *   弹窗、独立 Activity 内容不被底栏遮挡，保持默认 0
 */
@Composable
fun VerticalScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    val canScroll = state.canScrollForward || state.canScrollBackward
    // 像素口径：内容总高与已滚距离都用"可见项平均高度"估算，两者同口径，
    // 所以列表项高度参差、可见项数量一帧一变时比例几乎不动。
    // 若改成"项下标 ÷（总数 − 可见项数）"，可见项数在滚动中反复变化会让拖柄上下乱跳
    // （列表项高矮不一时尤其明显，网格里部分行列进出更严重）。
    val scrollFraction by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val first = visible.firstOrNull()
            if (first == null || visible.isEmpty() || info.viewportSize.height <= 0) return@derivedStateOf 0f
            val avgItemHeight = visible.sumOf { it.size }.toFloat() / visible.size
            if (avgItemHeight <= 0f) return@derivedStateOf 0f
            val maxScroll = avgItemHeight * info.totalItemsCount - info.viewportSize.height
            if (maxScroll <= 0f) return@derivedStateOf 0f
            val scrolled = first.index * avgItemHeight - first.offset - info.beforeContentPadding
            (scrolled / maxScroll).coerceIn(0f, 1f)
        }
    }
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    ScrollbarHandle(
        scrollFraction = scrollFraction,
        canScroll = canScroll,
        isScrollInProgress = state.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isNotEmpty() && info.totalItemsCount > 0) {
                val avgItemHeight = visible.sumOf { it.size }.toFloat() / visible.size
                val maxScroll = avgItemHeight * info.totalItemsCount - info.viewportSize.height
                if (avgItemHeight > 0f && maxScroll > 0f) {
                    // 与显示同一口径反算下标，拖柄才会停在手指所在的位置
                    val index = ((fraction * maxScroll + info.beforeContentPadding) / avgItemHeight)
                        .roundToInt()
                        .coerceIn(0, info.totalItemsCount - 1)
                    scrollJob?.cancel()
                    scrollJob = scope.launch { state.scrollToItem(index) }
                }
            }
        },
        modifier = modifier,
        bottomInset = bottomInset
    )
}

// ==================== LazyGridState ====================

@Composable
fun VerticalScrollbar(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    val canScroll = state.canScrollForward || state.canScrollBackward
    // 网格要按"行"算：item 下标每行跳列数次，直接用下标会让拖柄一行一行地窜，
    // 所以先用首行列数换出行下标，再把行高与行数当像素口径。
    val scrollFraction by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val first = visible.firstOrNull()
            if (first == null || visible.isEmpty() || info.viewportSize.height <= 0) return@derivedStateOf 0f
            val columns = columnsInFirstRow(info.visibleItemsInfo)
            val avgLineHeight = visible.sumOf { it.size.height }.toFloat() / visible.size
            if (avgLineHeight <= 0f) return@derivedStateOf 0f
            val lineCount = ceil(info.totalItemsCount / columns.toFloat()).toInt()
            val maxScroll = avgLineHeight * lineCount - info.viewportSize.height
            if (maxScroll <= 0f) return@derivedStateOf 0f
            val lineIndex = first.index / columns
            val scrolled = lineIndex * avgLineHeight - first.offset.y - info.beforeContentPadding
            (scrolled / maxScroll).coerceIn(0f, 1f)
        }
    }
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    ScrollbarHandle(
        scrollFraction = scrollFraction,
        canScroll = canScroll,
        isScrollInProgress = state.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isNotEmpty() && info.totalItemsCount > 0) {
                val columns = columnsInFirstRow(visible)
                val avgLineHeight = visible.sumOf { it.size.height }.toFloat() / visible.size
                val lineCount = ceil(info.totalItemsCount / columns.toFloat()).toInt()
                val maxScroll = avgLineHeight * lineCount - info.viewportSize.height
                if (avgLineHeight > 0f && maxScroll > 0f) {
                    val lineIndex = ((fraction * maxScroll + info.beforeContentPadding) / avgLineHeight)
                        .roundToInt()
                        .coerceAtLeast(0)
                    val index = (lineIndex * columns).coerceIn(0, info.totalItemsCount - 1)
                    scrollJob?.cancel()
                    scrollJob = scope.launch { state.scrollToItem(index) }
                }
            }
        },
        modifier = modifier,
        bottomInset = bottomInset
    )
}

/** 首行可见项数即列数：同一行的项 offset.y 相同，且 visibleItemsInfo 按下标升序。 */
private fun columnsInFirstRow(visibleItems: List<LazyGridItemInfo>): Int {
    val first = visibleItems.firstOrNull() ?: return 1
    return visibleItems.count { it.offset.y == first.offset.y }.coerceAtLeast(1)
}

// ==================== LazyStaggeredGridState ====================

/**
 * 瀑布流的滚动块重载。
 *
 * 瀑布流各列独立堆叠、没有"行"的概念：这里把可见项占用的列数取成「最大 lane + 1」，
 * 再把「项数 ÷ 列数」当行数、项高平均值当行高，与 [LazyGridState] 重载同一估算口径
 * （各列高矮不一时按平均值算，拖柄不会因某列进出视口而上下窜）。
 */
@Composable
fun VerticalScrollbar(
    state: LazyStaggeredGridState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    val canScroll = state.canScrollForward || state.canScrollBackward
    val scrollFraction by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val first = visible.firstOrNull()
            if (first == null || visible.isEmpty() || info.viewportSize.height <= 0) return@derivedStateOf 0f
            val lanes = laneCount(visible)
            val avgItemHeight = visible.sumOf { it.size.height }.toFloat() / visible.size
            if (avgItemHeight <= 0f) return@derivedStateOf 0f
            val lineCount = ceil(info.totalItemsCount / lanes.toFloat()).toInt()
            val maxScroll = avgItemHeight * lineCount - info.viewportSize.height
            if (maxScroll <= 0f) return@derivedStateOf 0f
            val lineIndex = first.index / lanes
            val scrolled = lineIndex * avgItemHeight - first.offset.y - info.beforeContentPadding
            (scrolled / maxScroll).coerceIn(0f, 1f)
        }
    }
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    ScrollbarHandle(
        scrollFraction = scrollFraction,
        canScroll = canScroll,
        isScrollInProgress = state.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isNotEmpty() && info.totalItemsCount > 0) {
                val lanes = laneCount(visible)
                val avgItemHeight = visible.sumOf { it.size.height }.toFloat() / visible.size
                val lineCount = ceil(info.totalItemsCount / lanes.toFloat()).toInt()
                val maxScroll = avgItemHeight * lineCount - info.viewportSize.height
                if (avgItemHeight > 0f && maxScroll > 0f) {
                    val lineIndex = ((fraction * maxScroll + info.beforeContentPadding) / avgItemHeight)
                        .roundToInt()
                        .coerceAtLeast(0)
                    val index = (lineIndex * lanes).coerceIn(0, info.totalItemsCount - 1)
                    scrollJob?.cancel()
                    scrollJob = scope.launch { state.scrollToItem(index) }
                }
            }
        },
        modifier = modifier,
        bottomInset = bottomInset
    )
}

/** 可见项占用的列数：lane 从 0 连续编号，最大 lane + 1 即列数 */
private fun laneCount(visibleItems: List<LazyStaggeredGridItemInfo>): Int =
    (visibleItems.maxOfOrNull { it.lane } ?: 0) + 1

// ==================== ScrollState ====================

@Composable
fun VerticalScrollbar(
    state: ScrollState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    val canScroll = state.maxValue > 0
    val scrollFraction by remember(state) {
        derivedStateOf {
            if (state.maxValue > 0) {
                (state.value.toFloat() / state.maxValue).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    ScrollbarHandle(
        scrollFraction = scrollFraction,
        canScroll = canScroll,
        isScrollInProgress = state.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            val maxValue = state.maxValue
            if (maxValue > 0) {
                scrollJob?.cancel()
                scrollJob = scope.launch { state.scrollTo((fraction * maxValue).roundToInt()) }
            }
        },
        modifier = modifier,
        bottomInset = bottomInset
    )
}
