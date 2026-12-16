package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

@Composable
internal fun ReadAloudParameterTimerPanel(
    modifier: Modifier = Modifier,
    state: ReadAloudParameterState,
    draft: ReadAloudParameterDraft,
    validationAttempted: Boolean,
    onDraft: (ReadAloudParameterDraft) -> Unit,
    onCommitMinutes: () -> Unit,
    onCommitChapters: () -> Unit,
    onSaveDefault: () -> Unit,
) {
    Column(
        modifier = modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
    ) {
        ReadAloudParameterChoice(
            label = stringResource(R.string.tts_parameters_v10_minutes),
            selected = draft.timerUnit == ReadAloudParameterTimerUnit.MINUTES,
            enabled = !state.submitting,
            onSelect = { onDraft(draft.copy(timerUnit = ReadAloudParameterTimerUnit.MINUTES)) },
        )
        ReadAloudParameterChoice(
            label = stringResource(R.string.tts_parameters_v10_chapters),
            selected = draft.timerUnit == ReadAloudParameterTimerUnit.CHAPTERS,
            enabled = !state.submitting,
            onSelect = { onDraft(draft.copy(timerUnit = ReadAloudParameterTimerUnit.CHAPTERS)) },
        )
    }
    Text(
        text = when {
            state.timerChapters > 0 -> stringResource(R.string.tts_parameters_v10_active_chapters, state.timerChapters)
            state.timerMinutes > 0 -> stringResource(R.string.tts_parameters_v10_active_minutes, state.timerMinutes)
            else -> stringResource(R.string.tts_parameters_v10_timer_off)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    when (draft.timerUnit) {
        ReadAloudParameterTimerUnit.MINUTES -> ReadAloudParameterMinutesForm(
            state = state, draft = draft, validationAttempted = validationAttempted,
            onDraft = onDraft, onCommit = onCommitMinutes, onSaveDefault = onSaveDefault,
        )
        ReadAloudParameterTimerUnit.CHAPTERS -> ReadAloudParameterChaptersForm(
            state = state, draft = draft, validationAttempted = validationAttempted,
            onDraft = onDraft, onCommit = onCommitChapters,
        )
    }
}

@Composable
private fun ReadAloudParameterMinutesForm(
    modifier: Modifier = Modifier,
    state: ReadAloudParameterState,
    draft: ReadAloudParameterDraft,
    validationAttempted: Boolean,
    onDraft: (ReadAloudParameterDraft) -> Unit,
    onCommit: () -> Unit,
    onSaveDefault: () -> Unit,
) {
    var startInput by remember(state.sessionKey) { mutableStateOf(draft.minutesInput) }
    val sliderGuard = rememberReadAloudParameterSliderGuard(
        scopeKey = state.sessionKey,
        onStart = { startInput = draft.minutesInput },
        onRestore = { onDraft(draft.copy(minutesInput = startInput)) },
        onCommit = onCommit,
    )
    val minutes = ReadAloudParameterRules.minutes(draft.minutesInput)
    val invalid = validationAttempted && minutes == null
    val label = stringResource(R.string.tts_parameters_v10_minutes)
    val valueLabel = stringResource(R.string.tts_parameters_v10_minutes_value, minutes ?: 0)
    OutlinedTextField(
        value = draft.minutesInput,
        onValueChange = { onDraft(draft.copy(minutesInput = it)) },
        label = { Text(label) },
        supportingText = {
            Text(stringResource(if (invalid) R.string.tts_parameters_v10_minutes_error
            else R.string.tts_parameters_v10_minutes_hint))
        },
        isError = invalid,
        enabled = !state.submitting,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onCommit() }),
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
    )
    Slider(
        value = (minutes ?: 0).toFloat(),
        onValueChange = { if (sliderGuard.preview()) onDraft(draft.previewMinutes(it)) },
        onValueChangeFinished = sliderGuard::finish,
        interactionSource = sliderGuard.interactionSource,
        enabled = !state.submitting && minutes != null,
        valueRange = 0f..ReadAloudParameterRules.MAX_MINUTES.toFloat(),
        steps = ReadAloudParameterRules.MAX_MINUTES - 1,
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)
            .readAloudParameterSliderGesture(sliderGuard)
            .semantics { contentDescription = label; stateDescription = valueLabel },
    )
    Button(
        onClick = onCommit,
        enabled = !state.submitting,
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
    ) { Text(stringResource(R.string.tts_parameters_v10_apply)) }
    TextButton(
        onClick = onSaveDefault,
        enabled = !state.submitting,
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
    ) { Text(stringResource(R.string.tts_parameters_v10_save_default)) }
    Text(
        stringResource(R.string.tts_parameters_v10_default_hint, state.defaultTimerMinutes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ReadAloudParameterChaptersForm(
    modifier: Modifier = Modifier,
    state: ReadAloudParameterState,
    draft: ReadAloudParameterDraft,
    validationAttempted: Boolean,
    onDraft: (ReadAloudParameterDraft) -> Unit,
    onCommit: () -> Unit,
) {
    val invalid = validationAttempted && ReadAloudParameterRules.chapters(draft.chaptersInput, state) == null
    OutlinedTextField(
        value = draft.chaptersInput,
        onValueChange = { onDraft(draft.copy(chaptersInput = it)) },
        label = { Text(stringResource(R.string.tts_parameters_v10_chapters)) },
        supportingText = {
            Text(stringResource(if (invalid) R.string.tts_parameters_v10_chapters_error
            else R.string.tts_parameters_v10_chapters_hint, state.remainingChapters))
        },
        isError = invalid,
        enabled = !state.submitting,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onCommit() }),
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
    )
    Button(
        onClick = onCommit,
        enabled = !state.submitting,
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
    ) { Text(stringResource(R.string.tts_parameters_v10_apply)) }
}