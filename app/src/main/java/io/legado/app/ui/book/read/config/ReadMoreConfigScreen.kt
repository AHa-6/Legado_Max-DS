package io.legado.app.ui.book.read.config

import android.graphics.Color as AndroidColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.ColorUtils as AndroidColorUtils
import androidx.core.graphics.toColorInt
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getPrimaryTextColor
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelRadius
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.utils.ColorUtils

/** 界面是首页；浮窗的两个分段共用一级返回路径。 */
internal enum class ReadMoreConfigTab(val title: Int) {
    INTERFACE(R.string.read_more_settings_title),
    PAGE(R.string.read_settings_tab_page),
    CONTENT(R.string.read_settings_tab_content),
    FLOATING(R.string.read_settings_floating),
    COLORS(R.string.read_settings_floating),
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

/** 阅读设置和目录浮窗共用阅读菜单配色，不能只替换底色而继续用应用主题的前景。 */
internal data class ReadMoreConfigColors(
    val isLight: Boolean,
    val gradient: Brush,
    val container: Color,
    val content: Color,
    val secondary: Color,
    val accent: Color,
    val onAccent: Color,
    val group: Color,
    val selected: Color,
    val divider: Color,
)

@Composable
internal fun rememberReadMoreConfigColors(
    followPage: Boolean = AppConfig.readBarStyleFollowPage,
): ReadMoreConfigColors {
    val context = LocalContext.current
    return remember(context, followPage) {
        val page = ReadBookConfig.durConfig
        // 与 ReadMenu 一致，仅纯色阅读背景参与跟随。
        val pageColor = if (followPage && page.curBgType() == 0) {
            runCatching { page.curBgStr().toColorInt() }.getOrNull()
        } else null
        val background = ColorUtils.stripAlpha(pageColor ?: context.bottomBackground)
        val isLight = ColorUtils.isColorLight(background)
        val textColor = if (pageColor != null) page.curTextColor() else context.getPrimaryTextColor(isLight)
        val content = if (AndroidColorUtils.calculateContrast(textColor, background) >= 4.5) {
            textColor
        } else if (AndroidColorUtils.calculateLuminance(background) > 0.179) {
            AndroidColor.BLACK
        } else {
            AndroidColor.WHITE
        }
        val groupColor = ColorUtils.blendColors(background, AndroidColor.WHITE, if (isLight) 0.92f else 0.08f)
        val accent = context.accentColor
        val accentColor = Color(
            if (AndroidColorUtils.calculateContrast(accent, background) >= 4.5) accent
            else ColorUtils.blendColors(accent, content, 0.65f),
        )
        val selectedColor = ColorUtils.blendColors(groupColor, accent, if (isLight) 0.16f else 0.28f)
        val top = ColorUtils.blendColors(background, AndroidColor.WHITE, if (isLight) 0.32f else 0.03f)
        val bottom = ColorUtils.blendColors(background, accent, if (isLight) 0.045f else 0.02f)
        ReadMoreConfigColors(
            isLight = isLight,
            gradient = Brush.verticalGradient(listOf(Color(top), Color(background), Color(bottom))),
            container = Color(background),
            content = Color(content),
            secondary = Color(content).copy(alpha = 0.62f),
            accent = accentColor,
            // 主色偏亮时白字看不清，这里按亮度翻转（与 NG 的 selectedContentColor 同逻辑）
            onAccent = if (accentColor.luminance() > 0.5f) Color.Black else Color.White,
            group = Color(groupColor),
            selected = Color(selectedColor),
            divider = Color(content).copy(alpha = 0.12f),
        )
    }
}

/** 阅读设置首页和快捷入口的子页在同一窗口内切换。 */
@Composable
internal fun ReadMoreConfigScreen(
    modifier: Modifier = Modifier,
    tab: ReadMoreConfigTab,
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
) {
    val colors = rememberReadMoreConfigColors(state.boolean(PreferKey.readBarStyleFollowPage))
    val isHome = tab == ReadMoreConfigTab.INTERFACE
    val goHome = { actions.onTabSelected(ReadMoreConfigTab.INTERFACE) }
    BackHandler(enabled = !isHome, onBack = goHome)
    val radius = composePanelRadius()
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(topStart = radius, topEnd = radius))
            .background(colors.gradient)
            .padding(vertical = AppDimens.panelTopPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(
            Modifier.size(AppDimens.catalogHandleWidth, AppDimens.catalogHandleHeight)
                .background(colors.divider, composeActionShape()),
        )
        Box(Modifier.fillMaxWidth().heightIn(min = AppDimens.catalogTouchTarget)) {
            if (!isHome) {
                IconButton(onClick = goHome, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(
                        painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.back),
                        tint = colors.content,
                    )
                }
            }
            Text(
                text = stringResource(tab.title),
                modifier = Modifier.align(Alignment.Center).padding(horizontal = AppDimens.catalogTouchTarget),
                style = lerp(MaterialTheme.typography.titleMedium, MaterialTheme.typography.titleLarge, 1f / 3f),
                fontWeight = FontWeight.Medium,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (tab == ReadMoreConfigTab.FLOATING || tab == ReadMoreConfigTab.COLORS) {
            ReadMoreConfigDock(
                selectedTab = tab,
                colors = colors,
                onSelected = actions.onTabSelected,
                modifier = Modifier.padding(horizontal = AppDimens.screenPadding),
            )
            Spacer(Modifier.height(AppDimens.panelTopPadding))
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                ReadMoreConfigTab.FLOATING, ReadMoreConfigTab.COLORS -> FloatingSettingsPage(
                    showColors = tab == ReadMoreConfigTab.COLORS,
                    state = state,
                    actions = actions,
                    colors = colors,
                )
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

@Composable
private fun SettingsGroup(colors: ReadMoreConfigColors, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(composePanelShape())
            .background(colors.group)
            .padding(horizontal = AppDimens.readSettingsGroupPadding),
        content = content,
    )
}

/** 只展示已有功能入口，不为尚未接入的设置创建占位行。 */
@Composable
private fun InterfaceSettingsPage(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
    colors: ReadMoreConfigColors,
) {
    SettingsColumn {
        ReadMoreSectionLabel(stringResource(R.string.read_settings_shortcuts), colors)
        SettingsGroup(colors) {
            val links = listOf(
                ReadMoreConfigTab.PAGE to R.drawable.ic_auto_page,
                ReadMoreConfigTab.CONTENT to R.drawable.ic_chapter_list,
                ReadMoreConfigTab.FLOATING to R.drawable.ic_float_window,
            )
            links.forEachIndexed { index, (target, icon) ->
                if (index > 0) ReadMoreDivider(colors)
                ActionSettingRow(
                    title = stringResource(target.title),
                    icon = icon,
                    colors = colors,
                    onClick = { actions.onTabSelected(target) },
                )
            }
        }
        ReadMoreSectionLabel(stringResource(R.string.read_settings_tab_interface), colors)
        SettingsGroup(colors) {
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
        }
    }
}

@Composable
private fun FloatingSettingsPage(
    showColors: Boolean,
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
    colors: ReadMoreConfigColors,
) {
    SettingsColumn {
        SettingsGroup(colors) {
            if (showColors) {
                SwitchSettingRow(
                    title = stringResource(R.string.read_bar_style_follow_page),
                    checked = state.boolean(PreferKey.readBarStyleFollowPage),
                    colors = colors,
                    onCheckedChange = { actions.onBooleanChanged(PreferKey.readBarStyleFollowPage, it) },
                )
            } else {
                ChoiceSettingRow(
                    title = stringResource(R.string.read_catalog_style),
                    selectedValue = state.value(PreferKey.readCatalogStyle),
                    options = state.optionsOf(PreferKey.readCatalogStyle),
                    colors = colors,
                    onSelected = { actions.onValueChanged(PreferKey.readCatalogStyle, it) },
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
                ActionSettingRow(
                    title = stringResource(R.string.text_menu_config),
                    colors = colors,
                    onClick = { actions.onAction(ReadMoreConfigKeys.TEXT_MENU_CONFIG) },
                )
            }
        }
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
        SettingsGroup(colors) {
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
}

/** 正文页：排版、文字与图片。 */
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
        SettingsGroup(colors) {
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
        }
        ReadMoreSectionLabel(
            text = stringResource(R.string.read_settings_group_text_image),
            colors = colors,
        )
        SettingsGroup(colors) {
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
}

@Composable
private fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppDimens.screenPadding),
        content = content,
    )
}

/** 分组标题。 */
@Composable
private fun ReadMoreSectionLabel(text: String, colors: ReadMoreConfigColors) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = AppDimens.readSettingsGroupPadding,
                top = AppDimens.panelSpacing,
                bottom = AppDimens.panelTopPadding,
            ),
        color = colors.accent,
        style = lerp(MaterialTheme.typography.labelMedium, MaterialTheme.typography.labelLarge, 0.5f),
        fontWeight = FontWeight.SemiBold,
    )
}

