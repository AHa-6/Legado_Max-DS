package io.legado.app.ui.book.read

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.data.entities.Bookmark
import kotlinx.coroutines.delay

/**
 * 划线操作区（挂在 [TextActionMenu] **第一层菜单下方**）。
 *
 * ## 为什么不再是「整卡替换」
 * 旧实现里点击已有划线会把整张菜单卡片换成一个编辑面板（备注 / 样式 / 颜色 / 删除），
 * 第一层的复制、朗读、搜索等条目全部消失，看起来就像弹出了「书签编辑页」。
 * 现在改成：第一层菜单始终在，高亮态只把「书签」槽位换成「删除划线」，
 * 再在第一层**下面**追加这一条操作区。一次点击就能同时看到「这段文字能做什么」
 * 和「这条划线长什么样」，不必再走「第一层菜单 → 第二层编辑」两步。
 *
 * ## 三个部分
 * - [HighlightStyleBar] 一行紧凑工具条：备注开关 + 三种样式 + 五个颜色；
 * - [HighlightNoteSummary] 这条划线已有备注时的摘要行，点它直接进编辑；
 * - [HighlightNoteEditor] 备注输入框，出现即拉起输入法。
 *
 * 样式与颜色不再复用书签弹窗里的 BookmarkStyleRow / BookmarkDialogColorRow：
 * 那两个是「标签 + 大块选项」的弹窗排版，放进只有一行高的菜单条里会把菜单撑到遮住正文。
 * 这里改成自绘的小图标，语义相同、占位只有三分之一。
 */

// 尺寸一律取 AppDimens（theme-styles.md §7.2）：面板与样式条的几何值原先在这里定义，
// 其中样式条宽度还被 TextActionMenu 抄了一份字面量去估算 popup 居中位置，
// 改一处漏另一处就会让面板固定偏一半。现在两边指向同一个令牌。

/** 面板最大宽度：popup 是 WRAP_CONTENT，不给上界时备注文本会把菜单撑到整屏宽 */
internal val PanelMaxWidth = AppDimens.highlightPanelMaxWidth

/** 面板最小宽度：太窄时样式条的五个色块会挤成一团 */
internal val PanelMinWidth = AppDimens.highlightPanelMinWidth

/**
 * 样式条在菜单卡片里所需的**最小**内容宽度。
 *
 * 样式条本身已经改成 `fillMaxWidth()`（第 8 条：固定 296dp 会把五个色点挤成
 * 一排连体点），这个值不再用于给样式条定宽，只剩两个用途：
 * 1. [TextActionMenu.cardContentWidthDp] 把它算进卡片内容区宽度下界——划线态下
 *    卡片至少要能容下「4 个 36dp 按钮 + 间距 + 5 个 26dp 色点」，否则色点会被压扁；
 * 2. 定位前的居中估算与它同源，改这里两边一起变。
 *
 * 取值 = 4×36 + 3×4 + 4 + 5×26 = 290dp，再留 6dp 余量给 SpaceEvenly 的最小间隙。
 */
internal val HighlightStyleBarWidth = AppDimens.highlightStyleBarWidth

/** 面板各段之间的竖向间距：第一层菜单、样式条、备注摘要、备注输入框共用一个口径 */
internal val HighlightSectionGap = AppDimens.highlightSectionGap

/** 备注输入框与样式条之间多留一点，避免输入框贴着色块 */
internal val HighlightNoteEditorGap = AppDimens.highlightNoteEditorGap

/**
 * 一行紧凑工具条：备注开关 + 三种高亮样式 + 五个颜色。
 *
 * @param noteEditorVisible 备注输入框是否已展开，展开时备注按钮高亮
 * @param noteDraft 备注草稿，用来决定备注按钮是否显示「已有备注」的强调色
 * @param onNoteEditorVisibleChange 切换备注输入框；收起时由宿主提交草稿
 */
