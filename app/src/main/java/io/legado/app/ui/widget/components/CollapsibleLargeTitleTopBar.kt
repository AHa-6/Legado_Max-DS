package io.legado.app.ui.widget.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.pageTopBarColors
import kotlin.math.abs

/**
 * 折叠状态。由 [rememberCollapsibleTopBarState] 创建，交给
 * [CollapsibleLargeTitleTopBar] 与 `AppScaffold` 的 `nestedScroll` 共同使用。
 *
 * 只暴露两样东西：滚动驱动的 [collapseFraction]，以及要挂到 `AppScaffold` 上的
 * [nestedScrollConnection]。**刻意不暴露 material3 的 `TopAppBarScrollBehavior`**：
 * 那个类型只有在顶栏本身也用 material3 的 `TopAppBar` 时才会被消费，
 * 而本仓顶栏是自绘的（要接 `pageTopBarColors` 的壁纸/夜间/墨水屏配色）。
 */
@Stable
class CollapsibleTopBarState internal constructor() {

    /**
     * 折叠进度：`0f` 完全展开、`1f` 完全收起。
     *
     * 用可变 `FloatState` 而不是 `Animatable`：进度必须**逐像素跟随手指**。
     * 任何 `animateTo` 都会让顶栏慢半拍 —— 用户已经滑完了，顶栏还在自己补动画。
     *
     * 注意读取位置：**只能在 layout / draw / 滚动回调里读**，不要在 `@Composable` 的
     * 组合体内 `by` 取值 —— 滚动时每个像素都会写一次，在组合里读会把整个顶栏重组一遍。
     */
    internal val collapseFraction = mutableFloatStateOf(0f)

    /**
     * 大标题区的展开高度（px）。由顶栏在**布局阶段**实测写入。
     *
     * 必须实测而不是硬编码：标题可能带副标题、字号受系统字体缩放影响，
     * 写死会在「大字体 + 有副标题」时把折叠距离算错，表现为折叠到一半就卡住、
     * 或者一滑到底（因为分母偏小）。
     *
     * 这里刻意**不用** `mutableIntStateOf`：它只在 [nestedScrollConnection] 里被读，
     * 既不参与组合也不参与布局，写成 State 只会每帧多一次无谓的失效通知
     * （而它本身是由布局结果算出来的，再反过来触发布局会形成循环）。
     */
    internal var expandedTitleHeightPx: Int = 0

    /**
     * 嵌套滚动连接：把列表的纵向滚动量转成折叠进度。
     *
     * 语义**对齐 material3 的 `exitUntilCollapsedScrollBehavior`**，前后两段分治：
     *
     * - `onPreScroll`（子级消费**之前**）：向上滚（`available.y < 0`，往内容深处）
     *   先收顶栏。这是 Material 的标准行为 —— 顶栏先收，收完了列表才开始滚。
     * - `onPostScroll`（子级消费**之后**）：向下滚（`available.y > 0`，往回滚）
     *   才展开顶栏。此时 `available.y` 是「列表已经滚到顶、吃不下」剩下的量，
     *   所以**天然实现「列表回到顶部才展开」**，不需要额外判断列表位置。
     *
     * 三条硬约束：
     * 1. **不碰 `available.x`**。横向位移属于 Pager 的横滑，抢过来会让换页失效。
     * 2. **没余量就放行**。收满/展开满时一律返回 `Offset.Zero`，
     *    否则列表永远滚不动 —— 这是「顶栏吃掉全部滚动」的经典 bug。
     * 3. **只处理 `UserInput`**。fling（惯性）阶段也参与折叠的话，
     *    列表滑到底后惯性会把顶栏猛地弹开，观感很跳。
     * 4. **横向主导时不动**。目录页主体是 [HorizontalPager]（目录/书签两页），
     *    用户横滑换页时手指带一点纵向偏移是常态；只看 `available.y` 会让顶栏
     *    在换页过程中莫名其妙地缩一截。以 |x| > |y| 判为横向主导并整体跳过。
     */
    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {

        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            // 横向主导 = 用户在换页 / 横滑，纵向那点零头不是想折顶栏
            if (abs(available.x) > abs(available.y)) return Offset.Zero
            // 只处理「向上滚」= 收起方向；向下滚的展开交给 onPostScroll
            if (available.y >= 0f) return Offset.Zero
            val total = expandedTitleHeightPx
            if (total <= 0) return Offset.Zero
            val before = collapseFraction.floatValue
            if (before >= 1f) return Offset.Zero
            val after = (before + (-available.y) / total).coerceIn(0f, 1f)
            if (after == before) return Offset.Zero
            collapseFraction.floatValue = after
            // 报告本次实际吃掉的纵向位移：折叠用掉的部分不能再传给列表，
            // 否则顶栏收缩的同时列表也滚了同样距离（双倍位移，滑动会「打滑」）
            return Offset(0f, -(after - before) * total)
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            // 横向主导时同样不动：换页途中不该顺带把顶栏展开
            if (abs(available.x) > abs(available.y)) return Offset.Zero
            // 只处理「向下滚」= 展开方向。
            // 这时还能剩下位移，说明列表已经滚到顶了 —— 正是该展开顶栏的时机。
            if (available.y <= 0f) return Offset.Zero
            val total = expandedTitleHeightPx
            if (total <= 0) return Offset.Zero
            val before = collapseFraction.floatValue
            if (before <= 0f) return Offset.Zero
            val after = (before - available.y / total).coerceIn(0f, 1f)
            if (after == before) return Offset.Zero
            collapseFraction.floatValue = after
            return Offset(0f, (before - after) * total)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
            Velocity.Zero
    }
}

