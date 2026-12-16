package io.legado.app.ui.book.read.config

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.domain.model.*
import io.legado.app.ui.theme.AppDimens

internal class TtsEnginePickerCastActions(
    val onEnabled: (Boolean) -> Unit,
    val onBuiltin: () -> Unit,
    val onPicker: () -> Unit,
    val onAiSettings: () -> Unit,
    val onAnalyze: (Boolean) -> Unit,
    val onAssign: () -> Unit,
    val onVoiceTarget: (TtsEnginePickerVoiceTarget?) -> Unit,
    val onSaveVoice: (String) -> Unit,
    val onExpand: (String) -> Unit,
    val onKind: (String, TtsPickerSpeakerKind) -> Unit,
    val onRemove: (String) -> Unit,
    val onClearConfirm: (Boolean) -> Unit,
    val onClear: () -> Unit,
    val onApply: () -> Unit,
    val onRetry: () -> Unit,
    val onEditSpeaker: (String?) -> Unit,
    val onSpeakerEditor: (TtsSpeakerEditorState?) -> Unit,
    val onSaveSpeaker: () -> Unit,
    val onSaveSingleVoice: (String) -> Unit = {},
    val onUndoVoice: () -> Unit = {},
    val onDismissVoiceUndo: () -> Unit = {},
)

