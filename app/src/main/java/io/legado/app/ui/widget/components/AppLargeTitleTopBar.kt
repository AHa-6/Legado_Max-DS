package io.legado.app.ui.widget.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.pageTopBarColors

/**
 * MD3 式大标题顶栏（目录页 / 详情页共用）。
 *
 * 与 [AppPageCompactTopBar] 的差别是**版式**而非配色：
 * - 标题走 `headlineSmall` 大字号、**左对齐**，放在左侧返回键下方一行，
 *   而不是塞进 52dp 卡片里居中（MD3 的目录页就是这种两行结构：右上角浮动圆形按钮行 + 大标题行）；
 * - 标题下方可挂一行副标题（目录页用来显示 `当前章序号 / 总章数`）；
 * - 整段背景透明，颜色仍取 [pageTopBarColors]，壁纸、夜间、墨水屏照常生效。
 *
 * 为什么不用 Material3 的 `LargeTopAppBar`：它的折叠（collapsed/expanded）动画会与目录页
 * 的 Pager 横滑、列表滚动条互相抢滚动事件；MD3 目录页这里是静态两行，不做折叠。
 *
 * 布局结构（自上而下）：
 * ```
 * [状态栏 inset]
 * [返回] ............ [actions...]   ← 48dp 命中区行
 * 大标题                              ← headlineSmall，左对齐，单行省略
 * 副标题                              ← bodyMedium，可选
 * [tabs]                             ← 可选，调用方传入页签行
 * ```
 *
 * @param modifier Modifier（§3.1：永远是第一个参数）
 * @param title 大标题（必须已资源化）
 * @param onBackClick 返回键点击
 * @param subtitle 副标题（可选，单行省略）
 * @param backIcon 返回图标（默认 ArrowBack）
 * @param actions 右侧操作区（返回键同一行、靠右）
 * @param tabs 标题下方整行区域（可选，目录页放页签行）
 */
@Composable
fun AppLargeTitleTopBar(
    modifier: Modifier = Modifier,
    title: String,
    onBackClick: () -> Unit,
    subtitle: String? = null,
    backIcon: ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    actions: @Composable RowScope.() -> Unit = {},
    tabs: @Composable (() -> Unit)? = null,
) {
    val colors = pageTopBarColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding(),
    ) {
        // LocalContentColor 与 Material3 TopAppBar 同语义：调用点的 IconButton / 图标
        // 不必各自取色，避免顶栏内出现第二种前景色
        CompositionLocalProvider(LocalContentColor provides colors.contentColor) {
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
                Spacer(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                    content = actions,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.contentColor,
                    // 中文长章节名不能折成两行：折行会把页签行往下推，
                    // 首屏可见章节数肉眼可见地变少。超长统一省略号，全文另有「显示完整章节名」开关。
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.contentColor.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        tabs?.invoke()
    }
}

/**
 * MD3 页签行（与 MD3 仓库 `ui/widget/components/tabRow/AppTabRow.kt` 的 Material 分支同源）。
 *
 * MD3 自己也是对 Material3 原生组件做薄封装，并没有手写指示器：
 * - 非滚动：`PrimaryTabRow`
 * - 滚动：`PrimaryScrollableTabRow`（`edgePadding = 0.dp`、`minTabWidth = 0.dp`）
 * 两者都传 `divider = {}` 去掉底部分隔线、`containerColor = Color.Transparent` 让页面背景透上来；
 * 每个 Tab 用 `Tab(selected, onClick, text = AppText(labelLargeEmphasized))`，
 * 选中色 primary、未选中 onSurfaceVariant。
 *
 * 本仓没有 MD3 的多引擎抽象（Miuix/COUI），只保留 Material 分支，
 * 但几何与配色逐项照抄，避免出现「看着像 MD3 实际上是另一套」的夹生实现。
 *
 * @param tabs 页签文案（必须已资源化）
 * @param selectedIndex 当前选中下标
 * @param onSelect 点击回调
 * @param modifier Modifier
 * @param scrollable 为 true 走 `PrimaryScrollableTabRow`（页签按内容宽度、可横向滚动）；
 *   false 走 `PrimaryTabRow`（平分整行）
 */
@Composable
fun AppUnderlineTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = false,
) {
    if (tabs.isEmpty()) return
    if (scrollable) {
        val scrollState = rememberScrollState()
        PrimaryScrollableTabRow(
            selectedTabIndex = selectedIndex,
            scrollState = scrollState,
            edgePadding = 0.dp,
            divider = {},
            containerColor = Color.Transparent,
            minTabWidth = 0.dp,
            modifier = modifier,
        ) {
            tabs.forEachIndexed { index, label ->
                Md3Tab(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
                    title = label,
                )
            }
        }
    } else {
        PrimaryTabRow(
            selectedTabIndex = selectedIndex,
            divider = {},
            containerColor = Color.Transparent,
            modifier = modifier,
        ) {
            tabs.forEachIndexed { index, label ->
                Md3Tab(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
                    title = label,
                )
            }
        }
    }
}

/** 与 MD3 `AppTab` 同构：字号 labelLarge、选中 primary、水平 8dp 内边距 */
@Composable
private fun Md3Tab(
    selected: Boolean,
    onClick: () -> Unit,
    title: String,
) {
    Tab(
        selected = selected,
        onClick = onClick,
        text = {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.padding(horizontal = 8.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
    )
}

// ── 预览（§10.1 强制）────────────────────────────────────────
@Preview(showBackground = true)
@Composable
private fun AppLargeTitleTopBarPreview() {
    MaterialTheme {
        AppLargeTitleTopBar(
            title = "第一章 我看这人人行",
            subtitle = "1 / 489",
            onBackClick = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AppUnderlineTabRowPreview() {
    MaterialTheme {
        AppUnderlineTabRow(
            tabs = listOf("目录", "书签"),
            selectedIndex = 0,
            onSelect = {},
        )
    }
}
