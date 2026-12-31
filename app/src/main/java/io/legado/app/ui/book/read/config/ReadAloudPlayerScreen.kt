package io.legado.app.ui.book.read.config

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.AppDimens

private const val PAGE_CROSSFADE_MS = 450

/** 书页与阅读台分开排布；横屏并排，播放状态与命令仍由原宿主持有。 */
@Composable
internal fun ReadAloudPlayerScreen(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    ReadAloudImmersiveTheme(playerState.coverPath, playerState.sourceOrigin) {
        val context = LocalReadAloudImmersiveContext.current
        SideEffect { context?.bindBook(playerState) }
        val configuration = LocalConfiguration.current
        val sideBySide = configuration.screenWidthDp >= 600 &&
            configuration.screenWidthDp > configuration.screenHeightDp
        val threshold = with(LocalDensity.current) { AppDimens.bookInfoTouchTarget.toPx() }
        Surface(modifier = modifier.fillMaxSize(), color = LocalReadAloudImmersiveColors.current.background) {
            Box(Modifier.fillMaxSize()) {
                ReadAloudPlayerBackdrop()
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    ReadAloudPlayerTopBar(
                        modifier = Modifier.readAloudHeaderCollapse(threshold) {
                            onAction(ReadAloudPlayerAction.Command.MINIMIZE)
                        },
                        playerState = playerState,
                        showPageIndicator = true,
                        onAction = onAction,
                    )
                    if (sideBySide) {
                        Row(Modifier.weight(1f).fillMaxWidth()
                            .padding(horizontal = AppDimens.playerContentHorizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(AppDimens.playerContentHorizontalPadding)) {
                            ReadAloudPlayerPages(Modifier.weight(1f), playerState, threshold, onAction)
                            ReadAloudPlayerControls(
                                modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                                playerState = playerState,
                                onAction = onAction,
                            )
                        }
                    } else {
                        ReadAloudPlayerPages(Modifier.weight(1f).padding(horizontal = AppDimens.playerContentHorizontalPadding),
                            playerState, threshold, onAction)
                        ReadAloudPlayerControls(
                            modifier = Modifier.heightIn(max = configuration.screenHeightDp.dp * AppDimens.PLAYER_CONTROLS_HEIGHT_FRACTION)
                                .verticalScroll(rememberScrollState()).padding(horizontal = AppDimens.playerContentHorizontalPadding,
                                vertical = AppDimens.bookInfoSectionSpacing),
                            playerState = playerState,
                            onAction = onAction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadAloudPlayerPages(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    threshold: Float,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Crossfade(
        targetState = playerState.page,
        modifier = modifier.fillMaxSize().readAloudPageSwipe(playerState.page, threshold, onAction),
        animationSpec = tween(PAGE_CROSSFADE_MS),
        label = "readAloudBookPage",
    ) { page ->
        when (page) {
            ReadAloudPlayerPage.COVER -> ReadAloudPlayerCoverPage(
                playerState = playerState,
                contentPadding = PaddingValues(vertical = AppDimens.bookInfoSpacing),
                dense = LocalConfiguration.current.screenHeightDp < 640,
            )
            ReadAloudPlayerPage.TEXT -> ReadAloudPlayerTextPage(
                playerState = playerState,
                contentPadding = PaddingValues(vertical = AppDimens.bookInfoSectionSpacing),
                onAction = onAction,
            )
        }
    }
}
