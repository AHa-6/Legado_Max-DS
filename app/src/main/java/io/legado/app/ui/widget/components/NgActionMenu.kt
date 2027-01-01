package io.legado.app.ui.widget.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens

/**
 * NG 形态的下拉动作菜单容器。
 *
 * 几何逐项对齐 NG `NgExpandableActionMenu` 的 DROPDOWN 变体（数值来由见
 * [AppDimens] 的 `ngMenu*` 段），把「容器 + 行 + 分隔线」三件套收敛到一处：
 * 容器宽度夹在 96dp~240dp、圆角 18dp、投影 8dp、行高下限 44dp、正文 14sp、
 * 前置图标 20dp。调用点只负责给行列表，不再各自写 Material3 默认几何。
 *
 * 抽公共的起因是订阅页顶栏（`RssTopBar`）与阅读订阅源页顶栏（`ReadRssTopBar`）
 * 都要用同一套菜单，两份私有实现很容易一侧改了另一侧忘改。
 *
 * @param modifier Modifier（structure.md §3.1：永远是第一个参数）
 * @param expanded 是否展开
 * @param onDismissRequest 点击外部 / 返回键收起
 * @param content 菜单行，通常由若干 [NgMenuRow] 与 [NgMenuDivider] 组成
 */
@Composable
fun NgActionMenu(
    modifier: Modifier = Modifier,
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    PopupSemanticsCleanup { cleanupPopup ->
        DropdownMenu(
            modifier = modifier
                // 宽度按 NG：内容测量后夹在 96dp ~ 240dp 之间
                .widthIn(
                    min = AppDimens.ngMenuMinWidth,
                    max = AppDimens.ngMenuMaxWidth,
                )
                .eInkGrayscale(),
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            shape = RoundedCornerShape(AppDimens.ngMenuCornerRadius),
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shadowElevation = AppDimens.ngMenuShadowElevation,
            content = {
                cleanupPopup()
                content()
            },
        )
    }
}

/**
 * 菜单行，几何逐项对齐 NG `NgExpandableActionMenuRow`：
 *
 * ```
 * Row(heightIn(min = 44dp), padding(horizontal = 12dp))
 *   ├─ Icon 20dp（画在与图标同尺寸的 Box 里，保证不同 intrinsic 的图标视觉等大）
 *   ├─ Spacer 10dp
 *   ├─ Text(bodyMedium 14sp, maxLines = 1, ellipsis, weight(1f))
 *   ├─ [勾选] Spacer 10dp + Icon 20dp
 *   └─ [箭头] Spacer 10dp + Box(20dp) 内 Icon 18dp
 * ```
 *
 * 箭头用 18dp 而不是图标档的 20dp，是照 NG 抄的：箭头是方向指示，比内容图标轻一档更不抢眼。
 *
 * @param checked 是否显示勾选（只用于「全部 / 各分组」这类有当前值的行）
 * @param expandable 是否显示展开箭头
 * @param expanded 箭头方向：true 朝下（已展开），false 朝右（可展开）
 */
@Composable
fun NgMenuRow(
    modifier: Modifier = Modifier,
    text: String,
    iconRes: Int,
    onClick: () -> Unit,
    checked: Boolean = false,
    expandable: Boolean = false,
    expanded: Boolean = false,
) {
    val contentColor = MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.ngMenuRowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = AppDimens.ngMenuRowHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(AppDimens.ngMenuIconSize),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(AppDimens.ngMenuIconSize),
            )
        }
        Spacer(Modifier.width(AppDimens.ngMenuIconSpacing))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (checked) {
            Spacer(Modifier.width(AppDimens.ngMenuIconSpacing))
            Icon(
                painter = painterResource(R.drawable.ic_check_source),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(AppDimens.ngMenuIconSize),
            )
        }
        if (expandable) {
            Spacer(Modifier.width(AppDimens.ngMenuIconSpacing))
            Box(
                modifier = Modifier.size(AppDimens.ngMenuIconSize),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(
                        if (expanded) R.drawable.ic_arrow_down else R.drawable.ic_arrow_right,
                    ),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(AppDimens.ngMenuChevronSize),
                )
            }
        }
    }
}

/**
 * 菜单分隔线：NG 用 `padding(horizontal = 12dp, vertical = 3dp)` + 0.35 alpha 的
 * `outlineVariant`，让分隔线缩在文字块内、不切到菜单边。
 */
@Composable
fun NgMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(
            horizontal = AppDimens.ngMenuDividerHorizontal,
            vertical = AppDimens.ngMenuDividerVertical,
        ),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}