@Composable
internal fun HighlightStyleBar(
    modifier: Modifier = Modifier,
    highlight: Bookmark,
    noteEditorVisible: Boolean,
    noteDraft: String,
    accentColor: Color,
    contentColor: Color,
    onNoteEditorVisibleChange: (Boolean) -> Unit,
    onStyleChange: (Int) -> Unit,
    onColorChange: (Int) -> Unit,
) {
    val highlightColor = Color(highlight.highlightColor)
    Row(
        modifier = modifier
            // 宽度跟随所在卡片，不再钉死 296dp（第 8 条：五色选择挤成一团）。
            //
            // NG 的 `TextHighlightStyleBar` 就是 `fillMaxWidth()`，宽由外层菜单卡片决定；
            // 本仓旧实现钉了 `HighlightStyleBarWidth` = 296dp，扣掉 4 个 36dp 按钮 +
            // 3 个 4dp 间距 + 4dp 色条前间距 = 160dp，颜色条只剩 136dp 要塞 5 个 26dp
            // 色点（130dp），点与点之间只剩 1.2dp —— 用户看到的「五个颜色挤成一排连体点」。
            // 改成 fillMaxWidth 后，色条拿到「卡片宽 − 160dp」，色点由 SpaceEvenly 均分，
            // 点间距随卡片自然变宽，且卡片本身就是 popup 的 WRAP_CONTENT 宽度，
            // 不会再出现「样式条比卡片宽」或「比卡片窄一截」的参差。
            .fillMaxWidth()
            .height(AppDimens.highlightStyleBarHeight),
        verticalAlignment = Alignment.CenterVertically,
        // 旧值 3dp：四个方形按钮 + 颜色条挤在 268dp 里，点起来像一排连体键（第 4 项）
        horizontalArrangement = Arrangement.spacedBy(AppDimens.highlightChipSpacing),
    ) {
        HighlightNoteButton(
            expanded = noteEditorVisible,
            hasNote = noteDraft.isNotBlank(),
            accentColor = accentColor,
            contentColor = contentColor,
            onClick = { onNoteEditorVisibleChange(!noteEditorVisible) },
        )
        HighlightStyleChip(
            style = Bookmark.STYLE_BACKGROUND,
            selected = highlight.highlightStyle == Bookmark.STYLE_BACKGROUND,
            highlightColor = highlightColor,
            accentColor = accentColor,
            contentColor = contentColor,
            contentDescription = stringResource(R.string.bookmark_style_background),
            onClick = { onStyleChange(Bookmark.STYLE_BACKGROUND) },
        )
        HighlightStyleChip(
            style = Bookmark.STYLE_UNDERLINE,
            selected = highlight.highlightStyle == Bookmark.STYLE_UNDERLINE,
            highlightColor = highlightColor,
            accentColor = accentColor,
            contentColor = contentColor,
            contentDescription = stringResource(R.string.bookmark_style_underline),
            onClick = { onStyleChange(Bookmark.STYLE_UNDERLINE) },
        )
        HighlightStyleChip(
            style = Bookmark.STYLE_WAVY_UNDERLINE,
            selected = highlight.highlightStyle == Bookmark.STYLE_WAVY_UNDERLINE,
            highlightColor = highlightColor,
            accentColor = accentColor,
            contentColor = contentColor,
            contentDescription = stringResource(R.string.bookmark_style_wavy),
            onClick = { onStyleChange(Bookmark.STYLE_WAVY_UNDERLINE) },
        )
        Spacer(Modifier.width(AppDimens.highlightChipColorGap))
        // 颜色条吃掉剩余宽度：五个色块均分，以后要加色块也不会撑破这一行。
        // 承载面是一块玻璃胶囊（见 highlightColorBarSurface），不是平涂底色
        Row(
            modifier = Modifier
                .weight(1f)
                .height(AppDimens.highlightColorBarHeight)
                .clip(CircleShape)
                .highlightColorBarSurface(accentColor),
            verticalAlignment = Alignment.CenterVertically,
            // 不再用 Arrangement.SpaceEvenly：色点已经各自 weight(1f) 占满整行，
            // 这个排列参数在等分布局下不再产生任何效果，留着只会让下一个人
            // 以为是它在控制间距。
        ) {
            Bookmark.HIGHLIGHT_COLORS.forEach { value ->
                HighlightColorDot(
                    // 每个色点占「颜色条剩余宽度 ÷ 色块数」的一格。
                    //
                    // 旧实现是固定 size(26.dp) 命中区 + SpaceEvenly 排布，宽度够时看着没问题，
                    // 但面板最小宽度 220dp 时颜色条只剩 100dp 左右（三个 36dp 样式钮 + 间距
                    // 先吃掉 120dp），5 × 26dp = 130dp 一放，五个色点直接互相压住：
                    // 命中区交叠后点在交界处会命中相邻色，视觉上也是一排挤在一堆的圆。
                    // 交给 weight 等分后，色点永远均分可用宽度，不会溢出也不会重叠。
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    color = Color(value),
                    selected = highlight.highlightColor == value,
                    accentColor = accentColor,
                    // 与书签弹窗同一个口径：描述里给十六进制色值。
                    // 这里不能用序号——all_bookmark_filter_color_value 是 %1$s，传 Int 会直接崩
                    contentDescription = stringResource(
                        R.string.all_bookmark_filter_color_value,
                        String.format("#%06X", 0xFFFFFF and value),
                    ),
                    onClick = { onColorChange(value) },
                )
            }
        }
    }
}

