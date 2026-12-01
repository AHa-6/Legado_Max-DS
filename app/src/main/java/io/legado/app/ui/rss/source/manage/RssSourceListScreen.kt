package io.legado.app.ui.rss.source.manage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.legado.app.R
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.RssSource
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageInputContainerColor
import io.legado.app.ui.widget.components.VerticalScrollbar
import kotlinx.coroutines.launch

/**
 * 订阅源管理列表的 Compose 状态与选择集。
 *
 * 为什么单独包一层而不是继续用 RecyclerView 的 Adapter：
 * 页面骨架（TitleBar 搜索框、溢出菜单、SelectActionBar、导入/导出、分组管理）全部保留在
 * Activity 里不动，只把「列表 + 滚动条」换成 Compose。这样拖拽/多选那套 RecyclerView 手势
 * 才能整体退役（见 [RssSourceListScreen] 的点击约定）。
 *
 * 选中集用 `sourceUrl` 当 key、不进 `RssSource`：实体是可变的，改 enabled 后若按对象比较
 * 会跟丢同一条目。`mutableStateListOf` 本身可被 Compose 观察，行勾选与「是否多选态」都
 * 能自动重组，不需要额外的 version 计数器。
 */
class RssSourceListState(private val callBack: CallBack) {

    var items by mutableStateOf<List<RssSource>>(emptyList())
        private set

    /** 是否按域名显示分组标题（由菜单「按域名分组」开关驱动） */
    var showSourceHost by mutableStateOf(false)

    /**
     * 当前是否允许手动排序（上移/下移）。
     *
     * 上游靠 ItemTouchHelper 的 `isCanDrag` 控制同一件事：只有「手动排序 + 未按域名分组」
     * 时拖动才有意义。这里换成菜单项是否出现——按名称/时间排序时 customOrder 改了也看不出来，
     * 反而把库里的手动顺序搅乱。
     */
    var canReorder by mutableStateOf(true)

    /**
     * 显示方向：菜单里的「正序 / 倒序」。
     *
     * DAO 永远按 `customOrder` 升序查出来，倒序时页面把结果整体反转显示。
     * 所以「把当前显示顺序落库」必须看方向：倒序时要反过来写，否则提交完列表会整个翻面。
     */
    var sortAscending by mutableStateOf(true)

    /**
     * 数据版本号。
     *
     * `RssSource` 是可变实体：点开关只改 `item.enabled` 这一个字段，对象引用不变，
     * Room 回推新列表之前 Compose 无从感知，行会保持旧外观（开关弹回去）。
     * 所以每改一次实体字段就自增一次，行通过 [isEnabled] 读到它即建立重组依赖。
     */
    private var revision by mutableIntStateOf(0)

    /** 实体字段被就地修改后调用，驱动对应行重组 */
    fun notifyChanged() {
        revision++
    }

    /**
     * 读「是否启用」的同时订阅 [revision]。
     *
     * 不要在这个函数里换成 `item.enabled` 的裸读——那样只能在 Room 回推新列表后才刷新。
     */
    @Suppress("UNUSED_EXPRESSION")
    fun isEnabled(item: RssSource): Boolean {
        revision
        return item.enabled
    }

    /** 已选中条目的 sourceUrl */
    private val selected = mutableStateListOf<String>()

    /** 选中集非空即多选态：底部多选栏可用、返回键先清空选中 */
    val selectionMode: Boolean get() = selected.isNotEmpty()

    val selection: List<RssSource>
        get() = items.filter { selected.contains(it.sourceUrl) }

    val itemCount: Int get() = items.size

    /**
     * 定位请求：非 -1 时列表滚到该下标。由 Activity 在「从其它页跳进来定位某个源」时设置，
     * Screen 消费后复位（Compose 侧拿不到 `recyclerView.post { scrollToPosition }` 那条老路）。
     */
    var scrollToIndex by mutableIntStateOf(-1)
        private set

    /**
     * 提交一批新数据。
     *
     * 不能叫 `setItems`：属性 [items] 自带 private setter，JVM 签名同为 `setItems(List)`，
     * 编译期会报 platform declaration clash（两者在字节码里都叫 `setItems`）。
     */
    fun submitItems(list: List<RssSource>) {
        // RssSource 是 data class，内容没变就不换引用：
        // 搜索/排序未改动时 Room 仍会回推一次，避免整表无谓重组
        if (items == list) return
        items = list
        // 源可能已被删除：把选中集里失效的 url 剔掉，否则多选态会「空有勾选圈」
        val alive = list.mapTo(HashSet(list.size)) { it.sourceUrl }
        selected.removeAll { it !in alive }
    }

