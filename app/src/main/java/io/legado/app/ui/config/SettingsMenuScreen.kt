package io.legado.app.ui.config

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.ui.theme.pageCardContainerColor

/**
 * 设置菜单里不属于 [ConfigTag] 的目标（独立 Activity）。
 *
 * 传枚举而不是直接传 Intent，是为了让这一页保持「只描述要做什么」，
 * 由宿主 Fragment 决定怎么落地。
 */
internal enum class SettingsMenuAction {
    STORAGE,
    ABOUT,
}

/**
 * 设置菜单（三级结构的中间层）。
 *
 * ## 为什么要有这一层
 *
 * 改造前「我的 → 设置」直接进 [OtherConfigFragment]（其它设置），而主题、封面、备份、
 * 精准管理各自挂在「我的」的不同位置——同一批配置散在两个层级里，入口既不好找，
 * 也无法像 NG 那样先给用户一个总览。这里按 NG `SettingsMenuScreen` 的形态收拢：
 * 一级「我的」→ 二级本页 → 三级各具体设置页。
 *
 * 分组顺序与 NG 一致（外观 → 界面 → 内容 → 数据 → 维护）。
 *
 * 「界面布局」「通用」两页是 2026-11-13 从 [OtherConfigFragment] 的
 * `pref_config_other.xml` 里按 section 拆出来的（见 [OtherConfigSection]）：同一份
 * XML 服务两页，运行时摘掉不属于本页的顶层节点，不复制第二份——否则上游往
 * preference 里加一项，两页必然一边有一边漏。
 *
 * NG 的「高级」「规则」在本仓仍是「通用」页里的 preference 分组，暂不单列：
 * 这些项没有独立页面的骨架，硬拆会凭空多出空页。
 *
 * 行高 60dp、整行可点、图标底色取主色 12% —— 与订阅源管理行同一套紧凑语言，
 * 但点击热区仍远高于 accessibility §15.3 的 48dp 下限。
 *
 * @param onOpenConfig 打开某一级 [ConfigTag] 页（由 ConfigActivity 替换 Fragment）
 * @param onOpenActivity 打开独立 Activity 页面
 */
@Composable
internal fun SettingsMenuScreen(
    modifier: Modifier = Modifier,
    onOpenConfig: (String) -> Unit,
    onOpenActivity: (SettingsMenuAction) -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsGroup {
            SettingsRow(
                iconRes = R.drawable.ic_cfg_theme,
                title = stringResource(R.string.theme_setting),
                summary = stringResource(R.string.theme_setting_s),
                onClick = { onOpenConfig(ConfigTag.THEME_CONFIG) },
            )
            SettingsRow(
                // 图标借 NG 的「界面」字形：本仓没有专门的布局图标
                iconRes = R.drawable.ic_interface_setting,
                title = stringResource(R.string.interface_layout),
                summary = stringResource(R.string.interface_layout_summary),
                onClick = { onOpenConfig(ConfigTag.INTERFACE_CONFIG) },
            )
            SettingsRow(
                iconRes = R.drawable.ic_image,
                title = stringResource(R.string.cover_config),
                summary = stringResource(R.string.cover_config_summary),
                onClick = { onOpenConfig(ConfigTag.COVER_CONFIG) },
            )
            SettingsRow(
                iconRes = R.drawable.ic_settings,
                title = stringResource(R.string.settings_general),
                summary = stringResource(R.string.settings_general_summary),
                onClick = { onOpenConfig(ConfigTag.GENERAL_CONFIG) },
            )
            SettingsRow(
                iconRes = R.drawable.ic_backup,
                title = stringResource(R.string.backup_restore),
                summary = stringResource(R.string.backup_restore_summary),
                onClick = { onOpenConfig(ConfigTag.BACKUP_CONFIG) },
            )
            // AI 设置：ConfigActivity 早就注册了 AI_CONFIG、AiConfigScreen 也早已成型，
            // 但设置菜单里一直缺这一行，导致用户在整个 App 里找不到 AI 功能入口
            // （用户反馈「AI 功能在哪？」的真实原因）。
            // 图标复用 ic_interface_setting：本仓没有专用的 AI 字形，
            // 与上面「界面布局」借同一个图标的处理口径一致。
            SettingsRow(
                iconRes = R.drawable.ic_interface_setting,
                title = stringResource(R.string.ai_setting),
                summary = stringResource(R.string.ai_setting_summary),
                onClick = { onOpenConfig(ConfigTag.AI_CONFIG) },
            )
            SettingsRow(
                iconRes = R.drawable.ic_cfg_source,
                title = stringResource(R.string.precise_manage),
                summary = stringResource(R.string.precise_manage_summary),
                showDivider = false,
                onClick = { onOpenConfig(ConfigTag.PRECISE_MANAGE) },
            )
        }
        SettingsGroup {
            SettingsRow(
                iconRes = R.drawable.ic_storage_black_24dp,
                title = stringResource(R.string.storage_manage),
                summary = stringResource(R.string.storage_manage_summary),
                onClick = { onOpenActivity(SettingsMenuAction.STORAGE) },
            )
            SettingsRow(
                iconRes = R.drawable.ic_help,
                title = stringResource(R.string.about),
                // 版本号当副行：设这一层就是「总览」，用户不必再进关于页才知道版本
                summary = BuildConfig.VERSION_NAME,
                showDivider = false,
                onClick = { onOpenActivity(SettingsMenuAction.ABOUT) },
            )
        }
    }
}

/** 一组设置项共用一张圆角卡片，行与行之间只留一条内缩分隔线。 */
@Composable
private fun SettingsGroup(
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(pageCardContainerColor()),
        content = content,
    )
}

@Composable
private fun SettingsRow(
    iconRes: Int,
    title: String,
    summary: String,
    onClick: () -> Unit,
    showDivider: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = summary,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp),
        )
    }
    if (showDivider) {
        HorizontalDivider(
            modifier = Modifier.padding(start = 62.dp, end = 14.dp),
            thickness = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
    }
}