/**
 * 颜色条的承载面：一块 36dp 高的玻璃胶囊，对齐 NG 的颜色条形态。
 *
 * NG 侧这条颜色带是 `TextSelectionSubtleGlassSurface(RoundedCornerShape(18.dp))`，
 * 即「玻璃面 + 通栏圆角」。旧实现只给了一层 `accentColor.copy(alpha = 0.07f)`
 * 平涂：在浅色主题下勉强能看出边界，深色主题和自定义阅读背景色下与菜单底
 * 几乎融成一片，五个色点像是直接浮在卡片上，颜色条这一「控件」的形状消失了。
 *
 * 这里只复刻玻璃面对颜色条真正有效的三项特征，不引入 NG 的 `NgGlassSurface`：
 * 那套组件依赖 `NgTheme` 整套主题快照（颜色数学、drawer 材质、模糊开关），
 * 本仓是 Material3 + Legado 自定义阅读配色，搬过来要么改主题体系、要么留一堆
 * 常量桩，收益不抵风险。
 *
 * 1. 容器渐变：强调色 10% → 4.5%，上浅下深，和菜单卡的受光方向一致；
 * 2. 顶部高光：白色 7% → 透明，只铺上面 62% 高度，模拟胶囊的受光面；
 * 3. 0.6dp 描边：强调色 16%，给色条一条明确边界（深色主题下主要靠它）。
 *
 * 描边向里收半个线宽：直接画在边界上会被 `clip(CircleShape)` 裁掉外侧一半，
 * 看起来比设定值细，还会在圆角处出现锯齿。
 */
private fun Modifier.highlightColorBarSurface(accentColor: Color): Modifier = drawWithCache {
    val radius = size.height / 2f
    val corner = CornerRadius(radius, radius)
    val containerBrush = Brush.verticalGradient(
        colors = listOf(
            accentColor.copy(alpha = 0.10f),
            accentColor.copy(alpha = 0.045f),
        ),
        startY = 0f,
        endY = size.height,
    )
    val glossBrush = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.07f),
            Color.Transparent,
        ),
        startY = 0f,
        endY = (size.height * 0.62f).coerceAtLeast(1f),
    )
    val borderWidth = 0.6.dp.toPx()
    onDrawBehind {
        drawRoundRect(brush = containerBrush, cornerRadius = corner)
        drawRoundRect(brush = glossBrush, cornerRadius = corner)
        drawRoundRect(
            color = accentColor.copy(alpha = 0.16f),
            topLeft = Offset(borderWidth / 2f, borderWidth / 2f),
            size = Size(
                width = (size.width - borderWidth).coerceAtLeast(1f),
                height = (size.height - borderWidth).coerceAtLeast(1f),
            ),
            cornerRadius = CornerRadius((radius - borderWidth / 2f).coerceAtLeast(0f)),
            style = Stroke(width = borderWidth),
        )
    }
}