    fun isSelected(item: RssSource): Boolean = selected.contains(item.sourceUrl)

    fun toggleSelect(item: RssSource) {
        if (!selected.remove(item.sourceUrl)) {
            selected.add(item.sourceUrl)
        }
        callBack.upCountView()
    }

    fun clearSelection() {
        if (selected.isEmpty()) return
        selected.clear()
        callBack.upCountView()
    }

    fun selectAll() {
        // 语义是「全选」，先清空再填，避免重复 add 撑大选中集
        selected.clear()
        items.forEach { selected.add(it.sourceUrl) }
        callBack.upCountView()
    }

    fun revertSelection() {
        items.forEach {
            if (!selected.remove(it.sourceUrl)) {
                selected.add(it.sourceUrl)
            }
        }
        callBack.upCountView()
    }

    /** 区间选择：把首个与末个选中项之间的条目全部选中（原 Adapter.checkSelectedInterval） */
    fun checkSelectedInterval() {
        val selectedIndexes = items.indices.filter { selected.contains(items[it].sourceUrl) }
        if (selectedIndexes.isEmpty()) return
        for (index in selectedIndexes.first()..selectedIndexes.last()) {
            val url = items[index].sourceUrl
            if (!selected.contains(url)) selected.add(url)
        }
        callBack.upCountView()
    }

    /** 定位后把该条选中（原 Adapter.setSelection） */
    fun setSelection(index: Int) {
        val item = items.getOrNull(index) ?: return
        selected.clear()
        selected.add(item.sourceUrl)
        callBack.upCountView()
    }

    fun requestScrollTo(index: Int) {
        scrollToIndex = index
    }

    fun consumeScrollToIndex() {
        scrollToIndex = -1
    }

    fun hostOf(item: RssSource): String = callBack.getSourceHost(item.sourceUrl)

    /**
     * 行内操作的转发。
     *
     * [RssSourceListScreen] 里的 `callBack` 就是 `state` 本身（`val callBack = state`），
     * 但这些动作（编辑 / 置顶 / 置底 / 删除）本来就属于 Activity —— 排序要落库、
     * 删除要弹确认框。这里只做一层转手，别在 state 里再实现一套。
     */
    fun edit(source: RssSource) = callBack.edit(source)

    fun toTop(source: RssSource) = callBack.toTop(source)

    fun toBottom(source: RssSource) = callBack.toBottom(source)

    fun del(source: RssSource) = callBack.del(source)

    /**
     * 手动排序里的「上移/下移一位」。
     *
     * 上游用长按拖拽（ItemTouchHelper）做这件事；这里长按留给拖动排序，
     * 但「精确挪一位」用手势反而别扭，所以菜单里也留一份。
     * 换位是双份的：本地 `items` 立即换位（UI 即时反馈），
     * `customOrder` 同步交换后写库（下次进入仍然生效）。
     */
    fun moveBy(item: RssSource, delta: Int) {
        val list = items
        val index = list.indexOfFirst { it.sourceUrl == item.sourceUrl }
        val targetIndex = index + delta
        if (index < 0 || targetIndex !in list.indices) return
        val source = list[index]
        val target = list[targetIndex]
        // 只交换 customOrder 是不够的：列表顺序来自 items 本身，
        // 不换位的话 UI 要等下一次 flow 回推才会动（而且可能被 setItems 的短路挡掉）
        val newList = list.toMutableList()
        newList[index] = target
        newList[targetIndex] = source
        if (source.customOrder == target.customOrder) {
            // customOrder 还没建立区分（新导入的源往往都是同一个值）。
            // 上游这时只能先跑一次 upOrder，用户按一次「上移」看不到反应；
            // 这里直接把当前显示顺序固化成 1..n 再交换，一次点击就见效。
            assignCustomOrderInDisplayOrder()
            val order = source.customOrder
            source.customOrder = target.customOrder
            target.customOrder = order
            items = newList
            callBack.update(*list.toTypedArray())
            return
        }
        val order = source.customOrder
        source.customOrder = target.customOrder
        target.customOrder = order
        items = newList
        callBack.update(source, target)
    }

