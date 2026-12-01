package io.legado.app.ui.book.read.config

import android.content.Context
import android.content.DialogInterface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.review.ReviewAutoCache
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.TextMenuConfigDialog
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.ui.widget.number.NumberPickerDialog
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString

/**
 * 阅读界面「更多设置」面板。
 *
 * ## 这次重写的原因
 *
 * 旧实现是 `BasePrefDialogFragment` + `ReadPreferenceFragment` + `pref_config_read.xml`
 * 的纯 preference 列表：35 项配置平铺在一个纵向列表里，界面/翻页/排版/文字四类混排，
 * 没有页签也没有分组，竖屏手机上要滑三四个屏幕才能翻完。重写后按
 * [ReadMoreConfigTab] 拆成三页（界面 11 / 翻页 13 / 正文 11），**项目集合一项没变**。
 *
 * ## 保留的行为（逐条对照旧实现搬过来的，不是重新设计）
 *
 * - 窗口：贴底、占屏高 60%、去遮罩，与阅读页底栏联动
 * - `bottomDialog` 计数：进入 ++ / 退出 --，这是阅读页判定「有底部弹窗」的依据
 * - 每一项变更后的副作用：`postEvent(UP_CONFIG …)`、`recreate()`、`setOrientation()`、
 *   `ChapterProvider.upLayout()` 等，共 16 条分支（详见 [handlePreferenceChanged]）
 * - 6 个点击弹窗：自定义按键 / 点击区域 / 文本菜单配置 / 两个阈值 / 两个动画速度
 * - `optimizeRender` 在画布录制不可用时整项不显示（判据仍用 `CanvasRecorderFactory.isSupport`）
 *
 * ## 与 NG 的差异（有意为之）
 *
 * NG 的同类面板用 540dp 固定窗高 + `NgGlassSurface` 毛玻璃 + `NgSlider`。本仓没有那套
 * 设计系统组件，且阅读页需要与用户自定义阅读背景同色，所以窗高沿用旧的 60% 屏高、
 * 配色见 [rememberReadMoreConfigColors]。NG 独有的 `readCatalogStyle` / `bookImageStyle` /
 * `textToolbar` 三项本仓没有对应功能，未移植。
 */
class MoreConfigDialog : BaseComposeDialogFragment() {

    /**
     * 内容直接画在本 Fragment 自己的窗口里。
     *
     * 面板要贴底并精确控制高度（屏高 60%），用 Compose `Dialog()` 另起一层拿不到窗口
     * 控制权；旧实现也是自己 `setLayout`。纯设置面板没有输入框，不涉及输入法定位问题。
     */
    override val rendersInOwnWindow: Boolean = true

    private var selectedTab by mutableStateOf(ReadMoreConfigTab.INTERFACE)

    private var uiState by mutableStateOf<ReadMoreConfigUiState?>(null)

    /** 计数只加一次就只减一次：窗口重建时 `onCreateView` 可能被再次调用。 */
    private var bottomDialogRegistered = false

    private val readActivity: ReadBookActivity?
        get() = activity as? ReadBookActivity

    private val actions = ReadMoreConfigActions(
        onTabSelected = { selectedTab = it },
        onBooleanChanged = ::changeBoolean,
        onValueChanged = ::changeValue,
        onAction = ::handleAction,
    )

