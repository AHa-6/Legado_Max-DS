package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerSpeaker
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor

internal enum class TtsPickerSpeakerFilter { ALL, VOICE_UNAVAILABLE, ALIAS_CONFLICT, MANUAL_SETTINGS }

internal data class TtsPickerSpeakerRoleStatus(
    val voiceUnavailable: Boolean = false,
    val aliasConflict: Boolean = false,
    val manualSettings: Boolean = false,
)

/** Derive only states supported by the saved role and the current engine catalogue. */
internal fun TtsPickerCast.speakerRoleStatuses(voices: List<TtsPickerVoice>): Map<String, TtsPickerSpeakerRoleStatus> {
    val names = speakers.mapTo(mutableSetOf()) { it.name }
    val aliasOwners = mutableMapOf<String, MutableSet<String>>()
    speakers.forEach { speaker ->
        speaker.aliases.filter { it.isNotBlank() }.forEach { alias ->
            aliasOwners.getOrPut(alias) { linkedSetOf() }.add(speaker.name)
        }
    }
    val ambiguousAliases = aliasOwners.asSequence()
        .filter { (alias, owners) -> alias !in names && owners.size > 1 }
        .map { it.key }
        .toSet()
    return speakers.associate { speaker ->
        val voiceId = voiceFor(speaker)
        speaker.name to TtsPickerSpeakerRoleStatus(
            voiceUnavailable = voices.isNotEmpty() && voiceId.isNotBlank() && voices.none { it.id == voiceId },
            aliasConflict = speaker.aliases.any(ambiguousAliases::contains),
            manualSettings = speaker.voiceId.isNotBlank() || speaker.kindManuallySet,
        )
    }
}