    /**
     * 拖拽中的换位：只改本地 [items]，不写库。
     *
     * 拖拽会连续触发几十次交换，每次都写库既慢又会让 Room 反复回推；
     * 统一在手指抬起时由 [commitDragOrder] 落库一次。
     */
    fun swapForDrag(from: Int, to: Int) {
        if (from == to) return
        val list = items
        if (from !in list.indices || to !in list.indices) return
        val newList = list.toMutableList()
        val moved = newList.removeAt(from)
        newList.add(to, moved)
        items = newList
    }

    /**
     * 把当前「显示顺序」固化成 customOrder。
     *
     * 正序写 1..n；倒序要写 n..1——DAO 是升序查出后由页面整体反转显示的，
     * 倒序时也按 1..n 写会让列表提交完整个翻面。
     */
    private fun assignCustomOrderInDisplayOrder() {
        val n = items.size
        items.forEachIndexed { i, source ->
            source.customOrder = if (sortAscending) i + 1 else n - i
        }
    }

    /** 拖拽结束：把当前显示顺序固化为 customOrder 并批量写库 */
    fun commitDragOrder() {
        if (items.isEmpty()) return
        assignCustomOrderInDisplayOrder()
        callBack.update(*items.toTypedArray())
    }

    /**
     * 拖拽被取消：把列表顺序还原成拖拽开始时的快照。
     *
     * 不能指望「等 Room 回推自然复位」——库里没被改过，flow 不会再发一次，
     * 错位会一直留在屏幕上，直到用户离开再进来。
     * 只按 `sourceUrl` 对位，不比较实体内容（拖拽期间实体可能被别处改过）。
     */
    fun restoreDragOrder(snapshot: List<RssSource>) {
        if (snapshot.isEmpty()) return
        val byUrl = items.associateBy { it.sourceUrl }
        val restored = snapshot.mapNotNull { byUrl[it.sourceUrl] }.toMutableList()
        if (restored.size != items.size) {
            // 拖拽期间理论上不会有新增，真发生了就补到末尾，避免丢条目
            val restoredUrls = restored.mapTo(HashSet(restored.size)) { it.sourceUrl }
            restored += items.filter { it.sourceUrl !in restoredUrls }
        }
        items = restored
    }
    /**
     * 行内操作的回调集合。方法签名与旧的 `RssSourceAdapter.CallBack` 完全一致，
     * 所以 Activity 侧只需换接口名、方法体一行都不用动。
     */
    interface CallBack {
        fun del(source: RssSource)
        fun edit(source: RssSource)
        fun update(vararg source: RssSource)
        fun toTop(source: RssSource)
        fun toBottom(source: RssSource)
        fun upOrder()
        fun upCountView()

        /** 取域名（用于「按域名分组」的标题），实现方带缓存 */
        fun getSourceHost(origin: String): String
    }
}

/** 行最小高度：64dp。两行（15sp 名称 + 12sp 分组）+ 上下 8dp 留白，整行都是热区 */
private val RssSourceRowMinHeight: Dp = 64.dp
private val RssSourceRowHorizontalPadding: Dp = 12.dp

/**
 * 选择圈的额外左侧内缩（问题 #14）。
 *
 * 上游每行是 Material `CheckBox`，它自带 `insetLeft`（浅色主题约 16dp）的内部留白，
 * 所以圆圈看起来离屏幕边缘有距离；Compose 版直接画 20dp 圆，最外缘正好落在行的
 * paddingStart（12dp）上，用户实测觉得「太靠边」。补 8dp 让视觉落点回到上游位置。
 */
private val RssSourceSelectionInset: Dp = 8.dp

/**
 * 行内「更多」菜单的宽度上限（问题 #15）。
 *
 * Material3 的 `DropdownMenu` 不设宽度时按内容自适应，最长一项（「置顶 / 置底」这类
 * 四字文案 + 默认 48dp 左内边距 + 右内边距）就能撑到接近屏宽的一半；用户实测觉得
 * 「弹出的菜单太宽」。这里给定一个固定宽度，让所有项同一基线、整体更紧凑。
 * 156dp ≈ 4 个汉字 @14sp + 左右各 16dp，正好容下最长的一项且留有余量。
 */
private val RssSourceMenuWidth: Dp = 156.dp