/** 参考 NG 的角色名册：角色、默认音色、AI 分配分区展示，关掉多人仍能配音。 */
@Composable
internal fun TtsCastConfigScreen(
    castState: TtsEnginePickerCastState,
    actions: TtsEnginePickerCastActions,
    onBack: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val cast = castState.cast
    val editable = !castState.loading && !castState.busy && !castState.analyzing
    val supportsCast = castState.kind != TtsPickerEngineKind.SYSTEM
    val preview = rememberVoicePreviewHost()
    val engine = rememberPreviewEngine(castState.engineKey, castState.catalogGeneration)
    DisposableEffect(castState.bookUrl, castState.engineKey, castState.catalogGeneration, castState.voiceTarget) { onDispose { preview.stop() } }
    LaunchedEffect(castState.busy, castState.analyzing) {
        if (castState.busy || castState.analyzing) preview.stop()
    }
    // 返回顺序交给窗口：先收 IME，下一次才取消选声或人物编辑。
    if (castState.clearConfirmation) {
        AlertDialog(onDismissRequest = { actions.onClearConfirm(false) },
            title = { Text(stringResource(R.string.tts_cast_clear)) },
            text = { Text(stringResource(R.string.tts_cast_clear_confirm_message)) },
            confirmButton = { TextButton(onClick = actions.onClear, enabled = editable) {
                Text(stringResource(R.string.tts_cast_clear))
            } }, dismissButton = { TextButton(onClick = { actions.onClearConfirm(false) }) {
                Text(stringResource(R.string.cancel))
            } })
    }
    castState.speakerEditor?.let { editor ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            Text(stringResource(R.string.tts_cast_edit_role), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(editor.name, { actions.onSpeakerEditor(editor.copy(name = it)) },
                singleLine = true, enabled = editable, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tts_cast_role_name)) })
            OutlinedTextField(editor.aliases, { actions.onSpeakerEditor(editor.copy(aliases = it)) },
                enabled = editable, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tts_cast_role_aliases)) })
            castState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = onBack, enabled = editable,
                    modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                Button(onClick = actions.onSaveSpeaker, enabled = editable && editor.name.isNotBlank(),
                    modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tts_manager_save)) }
            }
        }
        return
    }
    val target = castState.voiceTarget
    if (target != null) {
        val id = target.speaker?.let { cast.speaker(it)?.voiceId }
            ?: target.kind?.let { cast.fallbackVoice(it) }.orEmpty()
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            TtsEnginePickerVoiceUndoCard(castState, actions.onUndoVoice, actions.onDismissVoiceUndo)
            TtsEnginePickerVoicePanel(castState.voices, id,
                onSelect = { voiceId -> if (editable) { preview.stop(); actions.onSaveVoice(voiceId) } },
                onBack = { if (editable) { preview.stop(); onBack() } },
                previewStatus = preview.status,
                previewKeyOf = engine?.let { e -> { voice -> previewKeyOf(e, voice) } },
                onPreviewText = engine?.takeIf { editable }?.let { e ->
                    { voice, text -> preview.preview(e, voice.toTtsVoice(), text) }
                },
                saving = !editable,
                error = castState.error,
                onRetry = { preview.stop(); actions.onRetry() })
        }
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tts_cast_enable), Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall)
            Switch(cast.enabled, onCheckedChange = actions.onEnabled,
                enabled = editable && (supportsCast || cast.enabled))
        }
        if (!supportsCast) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tts_picker_cast_system_hint), Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = actions.onPicker, enabled = editable) { Text(stringResource(R.string.speak_engine)) }
        }
        if (castState.loading || castState.busy || castState.analyzing) LinearProgressIndicator(Modifier.fillMaxWidth())
        TtsEnginePickerCastFeedback(castState, actions.onRetry)
        TtsEnginePickerVoiceUndoCard(castState, actions.onUndoVoice, actions.onDismissVoiceUndo)
        preview.status?.error?.let { Text(it, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
        TabRow(selectedTabIndex = tab) {
            listOf(R.string.tts_cast_roles_tab, R.string.tts_cast_defaults_tab, R.string.tts_cast_ai_tab)
                .forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(title)) })
                }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            when (tab) {
                0 -> {
                    item(key = "search") {
                        OutlinedTextField(query, { query = it }, singleLine = true,
                            label = { Text(stringResource(R.string.tts_picker_cast_search)) },
                            modifier = Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.tts_picker_cast_count, cast.speakers.size), Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = { actions.onEditSpeaker(null) }, enabled = editable) {
                                Text(stringResource(R.string.tts_cast_add_role))
                            }
                        }
                    }
                    val shown = cast.speakers.filter { query.isBlank() || it.name.contains(query.trim(), true) ||
                        it.aliases.any { alias -> alias.contains(query.trim(), true) } }
                    if (shown.isEmpty()) item(key = "empty") {
                        Text(stringResource(R.string.tts_cast_speaker_empty), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { tab = 2 }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.tts_cast_ai_tab))
                        }
                    }
                    items(shown, key = { it.name }) { speaker ->
                        TtsEnginePickerCastSpeakerCard(speaker, castState, actions, preview, engine)
                    }
                }
                1 -> {
                    item(key = "engine") {
                        TextButton(onClick = actions.onPicker, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.speak_engine))
                        }
                    }
                    items(TtsPickerSpeakerKind.entries, key = { it.name }) { kind ->
                        TtsEnginePickerCard(title = stringResource(ttsPickerKindLabel(kind)),
                            detail = ttsPickerVoiceName(cast.fallbackVoice(kind), castState), selected = false,
                            onClick = { if (editable && supportsCast) actions.onVoiceTarget(TtsEnginePickerVoiceTarget(kind = kind)) })
                    }
                    item(key = "assign") {
                        Button(onClick = actions.onAssign, enabled = editable && castState.voices.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.tts_picker_cast_assign)) }
                        Text(stringResource(R.string.tts_picker_cast_assign_hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
                2 -> {
                    item(key = "ai") { TtsEnginePickerCastAnalysisCard(castState, actions) }
                    item(key = "clear") { TextButton(onClick = { actions.onClearConfirm(true) }, enabled = editable) {
                        Text(stringResource(R.string.tts_cast_clear), color = MaterialTheme.colorScheme.error)
                    } }
                }
            }
        }
        Button(onClick = actions.onApply, enabled = editable && supportsCast,
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
            Text(stringResource(R.string.tts_cast_apply_now))
        }
    }
}
