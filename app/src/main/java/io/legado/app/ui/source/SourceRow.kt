package io.legado.app.ui.source

import android.view.MenuItem
import androidx.annotation.MenuRes
import androidx.appcompat.widget.PopupMenu
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.AppPattern
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.lib.theme.getPrimaryTextColor
import io.legado.app.lib.theme.transparentNavBar
import io.legado.app.ui.theme.pageCardElevatedContainerColor
import io.legado.app.ui.theme.pageInputContainerColor
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.splitNotBlank

internal val SourceActionSize = 48.dp

internal class SourceAction(
    val text: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val checked: Boolean = false,
    val onClick: () -> Unit,
)

/** 分组紧跟源名，复选框与操作区按整行居中。 */
@Composable
internal fun SourceRow(
    name: String,
    group: String?,
    enabled: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onEnable: (Boolean) -> Unit,
    explore: Boolean? = null,
    menu: () -> List<SourceAction>,
) {
    val groupText = remember(group) {
        group?.splitNotBlank(AppPattern.splitGroupRegex)?.joinToString(", ").orEmpty()
    }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = if (groupText.isEmpty()) 52.dp else 60.dp)
                // 选择与抬起反馈由外层整行绘制，避免文字区单独亮出一块矩形。
                .toggleable(
                    value = selected,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Checkbox,
                    onValueChange = { onSelect() },
                )
                .padding(end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceCheck(selected, colors.onSurface)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 20.sp,
                    color = colors.onSurface.copy(alpha = if (enabled) 1f else 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (groupText.isNotEmpty()) {
                    Text(
                        text = groupText,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        SourceSwitch(name, enabled, onEnable)
        SourceMenu(sourceName = name, explore = explore, actions = menu)
    }
}

/** 仅绘制勾选标记，点击和读屏状态由外层的整块文字区提供。 */
@Composable
private fun SourceCheck(selected: Boolean, tint: Color) {
    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(2.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            Spacer(Modifier.size(18.dp).border(1.5.dp, tint.copy(alpha = 0.44f), CircleShape))
        }
    }
}

/** 只有轨道和滑块收小；命中区、读屏开关语义留在外层。 */
@Composable
private fun SourceSwitch(name: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.enable)
    val thumbOffset by animateDpAsState(if (checked) 7.dp else (-7).dp, label = "sourceSwitch")
    Box(
        modifier = Modifier
            .size(SourceActionSize)
            .semantics { contentDescription = "$label $name" }
            .toggleable(checked, role = Role.Switch, onValueChange = onChange),
        contentAlignment = Alignment.Center,
    ) {
        val track = if (checked) colors.primary else colors.onSurface.copy(alpha = 0.14f)
        val thumb = if (checked) colors.onPrimary else colors.onSurface.copy(alpha = 0.54f)
        Box(
            modifier = Modifier.offset(x = 6.dp).size(32.dp, 18.dp).background(track, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Spacer(
                Modifier.offset(x = thumbOffset)
                    .size(if (checked) 14.dp else 12.dp)
                    .background(thumb, CircleShape),
            )
        }
    }
}

/** 行内与批量操作都按原顺序逐项展示；长菜单在弹层内滚动。 */
@Composable
private fun SourceMenu(
    sourceName: String? = null,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    explore: Boolean? = null,
    actions: () -> List<SourceAction>,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember(enabled) { mutableStateOf(false) }
    val more = stringResource(R.string.more_menu)
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.size(SourceActionSize)) {
            Icon(
                painterResource(if (sourceName == null) R.drawable.ic_more_horiz else R.drawable.ic_more_vert),
                contentDescription = if (sourceName == null) more else "$more $sourceName",
                modifier = Modifier.offset(x = (-4).dp).size(38.dp)
                    .background(if (expanded) colors.primaryContainer else Color.Transparent, RoundedCornerShape(12.dp))
                    .padding(8.dp),
                tint = when {
                    !enabled -> tint.copy(alpha = 0.38f)
                    expanded -> colors.onPrimaryContainer
                    else -> tint.copy(alpha = 0.78f)
                },
            )
        }
        if (explore != null) {
            val state = stringResource(if (explore) R.string.tag_explore_enabled else R.string.tag_explore_disabled)
            Spacer(
                Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 14.dp).size(6.dp)
                    .background(if (explore) Color.Green else Color.Red, CircleShape)
                    .semantics { contentDescription = state },
            )
        }
        SourceDropdown(expanded && enabled, { expanded = false }, actions)
    }
}