/**
 * 备注预览卡：点开一条**带备注**的划线时，整张菜单卡片就是这一屏。
 *
 * 对应 NG 的 `TextHighlightNotePreview`。与 [HighlightNoteSummary] 的分工是：
 * 摘要行是工具条形态下的「顺便看一眼」，最多三行、超出省略号；
 * 预览卡是「先看备注」这一独立形态，把备注完整摊开，长备注内部滚动。
 *
 * ## 右上角那颗按钮是唯一的出口
 * 预览形态下第一层动作菜单（复制 / 朗读 / 搜索）全都不渲染，
 * 所以这颗「划线设置」按钮必须始终可见、可点，否则用户会卡在一张只有文字的卡片上
 * 出不来。它的命中区取 48dp（§15.3 下限），比 NG 的 44dp 大一点，
 * 视觉尺寸仍由 [AppDimens.highlightNotePreviewActionBadgeSize] 的圆形底板决定。
 *
 * ## 为什么正文右侧留出 52dp
 * 给这颗按钮让位。备注文本是**可滚动**的，若不留这条固定沟槽，
 * 长备注滚到第一行时文字会从按钮底下穿过去，两层内容叠在一起读不清。
 * 该值与按钮命中区同源，见 [AppDimens.highlightNotePreviewTextPaddingEnd]。
 *
 * ## 尺寸（第 11 项：旧版太大）
 * 高度与宽度都改成「按内容自适应、只给上下界」，对齐 NG 的
 * `textHighlightNotePreviewHeightPx` / `textHighlightNotePreviewWidthPx`：
 * 短备注保留 176×56dp 下限；长备注上限随安全屏高变化，并在内部滚动。
 * 旧版宽度由调用处 `Modifier.width(cardContentWidthDp())` 写死成工具条宽度（约 320dp），
 * 于是一行备注也撑出一整条横卡，用户反馈「备注预览太大」。
 *
 * @param scrollState 滚动状态由**宿主**持有并传入：宿主还要靠它的 `maxValue`
 *   决定卡片能不能拖动（见 [TextActionMenu.TextActionMenuContent] 的拖动手势注释）。
 *   在这里自己 `rememberScrollState()` 的话宿主拿不到，只能无条件放行拖动，
 *   于是滚长备注时卡片会跟着手指一起飞。
 */
@Composable
internal fun HighlightNotePreview(
    modifier: Modifier = Modifier,
    note: String,
    accentColor: Color,
    contentColor: Color,
    scrollState: ScrollState,
    maxHeight: Dp,
    onSettings: () -> Unit,
) {
    val description = stringResource(R.string.highlight_settings)
    // 最小高挂在**外层 Box** 而不是里面那个 Text 上。
    //
    // 关键区别：verticalScroll 只按 maxHeight 裁剪内容，不理会约束里的 minHeight
    // （它把子节点按无限高测量、再用 coerceAtMost(max) 报自己的高度）。
    // 所以 min 若挂在 Text 上会被滚动修饰符吃掉，备注只有一行时卡片就只剩
    // 一行文字那么高，右上角 48dp 的按钮直接溢出圆角。
    // Box 则会把自身尺寸 constrain 到传入约束上，min 才真正落地。
    //
    // 宽度同理：min 在 Box 上，max 由调用处的 `widthIn(max = ...)` 给。
    // Text **不能** fillMaxWidth——那样宽度立刻等于上界，又回到「一整条横卡」。
    //
    // ## 垂直居中是必须的（用户反馈：文字不居中、与设置按钮对不齐）
    // 单行备注的实测高度 = 行高 21sp + 上下内边距 14dp×2 = 49dp，而卡片下限是 56dp，
    // 那 7dp 差值在默认 `TopStart` 下**全落在底部**，短备注就贴在上沿。
    // 齿轮按钮原先写死 `align(TopEnd) + padding(top = 6.dp)`，它的视觉中心在
    // 6 + 24 = 30dp，而文字首行中心在 14 + 10.5 = 24.5dp，两者差 5.5dp——这就是
    // 「与设置按钮对不齐」的来源。字号或行距一改，这个硬编码还会继续漂。
    //
    // 改成两侧都按**卡片垂直中心**对齐：`CenterStart` 让短备注在卡内居中，
    // 齿轮用 `CenterEnd`，于是二者中心恒等于卡片中心（56/2 = 28dp），
    // 与字号、行高、内边距全部解耦。长备注时 Text 撑满 maxHeight，
    // 居中不产生位移，行为与改动前一致。
    Box(
        modifier = modifier
            .widthIn(min = AppDimens.highlightNotePreviewMinWidth)
            .heightIn(min = minOf(AppDimens.highlightNotePreviewMinHeight, maxHeight), max = maxHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = note.trim(),
            modifier = Modifier
                // 这里只留**上界**：超过它由 verticalScroll 内部滚动。
                // 上界必须写在 verticalScroll 之前——滚动修饰符只认 max，
                // 写在它之后等于给已经裁好的视口再加一道约束，没意义。
                .heightIn(max = maxHeight)
                // 内边距放在 verticalScroll 之前：留出一圈固定边框，
                // 文字只在这圈框内滚动，不会贴着卡片边缘滑进滑出
                .padding(
                    start = AppDimens.highlightNotePreviewTextPaddingStart,
                    top = AppDimens.highlightNotePreviewTextPaddingVertical,
                    end = AppDimens.highlightNotePreviewTextPaddingEnd,
                    bottom = AppDimens.highlightNotePreviewTextPaddingVertical,
                )
                .verticalScroll(scrollState),
            color = contentColor.copy(alpha = 0.92f),
            // 与 NG 的预览排版一致；测宽端同步使用 15sp，避免卡片宽度估算漂移。
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 15.sp,
                lineHeight = 21.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
        Box(
            modifier = Modifier
                // 与文字同处卡片垂直中心（见上方注释）：`CenterEnd` 让齿轮的中心
                // 恒等于卡片中心，不再依赖写死的 top 偏移。
                .align(Alignment.CenterEnd)
                .padding(
                    end = AppDimens.highlightNotePreviewActionInset,
                )
                .size(AppDimens.highlightNotePreviewActionTouchSize)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = description,
                    onClick = onSettings,
                ),
            contentAlignment = Alignment.Center,
        ) {
            // 内层圆形底板：给按钮一个看得见的边界，
            // 否则 18dp 的齿轮浮在一段文字上，不像能点的东西
            Box(
                modifier = Modifier
                    .size(AppDimens.highlightNotePreviewActionBadgeSize)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = description,
                    modifier = Modifier.size(AppDimens.highlightNotePreviewActionIconSize),
                    tint = accentColor,
                )
            }
        }
    }
}

