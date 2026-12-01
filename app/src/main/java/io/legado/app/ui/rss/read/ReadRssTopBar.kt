package io.legado.app.ui.rss.read

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.ui.theme.pageTopBarColors
import io.legado.app.ui.widget.components.NgActionMenu
import io.legado.app.ui.widget.components.NgMenuDivider
import io.legado.app.ui.widget.components.NgMenuRow

/**
 * 阅读订阅源页顶栏（点开某个订阅源之后的那一页）。
 *
 * ## 为什么重写而不是继续用 `TitleBar`
 *
 * 这一页原来挂的是 XML 里的自定义 `io.legado.app.ui.widget.TitleBar`，走的是
 * AppCompat `Toolbar` + `R.menu.rss_read` 的组合：`wrap_content` 高度按
 * `actionBarSize`（56dp）自量、标题左对齐、`always` 的图标挤在右侧、其余收进
 * AppCompat 的 overflow 弹窗。用户实机反馈这一页顶栏「跟别处不一个尺寸」，并要求
 * 以后一律照着 NG 的尺寸手感走。
 *
 * NG 对应的实现是 `ReadRssScreen` + `RssPageScaffold`/`RssPageTopBar`（Compose），
 * 形态与本仓其他 Compose 顶栏不一样——是**通栏**一条，不是悬浮卡片：
 *
 * ```
 * Column(fillMaxWidth, background(顶栏底色), statusBarsPadding)
 *   └─ Box(fillMaxWidth, height(44dp), padding(horizontal = 6dp, vertical = 2dp))
 *        ├─ 返回（40dp 槽，居中图标 24dp）
 *        ├─ 标题（居中，16sp SemiBold，两侧让位 (2×40 + 4)dp）
 *        └─ Row(右侧)：第一个动作直显（40dp 槽）+ 网格菜单钮 → 展开式下拉菜单
 * ```
 *
 * 阅读页主体是通栏 WebView，顶栏若做成列表页那种悬浮卡片，会在卡片四角与状态栏之间
 * 露出一条页面底色，和网页内容断开；这里照 NG 用通栏。
 *
 * ## 直显哪个动作
 *
 * 严格照 NG：**第一个动作直显**（这里是刷新），其余全部进网格菜单。NG 的
 * `RssPageTopBar` 就是 `endActionSlotCount = 2`（1 个动作 + 菜单钮），标题让位量
 * 也按这个槽位数算。[ActionSlotCount] 改大改小会同时改到标题的左右内缩。
 *
 * ## 状态栏图标
 *
 * 这一页原来由 `TitleBar.applyTopBarConfig()` 顺手把状态栏图标刷成与顶栏内容色同向。
 * 换掉 TitleBar 后这条链路断了，所以这里按 [io.legado.app.ui.theme.PageTopBarColors.contentColor]
 * 的亮度自己设一次 `isAppearanceLightStatusBars`——顶栏是浅色（含浅色壁纸合成后偏亮）时
 * 状态栏用深色图标，反之用浅色。
 *
 * @param modifier Modifier（structure.md §3.1：永远是第一个参数）
 * @param title 当前标题，随网页 `onPageFinished` 更新
 * @param starred 当前文章是否已收藏（决定星标图标与文案）
 * @param starVisible 当前是否有可收藏的文章（纯网页 / 尚未解析出文章时为 false）
 * @param ttsPlaying 朗读是否正在播放（决定音量/停止图标与文案）
 * @param loginVisible 当前源是否配置了登录地址（决定是否露出「登录」行）
 * @param onBack 返回，接 `onBackPressedDispatcher`：网页有历史时先退网页
 * @param onAction 动作回调，参数是 `R.id.menu_*`，与 [ReadRssActivity.onTopBarAction] 对应
 */