/**
 * 订阅源管理列表。
 *
 * ## 点击约定
 *
 * 基线是上游 `item_rss_source`：**点整行 = 切换选中**（上游是点 CheckBox）。
 * 相对上游动了三处——热区从 CheckBox 扩到整行、编辑从行内图标移进三点菜单、
 * 行内容由「名称 (分组)」单行改成「源名称 + 分组」两行。
 *
 * - **点整行** = 切换选中（选中集非空即多选，底部 `SelectActionBar` 同步计数）
 * - **右侧开关** = 启停，独立命中区，不会误触发行点击
 * - **右侧三点** = 菜单：编辑 / 上移 / 下移 / 置顶 / 置底 / 删除
 * - **返回键** = 清空选中
 * - **长按并拖动** = 拖动排序（仅「手动排序 + 未按域名分组」时生效，与上游 ItemTouchHelper 同口径）；
 *   拖到视口上下边缘会自动滚动，方便跨屏搬运
 *
 * @param state 列表状态
 * @param onToggleEnabled 开关回调
 */
@Composable
internal fun RssSourceListScreen(
    modifier: Modifier = Modifier,
    state: RssSourceListState,
    onToggleEnabled: (RssSource, Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    val items = state.items
    val selectionMode = state.selectionMode
    val callBack = state
    val scope = rememberCoroutineScope()

    // ── 长按拖拽排序状态（只在 state.canReorder 为 true 时接管手势）──────────────
    // 被按下时的下标：仅用于判断「这次拖拽到底有没有挪过位置」，挪过才落库
    var dragFromIndex by remember { mutableIntStateOf(-1) }
    // 被拖拽项当前所在下标：交换后跟着更新，translationY 也挂在它身上
    var dragCurrentIndex by remember { mutableIntStateOf(-1) }
    // 手指相对「该项原始位置」的累计位移，交换一次就减去一个行高
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // 边缘自动滚动的节流时间戳（px 级的滚动量按帧累积会飞出去）
    var lastAutoScrollAt by remember { mutableLongStateOf(0L) }
    // 拖拽开始时的列表快照：手势被打断时按它还原顺序（库里没变过，不能等 Room 回推）
    var dragSnapshot by remember { mutableStateOf<List<RssSource>?>(null) }

    // 返回键先清空选中：点行即选中，没有独立的「多选模式」，返回时把选择清掉比退出页面更符合预期
    BackHandler(enabled = selectionMode) {
        state.clearSelection()
    }

    // 定位请求（从书籍/其它页跳进来时高亮某个源）
    LaunchedEffect(state.scrollToIndex) {
        val target = state.scrollToIndex
        if (target >= 0) {
            val safeIndex = target.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            listState.scrollToItem(safeIndex)
            state.consumeScrollToIndex()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            itemsIndexed(
                items = items,
                key = { _, item -> item.sourceUrl },
            ) { index, item ->
                val host = callBack.hostOf(item)
                val showHeader = state.showSourceHost &&
                        (index == 0 || host != callBack.hostOf(items[index - 1]))
                val isDragging = index == dragCurrentIndex && dragCurrentIndex >= 0
                // 拖拽用的 zIndex / graphicsLayer / pointerInput 都挂在「列表项根节点」上：
                // zIndex 只对同一父布局的兄弟生效，挂在行内部压不住相邻项。
                // 同时链结构必须恒定——按 isDragging 增删节点会让 pointerInput 被重建，
                // 拖拽在刚开始的一瞬间就会被取消，所以这些节点常驻，只切换参数。
                Column(
                    modifier = Modifier
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) dragOffset else 0f
                            shadowElevation = if (isDragging) 8.dp.toPx() else 0f
                            alpha = if (isDragging) 0.95f else 1f
                        }
                        // 长按拖动排序。canReorder 为 false（按名称/时间排序、或按域名分组）时
                        // 不接管手势，免得把库里的 customOrder 改乱
                        .pointerInput(state.canReorder, items.size) {
                            if (!state.canReorder) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    // 不要直接用 itemsIndexed 的 index：pointerInput 的 block
                                    // 只在 key 变化时重建，列表被拖过一次之后闭包里的 index 已过期，
                                    // 按 sourceUrl 现查才准
                                    val start = state.items.indexOfFirst {
                                        it.sourceUrl == item.sourceUrl
                                    }
                                    dragFromIndex = start
                                    dragCurrentIndex = start
                                    dragOffset = 0f
                                    // 快照：手势被打断时按它还原顺序
                                    dragSnapshot = if (start >= 0) state.items else null
                                },
                                onDragEnd = {
                                    // 挪过位置才落库，纯长按不写库
                                    if (dragFromIndex >= 0 && dragCurrentIndex >= 0 &&
                                        dragFromIndex != dragCurrentIndex
                                    ) {
                                        state.commitDragOrder()
                                    }
                                    dragSnapshot = null
                                    dragFromIndex = -1
                                    dragCurrentIndex = -1
                                    dragOffset = 0f
                                },
                                onDragCancel = {
                                    // 手势被打断（系统返回、列表被回收等）：不落库，
                                    // 并把本地顺序还原成快照——库里没变过，flow 不会再发一次
                                    dragSnapshot?.let { state.restoreDragOrder(it) }
                                    dragSnapshot = null
                                    dragFromIndex = -1
                                    dragCurrentIndex = -1
                                    dragOffset = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragOffset += dragAmount.y
                                    val info = listState.layoutInfo
                                    val draggedInfo = info.visibleItemsInfo
                                        .firstOrNull { it.index == dragCurrentIndex }
                                    val rowHeight = (draggedInfo?.size
                                        ?: RssSourceRowMinHeight.value).toFloat()
                                    // 跨过半行与相邻项换位。
                                    // 边界用 state.items.size 现读：闭包里捕获的 items 可能是上一帧的
                                    val threshold = rowHeight / 2f
                                    val count = state.items.size
                                    while (dragOffset > threshold && dragCurrentIndex < count - 1) {
                                        state.swapForDrag(dragCurrentIndex, dragCurrentIndex + 1)
                                        dragCurrentIndex++
                                        dragOffset -= rowHeight
                                    }
                                    while (dragOffset < -threshold && dragCurrentIndex > 0) {
                                        state.swapForDrag(dragCurrentIndex, dragCurrentIndex - 1)
                                        dragCurrentIndex--
                                        dragOffset += rowHeight
                                    }
                                    // 拖到视口上下 12% 处自动滚动。
                                    // 滚动后必须补偿 dragOffset，否则被拖行会跟内容一起漂走、和手指脱开。
                                    // 滚到头就不能再补偿了，否则位移会攒下来，回拖时要先还完这笔账才会动
                                    val now = System.currentTimeMillis()
                                    if (now - lastAutoScrollAt >= 24L) {
                                        val viewportHeight =
                                            (info.viewportEndOffset - info.viewportStartOffset).toFloat()
                                        val edge = viewportHeight * 0.12f
                                        val draggedTop = (draggedInfo?.offset ?: 0) + dragOffset
                                        val draggedBottom = draggedTop + rowHeight
                                        val step = 18f
                                        when {
                                            draggedTop < info.viewportStartOffset + edge &&
                                                    listState.canScrollBackward -> {
                                                scope.launch { listState.scrollBy(-step) }
                                                dragOffset -= step
                                                lastAutoScrollAt = now
                                            }

                                            draggedBottom > info.viewportEndOffset - edge &&
                                                    listState.canScrollForward -> {
                                                scope.launch { listState.scrollBy(step) }
                                                dragOffset += step
                                                lastAutoScrollAt = now
                                            }
                                        }
                                    }
                                },
                            )
                        },
                ) {
                    if (showHeader) {
                        RssSourceGroupHeader(text = host)
                    }
                    RssSourceRow(
                        item = item,
                        enabled = callBack.isEnabled(item),
                        selected = callBack.isSelected(item),
                        canReorder = state.canReorder,
                        onClick = { callBack.toggleSelect(item) },
                        onToggleEnabled = { checked -> onToggleEnabled(item, checked) },
                        onEdit = { callBack.edit(item) },
                        onMoveUp = { callBack.moveBy(item, -1) },
                        onMoveDown = { callBack.moveBy(item, 1) },
                        onToTop = { callBack.toTop(item) },
                        onToBottom = { callBack.toBottom(item) },
                        onDelete = { callBack.del(item) },
                    )
                }
            }
        }
        // 书籍同款快速滚动条：只有一根 6dp 圆角手柄、无轨道线、随主题取色
        VerticalScrollbar(
            state = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

/** 按域名分组时的分组标题：主题色小标题 + 一条到右边缘的细分隔线 */
@Composable
private fun RssSourceGroupHeader(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = RssSourceRowHorizontalPadding, end = RssSourceRowHorizontalPadding, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        )
    }
}

