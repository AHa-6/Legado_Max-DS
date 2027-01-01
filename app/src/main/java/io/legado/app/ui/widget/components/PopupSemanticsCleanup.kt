package io.legado.app.ui.widget.components

import android.view.accessibility.AccessibilityNodeProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import java.lang.ref.WeakReference

/**
 * 在菜单的宿主窗口建立语义失效点，在其 Popup 内容销毁后刷新宿主快照。
 *
 * Compose 的旧语义节点可能经布局排序缓存保留已关闭的 Popup。仅查询节点会复用
 * 尚未失效的快照，因此先使宿主语义失效，再用公开节点查询完成刷新。零尺寸标记
 * 不包裹菜单或改变其定位，也不添加文案、操作或焦点；原菜单和退出动画保持不变。
 * [content] 必须在菜单的内容插槽内调用传入的清理组件，而不是在宿主侧调用。
 */
@Composable
internal fun PopupSemanticsCleanup(
    content: @Composable (@Composable () -> Unit) -> Unit,
) {
    val hostView = LocalView.current
    val cleanupHost = remember { PopupSemanticsCleanupHost() }
    Layout(
        content = {},
        modifier = Modifier.then(PopupSemanticsHostElement(cleanupHost)),
    ) { _, _ ->
        layout(0, 0) {}
    }
    content {
        DisposableEffect(hostView, cleanupHost) {
            onDispose {
                if (hostView.isAttachedToWindow) {
                    // 等 Popup 定位节点移除后再读；队列中只留弱引用，不另留住窗口。
                    val hostReference = WeakReference(hostView)
                    val nodeReference = WeakReference(cleanupHost.node)
                    hostView.post {
                        val host = hostReference.get() ?: return@post
                        if (!host.isAttachedToWindow) return@post
                        nodeReference.get()?.let { node ->
                            if (node.isAttached) node.invalidateSemantics()
                        }
                        @Suppress("DEPRECATION") // API 23~32 需归还临时节点。
                        host.accessibilityNodeProvider
                            ?.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)
                            ?.recycle()
                    }
                }
            }
        }
    }
}

private class PopupSemanticsCleanupHost {
    var node: PopupSemanticsHostNode? = null
}

private data class PopupSemanticsHostElement(
    val cleanupHost: PopupSemanticsCleanupHost,
) : ModifierNodeElement<PopupSemanticsHostNode>() {
    override fun create() = PopupSemanticsHostNode(cleanupHost)

    override fun update(node: PopupSemanticsHostNode) {
        if (node.isAttached && node.cleanupHost.node === node) {
            node.cleanupHost.node = null
        }
        node.cleanupHost = cleanupHost
        if (node.isAttached) cleanupHost.node = node
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "popupSemanticsCleanupHost"
    }
}

private class PopupSemanticsHostNode(
    var cleanupHost: PopupSemanticsCleanupHost,
) : Modifier.Node(), SemanticsModifierNode {
    override fun SemanticsPropertyReceiver.applySemantics() = Unit

    override fun onAttach() {
        cleanupHost.node = this
    }

    override fun onDetach() {
        if (cleanupHost.node === this) cleanupHost.node = null
    }
}