@Composable
internal fun ReadRssTopBar(
    modifier: Modifier = Modifier,
    title: String,
    starred: Boolean,
    starVisible: Boolean,
    ttsPlaying: Boolean,
    loginVisible: Boolean,
    onBack: () -> Unit,
    onAction: (Int) -> Unit,
) {
    val colors = pageTopBarColors()
    val contentColor = colors.contentColor
    var menuExpanded by remember { mutableStateOf(false) }

    ApplyStatusBarIconTint(contentColor)

    val titleInset = AppDimens.readRssTopBarActionSlot * ActionSlotCount +
        AppDimens.readRssTopBarTitleGap

    Column(
        modifier = modifier
            // 背景先于 statusBarsPadding：顶栏底色要盖住状态栏区域，与原来 opaque 的 TitleBar 一致
            .pageTopBarBackground(colors)
            .statusBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(AppDimens.readRssTopBarHeight)
                .padding(
                    horizontal = AppDimens.readRssTopBarHorizontalPadding,
                    vertical = AppDimens.readRssTopBarVerticalPadding,
                ),
        ) {
            NgTopBarIcon(
                iconRes = R.drawable.ic_arrow_back,
                contentDescription = stringResource(R.string.back),
                tint = contentColor,
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = title,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = titleInset),
                color = contentColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Row(modifier = Modifier.align(Alignment.CenterEnd)) {
                NgTopBarIcon(
                    iconRes = R.drawable.ic_refresh_black_24dp,
                    contentDescription = stringResource(R.string.refresh),
                    tint = contentColor,
                    onClick = { onAction(R.id.menu_rss_refresh) },
                )
                Box {
                    NgTopBarIcon(
                        iconRes = R.drawable.ic_rss_menu_grid,
                        contentDescription = stringResource(R.string.more_menu),
                        tint = contentColor,
                        onClick = { menuExpanded = true },
                    )
                    NgActionMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        // 收藏：只在能收藏（已解析出文章）时露出，与原来 menu_rss_star 的 isVisible 同语义
                        if (starVisible) {
                            NgMenuRow(
                                text = stringResource(
                                    if (starred) R.string.in_favorites else R.string.out_favorites,
                                ),
                                iconRes = if (starred) R.drawable.ic_star else R.drawable.ic_star_border,
                                onClick = {
                                    menuExpanded = false
                                    onAction(R.id.menu_rss_star)
                                },
                            )
                        }
                        NgMenuRow(
                            text = stringResource(R.string.share),
                            iconRes = R.drawable.ic_share,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_share_it)
                            },
                        )
                        NgMenuRow(
                            text = stringResource(
                                if (ttsPlaying) R.string.aloud_stop else R.string.read_aloud,
                            ),
                            iconRes = if (ttsPlaying) {
                                R.drawable.ic_stop_black_24dp
                            } else {
                                R.drawable.ic_volume_up
                            },
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_aloud)
                            },
                        )
                        // 登录：与原来 onMenuOpened 里按 loginUrl 判空同语义
                        if (loginVisible) {
                            NgMenuRow(
                                text = stringResource(R.string.login),
                                iconRes = R.drawable.ic_lock_outline,
                                onClick = {
                                    menuExpanded = false
                                    onAction(R.id.menu_login)
                                },
                            )
                        }
                        NgMenuDivider()
                        NgMenuRow(
                            text = stringResource(R.string.query_content),
                            iconRes = R.drawable.ic_search,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_rss_search)
                            },
                        )
                        NgMenuRow(
                            text = stringResource(R.string.read_record),
                            iconRes = R.drawable.ic_history,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_read_record)
                            },
                        )
                        NgMenuRow(
                            text = stringResource(R.string.edit_source),
                            iconRes = R.drawable.ic_edit,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_edit_source)
                            },
                        )
                        NgMenuDivider()
                        NgMenuRow(
                            text = stringResource(R.string.open_in_browser),
                            iconRes = R.drawable.ic_web_outline,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_browser_open)
                            },
                        )
                        NgMenuRow(
                            text = stringResource(R.string.view_cookie),
                            iconRes = R.drawable.ic_link,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_view_cookie)
                            },
                        )
                        NgMenuRow(
                            text = stringResource(R.string.web_debug),
                            iconRes = R.drawable.ic_bug_report,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_web_debug)
                            },
                        )
                        NgMenuDivider()
                        NgMenuRow(
                            text = stringResource(R.string.log),
                            iconRes = R.drawable.ic_code,
                            onClick = {
                                menuExpanded = false
                                onAction(R.id.menu_log)
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 顶栏动作槽：40dp 见方、图标 24dp 居中，形态照 NG `RssToolbarIconButton`。
 *
 * 这里没有像 `AppPageCompactTopBar` 那样把命中区撑到 48dp——NG 这一页的行高只有 44dp，
 * 槽位本身就是 40dp，用户要求「点击区域模仿 NG」，撑到 48dp 反而会顶破行高。
 */
@Composable
private fun NgTopBarIcon(
    modifier: Modifier = Modifier,
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(AppDimens.readRssTopBarActionSlot)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * 让状态栏图标与顶栏内容色同向。
 *
 * 换掉 `TitleBar` 后，原来由 `TitleBar.applyTopBarConfig()` 顺带完成的
 * 「浅色顶栏 → 深色状态栏图标」这条链路不存在了，必须在这里补上：否则浅色顶栏下
 * 状态栏会留着深色底 + 白色图标（或反之），与页面顶部形成第二块颜色。
 */
@Composable
private fun ApplyStatusBarIconTint(contentColor: Color) {
    val view = LocalView.current
    val lightStatusBar = contentColor.luminance() > 0.5f
    SideEffect {
        val activity = view.context as? Activity ?: return@SideEffect
        // 只改状态栏：导航栏底色由 BaseActivity.upNavigationBarColor 按主题设定，
        // 这里跟着顶栏刷会把导航栏图标与它自己的底色弄反（深底深图标）。
        WindowInsetsControllerCompat(activity.window, view)
            .isAppearanceLightStatusBars = lightStatusBar
    }
}

/**
 * 右侧占用的槽位数：1 个直显动作 + 1 个网格菜单钮。
 *
 * 标题的左右内缩按它算（`槽位 × 40dp + 4dp`），所以这里必须与上面 `Row` 里的按钮
 * 数量保持一致，不能只改一边。
 */
private const val ActionSlotCount = 2
