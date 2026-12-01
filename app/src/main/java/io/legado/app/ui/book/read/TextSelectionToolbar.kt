package io.legado.app.ui.book.read

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.glassPanelBorderColor
import io.legado.app.ui.theme.glassPanelContainerTopColor

/**
 * 文字操作菜单的**展示层组件**：工具条、菜单项格子、「更多」按钮与「更多」面板。
 *
 * ## 为什么单独成文件（对应 NG 的 `TextSelectionToolbar.kt`）
 * 这些 Composable 只负责「把条目画出来、被点了就回调」，不认识 [TextActionMenu] 的
 * 窗口、拖动、划线状态。拆开后：
 *
 * - 菜单本体（[TextActionMenu]）只管窗口与状态，不再顺带定义一堆绘制函数；
 * - 每个组件都能单独改样式而不牵动 popup 逻辑，正是用户说的「像 NG 那样模块拼接」；
 * - 回调经参数传入，而不是闭包捕获菜单实例，组件对宿主零依赖。
 *
 * 尺寸令牌一律取 [AppDimens]、圆角取 `composeActionShape()` / `composePanelShape()`，
 * 与 XML 侧 UiCorner 同源。
 */

/**
 * 已经解析好的展示条目。
 *
 * @param title 展示文字（已套用用户自定义标题）
 * @param itemId 菜单项 ID，回传给宿主
 * @param itemId 原始菜单项，点击时从中取 intent 执行。
 *   「删除划线」是菜单自己合成的条目，没有对应的 MenuItemImpl，所以这里可空——
 *   它的动作在菜单的点击回调里就地处理，不落到 intent。
 * @param iconResId 内置项图标资源；非内置项为 null
 * @param iconBitmap 其他应用图标，仅内置项为 null 时才尝试解析
 */
internal class MenuEntry(
    val title: String,
    val itemId: Int,
    val item: MenuItemImpl?,
    val iconResId: Int?,
    val iconBitmap: ImageBitmap?,
)

/**
 * 一行工具条宽度：格子数 × 格宽，挂「更多」时再加一个按钮宽。
 *
 * 顺序不能写反：Compose 只定义了 `Dp.times(Int)`，没有 `Int.times(Dp)`，
 * 写成 `cellCount * AppDimens.textMenuCellWidth` 会解析不到重载而编译失败。
 */
internal fun toolbarWidth(cellCount: Int, showMoreButton: Boolean): Dp {
    val cells = AppDimens.textMenuCellWidth * cellCount
    return if (showMoreButton) cells + AppDimens.textMenuMoreTouchSize else cells
}

/**
 * 一行工具条：等宽格子横向排开，右侧可挂「更多」按钮。
 *
 * ## 为什么行高写死、格子定宽
 * 旧实现是 `FlowRow` + 每格按内容自适应宽：标签长短不一让每项宽窄不齐，
 * 7 个可见项加「更多」在 392dp 宽屏上要 400dp 以上，于是折成两行——
 * 这就是 2026-11-05 反馈的「长按菜单太胖」。
 *
 * 现在改成 NG 的做法：行高固定（52dp），每格固定 56dp，一行放几格由屏宽反算，
 * 第一行永不折行。行高是「图标 20 + 间隙 2 + labelSmall ≈ 12」再加上下呼吸空间，
 * 同时高于 §15.3 的 48dp 命中区下限——紧凑不以牺牲可点击区域为代价。
 */
@Composable
internal fun MenuToolbar(
    entries: List<MenuEntry>,
    contentColor: Color,
    showMoreButton: Boolean,
    showingMore: Boolean = false,
    onEntryClick: (MenuEntry) -> Unit,
    onEntryLongClick: () -> Unit,
    onToggleMore: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty() && !showMoreButton) return
    Row(
        modifier = modifier.height(AppDimens.textMenuToolbarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        entries.forEach { entry ->
            MenuItemCell(
                entry = entry,
                contentColor = contentColor,
                onClick = onEntryClick,
                onLongClick = onEntryLongClick,
            )
        }
        if (showMoreButton) {
            MoreButton(
                contentColor = contentColor,
                showingMore = showingMore,
                onToggle = onToggleMore,
            )
        }
    }
}

