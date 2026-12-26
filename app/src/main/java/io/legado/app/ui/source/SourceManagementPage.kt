package io.legado.app.ui.source

import androidx.annotation.DrawableRes
import androidx.annotation.MenuRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.ui.theme.pageTopBarColors

/** 书源和订阅源管理共用的页面外壳。窗口壁纸贯穿顶栏和列表留白，顶栏仍读取用户的主题配置。 */
@Composable
internal fun SourceManagementPage(
    @MenuRes menuRes: Int,
    @StringRes hint: Int,
    query: String,
    groups: List<String>,
    isChecked: (Int) -> Boolean,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onAction: (Int) -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = pageTopBarColors()
    val items = rememberSourceMenuItems(menuRes)
    val sort = items.first { it.itemId == R.id.action_sort }
    val group = items.first { it.itemId == R.id.menu_group }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.pageTopBarBackground(colors).statusBarsPadding()
                .heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(SourceActionSize)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = colors.contentColor)
            }
            SourceSearchField(Modifier.weight(1f), query, stringResource(hint), colors.contentColor, onQueryChange)
            SourceTopMenu(R.drawable.ic_sort, sort.title.toString(), colors.contentColor) {
                val options = requireNotNull(sort.subMenu)
                List(options.size()) { index ->
                    val item = options.getItem(index)
                    SourceAction(item.title.toString(), checked = isChecked(item.itemId)) { onAction(item.itemId) }
                }
            }
            SourceTopMenu(R.drawable.ic_groups, group.title.toString(), colors.contentColor) {
                val filters = requireNotNull(group.subMenu)
                buildList {
                    for (index in 0 until filters.size()) {
                        val item = filters.getItem(index)
                        val title = item.title.toString()
                        // 固定筛选项的标题与查询分支取自同一组本地化字符串。
                        if (item.itemId == R.id.menu_group_manage) {
                            add(SourceAction(title) { onAction(item.itemId) })
                        } else {
                            add(SourceAction(title, checked = query == title) { onQueryChange(title) })
                        }
                    }
                    groups.forEach { name ->
                        val key = "group:$name"
                        add(SourceAction(name, checked = query == key) { onQueryChange(key) })
                    }
                }
            }
            SourceTopMenu(R.drawable.ic_more_vert, stringResource(R.string.more_menu), colors.contentColor) {
                items.filterNot { it.hasSubMenu() }.map { item ->
                    val icon = when (item.itemId) {
                        R.id.menu_add, R.id.menu_add_book_source -> Icons.Outlined.Add
                        R.id.menu_add_js_source -> Icons.Outlined.Code
                        R.id.menu_import_local, R.id.menu_import_onLine,
                        R.id.menu_import_qr, R.id.menu_import_default -> Icons.Outlined.FileDownload
                        R.id.menu_content_query -> Icons.Outlined.Search
                        R.id.menu_help -> Icons.Outlined.HelpOutline
                        else -> null
                    }
                    SourceAction(item.title.toString(), icon, checked = isChecked(item.itemId)) {
                        onAction(item.itemId)
                    }
                }
            }
        }
        content()
    }
}

@Composable
private fun SourceSearchField(
    modifier: Modifier,
    query: String,
    hint: String,
    tint: Color,
    onQueryChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    Box(modifier.padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
        // 收窄的是胶囊底色，而非输入和清除的触摸区域。
        Spacer(Modifier.matchParentSize().padding(vertical = 8.dp).background(tint.copy(alpha = 0.08f), CircleShape))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = tint),
            cursorBrush = SolidColor(tint),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = SourceActionSize).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            val hintColor = tint.copy(alpha = 0.72f)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(R.drawable.ic_search_hint), null, Modifier.size(16.dp), tint = hintColor)
                                Text(
                                    hint, Modifier.padding(start = 4.dp, end = 8.dp), color = hintColor,
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        input()
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(SourceActionSize)) {
                            Icon(Icons.Filled.Clear, stringResource(R.string.clear), Modifier.size(18.dp), tint = tint)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun SourceTopMenu(
    @DrawableRes icon: Int,
    title: String,
    tint: Color,
    actions: () -> List<SourceAction>,
) {
    val focus = LocalFocusManager.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = {
                focus.clearFocus()
                expanded = true
            },
            modifier = Modifier.size(SourceActionSize),
        ) {
            Icon(painterResource(icon), title, Modifier.size(24.dp), tint = tint)
        }
        SourceDropdown(expanded, { expanded = false }, actions)
    }
}