/**
 * 开关行。
 *
 * 可点击热区放在整行（最小高度 49dp），开关本身传 `onCheckedChange = null`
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
            .heightIn(min = AppDimens.readSettingsRowMinHeight)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = colors.content,
            style = lerp(MaterialTheme.typography.bodyMedium, MaterialTheme.typography.bodyLarge, 0.5f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(AppDimens.panelHorizontalPadding))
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

/** 右侧值按内容收缩，长文案最多占约半行，给左侧标题留出空间。 */
private fun Modifier.limitSettingValue() = layout { measurable, constraints ->
    val limit = (constraints.maxWidth * AppDimens.READ_SETTINGS_VALUE_FRACTION).toInt()
    val value = measurable.measure(constraints.copy(maxWidth = limit.coerceAtLeast(constraints.minWidth)))
    layout(value.width, value.height) { value.placeRelative(0, 0) }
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
            .heightIn(min = AppDimens.readSettingsRowMinHeight)
            .clickable(role = Role.Button) { expanded = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = colors.content,
            style = lerp(MaterialTheme.typography.bodyMedium, MaterialTheme.typography.bodyLarge, 0.5f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .limitSettingValue()
                .padding(start = AppDimens.panelRowTitleSpacing)
                .heightIn(min = AppDimens.readSettingsRowMinHeight),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = selectedLabel,
                    modifier = Modifier.weight(1f, fill = false),
                    color = colors.secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(AppDimens.panelRowTitleSpacing))
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_right),
                    contentDescription = null,
                    modifier = Modifier.size(AppDimens.readSettingsChevron),
                    tint = colors.secondary,
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                shape = composePanelShape(),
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
                                style = lerp(MaterialTheme.typography.bodyMedium, MaterialTheme.typography.bodyLarge, 0.5f),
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
    icon: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.readSettingsRowMinHeight)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(AppDimens.readSettingsShortcutIcon),
                colorFilter = ColorFilter.tint(colors.secondary),
            )
            Spacer(Modifier.width(AppDimens.panelSpacing))
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = colors.content,
            style = lerp(MaterialTheme.typography.bodyMedium, MaterialTheme.typography.bodyLarge, 0.5f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                modifier = Modifier.limitSettingValue().padding(start = AppDimens.panelRowTitleSpacing),
                color = colors.secondary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(AppDimens.panelRowTitleSpacing))
        }
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            modifier = Modifier.size(AppDimens.readSettingsChevron),
            tint = colors.secondary,
        )
    }
}

/** 浮窗页的配色和布局分段。 */
@Composable
private fun ReadMoreConfigDock(
    modifier: Modifier = Modifier,
    selectedTab: ReadMoreConfigTab,
    colors: ReadMoreConfigColors,
    onSelected: (ReadMoreConfigTab) -> Unit,
) {
    val tabs = listOf(
        ReadMoreConfigTab.COLORS to stringResource(R.string.read_settings_colors),
        ReadMoreConfigTab.FLOATING to stringResource(R.string.read_settings_layout),
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(composePanelShape())
            .background(colors.group)
            .padding(AppDimens.panelRowTitleSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (tab, label) ->
            val isSelected = tab == selectedTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AppDimens.catalogTouchTarget)
                    .clip(composeActionShape())
                    .then(
                        if (isSelected) Modifier.background(colors.selected) else Modifier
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
                    color = if (isSelected) colors.content else colors.secondary,
                    style = lerp(MaterialTheme.typography.labelLarge, MaterialTheme.typography.titleMedium, 0.5f),
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ReadMoreDivider(colors: ReadMoreConfigColors) {
    HorizontalDivider(
        thickness = AppDimens.panelRowDividerThickness,
        color = colors.divider,
    )
}