/**
 * 已有备注时的摘要行。
 *
 * 旧实现用「备注预览态」把整张卡片换成一段备注文本，代价是第一层菜单不见了。
 * 现在只在样式条下面补一行摘要：菜单该有的功能一个不少，备注内容也看得见，
 * 点这一行直接进编辑。
 */
@Composable
internal fun HighlightNoteSummary(
    modifier: Modifier = Modifier,
    note: String,
    accentColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .widthIn(min = PanelMinWidth, max = PanelMaxWidth)
            .clip(composeActionShape())
            .background(accentColor.copy(alpha = 0.07f))
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.note_content),
                onClick = onClick,
            )
            .padding(
                horizontal = AppDimens.highlightNoteSummaryHorizontalPadding,
                vertical = AppDimens.highlightNoteSummaryVerticalPadding,
            ),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = null,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(AppDimens.highlightNoteSummaryIconSize),
            tint = accentColor,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = note,
            modifier = Modifier.weight(1f),
            color = contentColor.copy(alpha = 0.86f),
            // 字号走 typography 档位（§7.4），不再裸写 12.sp
            style = MaterialTheme.typography.bodySmall,
            lineHeight = 17.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 备注输入框。
 *
 * ## 形态（第 3 项：原文案是「文本框难看」）
 * 旧实现是一个 `OutlinedTextField`：Material 默认的 56dp 高方框 + 四角细描边 +
 * 右上角塞一颗圆形确认键，且高度随 `heightIn(min = 76.dp)` 撑到 76dp，
 * 放在 8dp 内边距的菜单卡片里像一块贴上去的表单。现在按 NG 的形态重做：
 *
 * - 顶部一个 14×8dp 的三角指针，指向被划线的那行字——一行 `Canvas` 画出来，
 *   视觉上把「这个框属于上面那段文字」讲清楚，这是旧版完全没有的；
 * - 框体是 52dp 高的圆角卡片（[AppDimens.highlightNoteCardHeight]），
 *   用 [composePanelShape] 与菜单卡片同一套圆角，内边距 12dp；
 * - 内部是 [BasicTextField] + 自绘占位符，字号取 typography.bodyMedium（14sp）
 *   配 18sp 行高、最多两行——旧版 maxLines = 5 会把菜单顶到遮住正文；
 * - 确认键是 36dp 圆形填色钮 + 20dp 对勾，右下角对齐，替代 `trailingIcon`；
 * - 焦点色、光标色、占位符透明度统一走 `accentColor`，深浅色主题一致。
 *
 * ## 输入法为什么以前弹不出来
 * 宿主 popup 是非 focusable 窗口，展开输入框时宿主会把窗口切成 focusable 再放行输入法，
 * 但**输入框自己从没请求过焦点**：没有焦点就没有 InputConnection，输入法不会弹。
 * 本函数用 `requestFocus()` + `keyboardController.show()`，并在 60ms 后重试一次 show
 * （窗口参数在同一次点击里刚 update，个别输入法在生效前收到 show 会忽略）。
 * 另一条链路在窗口级：[TextActionMenu] 的 `inputMethodMode` / `softInputMode`
 * 改为构造时即 NEEDED + ADJUST_RESIZE，与 NG 一致。
 *
 * @param onDone 完成编辑：收起输入框与键盘，草稿由宿主提交
 */