/**
 * 单个菜单项：图标在上、标签在下，占一个等宽格子。
 *
 * 竖排而不是横排是瘦身的关键：横排时格子宽 = 图标 20 + 间隙 + 标签宽，
 * 「网页搜索」这类四字标签能占掉 60dp 以上；竖排后宽度只由标签决定，
 * 同样四个字收进 56dp，图标还从 18dp 放大到 20dp。
 *
 * 点击与长按都走 [combinedClickable]，指示层用 [ripple]——按下态由绘制层接管，
 * 不依赖一次重组（快速点击时按下/抬起落在同一帧，自带底色方案看不到反馈）。
 * 圆角取 `composeActionShape()`，让按下波纹跟着格子圆角裁切。
 *
 * 标签字号取 `typography.labelSmall`（11sp，与 NG 同值）而不是裸 `11.sp`：
 * §7.4 要求所有字号走档位，这样字号跟随用户的字体缩放与全局排版配置。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuItemCell(
    entry: MenuEntry,
    contentColor: Color,
    onClick: (MenuEntry) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val cellShape = composeActionShape()
    Column(
        modifier = modifier
            .width(AppDimens.textMenuCellWidth)
            .fillMaxHeight()
            .clip(cellShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(color = contentColor.copy(alpha = 0.12f)),
                role = Role.Button,
                onClick = { onClick(entry) },
                onLongClick = onLongClick
            )
            .padding(horizontal = AppDimens.textMenuCellHorizontalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        MenuEntryIcon(entry = entry, contentColor = contentColor)
        Spacer(Modifier.height(AppDimens.textMenuCellIconGap))
        Text(
            text = entry.title,
            color = contentColor,
            // 对齐 NG 的 ActionIcon 标签：11sp / 12sp 行高 / Medium。
            // labelSmall 默认行高 16sp，会把「图标 20 + 间隙 2 + 标签」撑到 38dp；
            // NG 实测总高 34dp，压到 12sp 后与 NG 的行内重心一致。
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
            // 标签不换行：格子宽度是固定的，折行会把 52dp 的行撑破
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 「更多 / 返回」按钮，顶替旧实现里的 setImageResource 切换。
 *
 * 宽度与图标取 NG 的 TEXT_SELECTION_PAGE_BUTTON_WIDTH_DP = 36dp、
 * `ActionIcon(sizeDp = 20)`（2026-11-14 对齐；旧值 48dp / 22dp 是按上游
 * 48dp 命中区下限抬上去的，用户对照 NG 反馈偏大）。高度仍撑满工具条 52dp，
 * 纵向命中区不受影响。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MoreButton(
    contentColor: Color,
    showingMore: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val description = stringResource(R.string.more_menu)
    val buttonShape = composeActionShape()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(AppDimens.textMenuMoreTouchSize)
            .fillMaxHeight()
            .clip(buttonShape)
            .combinedClickable(
                interactionSource = interactionSource,
                // 对应旧布局的 ?attr/selectableItemBackgroundBorderless
                indication = ripple(bounded = false, color = contentColor.copy(alpha = 0.12f)),
                role = Role.Button,
                onClick = onToggle,
                onLongClick = null
            )
    ) {
        Image(
            painter = painterResource(
                if (showingMore) R.drawable.ic_arrow_back else R.drawable.ic_more_vert
            ),
            contentDescription = description,
            colorFilter = ColorFilter.tint(contentColor),
            modifier = Modifier.size(AppDimens.textMenuMoreIconSize)
        )
    }
}

/**
 * 「更多」浮层的整块面板：自带底色、圆角与发丝描边。
 *
 * 浮层是**另一个 PopupWindow**，主卡片的 `clip` / `background` / `border` 一律不生效，
 * 所以这套外观必须在这里重做一遍。配色口径与主卡片完全一致
 * （`background_card` 上叠 glass 提亮、昼间 8% 黑描边 / 夜间白发丝），
 * 否则两块浮层并排时一眼就能看出色差。
 *
 * 窗口宽高由宿主按「内容尺寸 + 两侧/上下内边距」算好后交给 PopupWindow，
 * 所以这里只负责填满并留出内边距，不自己定尺寸。
 */
