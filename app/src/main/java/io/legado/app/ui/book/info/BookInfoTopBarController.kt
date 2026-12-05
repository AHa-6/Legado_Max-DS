package io.legado.app.ui.book.info

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ImageButton
import androidx.appcompat.widget.ActionMenuView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.doOnAttach
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import io.legado.app.R
import io.legado.app.ui.widget.TitleBar
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyTint
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** 透明的详情页按钮层；顶部避让随正文滚走，菜单仍交给既有 TitleBar 处理。 */
internal class BookInfoTopBarController(
    private val scrollContent: View,
    private val scrollView: NestedScrollView,
    private val titleBar: TitleBar,
    private val window: Window,
    private val onLightStatusBarChanged: (Boolean) -> Unit,
) {
    private val buttonBarHeight = titleBar.layoutParams.height
    private val initialContentTop = scrollContent.paddingTop
    private var surfaceColor = Color.TRANSPARENT
    private var contentColor = Color.BLACK
    private var buttonColor = Color.WHITE
    private var lastTopInset = -1
    private val buttonColors = WeakHashMap<View, Int>()

    val isExpanded: Boolean get() = scrollView.scrollY == 0

    fun install() {
        titleBar.title = ""
        titleBar.toolbar.updateLayoutParams { height = buttonBarHeight }
        titleBar.elevation = 0f
        titleBar.stateListAnimator = null
        titleBar.isLiftOnScroll = false
        titleBar.statusBarForeground = null
        titleBar.setBackgroundColor(Color.TRANSPARENT)
        titleBar.toolbar.setBackgroundColor(Color.TRANSPARENT)
        titleBar.setOnApplyWindowInsetsListenerCompat { _, insets ->
            updateTopInset(insets)
            insets
        }
        titleBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshContentColor() }
        titleBar.doOnAttach { refreshContentColor() }
        titleBar.post { updateTopInset(ViewCompat.getRootWindowInsets(titleBar)) }
        ViewCompat.requestApplyInsets(titleBar)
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
        if (top == lastTopInset) return
        lastTopInset = top
        titleBar.updateLayoutParams { height = buttonBarHeight + top }
        titleBar.setPadding(titleBar.paddingLeft, top, titleBar.paddingRight, titleBar.paddingBottom)
        scrollContent.setPadding(scrollContent.paddingLeft,
            initialContentTop + buttonBarHeight + top, scrollContent.paddingRight, scrollContent.paddingBottom)
    }

    private fun fallbackStatusBarHeight(): Int {
        val id = titleBar.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) titleBar.resources.getDimensionPixelSize(id) else 0
    }

    fun setPalette(surface: Int, content: Int, button: Int) {
        surfaceColor = surface
        contentColor = content
        buttonColor = button
        refreshContentColor()
    }

    /** 菜单延后创建、系统栏刷新和封面取色变化统一走这里。 */
    fun refreshContentColor() {
        titleBar.setTextColor(contentColor)
        titleBar.setColorFilter(contentColor)
        titleBar.toolbar.menu.applyTint(titleBar.context, tintColor = contentColor)
        titleBar.toolbar.children.forEach { child ->
            when (child) {
                is ImageButton -> applyButtonBackground(child)
                is ActionMenuView -> child.children.forEach(::applyButtonBackground)
            }
        }
        onLightStatusBarChanged(ColorUtils.isColorLight(surfaceColor))
    }

    private fun applyButtonBackground(button: View) {
        if (buttonColors[button] == buttonColor) return
        buttonColors[button] = buttonColor
        val density = button.resources.displayMetrics.density
        val surface = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(buttonColor)
        }
        val ripple = RippleDrawable(
            ColorStateList.valueOf((contentColor and 0x00ffffff) or 0x22000000), surface, null)
        val inset = (4 * density).roundToInt()
        button.background = InsetDrawable(ripple, inset)
        button.minimumWidth = (48 * density).roundToInt()
        button.minimumHeight = (48 * density).roundToInt()
        // TitleBar 自己的 onLayout 看到此标记后不再用固定白色底板覆盖。
        button.setTag(R.id.tag_pill_action_item, true)
    }
}