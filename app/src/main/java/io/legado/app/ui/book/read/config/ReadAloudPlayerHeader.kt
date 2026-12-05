package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Subject
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import io.legado.app.R
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

@Composable
internal fun ReadAloudPlayerHeader(
    modifier: Modifier = Modifier,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val latestOnAction by rememberUpdatedState(onAction)
    val collapseDistance = with(LocalDensity.current) { (AppDimens.bookInfoTouchTarget * 2).toPx() }
    Row(
        modifier = modifier.fillMaxWidth()
            // 下拉收起只响应顶栏的竖向手势，不抢时间条和正文列表的拖动。
            .pointerInput(collapseDistance) {
                var distance = 0f
                detectVerticalDragGestures(
                    onDragStart = { distance = 0f },
                    onVerticalDrag = { _, amount -> distance += amount },
                    onDragEnd = { if (distance > collapseDistance) latestOnAction(Command.MINIMIZE) },
                )
            }
            .padding(horizontal = AppDimens.manageActionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { onAction(Command.MINIMIZE) }, modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
            Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.read_aloud_player_minimize))
        }
        Text(
            text = stringResource(R.string.read_aloud),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = { onAction(Command.MORE) }, modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.setting))
        }
    }
}

@Composable
internal fun ReadAloudPlayerPages(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().selectableGroup()
            .padding(horizontal = AppDimens.panelRowHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
    ) {
        ReadAloudPlayerPageTab(
            modifier = Modifier.weight(1f),
            page = ReadAloudPlayerPage.COVER,
            icon = Icons.Rounded.MenuBook,
            label = stringResource(R.string.img_cover),
            selectedPage = playerState.page,
            onAction = onAction,
        )
        ReadAloudPlayerPageTab(
            modifier = Modifier.weight(1f),
            page = ReadAloudPlayerPage.TEXT,
            icon = Icons.Rounded.Subject,
            label = stringResource(R.string.read_aloud_player_text),
            selectedPage = playerState.page,
            onAction = onAction,
        )
    }
}

@Composable
private fun ReadAloudPlayerPageTab(
    modifier: Modifier = Modifier,
    page: ReadAloudPlayerPage,
    icon: ImageVector,
    label: String,
    selectedPage: ReadAloudPlayerPage,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val selected = page == selectedPage
    val colors = MaterialTheme.colorScheme
    val contentColor = if (selected) colors.primary else colors.onSurfaceVariant
    Surface(modifier = modifier, color = colors.surfaceContainer, shape = composeActionShape()) {
        Row(
            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)
                .selectable(selected, role = Role.Tab, onClick = { onAction(ReadAloudPlayerAction.SelectPage(page)) })
                .padding(horizontal = AppDimens.manageCardPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(icon, null, Modifier.size(AppDimens.panelRowIconSize), colorFilter = ColorFilter.tint(contentColor))
            Text(label, style = MaterialTheme.typography.labelLarge, color = contentColor)
        }
    }
}