package io.legado.app.ui.book.source.manage

import android.content.Context
import android.view.MenuItem
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.ExploreOff
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.model.Debug
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.source.SourceAction
import io.legado.app.ui.source.SourceListState
import io.legado.app.ui.source.SourceManagementScreen
import io.legado.app.ui.source.SourceRow
import io.legado.app.utils.startActivity

/** 把书源特有的发现标记、登录、调试及校验进度接到共用的源管理列表。 */
class BookSourceAdapter(private val callBack: CallBack) {
    internal val state = SourceListState<BookSourcePart>(
        keyOf = BookSourcePart::bookSourceUrl,
        orderOf = BookSourcePart::customOrder,
        withOrder = { item, order -> item.copy(customOrder = order) },
        saveOrder = callBack::upOrder,
    )
    private val finalMessageRegex = Regex("成功|失败")
    private var checkRevision by mutableIntStateOf(0)

    @Composable
    fun Content(onAction: (MenuItem) -> Unit, onDeleteSelection: () -> Unit) {
        val context = LocalContext.current
        SourceManagementScreen(
            state = state,
            hostOf = callBack::getSourceHost,
            selectionMenu = R.menu.book_source_sel,
            onAction = onAction,
            onDeleteSelection = onDeleteSelection,
            slideSelection = true,
        ) { source, selected, onSelect ->
            SourceRow(
                name = source.bookSourceName,
                group = source.bookSourceGroup,
                enabled = source.enabled,
                selected = selected,
                onSelect = onSelect,
                onEnable = { checked ->
                    state.replace(source.copy(enabled = checked))
                    callBack.enable(checked, source)
                },
                explore = source.enabledExplore.takeIf { source.hasExploreUrl },
                menu = { actions(context, source) },
            )
            CheckStatus(source.bookSourceUrl)
        }
    }

    private fun actions(context: Context, source: BookSourcePart): List<SourceAction> = buildList {
        add(SourceAction(context.getString(R.string.edit), Icons.Outlined.Edit) { callBack.edit(source) })
        add(SourceAction(context.getString(R.string.search), Icons.Outlined.Search) { callBack.searchBook(source) })
        add(SourceAction(context.getString(R.string.debug), Icons.Outlined.BugReport) { callBack.debug(source) })
        if (source.hasLoginUrl) {
            add(SourceAction(context.getString(R.string.login), Icons.Outlined.Login) {
                context.startActivity<SourceLoginActivity> {
                    putExtra("type", "bookSource")
                    putExtra("key", source.bookSourceUrl)
                }
            })
        }
        if (source.hasExploreUrl) {
            val label = if (source.enabledExplore) R.string.disable_explore else R.string.enable_explore
            val icon = if (source.enabledExplore) Icons.Outlined.ExploreOff else Icons.Outlined.Explore
            add(SourceAction(context.getString(label), icon) {
                callBack.enableExplore(!source.enabledExplore, source)
            })
        }
        if (callBack.sort == BookSourceSort.Default) {
            add(SourceAction(context.getString(R.string.to_top), Icons.Outlined.VerticalAlignTop) {
                callBack.toTop(source)
            })
            add(SourceAction(context.getString(R.string.to_bottom), Icons.Outlined.VerticalAlignBottom) {
                callBack.toBottom(source)
            })
        }
        add(SourceAction(context.getString(R.string.delete), Icons.Outlined.Delete, destructive = true) {
            callBack.del(source)
        })
    }

    /** 校验服务更新的是普通 Map；只让可见行的校验区订阅刷新，不反复提交整张源列表。 */
    fun refreshCheckMessages() {
        if (!Debug.isChecking) {
            state.items.forEach { source ->
                val url = source.bookSourceUrl
                val message = Debug.debugMessageMap[url]
                if (!message.isNullOrEmpty() && !message.contains(finalMessageRegex)) {
                    Debug.updateFinalMessage(url, "校验失败")
                }
            }
        }
        checkRevision++
    }

    @Composable
    private fun CheckStatus(url: String) {
        val message = remember(url, checkRevision) { Debug.debugMessageMap[url].orEmpty() }
        if (message.isEmpty()) return
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 48.dp, end = 24.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (Debug.isChecking && !message.contains(finalMessageRegex)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
    }

    interface CallBack {
        val sort: BookSourceSort
        fun del(bookSource: BookSourcePart)
        fun edit(bookSource: BookSourcePart)
        fun toTop(bookSource: BookSourcePart)
        fun toBottom(bookSource: BookSourcePart)
        fun searchBook(bookSource: BookSourcePart)
        fun debug(bookSource: BookSourcePart)
        fun upOrder(items: List<BookSourcePart>)
        fun enable(enable: Boolean, bookSource: BookSourcePart)
        fun enableExplore(enable: Boolean, bookSource: BookSourcePart)
        fun getSourceHost(origin: String): String
    }
}
