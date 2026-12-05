package io.legado.app.ui.book.read.config

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import io.legado.app.ui.theme.AppDimens

/** NG 的封面/文本与控制坞分区；颜色、圆角和字体继续消费蝶书主题。 */
@Composable
internal fun ReadAloudPlayerScreen(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier.fillMaxSize(), color = colors.surface) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface)))
                .statusBarsPadding().navigationBarsPadding(),
        ) {
            // 横屏/分屏的短窗口允许整页滚动，避免固定控制坞把文本压到零高度。
            val shortWindow = maxHeight < AppDimens.bookInfoCoverWidth * 5f * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val twoPane = maxWidth >= AppDimens.bookInfoCoverWidth * 6f && !shortWindow
            Column(modifier = Modifier.fillMaxSize()) {
                ReadAloudPlayerHeader(onAction = onAction)
                ReadAloudPlayerPages(playerState = playerState, onAction = onAction)
                if (shortWindow) {
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                            .padding(horizontal = AppDimens.panelRowHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing),
                    ) {
                        ReadAloudModePicker(
                            multiVoice = playerState.multiVoice,
                            enabled = playerState.hasBook && !playerState.modeChanging,
                            multiVoiceSupported = playerState.multiVoiceSupported,
                            onModeChange = { onAction(ReadAloudPlayerAction.SelectMode(it)) },
                        )
                        ReadAloudPlayerScene(
                            modifier = Modifier.height(AppDimens.bookInfoCoverWidth * 2f),
                            playerState = playerState,
                            onAction = onAction,
                        )
                        ReadAloudPlayerControls(playerState = playerState, onAction = onAction)
                    }
                } else if (twoPane) {
                    Row(
                        modifier = Modifier.weight(1f).padding(AppDimens.panelRowHorizontalPadding),
                        horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowHorizontalPadding),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            ReadAloudModePicker(
                                multiVoice = playerState.multiVoice,
                                enabled = playerState.hasBook && !playerState.modeChanging,
                                multiVoiceSupported = playerState.multiVoiceSupported,
                                onModeChange = { onAction(ReadAloudPlayerAction.SelectMode(it)) },
                            )
                            ReadAloudPlayerScene(
                                modifier = Modifier.weight(1f),
                                playerState = playerState,
                                onAction = onAction,
                            )
                        }
                        ReadAloudPlayerControls(
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            playerState = playerState,
                            onAction = onAction,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.weight(1f)
                            .padding(horizontal = AppDimens.panelRowHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
                    ) {
                        ReadAloudModePicker(
                            multiVoice = playerState.multiVoice,
                            enabled = playerState.hasBook && !playerState.modeChanging,
                            multiVoiceSupported = playerState.multiVoiceSupported,
                            onModeChange = { onAction(ReadAloudPlayerAction.SelectMode(it)) },
                        )
                        ReadAloudPlayerScene(
                            modifier = Modifier.weight(1f),
                            playerState = playerState,
                            onAction = onAction,
                        )
                        ReadAloudPlayerControls(playerState = playerState, onAction = onAction)
                    }
                }
            }
        }
    }
}