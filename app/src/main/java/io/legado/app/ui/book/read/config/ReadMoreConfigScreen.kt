package io.legado.app.ui.book.read.config

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getPrimaryTextColor
import io.legado.app.utils.ColorUtils

/**
 * 阅读页「更多设置」面板的三个页签。
 *
 * 改造前这里是一份 35 项的 preference 列表（`res/xml/pref_config_read.xml`）：界面、翻页、
 * 排版、文字四类配置混排在一起，竖屏手机上要滑三四屏才能看全，而且没有任何分组边界，
 * 用户反馈里「找一项设置要来回滑」正是这个结构造成的。
 *
 * 这里沿用 NG 的三段式拆分，但**只搬蝶书真实存在的 35 项**：
 * 界面 11 项、翻页 13 项、正文 11 项（排版 6 + 文字与图片 5）。
 * NG 独有而本仓没有实现的项（`readCatalogStyle` / `bookImageStyle` / `textToolbar`）
 * 一律不移植——那会凭空造出功能。
 */
internal enum class ReadMoreConfigTab {
    INTERFACE,
    PAGE,
    CONTENT,
}

/**
 * 面板里「点击后弹窗」的那几个 key。
 *
 * 它们没有进 [PreferKey]：这些项不写 SharedPreferences 的布尔/字符串，而是弹窗直接改配置
 * 对象（`AppConfig`）或调 Activity。旧实现里同样是裸字面量，这里集中成常量便于检索。
 */
internal object ReadMoreConfigKeys {
    const val CLICK_REGIONAL_CONFIG = "clickRegionalConfig"
    const val CUSTOM_PAGE_KEY = "customPageKey"
    const val TEXT_MENU_CONFIG = "textMenuConfig"
    const val DISABLE_RETURN_KEY = "disableReturnKey"
}

/** 面板占屏高比例。与改造前 `onStart` 里的 `size.y * 0.6` 保持一致，不改变既有手感。 */
internal const val READ_MORE_CONFIG_HEIGHT_RATIO = 0.6f

/** 一组「值 + 文案」选项，供下拉选择使用。 */
internal data class ReadMoreConfigOption(
    val value: String,
    val label: String,
)

/**
 * 面板的一次性快照。
 *
 * 做成不可变快照而不是让 Composable 直接读 SharedPreferences，是为了让
 * 「改一项 → 跑副作用 → 刷新」这条链路只有一个数据源（[MoreConfigDialog.refreshUi]）。
 * 例如滑动翻页阈值改完之后右侧显示要跟着变，直接读 pref 的话 Compose 感知不到。
 */
internal data class ReadMoreConfigUiState(
    val booleans: Map<String, Boolean>,
    val values: Map<String, String>,
    val options: Map<String, List<ReadMoreConfigOption>>,
    val actionValues: Map<String, String>,
    val optimizeRenderSupported: Boolean,
) {
    fun boolean(key: String): Boolean = booleans[key] == true

    fun value(key: String): String = values[key].orEmpty()

    fun optionsOf(key: String): List<ReadMoreConfigOption> = options[key].orEmpty()

    fun actionValue(key: String): String? = actionValues[key]
}

/** 面板向上抛的事件。所有副作用都留在宿主里，Composable 只负责画和转发。 */
internal data class ReadMoreConfigActions(
    val onTabSelected: (ReadMoreConfigTab) -> Unit,
    val onBooleanChanged: (String, Boolean) -> Unit,
    val onValueChanged: (String, String) -> Unit,
    val onAction: (String) -> Unit,
)

/**
 * 面板配色。
 *
 * **不能用 `MaterialTheme.colorScheme`**：阅读页的背景是用户可自定义的阅读主题
 * （护眼绿、羊皮纸、纯黑……），跟 App 主题不是一套色板。用 MaterialTheme 会在
 * 阅读页上浮出一块 App 主题色的方块（改造前的 preference 面板就是靠 XML theme
 * 单独取色的）。这里与 [io.legado.app.ui.book.read.ReadMenu] 取同一口径：
 * 底色取 `bottomBackground`，文字取与之对比的 `getPrimaryTextColor`，
 * 强调色取 `accentColor`。
 */
internal data class ReadMoreConfigColors(
    val container: Color,
    val content: Color,
    val secondary: Color,
    val accent: Color,
    val onAccent: Color,
    val divider: Color,
)

