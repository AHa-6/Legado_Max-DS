package io.legado.app.ui.book.read.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor

/**
 * 引擎 / 音色选择卡（NG 的整卡选择、单一语义节点）。
 *
 * [onPreview] 不为空时右侧多一个试听按钮：这是第 6 项要求的核心交互——
 * 从「看名字猜音色」变成「点一下听」。按钮与整卡选择是两个独立语义节点，
 * 因此播放键要放在 `selectable` 之外，否则点试听会被整卡选中吞掉。
 *
 * 试听态直接画在按钮上（转圈 / 停止），不再另起 Toast 或对话框：
 * 用户点了之后视线就在那一格上，反馈必须落在这里。
 */
@Composable
internal fun TtsEnginePickerCard(
    modifier: Modifier = Modifier,
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    previewState: VoicePreviewState = VoicePreviewState.IDLE,
    onPreview: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = composePanelShape(),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else pageCardContainerColor(),
        border = BorderStroke(
            AppDimens.panelRowDividerThickness,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = AppDimens.panelRowMinHeight)
                .padding(
                    start = AppDimens.panelRowHorizontalPadding,
                    end = if (onPreview != null) AppDimens.manageActionSpacing
                    else AppDimens.panelRowHorizontalPadding,
                    top = AppDimens.panelRowVerticalPadding,
                    bottom = AppDimens.panelRowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AppDimens.bookInfoTouchTarget)
                    .wrapContentHeight()
                    .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (detail.isNotBlank()) {
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                RadioButton(selected = selected, onClick = null, enabled = enabled)
            }
            if (onPreview != null) {
                VoicePreviewButton(state = previewState, onClick = onPreview, enabled = enabled)
            }
        }
    }
}

/**
 * 试听按钮：三态一钮。
 *
 * IDLE 播放图标 / LOADING 转圈 / PLAYING 停止图标。
 * 命中区固定 48dp（外层 Box），视觉图标 24dp——试听是高频操作，
 * 尤其音色列表一屏十几行，小热区会频繁点错相邻行。
 */
@Composable
private fun VoicePreviewButton(
    state: VoicePreviewState,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val description = stringResource(
        if (state == VoicePreviewState.PLAYING) R.string.tts_preview_stop
        else if (state == VoicePreviewState.LOADING) R.string.tts_preview_loading
        else R.string.tts_preview_play
    )
    Box(
        modifier = Modifier.size(AppDimens.bookInfoTouchTarget),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
            when (state) {
                VoicePreviewState.LOADING -> CircularProgressIndicator(
                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                    strokeWidth = AppDimens.shelfLoadingStrokeWidth,
                    color = MaterialTheme.colorScheme.primary,
                )

                VoicePreviewState.PLAYING -> Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = description,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                )

                VoicePreviewState.IDLE -> Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = description,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                )
            }
        }
    }
}