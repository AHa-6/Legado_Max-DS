package io.legado.app.ui.book.info

import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.dpToPx
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat

// MD3 的 MediumFlexibleTopAppBar 未传 subtitle：ContainerHeight 为 112dp；
// 仅内容避让使用展开高度，现有 64dp 按钮行及其命中区保持独立。
private const val BookInfoHeaderExpandedHeight = 112

/** 仅管理顶部避让和系统栏明暗；按钮几何、颜色及菜单均由 BookInfoTopBar 绘制。 */
internal class BookInfoTopBarController(
    private val scrollContent: View,
    private val scrollView: NestedScrollView,
    private val topBar: View,
    private val window: Window,
    private val onLightStatusBarChanged: (Boolean) -> Unit,
) {
    private val buttonBarHeight = topBar.layoutParams.height
    private val initialContentTop = scrollContent.paddingTop
    private val expandedContentTop = maxOf(buttonBarHeight, BookInfoHeaderExpandedHeight.dpToPx())
    private var surfaceColor = Color.TRANSPARENT
    private var lastTopInset = -1
    private var lastLeftInset = -1
    private var lastRightInset = -1

    val isExpanded: Boolean get() = scrollView.scrollY == 0

    fun install() {
        topBar.setOnApplyWindowInsetsListenerCompat { _, insets ->
            updateTopInset(insets)
            insets
        }
        topBar.post { updateTopInset(ViewCompat.getRootWindowInsets(topBar)) }
        ViewCompat.requestApplyInsets(topBar)
    }

    @Suppress("DEPRECATION")
    private fun updateTopInset(insets: WindowInsetsCompat?) {
        val systemUi = window.decorView.systemUiVisibility
        val flags = window.attributes.flags
        val statusHidden = flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0 ||
            systemUi and View.SYSTEM_UI_FLAG_FULLSCREEN != 0 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                insets?.isVisible(WindowInsetsCompat.Type.statusBars()) == false)
        val drawsUnderStatusBar = systemUi and View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN != 0 ||
            flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS != 0
        val statusTop = if (statusHidden || !drawsUnderStatusBar) 0 else {
            val measured = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
            if (measured > 0) measured else fallbackStatusBarHeight()
        }
        val cutout = if (drawsUnderStatusBar) {
            insets?.getInsets(WindowInsetsCompat.Type.displayCutout())?.top ?: 0
        } else 0
        val top = maxOf(statusTop, cutout)
        val sides = if (drawsUnderStatusBar) {
            insets?.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.navigationBars())
        } else null
        val left = sides?.left ?: 0
        val right = sides?.right ?: 0
        if (top == lastTopInset && left == lastLeftInset && right == lastRightInset) return
        lastTopInset = top
        lastLeftInset = left
        lastRightInset = right
        topBar.updateLayoutParams { height = buttonBarHeight + top }
        topBar.setPadding(left, top, right, topBar.paddingBottom)
        scrollContent.setPadding(scrollContent.paddingLeft,
            initialContentTop + expandedContentTop + top, scrollContent.paddingRight, scrollContent.paddingBottom)
    }

    private fun fallbackStatusBarHeight(): Int {
        val id = topBar.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) topBar.resources.getDimensionPixelSize(id) else 0
    }

    fun setPalette(surface: Int) {
        if (surfaceColor == surface) return
        surfaceColor = surface
        refreshSystemBar()
    }

    fun refreshSystemBar() {
        onLightStatusBarChanged(ColorUtils.isColorLight(surfaceColor))
    }
}