@Composable
internal fun HighlightNoteEditor(
    modifier: Modifier = Modifier,
    value: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    accentColor: Color,
    contentColor: Color,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
        delay(60)
        // 窗口级 inputMethodMode 是 last-click 里刚 update 的，个别输入法会忽略
        // 参数生效前的那一次 show，所以下一拍再要一次
        keyboardController?.show()
    }

    // 收起输入框前先把焦点与键盘交回去：宿主要把窗口切回非 focusable，
    // 焦点还挂在输入框上时切窗口会让输入法卡在半收起状态。
    val finishEditing = {
        focusManager.clearFocus()
        keyboardController?.hide()
        onDone()
    }

    Column(
        modifier = modifier.widthIn(min = PanelMinWidth, max = PanelMaxWidth),
        horizontalAlignment = Alignment.Start,
    ) {
        // 顶部指针：指着被划线的那行字，而不是让输入框凭空悬在菜单里
        Canvas(
            modifier = Modifier
                .padding(start = AppDimens.highlightNotePointerInset)
                .size(
                    width = AppDimens.highlightNotePointerWidth,
                    height = AppDimens.highlightNotePointerHeight,
                ),
        ) {
            val path = Path().apply {
                moveTo(0f, size.height)
                lineTo(size.width, size.height)
                lineTo(size.width / 2f, 0f)
                close()
            }
            drawPath(path = path, color = accentColor.copy(alpha = 0.16f))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppDimens.highlightNoteCardHeight)
                .heightIn(max = AppDimens.highlightNoteEditorMaxHeight)
                .clip(composeActionShape())
                .background(accentColor.copy(alpha = 0.10f))
                .border(
                    width = AppDimens.highlightNoteCardBorderWidth,
                    color = accentColor.copy(alpha = 0.32f),
                    shape = composeActionShape(),
                )
                .padding(horizontal = AppDimens.highlightNoteCardPadding, vertical = 0.dp),
        ) {
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = stringResource(R.string.note_content),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor.copy(alpha = 0.40f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = contentColor,
                        lineHeight = 18.sp,
                    ),
                    cursorBrush = SolidColor(accentColor),
                    maxLines = 2,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { finishEditing() }),
                )
            }
            Spacer(Modifier.width(AppDimens.highlightChipSpacing))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(AppDimens.highlightNoteConfirmSize)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.18f))
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.ok),
                        onClick = finishEditing,
                    ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = stringResource(R.string.ok),
                    modifier = Modifier.size(AppDimens.highlightNoteConfirmIconSize),
                    tint = accentColor,
                )
            }
        }
    }
}

/**
 * 备注按钮：展开时或已有备注时用强调色，其余情况跟随菜单文字色。
 */
@Composable
private fun HighlightNoteButton(
    expanded: Boolean,
    hasNote: Boolean,
    accentColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val tint = if (expanded || hasNote) accentColor else contentColor.copy(alpha = 0.78f)
    val description = stringResource(R.string.note_content)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(AppDimens.highlightChipTouchSize)
            // 圆角走 composeActionShape()：与 XML 侧 UiCorner.actionRadius 同源
            .clip(composeActionShape())
            .background(if (expanded) accentColor.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(
                role = Role.Button,
                onClickLabel = description,
                onClick = onClick,
            ),
    ) {
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = description,
            // 对齐 NG 的 HighlightNoteButton：36dp 圆钮 + 20dp 图标
            modifier = Modifier.size(20.dp),
            tint = tint,
        )
    }
}

