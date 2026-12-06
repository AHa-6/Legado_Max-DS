package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerSpeaker
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor

@Composable
internal fun TtsEnginePickerCastAnalysisCard(castState: TtsEnginePickerCastState, actions: TtsEnginePickerCastActions) {
    val editable = !castState.busy && !castState.analyzing && !castState.loading
    Surface(shape = composePanelShape(), color = pageCardContainerColor()) {
        Column(Modifier.fillMaxWidth().padding(AppDimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            Text(stringResource(R.string.tts_cast_analyze_section), style = MaterialTheme.typography.titleMedium)
            Text(if (castState.modelConfigured) stringResource(R.string.tts_picker_cast_model, castState.modelName)
                else stringResource(R.string.tts_cast_no_model), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.tts_picker_cast_progress, castState.cast.analyzedChapters.size),
                style = MaterialTheme.typography.bodySmall)
            if (castState.analyzing) Text(stringResource(R.string.tts_picker_cast_analyzing),
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { actions.onAnalyze(false) }, enabled = editable && castState.modelConfigured,
                modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                Text(stringResource(R.string.tts_cast_analyze))
            }
            Row {
                TextButton(onClick = actions.onAiSettings, enabled = editable, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.ai_setting))
                }
                TextButton(onClick = { actions.onAnalyze(true) }, enabled = editable && castState.modelConfigured,
                    modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tts_cast_reanalyze_action)) }
            }
            TextButton(onClick = actions.onAssign,
                // 脚本引擎（内置与导入）都有可枚举的音色目录，自动补齐才有意义
                enabled = editable && castState.voices.isNotEmpty() &&
                    (castState.kind == TtsPickerEngineKind.BUILTIN ||
                        castState.kind == TtsPickerEngineKind.SCRIPT),
                modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                Text(stringResource(R.string.tts_picker_cast_assign))
            }
            Text(stringResource(R.string.tts_picker_cast_assign_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun TtsEnginePickerCastSpeakerCard(
    speaker: TtsPickerSpeaker,
    castState: TtsEnginePickerCastState,
    actions: TtsEnginePickerCastActions,
) {
    val editable = !castState.busy && !castState.analyzing
    Column(verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
        val voice = ttsPickerVoiceName(castState.cast.voiceFor(speaker), castState)
        TtsEnginePickerCard(title = speaker.name,
            detail = stringResource(ttsPickerKindLabel(speaker.kind)) + " · " +
                if (speaker.usesFallbackVoice) stringResource(R.string.tts_cast_voice_inherit, voice) else voice,
            selected = castState.expandedSpeaker == speaker.name,
            onClick = { actions.onExpand(speaker.name) })
        if (castState.expandedSpeaker == speaker.name) {
            TextButton(onClick = { actions.onVoiceTarget(TtsEnginePickerVoiceTarget(speaker = speaker.name)) },
                enabled = editable, modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                Text(stringResource(R.string.tts_cast_speaker_voice))
            }
            Row {
                listOf(TtsPickerSpeakerKind.MALE, TtsPickerSpeakerKind.FEMALE, TtsPickerSpeakerKind.UNKNOWN).forEach { kind ->
                    TextButton(onClick = { actions.onKind(speaker.name, kind) }, enabled = editable,
                        modifier = Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text((if (speaker.kind == kind) "✓ " else "") + stringResource(ttsPickerKindLabel(kind)))
                    }
                }
            }
            if (speaker.aliases.isNotEmpty()) Text(stringResource(R.string.tts_cast_speaker_aliases,
                speaker.aliases.joinToString("、")), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { actions.onRemove(speaker.name) }, enabled = editable,
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                Text(stringResource(R.string.tts_cast_speaker_remove), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun TtsEnginePickerCastFeedback(castState: TtsEnginePickerCastState, onRetry: () -> Unit) {
    val feedback = when (castState.feedback) {
        TtsEnginePickerCastFeedback.NONE -> null
        TtsEnginePickerCastFeedback.SAVED -> stringResource(R.string.tts_picker_cast_saved_hint)
        TtsEnginePickerCastFeedback.ENGINE_CHANGED -> stringResource(R.string.tts_picker_saved)
        TtsEnginePickerCastFeedback.UNAVAILABLE -> stringResource(R.string.tts_cast_analyze_skipped)
        TtsEnginePickerCastFeedback.NOTHING -> stringResource(R.string.tts_cast_analyze_nothing)
        TtsEnginePickerCastFeedback.FAILED -> stringResource(R.string.tts_cast_analyze_failed)
        TtsEnginePickerCastFeedback.ANALYZED -> castState.result?.let {
            if (it.failedChunks > 0) stringResource(R.string.tts_picker_cast_partial,
                it.addedSpeakers, it.resolvedLines, it.failedChunks)
            else stringResource(R.string.tts_cast_analyze_done, it.addedSpeakers, it.resolvedLines)
        }
    }
    if (feedback != null) Text(feedback, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary)
    castState.error?.let {
        Text(stringResource(R.string.tts_picker_error, it),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry, enabled = !castState.busy && !castState.analyzing) {
            Text(stringResource(R.string.tts_picker_retry))
        }
    }
}

@Composable
internal fun ttsPickerVoiceName(voiceId: String, castState: TtsEnginePickerCastState): String =
    castState.voices.firstOrNull { it.id == voiceId }?.name
        ?: voiceId.ifBlank { stringResource(R.string.tts_cast_voice_engine_default) }

internal fun ttsPickerKindLabel(kind: TtsPickerSpeakerKind): Int = when (kind) {
    TtsPickerSpeakerKind.NARRATOR -> R.string.tts_cast_kind_narrator
    TtsPickerSpeakerKind.MALE -> R.string.tts_cast_kind_male
    TtsPickerSpeakerKind.FEMALE -> R.string.tts_cast_kind_female
    TtsPickerSpeakerKind.UNKNOWN -> R.string.tts_cast_kind_unknown
}
