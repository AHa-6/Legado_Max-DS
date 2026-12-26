package io.legado.app.ui.main.rss.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.ui.theme.pageTopBarColors
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.NgActionMenu
import io.legado.app.ui.widget.components.NgMenuDivider
import io.legado.app.ui.widget.components.NgMenuRow

/**
 * 订阅页顶栏（对齐 NG `RssTopBar`：搜索框吃掉剩余宽度，所有页面入口收进一颗钮）。
 *
 * 与旧版 TitleBar 的差别：
 * - 不再用 SearchView：SearchView 有自带的 queryBackground / 提交按钮几何，宽度和高度
 *   都钉死在 30dp，塞不进窄条；这里换成统一的 [AppSearchBar]，它本来就是各页面搜索框的
 *   收敛实现；
 * - 旧版四个 always 图标（历史 / 收藏 / 分组 / 更多）在 360dp 屏上把搜索框挤到不足 140dp，
 *   分组名稍长就看不全。NG 只留**一个**动作钮，其余全部收进它的下拉菜单，这里照此改。
 *
 * ## 2026-11-14 按实机反馈改掉的两处
 *
 * 1. **删掉刷新钮**。此前除了菜单钮还补过一颗刷新钮（理由是「翻菜单才看得到刷新」），
 *    用户在实机上看过之后明确要求删掉——NG 的订阅页顶栏本来就没有刷新。刷新入口仍留在
 *    发现页的书源长按菜单里；本页列表来自数据库流、本身实时，那颗钮实际只做「重订一次
 *    flow + 弹个 toast」，价值不足。
 * 2. **菜单整套尺寸改成 NG 的**。此前用 Material3 `DropdownMenuItem` 的默认几何，比 NG
 *    大一圈，用户点名「尤其是里面的分组箭头太大了」。现在行高 44dp、正文 14sp、前置图标
 *    20dp、箭头 18dp、容器圆角 18dp、分隔线左右内缩 12dp，逐项对齐 NG
 *    `NgExpandableActionMenu` 的 DROPDOWN 变体；常量集中在 [AppDimens] 的 `ngMenu*` 段，
 *    那里有一张 Material3 默认值与 NG 值的对照表。
 *
 * 同时把「分组」从二级菜单（drill-in）改成 NG 那样的**就地展开**：分组行自身带箭头，点一下
 * 在下方展开「全部 + 各分组」，再点一下收起。这样不会因为进二级而丢掉「菜单里还有哪些入口」
 * 的上下文，箭头也才有意义（原先的箭头表示「进入下一级」，用户正是看它太大才注意到这套菜单）。
 *
 * ## 保留项（NG 没有、但本仓需要）
 *
 * - **历史**：NG 的阅读记录入口不在订阅页；本仓此前就有这颗钮，这次只搬进菜单，不移除。
 * - **切换新版订阅**：本仓独有的新旧订阅页切换，同样保留在菜单末尾。
 *
 * 配色与其它主界面页一致走 [pageTopBarColors] / [pageTopBarBackground]：主界面是
 * ViewPager + TitleBar 的宿主，顶栏颜色必须留在 TopBarConfig 统一体系里，Compose 侧
 * 只读取，不另配色。
 *
 * 图标钮命中区一律 48dp，紧凑只从图标间距上省，不削热区。菜单行高按 NG 取 44dp——那是
 * NG 与 Material3 菜单共同的「可点击行」量级。
 *
 * @param query 当前搜索词
 * @param groups 可选分组（「全部」由本组件自补，不在列表里）
 * @param selectedGroup 当前分组，null = 全部
 * @param onQueryChange 搜索词变化
 * @param onGroupSelected 选中分组
 * @param onOpenHistory 打开阅读记录
 * @param onOpenFavorites 打开收藏
 * @param onOpenSourceManage 打开订阅源管理
 * @param onSwitchToModern 切到新版订阅页（持久化在 `AppConfig.rssModernPage`，落地在调用方）
 */