/**
 * 高亮样式按钮，图标用 [Canvas] 自绘。
 *
 * 自绘而不是找现成图标：三种样式的区别就在「底色 / 直线 / 波浪线」这一笔上，
 * 现成图标里没有能同时表达「当前高亮颜色」的，而这里必须让用户看到
 * 换样式之后颜色还是原来那个。
 */
@Composable
private fun HighlightStyleChip(
    style: Int,
    selected: Boolean,
    highlightColor: Color,
    accentColor: Color,
    contentColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(AppDimens.highlightChipTouchSize)
            .clip(composeActionShape())
            .background(if (selected) accentColor.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
    ) {
        Canvas(modifier = Modifier.size(AppDimens.highlightChipIconSize)) {
            val inkColor = if (selected) accentColor else contentColor.copy(alpha = 0.62f)
            val textStroke = 1.5.dp.toPx()
            val midY = size.height * 0.42f
            val left = size.width * 0.1f
            val right = size.width * 0.9f
            when (style) {
                Bookmark.STYLE_BACKGROUND -> {
                    // 一整块底色盖住「文字」，底色用当前高亮色，选中与否只改透明度
                    drawRoundRect(
                        color = highlightColor.copy(alpha = if (selected) 0.62f else 0.42f),
                        topLeft = Offset(0f, size.height * 0.12f),
                        size = size.copy(height = size.height * 0.76f),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )
                    drawLine(
                        color = inkColor,
                        start = Offset(left, midY),
                        end = Offset(right, midY),
                        strokeWidth = textStroke,
                        cap = StrokeCap.Round,
                    )
                }

                Bookmark.STYLE_UNDERLINE -> {
                    drawLine(
                        color = inkColor.copy(alpha = 0.7f),
                        start = Offset(left, midY),
                        end = Offset(right, midY),
                        strokeWidth = textStroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = if (selected) accentColor else highlightColor,
                        start = Offset(left, size.height * 0.82f),
                        end = Offset(right, size.height * 0.82f),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                else -> {
                    drawLine(
                        color = inkColor.copy(alpha = 0.7f),
                        start = Offset(left, midY),
                        end = Offset(right, midY),
                        strokeWidth = textStroke,
                        cap = StrokeCap.Round,
                    )
                    // 波浪线：四段二次贝塞尔交替上下，振幅固定 1.4dp
                    val waveY = size.height * 0.8f
                    val amplitude = 1.4.dp.toPx()
                    val segment = (right - left) / 4f
                    val path = Path().apply {
                        moveTo(left, waveY)
                        repeat(4) { index ->
                            val startX = left + segment * index
                            val controlY = waveY + if (index % 2 == 0) -amplitude else amplitude
                            quadraticBezierTo(
                                startX + segment / 2f,
                                controlY,
                                startX + segment,
                                waveY,
                            )
                        }
                    }
                    drawPath(
                        path = path,
                        color = if (selected) accentColor else highlightColor,
                        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
        }
    }
}

/**
 * 颜色圆点。选中时外圈套一道强调色描边——只靠「变大一点」在 18dp 上看不出来。
 */
@Composable
private fun HighlightColorDot(
    modifier: Modifier = Modifier,
    color: Color,
    selected: Boolean,
    accentColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        // modifier 由调用处传 weight 进来：色点命中区 = 颜色条上均分出来的一整格，
        // 而不是固定 26dp。固定尺寸在面板最小宽度下会互相压住（见调用处注释）。
        // 高度交给 fillMaxHeight 撑满 36dp 颜色条，整格可点，比 26dp 的圆更好按。
        modifier = modifier
            .clip(CircleShape)
            .clickable(
                role = Role.RadioButton,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
    ) {
        // 彩色圆本体：选中 24dp / 未选中 21dp（NG），对勾画在圆内
        Box(
            modifier = Modifier
                .size(
                    if (selected) AppDimens.highlightColorDotSizeSelected
                    else AppDimens.highlightColorDotSize
                )
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(AppDimens.highlightColorDotCheckSize),
                    // NG 用固定的深灰对勾（0xFF263238），不用强调色：
                    // 色点本身就是彩色圆，强调色对勾在浅色系色点上对比不足
                    tint = Color(0xFF263238),
                )
            }
        }
    }
}