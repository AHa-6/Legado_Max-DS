package io.legado.app.ui.book.read.config

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens

/** 页面级交叉淡入使用项目 450ms 档位。 */
private const val PAGE_CROSSFADE_MS = 450

/**
 * 听书播放器主界面。
 *
 * 结构对齐 NG 的 `ReadAloudPlayerScreen`，状态仍用蝶书自己的 [ReadAloudPlayerState]
 * （服务快照 + Repository 查询），不引入 NG 的 UiState / Action 体系：
 *
 * ```
 * Surface(黑底)
 *  └─ Box
 *      ├─ 背景层：模糊封面 + 竖向/横向压暗
 *      ├─ 内容层：Crossfade(封面页 / 正文页) + 控制区
 *      └─ 顶栏浮层（圆钮压在封面之上，不占内容高度）
 * ```
 *
 * 顶栏**浮层**而不是 Column 首行：旧实现把顶栏放在第一行，封面被整体下推、
 * 顶部露出一条纯背景色带，沉浸感就是从这里漏掉的。
 *
 * 分栏（平板横屏）时两页同屏：不再显示页面指示器，也不响应横向翻页。
 */
@Composable
internal fun ReadAloudPlayerScreen(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    ReadAloudImmersiveTheme(playerState.coverPath, playerState.sourceOrigin) {
        val immersiveContext = LocalReadAloudImmersiveContext.current
        SideEffect { immersiveContext?.bindBook(playerState) }
        ReadAloudPlayerContent(modifier, playerState, onAction)
    }
}

@Composable
private fun ReadAloudPlayerContent(
    modifier: Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues()
        .calculateBottomPadding().coerceAtLeast(AppDimens.bookInfoSmallSpacing)
    // 分栏判定读配置里的屏幕尺寸：顶栏指示器、内容上边距都依赖它，
    // 用 BoxWithConstraints 要先等一帧测量结果，会看到指示器闪一下再消失。
    val twoPane = configuration.screenWidthDp >= 840 &&
        configuration.screenHeightDp >= 480 &&
        configuration.screenWidthDp > configuration.screenHeightDp
    // 短屏：高度不足 640dp 时收起作者名与摘要卡的多行正文
    val dense = configuration.screenHeightDp < 640
    val contentTop = statusBarTop + AppDimens.playerTopBarTopPadding + AppDimens.playerTopBarTouchSize
    // 手势阈值在这里按 density 换算后传进 Modifier：Modifier 工厂不是 @Composable，
    // 读不了 LocalDensity；放在这里还保证转屏/改字体后不会用到旧阈值。
    val swipeThreshold = with(LocalDensity.current) { AppDimens.bookInfoTouchTarget.toPx() }
    val collapseThreshold = with(LocalDensity.current) { AppDimens.playerTopBarTouchSize.toPx() }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = LocalReadAloudImmersiveColors.current.background,
    ) {
        Box(modifier = Modifier.fillMaxSize().eInkGrayscale()) {
            ReadAloudPlayerBackdrop(playerState = playerState)
            Column(modifier = Modifier.fillMaxSize().padding(bottom = navBarBottom)) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(
                            if (twoPane) Modifier else Modifier.readAloudPageSwipe(
                                page = playerState.page,
                                thresholdPx = swipeThreshold,
                                onAction = onAction,
                            )
                        ),
                ) {
                    if (twoPane) {
                        ReadAloudPlayerTwoPane(
                            playerState = playerState,
                            onAction = onAction,
                            topPadding = contentTop,
                        )
                    } else {
                        Crossfade(
                            targetState = playerState.page,
                            animationSpec = tween(durationMillis = PAGE_CROSSFADE_MS),
                            label = "readAloudPlayerPage",
                        ) { page ->
                            val padding = PaddingValues(
                                start = AppDimens.playerContentHorizontalPadding,
                                top = contentTop,
                                end = AppDimens.playerContentHorizontalPadding,
                                bottom = AppDimens.bookInfoSectionSpacing,
                            )
                            when (page) {
                                ReadAloudPlayerPage.COVER -> ReadAloudPlayerCoverPage(
                                    playerState = playerState,
                                    contentPadding = padding,
                                    dense = dense,
                                )

                                ReadAloudPlayerPage.TEXT -> ReadAloudPlayerTextPage(
                                    playerState = playerState,
                                    contentPadding = padding,
                                    onAction = onAction,
                                )
                            }
                        }
                    }
                }
                ReadAloudPlayerControls(
                    modifier = Modifier.padding(
                        start = AppDimens.playerContentHorizontalPadding,
                        end = AppDimens.playerContentHorizontalPadding,
                        bottom = AppDimens.bookInfoSmallSpacing,
                    ),
                    playerState = playerState,
                    onAction = onAction,
                )
            }
            // 顶栏浮在最上：圆钮压在背景与封面之上，只有它自己不透明
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = statusBarTop + AppDimens.playerTopBarTopPadding),
            ) {
                ReadAloudPlayerTopBar(
                    modifier = Modifier.readAloudHeaderCollapse(thresholdPx = collapseThreshold) {
                        onAction(ReadAloudPlayerAction.Command.MINIMIZE)
                    },
                    playerState = playerState,
                    showPageIndicator = !twoPane,
                    onAction = onAction,
                )
            }
        }
    }
}

/**
 * 双栏（平板横屏）：左封面、右正文，控制区在下方通栏。
 *
 * 左右 0.42 : 0.58：控制区通栏后正文栏比封面栏更宽，长段落每行字数才落在易读区间。
 * 分栏时不显示摘要卡——右栏正文本身就是摘要。
 */
@Composable
private fun ReadAloudPlayerTwoPane(
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
    topPadding: Dp,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding, bottom = AppDimens.bookInfoSectionSpacing),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.playerContentHorizontalPadding),
    ) {
        ReadAloudPlayerCoverPage(
            modifier = Modifier.weight(0.42f),
            playerState = playerState,
            contentPadding = PaddingValues(horizontal = AppDimens.playerContentHorizontalPadding),
            dense = true,
        )
        ReadAloudPlayerTextPage(
            modifier = Modifier.weight(0.58f),
            playerState = playerState,
            contentPadding = PaddingValues(end = AppDimens.playerContentHorizontalPadding),
            onAction = onAction,
        )
    }
}