@Composable
internal fun MorePanelCard(
    entries: List<MenuEntry>,
    contentColor: Color,
    onEntryClick: (MenuEntry) -> Unit,
    onEntryLongClick: () -> Unit,
) {
    val baseCardColor = Color(ContextCompat.getColor(LocalContext.current, R.color.background_card))
    val containerColor = glassPanelContainerTopColor().compositeOver(baseCardColor)
    val borderColor = if (MaterialTheme.colorScheme.background.luminance() < 0.2f) {
        glassPanelBorderColor()
    } else {
        Color.Black.copy(alpha = 0.08f)
    }
    val shape = composePanelShape()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(AppDimens.textMenuCardPadding)
            .clip(shape)
            .background(containerColor)
            .border(AppDimens.textMenuCardBorderWidth, borderColor, shape),
    ) {
        MorePanel(
            entries = entries,
            contentColor = contentColor,
            onEntryClick = onEntryClick,
            onEntryLongClick = onEntryLongClick,
        )
    }
}

/**
 * 「更多」纵向面板：图标 + 标题横排，一行一条。
 *
 * 面板保持横排而不是跟着工具条竖排：这里的条目含系统文本处理菜单的第三方应用名
 * （「用 XX 搜索」），竖排 56dp 格子会把它们全截成省略号，横排才有地方放全称。
 *
 * 条目数上不封顶（系统菜单能塞进十几条），所以给最大高度并允许内部滚动。
 */
@Composable
private fun MorePanel(
    entries: List<MenuEntry>,
    contentColor: Color,
    onEntryClick: (MenuEntry) -> Unit,
    onEntryLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = AppDimens.textMenuMorePanelMaxHeight)
            .verticalScroll(rememberScrollState())
    ) {
        // NG 的「更多」浮层没有分隔线（MORE_PANEL_VERTICAL_PADDING_DP = 4dp），
        // 靠四周留白把条目与卡片边缘分开；旧实现用一条 divider 顶在顶部，
        // 视觉上会多出一条「标题栏」，是用户反馈「菜单太臃肿」的一部分。
        Spacer(Modifier.height(AppDimens.textMenuMorePanelVerticalPadding))
        entries.forEach { entry ->
            MoreActionItem(
                entry = entry,
                contentColor = contentColor,
                onClick = onEntryClick,
                onLongClick = onEntryLongClick,
            )
        }
        Spacer(Modifier.height(AppDimens.textMenuMorePanelVerticalPadding))
    }
}

/** 「更多」面板里的单条：图标 + 标题，行高取 NG 的 44dp（TEXT_SELECTION_MORE_ACTION_HEIGHT_DP） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MoreActionItem(
    entry: MenuEntry,
    contentColor: Color,
    onClick: (MenuEntry) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val itemShape = composeActionShape()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(AppDimens.textMenuMoreItemHeight)
            .clip(itemShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(color = contentColor.copy(alpha = 0.12f)),
                role = Role.Button,
                onClick = { onClick(entry) },
                onLongClick = onLongClick
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(AppDimens.textMenuMoreItemHorizontalPadding))
        MenuEntryIcon(entry = entry, contentColor = contentColor)
        Spacer(Modifier.width(AppDimens.textMenuMoreItemIconGap))
        Text(
            text = entry.title,
            modifier = Modifier.weight(1f),
            color = contentColor,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(AppDimens.textMenuMoreItemHorizontalPadding))
    }
}

/** 条目图标：内置项走资源着色，其他应用项直接画解析好的位图 */
@Composable
private fun MenuEntryIcon(entry: MenuEntry, contentColor: Color) {
    val iconModifier = Modifier.size(AppDimens.textMenuIconSize)
    when {
        entry.iconResId != null -> Image(
            painter = painterResource(entry.iconResId),
            contentDescription = null,
            colorFilter = ColorFilter.tint(contentColor),
            modifier = iconModifier
        )

        entry.iconBitmap != null -> Image(
            bitmap = entry.iconBitmap,
            contentDescription = null,
            modifier = iconModifier
        )
    }
}
