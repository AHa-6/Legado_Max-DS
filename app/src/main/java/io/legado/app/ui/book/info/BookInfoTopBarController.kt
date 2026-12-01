package io.legado.app.ui.book.info

import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updateLayoutParams
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import io.legado.app.ui.widget.TitleBar
import io.legado.app.ui.widget.topBarContentColor
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyTint
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat

/** 竖屏详情页的展开高度、系统栏避让与折叠底色；菜单仍由原来的 TitleBar 承载。 */
internal class BookInfoTopBarController(
    private val appBar: AppBarLayout,
    private val collapsing: CollapsingToolbarLayout,
    private val titleBar: TitleBar,
    private val window: Window,
    private val onLightStatusBarChanged: (Boolean) -> Unit,
) {
    // XML 是展开/折叠高度的唯一来源；inset 只叠加一次，不计入可折叠范围。
    private val expandedHeight = collapsing.layoutParams.height
    private val collapsedHeight = collapsing.minimumHeight
    // 展开态完全透明：md3 的 `BookInfoTransparentTopAppBar` 在顶部就是 Color.Transparent，
    // 没有任何压暗层，模糊封面原样露出。
    //
    // 旧实现在展开态叠了 70% 黑（0xB3000000）+ 一段渐隐，顶栏因此是一条黑带：
    // 既盖住了封面，也和 md3 的「透明 + 白色圆形按钮 + 深色图标」完全不同（用户第 3 条）。
    // 展开态的对比度改由两块承担：
    //   ① action 按钮的白色药丸底板（drawable/bg_top_bar_pill_action.xml）；
    //   ② 深色前景（见 [expandedContentColor]）。
    private var surfaceColor = Color.TRANSPARENT
    private var collapsed = false
    private var lastTopInset = -1
    var isExpanded: Boolean = true
        private set

    fun install() {
        titleBar.title = ""
        titleBar.toolbar.layoutParams = titleBar.toolbar.layoutParams.also { it.height = collapsedHeight }
        appBar.setOnApplyWindowInsetsListenerCompat { _, insets ->
            updateTopInset(insets)
            insets
        }
        appBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { _, offset ->
            isExpanded = offset == 0
            val nextCollapsed = offset != 0
            if (collapsed != nextCollapsed) {
                collapsed = nextCollapsed
                updateBackground()
            }
        })
        updateBackground()
        // TitleBar 附加时会重染返回图标；在同一次附加后恢复详情页的前景策略。
        titleBar.doOnAttach { refreshContentColor() }
        appBar.post {
            // 无派发与派发零值共用同一几何入口，不能只补 padding 而漏掉折叠高度。
            updateTopInset(ViewCompat.getRootWindowInsets(appBar))
        }
        ViewCompat.requestApplyInsets(appBar)
    }

    @Suppress("DEPRECATION")
    private fun updateTopInset(insets: WindowInsetsCompat?) {
        val systemUi = window.decorView.systemUiVisibility
        val flags = window.attributes.flags
        // API 23–29 的 isVisible 由 inset 高度推导，零值不能证明状态栏已隐藏。
        val statusBarHidden = flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0 ||
            systemUi and View.SYSTEM_UI_FLAG_FULLSCREEN != 0 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                insets?.isVisible(WindowInsetsCompat.Type.statusBars()) == false)
        val drawsUnderStatusBar = systemUi and View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN != 0 ||
            flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS != 0
        val statusTop = if (statusBarHidden || !drawsUnderStatusBar) {
            0
        } else {
            val measured = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
            if (measured > 0) measured else fallbackStatusBarHeight()
        }
        val cutoutTop = if (drawsUnderStatusBar) {
            insets?.getInsets(WindowInsetsCompat.Type.displayCutout())?.top ?: 0
        } else {
            0
        }
        applyTopInset(maxOf(statusTop, cutoutTop))
    }

    private fun fallbackStatusBarHeight(): Int {
        val resources = appBar.resources
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun applyTopInset(top: Int) {
        if (top == lastTopInset) return
        lastTopInset = top
        collapsing.updateLayoutParams { height = expandedHeight + top }
        collapsing.minimumHeight = collapsedHeight + top
        titleBar.updateLayoutParams { height = collapsedHeight + top }
        titleBar.setPadding(titleBar.paddingLeft, top, titleBar.paddingRight, titleBar.paddingBottom)
    }

    fun setSurfaceColor(color: Int) {
        if (surfaceColor == color) return
        surfaceColor = color
        updateBackground()
    }

    private fun updateBackground() {
        // 折叠后收到底色，展开态保持透明（md3 同款）
        appBar.setBackgroundColor(if (collapsed) surfaceColor else Color.TRANSPARENT)
        titleBar.setBackgroundColor(if (collapsed) surfaceColor else Color.TRANSPARENT)
        refreshContentColor()
    }

    /**
     * 展开态的前景颜色。
     *
     * md3 展开态没有压暗层：按钮是白色药丸、图标是深色。这里按内容底色的明暗反推一个
     * 同方向的前景，白色主题给深图标、深色主题给浅图标，两种主题都能压在模糊封面上。
     */
    private fun expandedContentColor(): Int =
        if (ColorUtils.isColorLight(surfaceColor)) 0xDE000000.toInt() else 0xE6FFFFFF.toInt()

    /** 系统栏和菜单重建后复用同一策略。 */
    fun refreshContentColor() {
        val contentColor = if (collapsed) titleBar.topBarContentColor() else expandedContentColor()
        titleBar.setTextColor(contentColor)
        titleBar.setColorFilter(contentColor)
        titleBar.toolbar.menu.applyTint(titleBar.context, tintColor = contentColor)
        onLightStatusBarChanged(!ColorUtils.isColorLight(contentColor))
    }
}
