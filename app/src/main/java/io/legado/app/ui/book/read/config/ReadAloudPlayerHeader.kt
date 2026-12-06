package io.legado.app.ui.book.read.config

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens

/**
 * 播放器顶栏：左上收起、中央页面指示器、右上更多。
 *
 * 与旧实现的区别：旧版把「朗读」标题写在正中，还挂了一条下拉手势命中区；
 * 沉浸式播放器不需要标题（书名在封面页正中已经写了），中间那一格留给页面指示器，
 * 用户才能看出「封面 / 正文」是两页可滑动的。
 */
@Composable
internal fun ReadAloudPlayerTopBar(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    showPageIndicator: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth().height(AppDimens.playerTopBarTouchSize)) {
        PlayerTopBarButton(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = AppDimens.playerTopBarHorizontalPadding),
            icon = Icons.Rounded.KeyboardArrowDown,
            // 收起而不是"关闭"：播放在后台服务里继续，这个按钮只是把页面藏起来
            description = stringResource(R.string.read_aloud_player_minimize),
            onClick = { onAction(Command.MINIMIZE) },
        )
        if (showPageIndicator) {
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.playerPageIndicatorSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReadAloudPlayerPage.entries.forEach { page ->
                    val selected = page == playerState.page
                    Box(
                        modifier = Modifier
                            .width(
                                if (selected) AppDimens.playerPageIndicatorWidthSelected
                                else AppDimens.playerPageIndicatorWidth
                            )
                            .height(AppDimens.playerPageIndicatorHeight)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(
                                ReadAloudPlayerColors.onSurface.copy(alpha = if (selected) 0.82f else 0.28f)
                            ),
                    )
                }
            }
        }
        PlayerTopBarButton(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = AppDimens.playerTopBarHorizontalPadding),
            icon = Icons.Rounded.MoreHoriz,
            description = stringResource(R.string.more),
            onClick = { onAction(Command.MORE) },
        )
    }
}

/**
 * 顶栏圆钮。
 *
 * 视觉圆是 38dp 玻璃球，外层用 48dp 的透明命中框接收点击：
 * 直接把热区做成 38dp 时，`minimumInteractiveComponentSize` 会被外层 `size()` 固定住，
 * 实测就是 38dp 的可点范围，单手点按时很容易点空。
 */
@Composable
private fun PlayerTopBarButton(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(AppDimens.playerTopBarTouchSize)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        PlayerCircleGlass(modifier = Modifier) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = description,
                    tint = ReadAloudPlayerColors.onSurface,
                    modifier = Modifier.size(AppDimens.playerTopBarIconSize),
                )
            }
        }
    }
}

/**
 * 封面页 / 正文页的横向翻页手势。
 *
 * 只在「未分栏」时挂上（分栏时两页同屏，没有翻页概念）。
 * 只记录水平位移、不消费事件，因此正文列表仍能正常纵向滚动；
 * 阈值由调用方按 density 换算后传入，避免在 Modifier 里读 CompositionLocal。
 */
internal fun Modifier.readAloudPageSwipe(
    page: ReadAloudPlayerPage,
    thresholdPx: Float,
    onAction: (ReadAloudPlayerAction) -> Unit,
): Modifier = pointerInput(page, thresholdPx) {
    var horizontal = 0f
    detectHorizontalDragGestures(
        onDragStart = { horizontal = 0f },
        onDragCancel = { horizontal = 0f },
        onDragEnd = {
            when {
                horizontal < -thresholdPx && page == ReadAloudPlayerPage.COVER -> {
                    onAction(ReadAloudPlayerAction.SelectPage(ReadAloudPlayerPage.TEXT))
                }

                horizontal > thresholdPx && page == ReadAloudPlayerPage.TEXT -> {
                    onAction(ReadAloudPlayerAction.SelectPage(ReadAloudPlayerPage.COVER))
                }
            }
            horizontal = 0f
        },
    ) { _, amount -> horizontal += amount }
}

/**
 * 顶栏的下拉收起手势。
 *
 * 单独挂在顶栏条上而不是整页：整页挂竖向拖动会和正文档的滚动抢事件，
 * 也容易把「想滚动正文」误判成「想收起播放器」。
 */
internal fun Modifier.readAloudHeaderCollapse(
    thresholdPx: Float,
    onCollapse: () -> Unit,
): Modifier = pointerInput(thresholdPx) {
    var distance = 0f
    detectVerticalDragGestures(
        onDragStart = { distance = 0f },
        onVerticalDrag = { _, amount -> distance += amount },
        onDragEnd = { if (distance > thresholdPx) onCollapse() },
    )
}