/**
 * 列表项。
 *
 * 文字两行：第一行源名称（15sp），第二行分组（12sp，无分组时整行不占位）。
 * 与上游 item_rss_source 的语义一致：**点整行 = 切换选中**（上游是点 CheckBox），
 * 编辑不再占行内位置，移进右侧三点菜单；开关与三点各自独立 48dp。
 *
 * @param selected 该条是否被选中
 * @param canReorder 是否允许调顺序（手动排序 + 未分组时才为 true）
 */
@Composable
private fun RssSourceRow(
    modifier: Modifier = Modifier,
    item: RssSource,
    enabled: Boolean,
    selected: Boolean,
    canReorder: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToTop: () -> Unit,
    onToBottom: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val highlight = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    } else {
        Color.Transparent
    }
    // 未启用的源整块文字压到 50%：一眼扫过去就知道哪些不参与订阅
    val textAlpha = if (enabled) 1f else 0.5f
    // modifier 必须接在根节点上：拖拽的 zIndex / translationY 靠它生效
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RssSourceRowMinHeight)
                .background(highlight)
                .clickable(onClick = onClick)
                .padding(start = RssSourceRowHorizontalPadding, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 选择圈常驻：上游每行都有 CheckBox，这里用 20dp 圆圈替代。
            // 未选中是淡描边、选中填主题色，宽度只占 20dp，避免 NG 那种整列复选的观感。
            //
            // 问题 #14：Compose 重写后「代表是否选中的圆太靠边」。上游 CheckBox 自带
            // 约 16dp 的内部留白（`Widget.MaterialComponents.CompoundButton.CheckBox`
            // 的 insetLeft），直接画 20dp 圆圈会把它最外缘贴到行的 paddingStart 上。
            // 这里显式补 8dp，使圆的视觉左缘 = 12dp(行 padding) + 8dp = 20dp，
            // 与上游 CheckBox 的落点一致。
            Spacer(Modifier.width(RssSourceSelectionInset))
            SelectionIndicator(selected = selected)
            Spacer(Modifier.width(8.dp))
            // 两行：源名称在上、分组在下。
            // 分组在库里是逗号/分号分隔的多个值，这里统一换成「 · 」连接，比原样吐逗号好读；
            // 没有分组时第二行整行不占位
            val groupText = item.sourceGroup
                ?.split(AppPattern.splitGroupRegex)
                ?.filter { it.isNotBlank() }
                ?.joinToString(" · ")
                .orEmpty()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 8.dp, bottom = 8.dp, end = 4.dp),
            ) {
                Text(
                    text = item.sourceName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = textAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (groupText.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = groupText,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (enabled) 0.85f else 0.5f,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.more_menu),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.width(RssSourceMenuWidth),
                    // 问题 #16 的另一半：「更多」弹窗太灰。
                    // Material3 的 DropdownMenu 默认取 `colorScheme.surfaceContainer`，
                    // 本仓该档是 `lerp(background, elevationTarget, 12%)`——浅色下几乎等于
                    // 背景本身、深色下也只是比背景亮一点，浮层和页面糊在一起看起来就是「一块灰」。
                    // 这里换成 `pageInputContainerColor()`：与搜索框、NgActionMenu 同一个来源
                    // （向白提亮 + 掺 6% 主色），弹窗与同页其它浮层同色，且带上主题色相。
                    // tonalElevation 归零：Material3 默认还会再叠一层 surfaceTint、把颜色重新拉灰，
                    // 上色必须同时关掉它。
                    containerColor = pageInputContainerColor(),
                    tonalElevation = 0.dp,
                    shape = RoundedCornerShape(AppDimens.ngMenuCornerRadius),
                ) {
                    SourceMenuItem(stringResource(R.string.edit)) {
                        menuExpanded = false
                        onEdit()
                    }
                    // 只在「手动排序 + 未分组」时露出上下移：
                    // 其它排序下 customOrder 改了也看不出变化，反而把库里的手动顺序搅乱
                    if (canReorder) {
                        SourceMenuItem(stringResource(R.string.rss_source_move_up)) {
                            menuExpanded = false
                            onMoveUp()
                        }
                        SourceMenuItem(stringResource(R.string.rss_source_move_down)) {
                            menuExpanded = false
                            onMoveDown()
                        }
                    }
                    SourceMenuItem(stringResource(R.string.to_top)) {
                        menuExpanded = false
                        onToTop()
                    }
                    SourceMenuItem(stringResource(R.string.to_bottom)) {
                        menuExpanded = false
                        onToBottom()
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                    SourceMenuItem(stringResource(R.string.delete)) {
                        menuExpanded = false
                        onDelete()
                    }
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = RssSourceRowHorizontalPadding),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        )
    }
}

/** 选中圈：20dp 圆，选中为主题色实心 + 白色对勾；未选中是淡描边 */
@Composable
private fun SelectionIndicator(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .border(
                width = 1.5.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                },
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/** 行内菜单项：高 44dp、14sp，比 Material3 默认几何紧一档 */
@Composable
private fun SourceMenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                text = text,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 44.dp),
    )
}
