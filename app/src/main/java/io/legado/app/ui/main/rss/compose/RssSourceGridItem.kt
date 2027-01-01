package io.legado.app.ui.main.rss.compose

import io.legado.app.ui.widget.components.PopupSemanticsCleanup
import io.legado.app.lib.theme.eInkGrayscale

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppImage

/** 长按菜单宽度：对齐 NG `RssSourceMenu` 的 168dp（Material 默认约 112~280dp 自适应，偏宽偏窄都不稳） */
private val RSS_MENU_WIDTH = 168.dp

/**
 * 订阅页的订阅源单元：图标 + 名称，点击打开订阅源，长按弹操作菜单。
 *
 * 长按菜单对齐 NG `RssSourceMenu` 的两点形态：① 定宽 168dp，不再随文字长短自适应；
 * ② 每项带前置图标，「禁用」与「删除」之间插分割线把破坏性操作分出去。
 * Material 的 `DropdownMenuItem` 本身支持 leadingIcon，无需另造组件。
 */
@Composable
internal fun RssSourceGridItem(
    modifier: Modifier = Modifier,
    sourceItem: RssSourceItem,
    actions: RssSourceActions,
) {
    var menuExpanded by remember(sourceItem.sourceUrl) { mutableStateOf(false) }
    Box(modifier = modifier) {
        RssGridCell(
            name = sourceItem.sourceName,
            onClick = { actions.onOpen(sourceItem) },
            onLongClick = { menuExpanded = true },
            icon = {
                AppImage(
                    modifier = Modifier.size(AppDimens.rssGridIconSize),
                    model = sourceItem.sourceIcon,
                    contentDescription = null,
                    placeholderRes = R.drawable.image_rss,
                    errorRes = R.drawable.image_rss,
                    sourceOrigin = sourceItem.sourceUrl,
                    cornerRadius = AppDimens.rssGridIconCornerRadius,
                )
            },
        )
        PopupSemanticsCleanup { cleanupPopup ->
            DropdownMenu(
                modifier = Modifier
                    .width(RSS_MENU_WIDTH)
                    .eInkGrayscale(),
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                cleanupPopup()
                RssSourceMenuAction.entries.forEach { action ->
                    if (action == RssSourceMenuAction.Login && !sourceItem.hasLoginUrl) {
                        return@forEach
                    }
                    // 「禁用」前插分割线（同 NG 的 `dividerBefore`）：把「禁用 / 删除」这两个
                    // 破坏性操作与上面的编辑 / 置顶 / 登录隔开，长按菜单里不易误点
                    if (action == RssSourceMenuAction.Disable) {
                        HorizontalDivider()
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(action.titleRes()),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(action.iconRes()),
                                contentDescription = null,
                                modifier = Modifier.size(AppDimens.rssGridMenuIconSize),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            actions.onMenuAction(sourceItem, action)
                        },
                    )
                }
            }
        }
    }
}

/** 菜单文案复用 View 版菜单（[R.menu.rss_main_item]）的同一批字符串资源 */
private fun RssSourceMenuAction.titleRes(): Int = when (this) {
    RssSourceMenuAction.Edit -> R.string.edit
    RssSourceMenuAction.ToTop -> R.string.to_top
    RssSourceMenuAction.Login -> R.string.login
    RssSourceMenuAction.Disable -> R.string.disable_source
    RssSourceMenuAction.Delete -> R.string.delete
}

/** 菜单图标对齐 NG `RssSourceMenu` 的同一批 drawable */
private fun RssSourceMenuAction.iconRes(): Int = when (this) {
    RssSourceMenuAction.Edit -> R.drawable.ic_edit
    RssSourceMenuAction.ToTop -> R.drawable.ic_arrow_drop_up
    RssSourceMenuAction.Login -> R.drawable.ic_lock_outline
    RssSourceMenuAction.Disable -> R.drawable.ic_baseline_close
    RssSourceMenuAction.Delete -> R.drawable.ic_outline_delete
}
