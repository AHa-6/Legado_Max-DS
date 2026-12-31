@file:Suppress("RestrictedApi")

package io.legado.app.ui.book.info

import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.SupportMenuInflater
import androidx.appcompat.view.menu.MenuBuilder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.tooling.preview.Preview
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme

/**
 * MD3 Material 默认 Tonal 的独立圆形按钮；统一 36dp 表面和 20dp 图标，命中区保留 48dp。
 * 菜单复用现有 XML 和 MenuItem 动作，动态可见性/勾选状态在每次展开前由宿主刷新。
 */
@Composable
internal fun BookInfoTopBar(
    modifier: Modifier = Modifier,
    inBookshelf: Boolean,
    hasCustomButton: Boolean = false,
    preview: Boolean = false,
    menuRequested: Boolean = false,
    onMenuShown: () -> Unit = {},
    onCustomButtonClick: () -> Unit = {},
    onBackClick: () -> Unit,
    onPrepareMenu: (Menu) -> Unit,
    onMenuItemClick: (MenuItem) -> Unit,
) {
    val context = LocalContext.current
    val menu = remember(context) {
        MenuBuilder(context).also { SupportMenuInflater(context).inflate(R.menu.book_info, it) }
    }
    var expanded by remember { mutableStateOf(false) }
    var currentMenu by remember(menu) { mutableStateOf<Menu>(menu) }
    androidx.compose.runtime.LaunchedEffect(menuRequested) {
        if (menuRequested && !preview) {
            onPrepareMenu(menu)
            currentMenu = menu
            expanded = true
            onMenuShown()
        }
    }
    val dismissMenu = { expanded = false; currentMenu = menu }
    Row(
        modifier = modifier.fillMaxWidth().height(AppDimens.bookInfoTopBarHeight)
            .padding(horizontal = AppDimens.bookInfoTopBarTouchEdge),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookInfoTopBarButton(rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
            stringResource(R.string.back), onBackClick)
        Spacer(Modifier.weight(1f))
        if (preview) {
            Text(stringResource(R.string.detail_template_preview))
            return@Row
        }
        Row(horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoTopBarTouchGap),
            verticalAlignment = Alignment.CenterVertically) {
            if (hasCustomButton) {
                BookInfoTopBarButton(painterResource(R.drawable.ic_custom), stringResource(R.string.custom_button),
                    onCustomButtonClick)
            }
            if (inBookshelf) {
                BookInfoTopBarButton(rememberVectorPainter(Icons.Default.Edit), stringResource(R.string.edit),
                    { menu.findItem(R.id.menu_edit)?.let(onMenuItemClick) })
            }
            Box {
                BookInfoTopBarButton(rememberVectorPainter(Icons.Default.MoreVert), stringResource(R.string.more), {
                    onPrepareMenu(menu)
                    currentMenu = menu
                    expanded = true
                })
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = dismissMenu,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    if (currentMenu !== menu) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.back)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) },
                            onClick = { currentMenu = menu },
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                        )
                    }
                    for (index in 0 until currentMenu.size()) {
                        val item = currentMenu.getItem(index)
                        val isTopBarAction = item.itemId == R.id.menu_edit ||
                            item.itemId == R.id.menu_custom_btn
                        if (item.isVisible && !isTopBarAction) {
                            key(item.itemId) {
                                DropdownMenuItem(
                                    text = { Text(item.title?.toString().orEmpty()) },
                                    enabled = item.isEnabled,
                                    trailingIcon = {
                                        when {
                                            item.hasSubMenu() -> Icon(
                                                Icons.AutoMirrored.Filled.ArrowForward, null,
                                                modifier = Modifier.size(AppDimens.bookInfoTopBarIconSize),
                                            )
                                            item.isCheckable -> Checkbox(
                                                checked = item.isChecked,
                                                onCheckedChange = null,
                                                enabled = item.isEnabled,
                                            )
                                        }
                                    },
                                    onClick = {
                                        val submenu = item.subMenu
                                        if (submenu != null) currentMenu = submenu else {
                                            dismissMenu()
                                            onMenuItemClick(item)
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)
                                        .semantics {
                                            if (item.isCheckable) toggleableState =
                                                if (item.isChecked) ToggleableState.On else ToggleableState.Off
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 可见边缘独立于命中区：所有图标都放进同一个正方形表面，避免随 Toolbar 单元变成椭圆。 */
@Composable
private fun BookInfoTopBarButton(icon: Painter, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(AppDimens.bookInfoTouchTarget)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = AppDimens.bookInfoTopBarButtonSize / 2),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {},
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(AppDimens.bookInfoTopBarButtonSize),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, description, Modifier.size(AppDimens.bookInfoTopBarIconSize))
            }
        }
    }
}

@Preview(name = "详情页顶部：已在书架")
@Composable
private fun BookInfoTopBarPreview() {
    LegadoTheme {
        BookInfoTopBar(inBookshelf = true, onBackClick = {}, onPrepareMenu = {}, onMenuItemClick = {})
    }
}