@Composable
internal fun rememberReadMoreConfigColors(): ReadMoreConfigColors {
    val context = LocalContext.current
    // 只在进入面板时取一次：面板生命周期短，阅读主题色不会在它开着的时候被改
    return remember(context) {
        val background = context.bottomBackground
        val content = context.getPrimaryTextColor(ColorUtils.isColorLight(background))
        val accent = context.accentColor
        val accentColor = Color(accent)
        ReadMoreConfigColors(
            container = Color(background),
            content = Color(content),
            secondary = Color(content).copy(alpha = 0.62f),
            accent = accentColor,
            // 主色偏亮时白字看不清，这里按亮度翻转（与 NG 的 selectedContentColor 同逻辑）
            onAccent = if (accentColor.luminance() > 0.5f) Color.Black else Color.White,
            divider = Color(content).copy(alpha = 0.12f),
        )
    }
}

/**
 * 阅读页「更多设置」面板。
 *
 * 结构：标题 → 三段页签 → 可滚动设置列表。页签只切内容，不重建整个面板，
 * 所以三项之间来回点不会丢滚动位置以外的任何状态。
 */
@Composable
internal fun ReadMoreConfigScreen(
    modifier: Modifier = Modifier,
    tab: ReadMoreConfigTab,
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
) {
    val colors = rememberReadMoreConfigColors()
    Column(
        modifier = modifier
            .fillMaxSize()
            // 顶部圆角：面板从屏幕底边升起，与阅读页之间要有一条弧线过渡，
            // 直角会在自定义背景上显得像「贴了一块板」
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(colors.container)
            .padding(top = 10.dp, bottom = 6.dp),
    ) {
        Text(
            text = stringResource(R.string.read_more_settings_title),
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .padding(horizontal = 16.dp),
            color = colors.content,
            fontSize = 18.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.Medium,
        )
        ReadMoreConfigDock(
            selectedTab = tab,
            colors = colors,
            onSelected = actions.onTabSelected,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (tab) {
                ReadMoreConfigTab.INTERFACE -> InterfaceSettingsPage(
                    state = state,
                    actions = actions,
                    colors = colors,
                )

                ReadMoreConfigTab.PAGE -> PageSettingsPage(
                    state = state,
                    actions = actions,
                    colors = colors,
                )

                ReadMoreConfigTab.CONTENT -> ContentSettingsPage(
                    state = state,
                    actions = actions,
                    colors = colors,
                )
            }
        }
    }
}

/** 界面页：屏幕方向、超时、系统栏、刘海、双页、进度条行为、工具栏。 */
@Composable
private fun InterfaceSettingsPage(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
    colors: ReadMoreConfigColors,
) {
    SettingsColumn {
        ChoiceSettingRow(
            title = stringResource(R.string.screen_direction),
            selectedValue = state.value(PreferKey.screenOrientation),
            options = state.optionsOf(PreferKey.screenOrientation),
            colors = colors,
            onSelected = { actions.onValueChanged(PreferKey.screenOrientation, it) },
        )
        ReadMoreDivider(colors)
        ChoiceSettingRow(
            title = stringResource(R.string.keep_light),
            selectedValue = state.value(PreferKey.keepLight),
            options = state.optionsOf(PreferKey.keepLight),
            colors = colors,
            onSelected = { actions.onValueChanged(PreferKey.keepLight, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.pt_hide_status_bar),
            checked = state.boolean(PreferKey.hideStatusBar),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.hideStatusBar, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.pt_hide_navigation_bar),
            checked = state.boolean(PreferKey.hideNavigationBar),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.hideNavigationBar, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.read_body_to_lh),
            checked = state.boolean(PreferKey.readBodyToLh),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.readBodyToLh, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.padding_display_cutouts),
            checked = state.boolean(PreferKey.paddingDisplayCutouts),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.paddingDisplayCutouts, it) },
        )
        ReadMoreDivider(colors)
        ChoiceSettingRow(
            title = stringResource(R.string.double_page_horizontal),
            selectedValue = state.value(PreferKey.doublePageHorizontal),
            options = state.optionsOf(PreferKey.doublePageHorizontal),
            colors = colors,
            onSelected = { actions.onValueChanged(PreferKey.doublePageHorizontal, it) },
        )
        ReadMoreDivider(colors)
        ChoiceSettingRow(
            title = stringResource(R.string.progress_bar_behavior),
            selectedValue = state.value(PreferKey.progressBarBehavior),
            options = state.optionsOf(PreferKey.progressBarBehavior),
            colors = colors,
            onSelected = { actions.onValueChanged(PreferKey.progressBarBehavior, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.show_brightness_view),
            checked = state.boolean(PreferKey.showBrightnessView),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.showBrightnessView, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.show_read_title_addition),
            checked = state.boolean(PreferKey.showReadTitleAddition),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.showReadTitleAddition, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.read_bar_style_follow_page),
            checked = state.boolean(PreferKey.readBarStyleFollowPage),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.readBarStyleFollowPage, it) },
        )
    }
}

