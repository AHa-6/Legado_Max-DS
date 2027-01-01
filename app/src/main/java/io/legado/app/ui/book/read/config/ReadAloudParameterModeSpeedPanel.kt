package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

@Composable
internal fun ReadAloudParameterModePanel(
    modifier: Modifier = Modifier,
    state: ReadAloudParameterState,
    onMode: (Boolean) -> Unit,
    onEngine: () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
    ) {
        ReadAloudParameterChoice(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.tts_parameters_v10_single),
            selected = !state.multiVoice,
            enabled = !state.submitting && !state.modeChanging,
            onSelect = { if (ReadAloudParameterRules.canSelectMode(state, false)) onMode(false) },
        )
        ReadAloudParameterChoice(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.tts_parameters_v10_multi),
            selected = state.multiVoice,
            enabled = !state.submitting && !state.modeChanging && state.multiVoiceSupported,
            onSelect = { if (ReadAloudParameterRules.canSelectMode(state, true)) onMode(true) },
        )
    }
    Text(
        stringResource(if (state.multiVoiceSupported) R.string.tts_parameters_v10_mode_hint
        else R.string.tts_parameters_v10_multi_unsupported),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.canChooseEngine) {
        ReadAloudConfigEntry(
            title = stringResource(R.string.tts_parameters_v10_engine),
            summary = state.engineLabel,
            enabled = !state.submitting && !state.modeChanging,
            onClick = onEngine,
        )
    } else if (state.engineLabel.isNotBlank()) {
        Text(
            stringResource(R.string.tts_parameters_v10_current_engine, state.engineLabel),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 整行是唯一选择目标，单选圆点不再注册第二个可点节点。 */
@Composable
internal fun ReadAloudParameterChoice(
    modifier: Modifier = Modifier,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val shape = composeActionShape()
    Surface(
        modifier = modifier,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onSurface,
        shape = shape,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = AppDimens.bookInfoTouchTarget)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .semantics(mergeDescendants = true) { }
                .padding(horizontal = AppDimens.manageActionSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun ReadAloudParameterSpeedPanel(
    modifier: Modifier = Modifier,
    state: ReadAloudParameterState,
    draft: ReadAloudParameterDraft,
    onDraft: (ReadAloudParameterDraft) -> Unit,
    onCommit: () -> Unit,
    onFollow: (Boolean) -> Unit,
) {
    var startProgress by remember(state.sessionKey) { mutableStateOf(draft.speedProgress) }
    val sliderGuard = rememberReadAloudParameterSliderGuard(
        scopeKey = state.sessionKey,
        onStart = { startProgress = draft.speedProgress },
        onRestore = { onDraft(draft.copy(speedProgress = startProgress)) },
        onCommit = onCommit,
    )
    val label = stringResource(R.string.tts_parameters_v10_speed)
    val effectiveProgress = if (draft.followsSystemSpeed) state.systemSpeedProgress else draft.speedProgress
    val valueLabel = stringResource(
        R.string.tts_parameters_v10_speed_value,
        ReadAloudParameterRules.speedMultiplier(effectiveProgress),
    )
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = AppDimens.bookInfoTouchTarget)
            .toggleable(
                value = draft.followsSystemSpeed, enabled = !state.submitting,
                role = Role.Switch, onValueChange = onFollow,
            )
            .semantics(mergeDescendants = true) { }
            .padding(horizontal = AppDimens.manageActionSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
    ) {
        Text(
            stringResource(R.string.tts_parameters_v10_follow_system),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Switch(checked = draft.followsSystemSpeed, onCheckedChange = null, enabled = !state.submitting)
    }
    val manual = !state.submitting && !draft.followsSystemSpeed
    ReadAloudStepValue(
        label = label,
        valueLabel = valueLabel,
        value = effectiveProgress,
        range = 0..ReadAloudParameterRules.MAX_SPEED_PROGRESS,
        enabled = manual,
        onChange = {
            onDraft(draft.copy(speedProgress = it))
            onCommit()
        },
    )
    Slider(
        value = effectiveProgress.coerceIn(0, ReadAloudParameterRules.MAX_SPEED_PROGRESS).toFloat(),
        onValueChange = { if (sliderGuard.preview()) onDraft(draft.previewSpeed(it)) },
        onValueChangeFinished = sliderGuard::finish,
        interactionSource = sliderGuard.interactionSource,
        enabled = manual,
        valueRange = 0f..ReadAloudParameterRules.MAX_SPEED_PROGRESS.toFloat(),
        steps = ReadAloudParameterRules.MAX_SPEED_PROGRESS - 1,
        modifier = modifier.fillMaxWidth().sizeIn(minHeight = AppDimens.bookInfoTouchTarget)
            .readAloudParameterSliderGesture(sliderGuard)
            .semantics { contentDescription = label; stateDescription = valueLabel },
    )
    Text(
        stringResource(R.string.tts_parameters_v10_speed_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 与滑条共用同一整数刻度；一次点击只提交相邻一档。 */
@Composable
internal fun ReadAloudStepValue(
    label: String,
    valueLabel: String,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            enabled = enabled && value > range.first,
            onClick = { onChange(value - 1) },
            modifier = Modifier.sizeIn(minWidth = AppDimens.bookInfoTouchTarget, minHeight = AppDimens.bookInfoTouchTarget),
        ) {
            Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.reduce) + " " + label)
        }
        Text(valueLabel, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface)
        IconButton(
            enabled = enabled && value < range.last,
            onClick = { onChange(value + 1) },
            modifier = Modifier.sizeIn(minWidth = AppDimens.bookInfoTouchTarget, minHeight = AppDimens.bookInfoTouchTarget),
        ) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.plus) + " " + label)
        }
    }
}