/** 记住一个 [CollapsibleTopBarState] */
@Composable
fun rememberCollapsibleTopBarState(): CollapsibleTopBarState =
    remember { CollapsibleTopBarState() }

/**
 * 立刻把顶栏恢复到完全展开。
 *
 * 供「展开搜索栏」这类需要腾出空间的交互调用：若列表刚滚到一半、顶栏处于收缩态，
 * 此时弹出输入框会被挤在很矮的一条里，甚至被推出屏幕。调用点不必自己算进度，
 * 也不该直接改 `collapseFraction`（它是 internal，且语义属于滚动驱动）。
 */
fun CollapsibleTopBarState.expandImmediately() {
    collapseFraction.floatValue = 0f
}

/**
 * 可折叠的大标题顶栏（MD3 目录页顶栏的本仓等价物）。
 *
 * ## 为什么不是直接照抄 MD3
 *
 * MD3 用自研 `DynamicTopAppBar` → `GlassMediumFlexibleTopAppBar`，内部按
 * `ComposeEngine`（Coui / Mochi / Miuix / Material）四分支分发，依赖 `LocalHazeState`、
 * `responsiveHazeEffect`、`MiuixTheme`、`CouiTopAppBarDefaults` 等一整套本仓没有的设施
 * （已 grep 实证全缺）。照搬等于把四套主题引擎一起搬进来。
 *
 * 所以这里取其 **Material 分支的设计意图**，用 material3 1.4.0 实证可用的能力自研。
 * 折叠由 [CollapsibleTopBarState.nestedScrollConnection] 驱动，
 * 不用 material3 的 `TopAppBarScrollBehavior` —— 原因见该类的 KDoc。
 *
 * ## 与 [AppLargeTitleTopBar] 的关系
 *
 * 版式、配色、可点击尺寸完全一致（同一个 [pageTopBarColors]、同样的 48dp 命中区、
 * headlineSmall 大标题、同样的上下内边距），差别只有一处：
 * **大标题行 + 副标题会随列表向上滚动收到 0，页签行随之上移贴住 actions 行**；
 * 列表滚回顶部时再展开。actions 行（返回键 + 右侧操作）与页签行始终可见。
 *
 * ## 收起时怎么处理标题
 *
 * 外层 [Box] 的高度按 `titleBlockHeight * (1 - fraction)` 收缩，内层 Column
 * **保持完整高度**并配 `clipToBounds()`。这样收起过程中标题是被「卷上去」的，
 * 不会出现「行高不足 → 文字被压扁成横条」或「文字被裁掉下半截」两种破相。
 *
 * @param modifier Modifier（§3.1：永远是第一个参数）
 * @param state 折叠状态，由 [rememberCollapsibleTopBarState] 创建
 * @param title 大标题（必须已资源化）
 * @param onBackClick 返回键点击
 * @param subtitle 副标题（可选，随大标题一起收起）
 * @param collapsedTitle 收起态标题（可选）。大标题卷上去之后，顶栏只剩一行图标，
 *   页面上不再有任何文字表明「现在在哪一页」。md3 的 `LargeFlexibleTopAppBar` 在收起态
 *   会显示 `collapsedTitle`，本仓对齐同一行为：传了就在 actions 行返回键右侧淡入这段文字，
 *   不传则保持原来的「纯图标行」。
 * @param backIcon 返回图标（默认 ArrowBack）
 * @param actions 右侧操作区（返回键同一行、靠右，始终可见）
 * @param tabs 页签行（可选，始终可见；收起时贴到 actions 行下方）
 * @param belowTabs 页签下方的追加内容（可选，搜索栏之类）
 */