/** 翻页页：输入方式、阈值与速度、点击区域、自定义按键、换源。 */
@Composable
private fun PageSettingsPage(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
    colors: ReadMoreConfigColors,
) {
    SettingsColumn {
        SwitchSettingRow(
            title = stringResource(R.string.mouse_wheel_page),
            checked = state.boolean(PreferKey.mouseWheelPage),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.mouseWheelPage, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.volume_key_page),
            checked = state.boolean(PreferKey.volumeKeyPage),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.volumeKeyPage, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.volume_key_page_on_play),
            checked = state.boolean(PreferKey.volumeKeyPageOnPlay),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.volumeKeyPageOnPlay, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.key_page_on_long_press),
            checked = state.boolean(PreferKey.keyPageOnLongPress),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.keyPageOnLongPress, it) },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.page_touch_slop_title),
            value = state.actionValue(PreferKey.pageTouchSlop),
            colors = colors,
            onClick = { actions.onAction(PreferKey.pageTouchSlop) },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.page_touch_click_title),
            value = state.actionValue(PreferKey.pageTouchClick),
            colors = colors,
            onClick = { actions.onAction(PreferKey.pageTouchClick) },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.touch_page_anim_speed_title),
            value = state.actionValue(PreferKey.touchPageAnimSpeed),
            colors = colors,
            onClick = { actions.onAction(PreferKey.touchPageAnimSpeed) },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.key_page_anim_speed_title),
            value = state.actionValue(PreferKey.keyPageAnimSpeed),
            colors = colors,
            onClick = { actions.onAction(PreferKey.keyPageAnimSpeed) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.no_anim_scroll_page),
            checked = state.boolean(PreferKey.noAnimScrollPage),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.noAnimScrollPage, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.disable_return_key),
            checked = state.boolean(ReadMoreConfigKeys.DISABLE_RETURN_KEY),
            colors = colors,
            onCheckedChange = {
                actions.onBooleanChanged(ReadMoreConfigKeys.DISABLE_RETURN_KEY, it)
            },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.custom_page_key),
            colors = colors,
            onClick = { actions.onAction(ReadMoreConfigKeys.CUSTOM_PAGE_KEY) },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.click_regional_config),
            colors = colors,
            onClick = { actions.onAction(ReadMoreConfigKeys.CLICK_REGIONAL_CONFIG) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.auto_change_source),
            checked = state.boolean(PreferKey.autoChangeSource),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.autoChangeSource, it) },
        )
    }
}

/**
 * 正文页：排版 6 项 + 文字与图片 5 项。
 *
 * 这一页有两个语义不同的分组（排版只管字形行距，文字与图片管交互），
 * 所以是三个 Tab 里唯一带分组标题的。标题不是新增功能，只是把旧列表里
 * 原本靠「位置相邻」暗示的分类说清楚。
 */
@Composable
private fun ContentSettingsPage(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
    colors: ReadMoreConfigColors,
) {
    SettingsColumn {
        ReadMoreSectionLabel(
            text = stringResource(R.string.read_settings_group_typesetting),
            colors = colors,
        )
        SwitchSettingRow(
            title = stringResource(R.string.use_zh_layout),
            checked = state.boolean(PreferKey.useZhLayout),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.useZhLayout, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.allow_punct_at_line_start),
            checked = state.boolean(PreferKey.allowPunctAtLineStart),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.allowPunctAtLineStart, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.text_full_justify),
            checked = state.boolean(PreferKey.textFullJustify),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.textFullJustify, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.text_bottom_justify),
            checked = state.boolean(PreferKey.textBottomJustify),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.textBottomJustify, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.adapt_special_style),
            checked = state.boolean(PreferKey.adaptSpecialStyle),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.adaptSpecialStyle, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.keep_blank_line),
            checked = state.boolean(PreferKey.keepBlankLine),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.keepBlankLine, it) },
        )
        ReadMoreSectionLabel(
            text = stringResource(R.string.read_settings_group_text_image),
            colors = colors,
        )
        SwitchSettingRow(
            title = stringResource(R.string.selectText),
            checked = state.boolean(PreferKey.textSelectAble),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.textSelectAble, it) },
        )
        ReadMoreDivider(colors)
        SwitchSettingRow(
            title = stringResource(R.string.expand_text_menu),
            checked = state.boolean(PreferKey.expandTextMenu),
            colors = colors,
            onCheckedChange = { actions.onBooleanChanged(PreferKey.expandTextMenu, it) },
        )
        ReadMoreDivider(colors)
        ActionSettingRow(
            title = stringResource(R.string.text_menu_config),
            colors = colors,
            onClick = { actions.onAction(ReadMoreConfigKeys.TEXT_MENU_CONFIG) },
        )
        ReadMoreDivider(colors)
        ChoiceSettingRow(
            title = stringResource(R.string.click_image_way),
            selectedValue = state.value(PreferKey.clickImgWay),
            options = state.optionsOf(PreferKey.clickImgWay),
            colors = colors,
            onSelected = { actions.onValueChanged(PreferKey.clickImgWay, it) },
        )
        // 画布录制不可用时这一项没有任何作用，旧实现是运行时把 preference 摘掉，
        // 这里同样不显示（判据仍是 CanvasRecorderFactory.isSupport）
        if (state.optimizeRenderSupported) {
            ReadMoreDivider(colors)
            SwitchSettingRow(
                title = stringResource(R.string.enable_optimize_render),
                checked = state.boolean(PreferKey.optimizeRender),
                colors = colors,
                onCheckedChange = { actions.onBooleanChanged(PreferKey.optimizeRender, it) },
            )
        }
    }
}