@Composable
internal fun RssTopBar(
    modifier: Modifier = Modifier,
    query: String,
    groups: List<String>,
    selectedGroup: String?,
    onQueryChange: (String) -> Unit,
    onGroupSelected: (String?) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenSourceManage: () -> Unit,
    onSwitchToModern: () -> Unit,
) {
    val colors = pageTopBarColors()
    var menuExpanded by remember { mutableStateOf(false) }
    // 「分组」就地展开状态（NG 的 DROPDOWN 变体即此形态，不进二级菜单）
    var groupExpanded by remember { mutableStateOf(false) }
    // 关闭时把展开状态一并复位，下次打开总是收起态（同 NG 的 LaunchedEffect(expanded)）
    val dismissMenu = {
        menuExpanded = false
        groupExpanded = false
    }

    Row(
        modifier = modifier
            // 背景先于 statusBarsPadding：覆盖状态栏区域，与其它页 TitleBar 一致
            .pageTopBarBackground(colors)
            .statusBarsPadding()
            // 36dp 输入框 + 上下各 10dp = 旧 TitleBar 的 56dp，切页时高度不跳
            .height(AppDimens.topBarHeight)
            // 去掉按钮底板后仍沿用原来的图标中心与 48dp 命中区。
            .padding(
                start = AppDimens.rssTopBarHorizontalPadding,
                end = AppDimens.rssTopBarHorizontalPadding -
                    (AppDimens.compactTopBarIconTouchSize - AppDimens.rssTopBarActionSize) / 2,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val searchOutlineColor = colors.contentColor.copy(alpha = 0.35f)
        AppSearchBar(
            query = query,
            onQueryChange = onQueryChange,
            hint = stringResource(R.string.search_rss_source),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = AppDimens.rssTopBarFieldVerticalPadding)
                .border(
                    width = 0.6.dp,
                    color = searchOutlineColor,
                    shape = RoundedCornerShape(AppDimens.rssTopBarCornerRadius),
                ),
            containerColor = Color.Transparent,
            contentColor = colors.contentColor,
            contentPadding = PaddingValues(0.dp),
            cornerRadius = AppDimens.rssTopBarCornerRadius,
        )
        Spacer(Modifier.width(AppDimens.rssTopBarActionSpacing))
        Box {
            // 这颗钮不直进订阅源管理，而是**点击弹出根菜单**。图标取 2×2 四宫格而不是齿轮：
            // 齿轮读起来是「设置」，三点读起来是「更多」，而这里打开的是订阅页自己的入口集合。
            RssTopBarAction(
                contentColor = colors.contentColor,
                contentDescription = stringResource(R.string.more_menu),
                onClick = {
                    groupExpanded = false
                    menuExpanded = true
                },
            )
            NgActionMenu(
                expanded = menuExpanded,
                onDismissRequest = dismissMenu,
            ) {
                NgMenuRow(
                    text = stringResource(R.string.history),
                    iconRes = R.drawable.ic_history,
                    onClick = {
                        dismissMenu()
                        onOpenHistory()
                    },
                )
                NgMenuRow(
                    text = stringResource(R.string.favorite),
                    iconRes = R.drawable.ic_star,
                    onClick = {
                        dismissMenu()
                        onOpenFavorites()
                    },
                )
                NgMenuRow(
                    text = stringResource(R.string.group),
                    iconRes = R.drawable.ic_groups,
                    expandable = true,
                    expanded = groupExpanded,
                    // 分组行本身不显示勾选：它是可展开的容器，选中值表达在下面的子项上。
                    // 勾和箭头同时出现会把右侧挤成两列（NG 那颗勾这里刻意去掉）。
                    onClick = { groupExpanded = !groupExpanded },
                )
                if (groupExpanded) {
                    NgMenuRow(
                        text = stringResource(R.string.all),
                        iconRes = R.drawable.ic_check_source,
                        checked = selectedGroup == null,
                        onClick = {
                            dismissMenu()
                            onGroupSelected(null)
                        },
                    )
                    groups.forEach { group ->
                        NgMenuRow(
                            text = group,
                            iconRes = R.drawable.ic_groups,
                            checked = group == selectedGroup,
                            onClick = {
                                dismissMenu()
                                onGroupSelected(group)
                            },
                        )
                    }
                }
                NgMenuDivider()
                NgMenuRow(
                    text = stringResource(R.string.rss_source_manage),
                    iconRes = R.drawable.ic_settings,
                    onClick = {
                        dismissMenu()
                        onOpenSourceManage()
                    },
                )
                // 「切换新旧订阅页」也在这里：订阅源管理页的溢出菜单仍保留另一条入口。
                NgMenuRow(
                    text = stringResource(R.string.switch_to_new_rss),
                    iconRes = R.drawable.ic_swap_horiz,
                    onClick = {
                        dismissMenu()
                        onSwitchToModern()
                    },
                )
            }
        }
    }
}

/** 按压只改变线框图标的透明度，不在较大的点击区上绘制矩形水波纹。 */
@Composable
private fun RssTopBarAction(
    modifier: Modifier = Modifier,
    contentColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    Box(
        modifier = modifier
            .size(AppDimens.compactTopBarIconTouchSize)
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier.size(20.dp),
            contentDescription = contentDescription,
        ) {
            // 保持四格空心，独立控制笔画和内外圆角，不加按钮底板。
            val tint = contentColor.copy(alpha = if (pressed) 0.51f else 0.79f)
            val stroke = Stroke(width = 1.25.dp.toPx())
            val side = 5.5.dp.toPx()
            val step = 8.5.dp.toPx()
            val start = (size.minDimension - side - step) / 2f
            repeat(4) { index ->
                val column = index % 2
                val row = index / 2
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(start + column * step, start + row * step),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                    style = stroke,
                )
            }
        }
    }
}