    @Composable
    override fun DialogContent() {
        val state = uiState
        if (state != null) {
            ReadMoreConfigScreen(
                tab = selectedTab,
                state = state,
                actions = actions,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.run {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // 旧实现是 setBackgroundDrawableResource(R.color.background)（不透明底板），
            // 这里改成透明：面板自己画了顶部圆角和底色，窗口若再铺一层矩形会露出直角
            setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            attributes = attributes.apply {
                dimAmount = 0.0f
                gravity = Gravity.BOTTOM
            }
            val height = (resources.displayMetrics.heightPixels * READ_MORE_CONFIG_HEIGHT_RATIO)
                .toInt()
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height)
        }
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        if (!bottomDialogRegistered) {
            readActivity?.let {
                it.bottomDialog++
                bottomDialogRegistered = true
            }
        }
        refreshUi()
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        if (bottomDialogRegistered) {
            readActivity?.let {
                it.bottomDialog = (it.bottomDialog - 1).coerceAtLeast(0)
            }
            bottomDialogRegistered = false
        }
    }

    /**
     * 重建一次面板快照。
     *
     * 每次写 pref / 改 `AppConfig` 之后都要调：Compose 读的是快照，不刷新的话
     * 「滑动翻页阈值」这类右侧带值的行会停在旧数字上（旧 preference 版同样不刷新，
     * 那是已知的旧毛病，这里顺手修掉）。
     */
    private fun refreshUi() {
        if (!isAdded) return
        val context = requireContext()
        // 默认值与旧 pref_config_read.xml 里的 android:defaultValue 逐项对齐
        val booleanDefaults = linkedMapOf(
            PreferKey.hideStatusBar to false,
            PreferKey.hideNavigationBar to false,
            PreferKey.readBodyToLh to true,
            PreferKey.paddingDisplayCutouts to false,
            PreferKey.showBrightnessView to true,
            PreferKey.showReadTitleAddition to true,
            PreferKey.readBarStyleFollowPage to false,
            PreferKey.mouseWheelPage to true,
            PreferKey.volumeKeyPage to true,
            PreferKey.volumeKeyPageOnPlay to false,
            PreferKey.keyPageOnLongPress to false,
            PreferKey.noAnimScrollPage to false,
            ReadMoreConfigKeys.DISABLE_RETURN_KEY to false,
            PreferKey.autoChangeSource to true,
            PreferKey.textSelectAble to true,
            PreferKey.useZhLayout to false,
            PreferKey.allowPunctAtLineStart to false,
            PreferKey.textFullJustify to true,
            PreferKey.textBottomJustify to true,
            PreferKey.adaptSpecialStyle to true,
            PreferKey.keepBlankLine to false,
            PreferKey.expandTextMenu to false,
            PreferKey.optimizeRender to false,
            // 自动缓存段评：默认关。它会自发产生流量（每章最多抓 3~10 个评论页），
            // 必须用户明确打开才跑，默认值与 AppConfig.autoCacheReview 的默认值保持一致。
            PreferKey.autoCacheReview to false,
        )
        val values = mapOf(
            PreferKey.screenOrientation to context.getPrefString(
                PreferKey.screenOrientation,
                "0",
            ).orEmpty(),
            PreferKey.keepLight to context.getPrefString(
                PreferKey.keepLight,
                "0",
            ).orEmpty(),
            PreferKey.doublePageHorizontal to context.getPrefString(
                PreferKey.doublePageHorizontal,
                "0",
            ).orEmpty(),
            PreferKey.progressBarBehavior to context.getPrefString(
                PreferKey.progressBarBehavior,
                "page",
            ).orEmpty(),
            PreferKey.clickImgWay to context.getPrefString(
                PreferKey.clickImgWay,
                "0",
            ).orEmpty(),
        )
        uiState = ReadMoreConfigUiState(
            booleans = booleanDefaults.mapValues { (key, defaultValue) ->
                context.getPrefBoolean(key, defaultValue)
            },
            values = values,
            options = mapOf(
                PreferKey.screenOrientation to options(
                    R.array.screen_direction_title,
                    R.array.screen_direction_value,
                ),
                PreferKey.keepLight to options(
                    R.array.screen_time_out,
                    R.array.screen_time_out_value,
                ),
                PreferKey.doublePageHorizontal to options(
                    R.array.double_page_title,
                    R.array.double_page_value,
                ),
                PreferKey.progressBarBehavior to options(
                    R.array.progress_bar_behavior_title,
                    R.array.progress_bar_behavior_value,
                ),
                PreferKey.clickImgWay to options(
                    R.array.click_image_way_title,
                    R.array.click_image_way_value,
                ),
            ),
            actionValues = buildActionValues(context),
            optimizeRenderSupported = CanvasRecorderFactory.isSupport,
        )
    }

    /** 标题数组与取值数组按下标配对；任一数组缺失的尾巴直接丢掉，避免越界。 */
    private fun options(entriesRes: Int, valuesRes: Int): List<ReadMoreConfigOption> {
        val entries = resources.getStringArray(entriesRes)
        val values = resources.getStringArray(valuesRes)
        return List(minOf(entries.size, values.size)) { index ->
            ReadMoreConfigOption(values[index], entries[index])
        }
    }

    /**
     * 点击类行右侧显示的当前值。
     *
     * 滑动阈值沿用旧 summary 的语义：0 是「跟随系统默认」，显示成文字而不是 0 px。
     */
    private fun buildActionValues(context: Context): Map<String, String> = buildMap {
        put(
            PreferKey.pageTouchSlop,
            if (AppConfig.pageTouchSlop == 0) {
                // 0 = 跟随系统。旧实现的 summary 会把系统默认的具体 slop 值一并写出来，
                // 这里保留这条信息，否则用户看不到「默认到底是多少」
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                context.getString(R.string.read_settings_system_default, slop)
            } else {
                context.getString(R.string.read_settings_pixels, AppConfig.pageTouchSlop)
            },
        )
        put(
            PreferKey.pageTouchClick,
            context.getString(R.string.read_settings_pixels, AppConfig.pageTouchClick),
        )
        put(
            PreferKey.touchPageAnimSpeed,
            context.getString(R.string.read_settings_millis, AppConfig.touchPageAnimSpeed),
        )
        put(
            PreferKey.keyPageAnimSpeed,
            context.getString(R.string.read_settings_millis, AppConfig.keyPageAnimSpeed),
        )
    }

    private fun changeBoolean(key: String, value: Boolean) {
        requireContext().putPrefBoolean(key, value)
        handlePreferenceChanged(key, value)
        refreshUi()
    }

    private fun changeValue(key: String, value: String) {
        requireContext().putPrefString(key, value)
        handlePreferenceChanged(key, null)
        refreshUi()
    }

    /**
     * 配置变更后的副作用。
     *
     * 这份 when 是从旧实现 `onSharedPreferenceChanged` **逐条**搬过来的，不是重新设计：
     * 阅读页的字形、排版、系统栏、动画都靠这些事件刷新，漏一条就是「改了没反应」。
     *
     * @param booleanValue 布尔项的新值；字符串项传 null
     */
    private fun handlePreferenceChanged(key: String, booleanValue: Boolean?) {
        when (key) {
            // 刘海区域改变会重算整页排版，只能重建 Activity
            PreferKey.readBodyToLh -> activity?.recreate()

            PreferKey.hideStatusBar -> {
                ReadBookConfig.hideStatusBar = booleanValue == true
                postEvent(EventBus.UP_CONFIG, arrayListOf(0, 2))
            }

            PreferKey.hideNavigationBar -> {
                ReadBookConfig.hideNavigationBar = booleanValue == true
                postEvent(EventBus.UP_CONFIG, arrayListOf(0, 2))
            }

            PreferKey.keepLight -> postEvent(key, true)
            PreferKey.textSelectAble -> postEvent(key, booleanValue == true)
            PreferKey.screenOrientation -> readActivity?.setOrientation()

            PreferKey.textFullJustify,
            PreferKey.textBottomJustify,
            PreferKey.useZhLayout,
            PreferKey.allowPunctAtLineStart,
            PreferKey.adaptSpecialStyle,
            PreferKey.keepBlankLine,
            -> {
                postEvent(EventBus.UP_CONFIG, arrayListOf(5))
            }

            PreferKey.showBrightnessView -> postEvent(PreferKey.showBrightnessView, "")

            PreferKey.expandTextMenu -> readActivity?.textActionMenu?.upMenu()

            PreferKey.doublePageHorizontal -> {
                ChapterProvider.upLayout()
                ReadBook.loadContent(false)
            }

            PreferKey.showReadTitleAddition,
            PreferKey.readBarStyleFollowPage,
            -> {
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            }

            PreferKey.progressBarBehavior -> postEvent(EventBus.UP_SEEK_BAR, true)
            PreferKey.noAnimScrollPage -> ReadBook.callBack?.upPageAnim()

            PreferKey.optimizeRender -> {
                ChapterProvider.upStyle()
                ReadBook.callBack?.upPageAnim(true)
                ReadBook.loadContent(false)
            }

            PreferKey.paddingDisplayCutouts -> {
                postEvent(EventBus.UP_CONFIG, arrayListOf(2))
            }

            // 关掉开关必须立刻停掉在跑的那一章：否则用户关完还要再看它把整章抓完，
            // 流量照旧产生，「关了却没停」比「没有这个开关」更让人不信任。
            PreferKey.autoCacheReview -> {
                if (booleanValue != true) ReviewAutoCache.cancel()
            }
        }
    }

    /**
     * 点击类行触发的弹窗。
     *
     * 数值范围与旧实现完全一致（0~9999 / 0~399 / 50~1000 / 30~500），
     * 弹窗仍用 [NumberPickerDialog]——旧版就是这个控件，换成 Compose Slider 属于
     * 顺手改功能，不在这次「拆页签」的范围内。
     */
    private fun handleAction(key: String) {
        when (key) {
            ReadMoreConfigKeys.CUSTOM_PAGE_KEY -> PageKeyDialog(requireContext()).show()

            ReadMoreConfigKeys.CLICK_REGIONAL_CONFIG -> readActivity?.showClickRegionalConfig()

            ReadMoreConfigKeys.TEXT_MENU_CONFIG -> {
                TextMenuConfigDialog().show(childFragmentManager, "textMenuConfig")
            }

            PreferKey.pageTouchSlop -> {
                NumberPickerDialog(requireContext())
                    .setTitle(getString(R.string.page_touch_slop_dialog_title))
                    .setMaxValue(9999)
                    .setMinValue(0)
                    .setValue(AppConfig.pageTouchSlop)
                    .show {
                        AppConfig.pageTouchSlop = it
                        postEvent(EventBus.UP_CONFIG, arrayListOf(4))
                        refreshUi()
                    }
            }

            PreferKey.pageTouchClick -> {
                NumberPickerDialog(requireContext())
                    .setTitle(getString(R.string.page_touch_click_dialog_title))
                    .setMaxValue(399)
                    .setMinValue(0)
                    .setValue(AppConfig.pageTouchClick)
                    .show {
                        AppConfig.pageTouchClick = it
                        postEvent(EventBus.UP_CONFIG, arrayListOf(12))
                        refreshUi()
                    }
            }

            // 触摸翻页速度，范围 50~1000ms，默认 300ms
            PreferKey.touchPageAnimSpeed -> {
                NumberPickerDialog(requireContext())
                    .setTitle(getString(R.string.touch_page_anim_speed_dialog_title))
                    .setMaxValue(1000)
                    .setMinValue(50)
                    .setValue(AppConfig.touchPageAnimSpeed)
                    .show {
                        AppConfig.touchPageAnimSpeed = it
                        refreshUi()
                    }
            }

            // 按键翻页速度，范围 30~500ms，默认 100ms
            PreferKey.keyPageAnimSpeed -> {
                NumberPickerDialog(requireContext())
                    .setTitle(getString(R.string.key_page_anim_speed_dialog_title))
                    .setMaxValue(500)
                    .setMinValue(30)
                    .setValue(AppConfig.keyPageAnimSpeed)
                    .show {
                        AppConfig.keyPageAnimSpeed = it
                        refreshUi()
                    }
            }
        }
    }
}