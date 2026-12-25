package io.legado.app.ui.rss.source.manage

import android.view.MenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.legado.app.R
import io.legado.app.data.entities.RssSource
import io.legado.app.ui.source.SourceAction
import io.legado.app.ui.source.SourceListState
import io.legado.app.ui.source.SourceManagementScreen
import io.legado.app.ui.source.SourceRow

/** 订阅源和书源使用相同的名称、分组、开关与编辑入口。 */
@Composable
internal fun RssSourceListScreen(
    state: SourceListState<RssSource>,
    hostOf: (String) -> String,
    onToggleEnabled: (RssSource, Boolean) -> Unit,
    onEdit: (RssSource) -> Unit,
    onToTop: (RssSource) -> Unit,
    onToBottom: (RssSource) -> Unit,
    onDelete: (RssSource) -> Unit,
    onAction: (MenuItem) -> Unit,
    onDeleteSelection: () -> Unit,
) {
    val context = LocalContext.current
    SourceManagementScreen(
        state = state,
        hostOf = hostOf,
        selectionMenu = R.menu.rss_source_sel,
        onAction = onAction,
        onDeleteSelection = onDeleteSelection,
        slideSelection = false,
    ) { source, selected, onSelect ->
        SourceRow(
            name = source.sourceName,
            group = source.sourceGroup,
            enabled = source.enabled,
            selected = selected,
            onSelect = onSelect,
            onEnable = { checked -> onToggleEnabled(source, checked) },
        ) {
            buildList {
                add(SourceAction(context.getString(R.string.edit), Icons.Outlined.Edit) { onEdit(source) })
                if (state.canReorder) {
                    add(SourceAction(context.getString(R.string.rss_source_move_up), Icons.Outlined.ArrowUpward) {
                        val index = state.items.indexOf(source)
                        state.move(index, index - 1)
                    })
                    add(SourceAction(context.getString(R.string.rss_source_move_down), Icons.Outlined.ArrowDownward) {
                        val index = state.items.indexOf(source)
                        state.move(index, index + 1)
                    })
                }
                add(SourceAction(context.getString(R.string.to_top), Icons.Outlined.VerticalAlignTop) {
                    onToTop(source)
                })
                add(SourceAction(context.getString(R.string.to_bottom), Icons.Outlined.VerticalAlignBottom) {
                    onToBottom(source)
                })
                add(SourceAction(context.getString(R.string.delete), Icons.Outlined.Delete, destructive = true) {
                    onDelete(source)
                })
            }
        }
    }
}