@Composable
internal fun TtsEnginePickerCastAnalysisCard(castState: TtsEnginePickerCastState, actions: TtsEnginePickerCastActions) {
    val editable = !castState.busy && !castState.analyzing && !castState.localAnalyzing && !castState.loading
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing),
    ) {
        Text(stringResource(R.string.tts_cast_local_section), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.tts_cast_local_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (castState.localAnalyzing) Text(stringResource(R.string.tts_cast_local_analyzing),
            style = MaterialTheme.typography.bodySmall)
        Button(onClick = actions.onAnalyzeLocal, enabled = editable,
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
            Text(stringResource(R.string.tts_cast_local_action))
        }
        TtsEnginePickerLocalCastFeedback(castState)
        HorizontalDivider()
        Text(stringResource(R.string.tts_cast_ai_section), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.tts_cast_ai_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (castState.modelConfigured) stringResource(R.string.tts_picker_cast_model, castState.modelName)
            else stringResource(R.string.tts_cast_no_model), style = MaterialTheme.typography.bodySmall)
        TtsCastAiChoices(castState, actions, editable)
        val canAnalyze = editable && castState.modelConfigured &&
            castState.aiPermission.allows(automatic = false, enabled = castState.cast.enabled)
        Text(stringResource(R.string.tts_cast_cache_match_hint),
            style = MaterialTheme.typography.bodySmall)
        if (castState.analyzing) Text(stringResource(R.string.tts_picker_cast_analyzing),
            style = MaterialTheme.typography.bodySmall)
        Button(onClick = { actions.onAnalyze(false) }, enabled = canAnalyze,
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
            Text(stringResource(R.string.tts_cast_analyze_assign))
        }
        Row {
            TextButton(onClick = actions.onAiSettings, enabled = editable, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.ai_setting))
            }
            TextButton(onClick = { actions.onAnalyze(true) }, enabled = canAnalyze,
                modifier = Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget)) {
                Text(stringResource(R.string.tts_cast_reanalyze_action))
            }
        }
        Text(stringResource(R.string.tts_cast_analyze_assign_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 复用播放模式的整行单选，分析忙态只保留收紧选项。 */
@Composable
private fun TtsCastAiChoices(
    state: TtsEnginePickerCastState,
    actions: TtsEnginePickerCastActions,
    editable: Boolean,
) {
    val shown = state.aiPermission
    val canGrant = editable && state.modelConfigured && shown.targetId.isNotBlank()
    val canRestrict = editable || state.analyzing
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
        TtsCastAiMode.entries.forEach { mode ->
            val restrict = mode == TtsCastAiMode.OFF ||
                (mode == TtsCastAiMode.MANUAL && shown.mode == TtsCastAiMode.AUTO)
            ReadAloudParameterChoice(
                label = stringResource(when (mode) {
                    TtsCastAiMode.OFF -> R.string.tts_cast_ai_off
                    TtsCastAiMode.MANUAL -> R.string.tts_cast_ai_manual
                    TtsCastAiMode.AUTO -> R.string.tts_cast_ai_auto
                }),
                selected = shown.mode == mode && !state.loading &&
                    (state.catalogGeneration > 0 || state.feedback == TtsEnginePickerCastFeedback.PERMISSION_SAVED),
                enabled = if (restrict) canRestrict else canGrant,
                onSelect = {
                    // 目录读取失败或其他窗口改过权限时，仍允许明确关闭本书 AI。
                    if (mode == TtsCastAiMode.OFF || mode != shown.mode) {
                        actions.onAiMode(state.bookUrl, mode, shown)
                    }
                },
            )
        }
    }
}

@Composable
private fun TtsEnginePickerLocalCastFeedback(castState: TtsEnginePickerCastState) {
    val feedback = when (castState.localFeedback) {
        TtsEnginePickerLocalCastFeedback.NONE -> null
        TtsEnginePickerLocalCastFeedback.UNAVAILABLE -> stringResource(R.string.tts_cast_local_unavailable)
        TtsEnginePickerLocalCastFeedback.FAILED -> stringResource(R.string.tts_cast_local_failed)
        TtsEnginePickerLocalCastFeedback.ANALYZED -> castState.localResult?.let { result ->
            when {
                result.dialogueCount == 0 -> stringResource(R.string.tts_cast_local_no_dialogue)
                result.recognizedSpeakers == 0 -> stringResource(R.string.tts_cast_local_no_speakers, result.dialogueCount)
                else -> stringResource(R.string.tts_cast_local_done, result.recognizedSpeakers,
                    result.addedSpeakers, result.attributedDialogueCount, result.dialogueCount)
            }
        }
    }
    if (feedback != null) Text(feedback, style = MaterialTheme.typography.bodySmall,
        color = if (castState.localFeedback == TtsEnginePickerLocalCastFeedback.FAILED)
            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    castState.localError?.let { error ->
        Text(stringResource(R.string.tts_picker_error, error), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TtsEnginePickerCastSpeakerCard(
    speaker: TtsPickerSpeaker,
    castState: TtsEnginePickerCastState,
    actions: TtsEnginePickerCastActions,
    preview: ReadAloudVoicePreviewHost,
    engine: io.legado.app.help.tts.TtsEngineSetting?,
    roleStatus: TtsPickerSpeakerRoleStatus = TtsPickerSpeakerRoleStatus(),
) {
    val editable = !castState.loading && !castState.busy && !castState.analyzing && !castState.localAnalyzing
    val voiceId = castState.cast.voiceFor(speaker)
    val voice = castState.voices.firstOrNull { it.id == voiceId }
    val expanded = castState.expandedSpeaker == speaker.name
    val expandLabel = stringResource(if (expanded) R.string.homepage_collapse else R.string.expand)
    Surface(shape = composePanelShape(), color = pageCardContainerColor()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = AppDimens.panelSpacing, vertical = AppDimens.bookInfoSmallSpacing),
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget)
                        .clickable(enabled = editable, role = Role.Button, onClickLabel = expandLabel) {
                            actions.onExpand(speaker.name)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
                ) {
                    Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null, modifier = Modifier.size(AppDimens.panelRowIconSize))
                    Column(Modifier.weight(1f)) {
                        Text(speaker.name, style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(ttsPickerKindLabel(speaker.kind)) + " · " + ttsPickerVoiceName(voiceId, castState),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(
                    onClick = { actions.onVoiceTarget(TtsEnginePickerVoiceTarget(speaker = speaker.name)) },
                    enabled = editable && castState.kind != TtsPickerEngineKind.SYSTEM,
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                ) { Text(stringResource(R.string.tts_cast_speaker_voice)) }
                if (engine != null && voice != null) {
                    VoicePreviewButton(
                        state = preview.status?.takeIf { it.key == previewKeyOf(engine, voice) }?.state ?: VoicePreviewState.IDLE,
                        enabled = editable,
                        onClick = { preview.preview(engine, voice.toTtsVoice(), null) },
                    )
                }
            }
            if (roleStatus.voiceUnavailable || roleStatus.aliasConflict ||
                speaker.voiceId.isNotBlank() || speaker.kindManuallySet
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                    verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                ) {
                    if (roleStatus.voiceUnavailable) {
                        TtsEnginePickerRoleStatusLabel(R.string.tts_cast_role_status_voice_unavailable, warning = true)
                    }
                    if (roleStatus.aliasConflict) {
                        TtsEnginePickerRoleStatusLabel(R.string.tts_cast_role_status_alias_conflict, warning = true)
                    }
                    if (speaker.voiceId.isNotBlank()) {
                        TtsEnginePickerRoleStatusLabel(R.string.tts_cast_role_status_voice_override)
                    }
                    if (speaker.kindManuallySet) {
                        TtsEnginePickerRoleStatusLabel(R.string.tts_cast_role_status_kind_manual)
                    }
                }
            }
            if (expanded) {
                Row {
                    listOf(TtsPickerSpeakerKind.MALE, TtsPickerSpeakerKind.FEMALE, TtsPickerSpeakerKind.UNKNOWN).forEach { kind ->
                        TextButton(onClick = { actions.onKind(speaker.name, kind) }, enabled = editable,
                            modifier = Modifier.weight(1f)) { Text(stringResource(ttsPickerKindLabel(kind))) }
                    }
                }
                TextButton(onClick = { actions.onEditSpeaker(speaker.name) }, enabled = editable) {
                    Text(stringResource(R.string.tts_cast_edit_role))
                }
                if (speaker.aliases.isNotEmpty()) Text(stringResource(R.string.tts_cast_speaker_aliases,
                    speaker.aliases.joinToString("、")), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { actions.onRemove(speaker.name) }, enabled = editable) {
                    Text(stringResource(R.string.tts_cast_speaker_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun TtsEnginePickerRoleStatusLabel(label: Int, warning: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (warning) colors.errorContainer else colors.secondaryContainer,
    ) {
        Text(
            stringResource(label),
            Modifier.padding(horizontal = AppDimens.bookInfoSmallSpacing, vertical = AppDimens.manageActionSpacing),
            style = MaterialTheme.typography.labelSmall,
            color = if (warning) colors.onErrorContainer else colors.onSecondaryContainer,
        )
    }
}

@Composable
internal fun TtsEnginePickerCastFeedback(castState: TtsEnginePickerCastState, onRetry: () -> Unit) {
    val feedback = when (castState.feedback) {
        TtsEnginePickerCastFeedback.NONE -> null
        TtsEnginePickerCastFeedback.PERMISSION_SAVED -> stringResource(R.string.tts_cast_ai_saved)
        TtsEnginePickerCastFeedback.PERMISSION_FAILED -> stringResource(R.string.tts_cast_ai_failed)
        TtsEnginePickerCastFeedback.SAVED -> stringResource(R.string.tts_picker_cast_saved_hint)
        TtsEnginePickerCastFeedback.VOICE_UNDONE -> stringResource(R.string.tts_picker_voice_undone)
        TtsEnginePickerCastFeedback.ENGINE_CHANGED -> stringResource(R.string.tts_picker_saved)
        TtsEnginePickerCastFeedback.UNAVAILABLE -> stringResource(R.string.tts_cast_analyze_skipped)
        TtsEnginePickerCastFeedback.NOTHING -> stringResource(R.string.tts_cast_analyze_nothing)
        TtsEnginePickerCastFeedback.FAILED -> if (castState.error == null)
            stringResource(R.string.tts_cast_analyze_failed) else null
        TtsEnginePickerCastFeedback.ANALYZED -> castState.result?.let {
            when {
                it.superseded -> stringResource(R.string.tts_cast_analysis_superseded)
                it.failedChunks > 0 -> stringResource(R.string.tts_picker_cast_partial,
                    it.addedSpeakers, it.assignedLines, it.unknownLines, it.remainingLines, it.failedChunks)
                !it.complete -> stringResource(R.string.tts_cast_analysis_pending,
                    it.addedSpeakers, it.assignedLines, it.unknownLines, it.remainingLines)
                it.fromCache -> stringResource(R.string.tts_cast_analysis_cached, it.assignedLines, it.unknownLines)
                else -> stringResource(R.string.tts_cast_analyze_done,
                    it.addedSpeakers, it.assignedLines, it.unknownLines)
            }
        }
    }
    if (feedback != null) Text(feedback, style = MaterialTheme.typography.bodySmall,
        color = if (castState.feedback == TtsEnginePickerCastFeedback.PERMISSION_FAILED)
            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    castState.error?.let {
        Text(stringResource(R.string.tts_picker_error, it),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry, enabled = !castState.busy && !castState.analyzing && !castState.localAnalyzing) {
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

/** 两种声音页面共用的内联撤销入口；不持有或重建数据层凭据。 */
@Composable
internal fun TtsEnginePickerVoiceUndoCard(
    castState: TtsEnginePickerCastState,
    onUndo: () -> Unit,
    onDismissUndo: () -> Unit,
) {
    if (castState.voiceUndo == null) return
    val editable = !castState.loading && !castState.busy && !castState.analyzing && !castState.localAnalyzing
    Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(AppDimens.panelSpacing),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            Text(stringResource(R.string.tts_picker_cast_saved_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer)
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = onUndo, enabled = editable,
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget)) {
                    Text(stringResource(R.string.tts_picker_voice_undo))
                }
                TextButton(onClick = onDismissUndo, enabled = editable,
                    modifier = Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget)) {
                    Text(stringResource(R.string.tts_picker_voice_undo_dismiss))
                }
            }
        }
    }
}