/** 顶栏、行内和底栏共用一个限高、可滚动的单列菜单。 */
@Composable
internal fun SourceDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    actions: () -> List<SourceAction>,
) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 112.dp, max = 216.dp)
            .heightIn(max = 416.dp)
            .eInkGrayscale(),
        shape = RoundedCornerShape(16.dp),
        containerColor = pageInputContainerColor(),
        tonalElevation = 0.dp,
        shadowElevation = 4.dp,
    ) {
        actions().forEach { action ->
            if (action.destructive) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = Dp.Hairline)
            }
            val icon = action.icon
            DropdownMenuItem(
                modifier = Modifier.heightIn(min = SourceActionSize).semantics {
                    if (action.checked) selected = true
                },
                contentPadding = PaddingValues(horizontal = 16.dp),
                leadingIcon = if (icon == null) null else {
                    {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (action.destructive) colors.error else colors.onSurfaceVariant,
                        )
                    }
                },
                trailingIcon = if (action.checked) {
                    { Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = colors.primary) }
                } else null,
                text = {
                    Text(
                        text = action.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (action.destructive) colors.error else colors.onSurface,
                    )
                },
                onClick = {
                    onDismiss()
                    action.onClick()
                },
            )
        }
    }
}

/** 只解析现有资源的标题、顺序和 ID，不显示原生弹窗。 */
@Composable
internal fun rememberSourceMenuItems(@MenuRes menuRes: Int): List<MenuItem> {
    val context = LocalContext.current
    val anchor = LocalView.current
    return remember(context, anchor, menuRes) {
        val menu = PopupMenu(context, anchor).apply { inflate(menuRes) }.menu
        List(menu.size()) { menu.getItem(it) }
    }
}

/** 直接读取列表的数量与已选数，首次载入、搜索、删除均不依赖额外刷新回调。 */
@Composable
internal fun SourceSelectionBar(
    state: SourceListState<*>,
    @MenuRes menuRes: Int,
    onAction: (MenuItem) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val entries = rememberSourceMenuItems(menuRes)
    val selected = state.selectedCount
    val active = selected > 0
    val all = active && selected == state.itemCount
    // 透明顶栏主题下仍要有独立底板；导航栏留白放在底板内，避免悬空。
    val background = if (context.transparentNavBar) pageCardElevatedContainerColor() else Color(context.bottomBackground)
    val foreground = if (context.transparentNavBar) MaterialTheme.colorScheme.onSurface else {
        Color(context.getPrimaryTextColor(ColorUtils.isColorLight(context.bottomBackground)))
    }
    val actionColor = foreground.copy(alpha = if (active) 1f else 0.38f)
    val barShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().dropShadow(
            shape = barShape,
            shadow = Shadow(
                radius = 3.dp,
                color = Color.Black.copy(alpha = 0.06f),
                offset = DpOffset(0.dp, (-1).dp),
            ),
        ),
        shape = barShape,
        color = background,
    ) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).toggleable(all, role = Role.Checkbox) {
                    state.selectAll(it)
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceCheck(all, foreground)
                Text(
                    text = stringResource(
                        if (all) R.string.select_cancel_count else R.string.select_all_count,
                        selected, state.itemCount,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = foreground,
                )
            }
            for (label in listOf(R.string.revert_selection, R.string.delete)) {
                Box(
                    Modifier.heightIn(min = 48.dp).clickable(enabled = active, role = Role.Button) {
                        if (label == R.string.delete) onDelete() else state.revertSelection()
                    }.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(label), color = actionColor, style = MaterialTheme.typography.bodyMedium)
                }
            }
            SourceMenu(enabled = active, tint = foreground) {
                entries.map { item -> SourceAction(item.title.toString()) { onAction(item) } }
            }
        }
    }
}