@Composable
private fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        content = content,
    )
}

/** 分组标题：只有正文页用，字号比正文行小一档，避免和设置项抢注意力。 */
@Composable
private fun ReadMoreSectionLabel(text: String, colors: ReadMoreConfigColors) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        color = colors.secondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
    )
}

/**
 * 开关行。
 *
 * 可点击热区放在整行（`heightIn(min = 48.dp)`），开关本身传 `onCheckedChange = null`
 * ——让行统一处理点击，既满足 §15.3 的 48dp 下限，也不会出现「点开关触发两次」。
 */
@Composable
private fun SwitchSettingRow(
    modifier: Modifier = Modifier,
    title: String,
    checked: Boolean,
    colors: ReadMoreConfigColors,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = colors.content,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.secondary,
                uncheckedTrackColor = colors.content.copy(alpha = 0.14f),
                uncheckedBorderColor = colors.content.copy(alpha = 0.3f),
            ),
        )
    }
}

/**
 * 下拉选择行。
 *
 * 用 Material3 的 `DropdownMenu` 而不是 NG 的自定义 `ReadChoicePopup`：Popup 的位置计算、
 * 点击外部关闭、返回键处理都由框架负责，本项目也没有 NG 那套 `NgGlassSurface`。
 * 浮层底色显式给 `colors.container`，否则会取 App 主题的 surface，在阅读页自定义背景上
 * 跳出一块异色卡片。
 */
@Composable
private fun ChoiceSettingRow(
    modifier: Modifier = Modifier,
    title: String,
    selectedValue: String,
    options: List<ReadMoreConfigOption>,
    colors: ReadMoreConfigColors,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.value == selectedValue }?.label
        ?: options.firstOrNull()?.label.orEmpty()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = colors.content,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = true },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = selectedLabel,
                    color = colors.accent,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_right),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colors.secondary,
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = colors.container,
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.label,
                                color = if (option.value == selectedValue) {
                                    colors.accent
                                } else {
                                    colors.content
                                },
                                fontSize = 15.sp,
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelected(option.value)
                        },
                    )
                }
            }
        }
    }
}

/** 点击类行：右侧可带当前值（像素/毫秒/系统默认），点击进入弹窗。 */
@Composable
private fun ActionSettingRow(
    modifier: Modifier = Modifier,
    title: String,
    colors: ReadMoreConfigColors,
    value: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = colors.content,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                color = colors.secondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = colors.secondary,
        )
    }
}

/** 三段页签。等分、圆角药丸底，选中项填主色——与订阅源页的分段控件同一套语言。 */
@Composable
private fun ReadMoreConfigDock(
    modifier: Modifier = Modifier,
    selectedTab: ReadMoreConfigTab,
    colors: ReadMoreConfigColors,
    onSelected: (ReadMoreConfigTab) -> Unit,
) {
    val tabs = listOf(
        ReadMoreConfigTab.INTERFACE to stringResource(R.string.read_settings_tab_interface),
        ReadMoreConfigTab.PAGE to stringResource(R.string.read_settings_tab_page),
        ReadMoreConfigTab.CONTENT to stringResource(R.string.read_settings_tab_content),
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.content.copy(alpha = 0.08f))
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (tab, label) ->
            val isSelected = tab == selectedTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (isSelected) Modifier.background(colors.accent) else Modifier
                    )
                    .semantics {
                        role = Role.Tab
                        selected = isSelected
                    }
                    .clickable(role = Role.Tab) { onSelected(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (isSelected) colors.onAccent else colors.secondary,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ReadMoreDivider(colors: ReadMoreConfigColors) {
    HorizontalDivider(
        thickness = 0.6.dp,
        color = colors.divider,
    )
}
