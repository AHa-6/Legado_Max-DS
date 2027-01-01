package io.legado.app.ui.book.read.config

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.legado.app.R
import io.legado.app.domain.model.*
import io.legado.app.ui.theme.AppDimens

internal class TtsEnginePickerCastActions(
    val onEnabled: (Boolean) -> Unit,
    val onBuiltin: () -> Unit,
    val onPicker: () -> Unit,
    val onAiSettings: () -> Unit,
    val onAiMode: (String, TtsCastAiMode, TtsCastAiPermission) -> Unit,
    val onConfirmAiMode: (TtsCastAiDialog?) -> Unit,
    val onAnalyze: (Boolean) -> Unit,
    val onAnalyzeLocal: () -> Unit,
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

/** 参考 NG 的角色名册：角色、默认音色与角色识别分区展示，关掉多人仍能配音。 */
@Composable
internal fun TtsCastConfigScreen(
    castState: TtsEnginePickerCastState,
    actions: TtsEnginePickerCastActions,
    onBack: () -> Unit,
) {
    var tab by rememberSaveable(castState.bookUrl) { mutableStateOf(0) }
    // 在人物编辑/选声分支之前持有列表，子页返回和切页签均不丢失原位置。
    val rolesList = rememberLazyListState()
    val defaultsList = rememberLazyListState()
    val analysisList = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var query by rememberSaveable(castState.bookUrl) { mutableStateOf("") }
    var roleFilter by rememberSaveable(castState.bookUrl) { mutableStateOf(TtsPickerSpeakerFilter.ALL) }
    val cast = castState.cast
    val roleStatuses = remember(cast, castState.voices) { cast.speakerRoleStatuses(castState.voices) }
    val queryText = query.trim()
    val shownSpeakers = remember(cast.speakers, roleStatuses, queryText, roleFilter) {
        cast.speakers.filter { speaker ->
            val nameMatches = queryText.isBlank() || speaker.name.contains(queryText, true) ||
                speaker.aliases.any { it.contains(queryText, true) }
            val status = roleStatuses[speaker.name] ?: TtsPickerSpeakerRoleStatus()
            nameMatches && when (roleFilter) {
                TtsPickerSpeakerFilter.ALL -> true
                TtsPickerSpeakerFilter.VOICE_UNAVAILABLE -> status.voiceUnavailable
                TtsPickerSpeakerFilter.ALIAS_CONFLICT -> status.aliasConflict
                TtsPickerSpeakerFilter.MANUAL_SETTINGS -> status.manualSettings
            }
        }
    }
    val editable = !castState.loading && !castState.busy && !castState.analyzing && !castState.localAnalyzing
    val supportsCast = castState.kind != TtsPickerEngineKind.SYSTEM
    val preview = rememberVoicePreviewHost()
    val engine = rememberPreviewEngine(castState.engineKey, castState.catalogGeneration)
    DisposableEffect(castState.bookUrl, castState.engineKey, castState.catalogGeneration, castState.voiceTarget) { onDispose { preview.stop() } }
    LaunchedEffect(castState.busy, castState.analyzing, castState.localAnalyzing) {
        if (castState.busy || castState.analyzing || castState.localAnalyzing) preview.stop()
    }
    // 返回顺序交给窗口：先收 IME，下一次才取消选声或人物编辑。
    when (val dialog = castState.aiConfirmation) {
        is TtsCastAiDialog.Confirm -> {
            val auto = dialog.mode == TtsCastAiMode.AUTO
            AlertDialog(
                onDismissRequest = { actions.onConfirmAiMode(null) },
                title = { Text(stringResource(if (auto) R.string.tts_cast_ai_auto else R.string.tts_cast_ai_manual)) },
                text = {
                    Text(stringResource(if (auto) R.string.tts_cast_ai_confirm_auto else R.string.tts_cast_ai_confirm_manual,
                        castState.modelName), Modifier.verticalScroll(rememberScrollState()))
                },
                confirmButton = {
                    TextButton(onClick = { actions.onConfirmAiMode(dialog) },
                        enabled = editable && castState.modelConfigured && castState.aiPermission == dialog.shown,
                        modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text(stringResource(R.string.tts_cast_ai_allow))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { actions.onConfirmAiMode(null) },
                        modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
        null -> Unit
    }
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
        TtsEnginePickerVoicePanel(castState.voices, id,
            targetLabel = target.speaker ?: target.kind?.let { stringResource(ttsPickerKindLabel(it)) }.orEmpty(),
            onSelect = { voiceId -> if (editable) { preview.stop(); actions.onSaveVoice(voiceId) } },
            onBack = { if (editable) { preview.stop(); onBack() } },
            previewStatus = preview.status,
            previewKeyOf = engine?.let { e -> { voice -> previewKeyOf(e, voice) } },
            onPreviewText = engine?.takeIf { editable }?.let { e ->
                { voice, text -> preview.preview(e, voice.toTtsVoice(), text) }
            },
            saving = !editable,
            error = castState.error,
            onRetry = { preview.stop(); actions.onRetry() },
            notices = {
                TtsEnginePickerVoiceUndoCard(castState, actions.onUndoVoice, actions.onDismissVoiceUndo)
            },
        )
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
        TabRow(selectedTabIndex = tab) {
            listOf(R.string.tts_cast_roles_tab, R.string.tts_cast_defaults_tab, R.string.tts_cast_ai_tab)
                .forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = {
                        keyboard?.hide()
                        focus.clearFocus()
                        tab = index
                    }, text = { Text(stringResource(title)) })
                }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            state = when (tab) {
                0 -> rolesList
                1 -> defaultsList
                else -> analysisList
            },
            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
        ) {
            item(key = "cast:status", contentType = "status") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                    val canToggle = editable && (supportsCast || cast.enabled)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)
                            .toggleable(cast.enabled, enabled = canToggle, role = Role.Switch, onValueChange = actions.onEnabled),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.tts_cast_enable), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall)
                        Switch(cast.enabled, onCheckedChange = null, enabled = canToggle)
                    }
                    if (!supportsCast) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.tts_picker_cast_system_hint), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = actions.onPicker, enabled = editable) { Text(stringResource(R.string.speak_engine)) }
                    }
                    if (castState.loading || castState.busy || castState.analyzing || castState.localAnalyzing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    TtsEnginePickerCastFeedback(castState, actions.onRetry)
                    TtsEnginePickerVoiceUndoCard(castState, actions.onUndoVoice, actions.onDismissVoiceUndo)
                    preview.status?.error?.let { Text(it, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall) }
                }
            }
            when (tab) {
                0 -> {
                    item(key = "search") {
                        TtsPickerSearchHeader(
                            query = query,
                            onQueryChange = { query = it },
                            hint = stringResource(R.string.tts_picker_cast_search),
                        ) {
                            Text(stringResource(R.string.tts_cast_role_count, shownSpeakers.size, cast.speakers.size),
                                Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { actions.onEditSpeaker(null) }, enabled = editable) {
                                Text(stringResource(R.string.tts_cast_add_role))
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                            items(TtsPickerSpeakerFilter.entries, key = { it.name }) { filter ->
                                FilterChip(
                                    selected = roleFilter == filter,
                                    onClick = { roleFilter = filter },
                                    label = { Text(stringResource(ttsPickerSpeakerFilterLabel(filter))) },
                                )
                            }
                        }
                    }
                    if (shownSpeakers.isEmpty()) item(key = "empty") {
                        if (cast.speakers.isEmpty()) {
                            Text(stringResource(R.string.tts_cast_speaker_empty), style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { tab = 2 }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.tts_cast_ai_tab))
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
                                Text(stringResource(R.string.tts_cast_role_no_filter_results),
                                    style = MaterialTheme.typography.bodyMedium)
                                TextButton(
                                    onClick = { query = ""; roleFilter = TtsPickerSpeakerFilter.ALL },
                                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                                ) { Text(stringResource(R.string.tts_cast_role_clear_filters)) }
                            }
                        }
                    }
                    items(shownSpeakers, key = { "speaker:${it.name}" }) { speaker ->
                        TtsEnginePickerCastSpeakerCard(
                            speaker, castState, actions, preview, engine,
                            roleStatuses[speaker.name] ?: TtsPickerSpeakerRoleStatus(),
                        )
                    }
                }
                1 -> {
                    item(key = "engine") {
                        TextButton(onClick = actions.onPicker, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.speak_engine))
                        }
                    }
                    items(TtsPickerSpeakerKind.entries, key = { it.name }) { kind ->
                        ReadAloudConfigEntry(
                            title = stringResource(ttsPickerKindLabel(kind)),
                            summary = ttsPickerVoiceName(cast.fallbackVoice(kind), castState),
                            enabled = editable && supportsCast,
                            onClick = { actions.onVoiceTarget(TtsEnginePickerVoiceTarget(kind = kind)) },
                        )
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


private fun ttsPickerSpeakerFilterLabel(filter: TtsPickerSpeakerFilter): Int = when (filter) {
    TtsPickerSpeakerFilter.ALL -> R.string.tts_cast_role_filter_all
    TtsPickerSpeakerFilter.VOICE_UNAVAILABLE -> R.string.tts_cast_role_filter_voice_unavailable
    TtsPickerSpeakerFilter.ALIAS_CONFLICT -> R.string.tts_cast_role_filter_alias_conflict
    TtsPickerSpeakerFilter.MANUAL_SETTINGS -> R.string.tts_cast_role_filter_manual
}