@Composable
fun CollapsibleLargeTitleTopBar(
    modifier: Modifier = Modifier,
    state: CollapsibleTopBarState,
    title: String,
    onBackClick: () -> Unit,
    subtitle: String? = null,
    collapsedTitle: String? = null,
    backIcon: ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    actions: @Composable RowScope.() -> Unit = {},
    tabs: @Composable (() -> Unit)? = null,
    belowTabs: @Composable (() -> Unit)? = null,
) {
    val colors = pageTopBarColors()
    // 折叠后的实底颜色。取 surface：与页面内容背景同源，内容滚到顶栏后面时遮挡自然。
    val backdropColor = MaterialTheme.colorScheme.surface
    // 折叠进度**不在组合阶段读**：这个 @Stable class 里的 FloatState 每滑动一像素就变一次，
    // 在组合里 `val fraction by state.collapseFraction` 会让整个顶栏（含页签行、
    // 以及通过 tabs lambda 传入的 AppUnderlineTabRow）每像素重组一次。
    // 改为在下面 Column 的 draw 阶段与标题区的 layout 阶段读，只触发重绘 / 重新布局。
    Column(
        modifier = modifier
            .fillMaxWidth()
            // 折叠后必须有不透明背景，否则列表内容会直接穿过顶栏文字（重影、不可读）。
            // 这正是 MD3 `scrolledContainerColor` 的作用：容器色随折叠进度从透明渐变到实色
            // （`GlassMediumFlexibleTopAppBar.kt` 里 `lerp(containerColor, scrolledColor, fraction)`）。
            //
            // 顺序与 `statusBarsPadding()` 有关，不能反：本修饰符在它**之前** = 更外层，
            // 拿到的 size 已包含状态栏那一条，实底自然盖住状态栏，不会露出下面滚动的文字。
            //
            // 用 `drawBehind` 而不是在组合里算颜色：这里读 `collapseFraction` 只触发重绘，
            // 不触发重组（整条 Column 含页签行都不参与重组）。
            .drawBehind {
                val fraction = state.collapseFraction.floatValue.coerceIn(0f, 1f)
                if (fraction > 0f) {
                    // alpha 上界 0.96 而非 1f：留一点通透，与 MD3 的 glass 观感一致
                    drawRect(
                        color = backdropColor.copy(alpha = 0.96f * fraction),
                        size = size,
                    )
                }
            }
            .statusBarsPadding(),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.contentColor) {
            // ① actions 行：返回键 + 右侧操作。始终可见，不参与折叠。
            // 顺序与 [AppLargeTitleTopBar] 一致（actions 行在上、大标题在下），
            // 收起后顶栏就是「一行图标 + 一行页签」，与 material3 MediumTopAppBar
            // 的收起态同构。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        backIcon,
                        contentDescription = stringResource(R.string.back),
                    )
                }
                // 收起态标题（问题 3）：必须排在 weight Spacer **之前**，才会贴着返回键。
                // 旧实现先放 Spacer(weight(1f)) 再放标题，剩余宽度全被 Spacer 吃掉，
                // 标题被挤到最右边、紧贴右侧按钮区——用户实测反馈「书签二字靠右」，
                // 与 md3 收起态（标题紧跟返回键）不符。
                //
                // 透明度直接由 collapseFraction 驱动，且**在 draw 阶段读**（见 graphicsLayer 的
                // lambda），不触发重组——与上方 drawBehind 同一个理由。
                if (!collapsedTitle.isNullOrBlank()) {
                    AnimatedContent(
                        targetState = collapsedTitle,
                        // md3 的 AnimatedTextLine（`AnimatedText.kt:99`）在文案变化时整行上下滑动：
                        //   slideInVertically { it } togetherWith slideOutVertically { -it }
                        // 目录↔书签切换时顶栏标题会从「第458章 …」变成「书签」，md3 是滑过去的，
                        // 本仓此前直接替换（硬跳），用户指出「md3 切换为书签栏目时还有动画」。
                        transitionSpec = {
                            (slideInVertically { it } + fadeIn()) togetherWith
                                (slideOutVertically { -it } + fadeOut())
                        },
                        label = "CollapsedTitleSlide",
                        modifier = Modifier
                            .weight(1f, fill = true)
                            .graphicsLayer {
                                // 前 55% 的折叠进程里保持全透明：那段时间大标题还占着大半屏幕，
                                // 两段文字同时存在会重影。剩下的 45% 淡入，收到位时刚好不透明。
                                val fraction =
                                    state.collapseFraction.floatValue.coerceIn(0f, 1f)
                                alpha = ((fraction - 0.55f) / 0.45f).coerceIn(0f, 1f)
                            },
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = colors.contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                } else {
                    // 没有收起态标题时才需要弹性占位把 actions 顶到右侧。有标题时它自身
                    // 已是那个弹性项，再放一个 Spacer(weight(1f)) 就会和标题平分宽度，
                    // 把章名压掉一半——这正是问题 #2「显示不全」的成因。
                    Spacer(Modifier.weight(1f))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                    content = actions,
                )
            }
            // ② 大标题区：随 fraction 卷起。
            // 高度在 layout 阶段按折叠进度算出（见上方说明），内层 Column 保持完整高度
            // 再被 clipToBounds 裁切：标题被「卷上去」而不是被压扁，收起过程不会破相。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        // 先测出子 Column 的自然高度：Column 只 `fillMaxWidth`、高度按内容自适应，
                        // 所以这就是「大标题区完整展开高度」，也正是折叠距离的分母。
                        // 用 `minHeight = 0` 是为了不让父级的最小高度限制把内容撑高。
                        val placeable = measurable.measure(constraints.copy(minHeight = 0))
                        val fullHeight = placeable.height
                        // 把分母交给 nestedScrollConnection（它在滚动回调里，拿不到布局结果）。
                        // 普通 var 的赋值不触发失效通知，在布局阶段写是安全的。
                        if (fullHeight > 0 && state.expandedTitleHeightPx != fullHeight) {
                            state.expandedTitleHeightPx = fullHeight
                        }
                        // 在**布局阶段**读折叠进度：只触发 relayout，不触发重组。
                        val fraction = state.collapseFraction.floatValue.coerceIn(0f, 1f)
                        val currentHeight =
                            (fullHeight * (1f - fraction)).toInt().coerceAtLeast(0)
                        layout(placeable.width, currentHeight) {
                            // 底部对齐：文字跟着收缩后的底边上移 = 「被卷上去」；
                            // 若按顶部对齐，文字会停在原位、下缘被裁，像被刀切一道。
                            placeable.place(0, currentHeight - placeable.height)
                        }
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                ) {
                    AnimatedContent(
                        targetState = title,
                        // 大标题同样跟随 md3 的 AnimatedTextLine 滑动：目录↔书签切换时
                        // 大标题会从章名变成「书签」，md3 是整行滑过去的（用户要求的动画）。
                        transitionSpec = {
                            (slideInVertically { it } + fadeIn()) togetherWith
                                (slideOutVertically { -it } + fadeOut())
                        },
                        label = "LargeTitleSlide",
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.contentColor,
                            // 展开态给两行：md3 的 `GlassMediumFlexibleTopAppBar` 走
                            // `MediumFlexibleTopAppBar` 分支时标题是 `maxLines = 2`
                            // （`GMFT.kt:141-147` 的 AdaptiveAnimatedText）。此前这里钉死 1 行，
                            // 网文常见的「第1234章 某某某，某某某」直接被省略号吃掉后半截，
                            // 用户反馈的「顶栏章节名显示不全」就是这个。
                            // 只有 1 行内容时 Text 高度按一行算，页签行不会被无谓推下去。
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        // 副标题（「1 / 7」阅读进度）也随栏目切换滑动，与 md3 一致
                        AnimatedContent(
                            targetState = subtitle,
                            transitionSpec = {
                                (slideInVertically { it } + fadeIn()) togetherWith
                                    (slideOutVertically { -it } + fadeOut())
                            },
                            label = "SubtitleSlide",
                        ) { text ->
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.contentColor.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            // ③ 页签行：始终可见。收起时大标题区高度为 0，它自然贴到 actions 行下方。
            tabs?.invoke()
            belowTabs?.invoke()
        }
    }
}