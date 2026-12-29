package io.legado.app.ui.book.read.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.*
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

internal class TtsEnginePickerActions(
    val onSave: (TtsPickerEngine?, Boolean, String) -> Unit,
    val onManage: (TtsPickerEngine?) -> Unit,
    val onLogin: (Long) -> Unit,
    val onRetry: () -> Unit,
    val onClose: () -> Unit,
    val onVoices: (String, Boolean) -> Unit,
    val onBack: () -> Unit = onClose,
    val onNestedBack: ((() -> Unit)?) -> Unit = {},
)

/** 选择与管理使用同一个列表；引擎库安装后回到此列表继续选音色。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TtsEnginePickerScreen(
    pickerState: TtsEnginePickerState,
    book: TtsPickerBook?,
    actions: TtsEnginePickerActions,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    val identity = book?.bookUrl ?: "global"
    var draft by rememberSaveable(identity, stateSaver = TtsEnginePickerDraft.Saver) {
        mutableStateOf(TtsEnginePickerDraft(global = book == null))
    }
    val defaultName = stringResource(R.string.tts_picker_system_default)
    val builtinName = stringResource(R.string.tts_builtin_microsoft)
    val entries = remember(pickerState.entries, defaultName, builtinName) {
        listOf(TtsPickerEngine("system", defaultName, "", TtsPickerEngineKind.SYSTEM, ""),
            TtsPickerEngine("builtin", builtinName, "", TtsPickerEngineKind.BUILTIN)) + pickerState.entries
    }
    LaunchedEffect(pickerState.selectedKey, pickerState.loading) {
        if (!pickerState.loading && draft.engineKey.isBlank()) draft = draft.copy(engineKey = pickerState.selectedKey)
    }
    LaunchedEffect(draft.engineKey) {
        if (draft.engineKey.isNotBlank()) actions.onVoices(draft.engineKey, false)
    }
    LaunchedEffect(draft.engineKey, pickerState.voiceEngineKey, pickerState.voicesLoading, pickerState.voiceId) {
        if (pickerState.voiceEngineKey == draft.engineKey && !pickerState.voicesLoading && !draft.voiceEdited) {
            draft = draft.copy(voiceId = pickerState.voiceId)
        }
    }
    val selected = entries.firstOrNull { it.key == draft.engineKey }
    val currentVoiceLabel = pickerState.voices.firstOrNull { it.id == draft.voiceId }?.name
        ?: draft.voiceId.ifBlank { stringResource(R.string.tts_cast_voice_engine_default) }
    val scopeLabel = if (book == null || draft.global) stringResource(R.string.tts_picker_scope_global)
    else stringResource(R.string.tts_picker_scope_book)
    val filtered = remember(entries, draft.query) {
        entries.filter { draft.query.isBlank() || it.name.contains(draft.query.trim(), true) ||
            it.detail.contains(draft.query.trim(), true) }
    }
    val previewHost = rememberVoicePreviewHost()
    val previewEngine = rememberPreviewEngine(draft.engineKey, pickerState.catalogGeneration)
    DisposableEffect(draft.engineKey, draft.route, pickerState.catalogGeneration) { onDispose { previewHost.stop() } }
    LaunchedEffect(pickerState.saving) { if (pickerState.saving) previewHost.stop() }
    DisposableEffect(draft.route, pickerState.saving) {
        actions.onNestedBack(if (draft.route == "engines" || pickerState.saving) null else ({
            draft = draft.copy(route = "engines")
            actions.onRetry()
        }))
        onDispose { actions.onNestedBack(null) }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.isImeVisible
    val requestBack: () -> Unit = {
        if (!pickerState.saving) {
            keyboard?.hide()
            focus.clearFocus()
            if (!imeVisible) {
                if (draft.route != "engines") {
                    draft = draft.copy(route = "engines")
                    actions.onRetry()
                } else actions.onBack()
            }
        }
    }
    BackHandler(!pickerState.saving, onBack = requestBack)
    Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier.fillMaxWidth()
            .then(if (embedded) Modifier.fillMaxSize() else Modifier.height((LocalConfiguration.current.screenHeightDp * 0.86f).dp))
            .padding(AppDimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            when (draft.route) {
                "library" -> ReadAloudEngineLibraryPanel(
                    onBack = requestBack,
                    onInstalled = actions.onRetry,
                    onUse = { key ->
                        draft = draft.copy(engineKey = key, voiceId = "", voiceEdited = false)
                        draft = draft.copy(route = "engines"); actions.onRetry(); actions.onVoices(key, true)
                    },
                )
                "voices" -> {
                    if (pickerState.voicesLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    pickerState.voiceError?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { actions.onVoices(draft.engineKey, true) }, enabled = !pickerState.saving) {
                            Text(stringResource(R.string.tts_picker_retry))
                        }
                    }
                    TtsEnginePickerVoicePanel(
                        voices = pickerState.voices.takeIf { pickerState.voiceEngineKey == draft.engineKey }.orEmpty(),
                        selectedVoiceId = draft.voiceId,
                        onSelect = { draft = draft.copy(voiceId = it, voiceEdited = true, route = "engines") },
                        onBack = requestBack,
                        previewStatus = previewHost.status,
                        previewKeyOf = previewEngine?.let { engine -> { voice -> previewKeyOf(engine, voice) } },
                        saving = pickerState.saving,
                        error = pickerState.error,
                        onPreviewText = previewEngine?.takeUnless { pickerState.saving }?.let { engine ->
                            { voice, text -> previewHost.preview(engine, voice.toTtsVoice(), text) }
                        },
                    )
                }
                else -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.speak_engine), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { actions.onManage(null) }, enabled = !pickerState.saving) {
                            Text(stringResource(R.string.more))
                        }
                        if (!embedded) TextButton(onClick = actions.onClose, enabled = !pickerState.saving) {
                            Text(stringResource(R.string.close))
                        }
                    }
                    Surface(
                        shape = composePanelShape(),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(AppDimens.panelSpacing),
                            verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
                        ) {
                            Text(stringResource(R.string.tts_picker_scope),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer)
                            Text(
                                stringResource(
                                    R.string.tts_picker_current,
                                    selected?.name ?: defaultName,
                                    scopeLabel,
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            if (selected?.kind == TtsPickerEngineKind.BUILTIN ||
                                selected?.kind == TtsPickerEngineKind.SCRIPT) {
                                Text(
                                    stringResource(R.string.tts_picker_current_voice, currentVoiceLabel),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                            Text(
                                if (draft.global) stringResource(R.string.tts_picker_global_hint)
                                else stringResource(
                                    R.string.tts_picker_book_hint,
                                    book?.name.orEmpty(),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        TextButton(onClick = { draft = draft.copy(route = "library") }, enabled = !pickerState.saving, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.tts_resource_center))
                        }
                        if (book != null) {
                            FilterChip(selected = !draft.global, enabled = !pickerState.saving, onClick = { draft = draft.copy(global = false) },
                                label = { Text(stringResource(R.string.book)) })
                            Spacer(Modifier.width(AppDimens.bookInfoSmallSpacing))
                            FilterChip(selected = draft.global, enabled = !pickerState.saving, onClick = { draft = draft.copy(global = true) },
                                label = { Text(stringResource(R.string.general)) })
                        }
                    }
                    OutlinedTextField(value = draft.query, enabled = !pickerState.saving, onValueChange = { draft = draft.copy(query = it) },
                        label = { Text(stringResource(R.string.tts_picker_search)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.tts_picker_engine_count, filtered.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (pickerState.loading || pickerState.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
                        pickerState.error?.let { message -> item(key = "error") {
                            Text(message, color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = actions.onRetry, enabled = !pickerState.saving) { Text(stringResource(R.string.tts_picker_retry)) }
                        } }
                        items(filtered, key = { it.key }) { entry ->
                            val type = stringResource(when (entry.kind) {
                                TtsPickerEngineKind.BUILTIN -> R.string.tts_picker_builtin
                                TtsPickerEngineKind.SCRIPT -> R.string.tts_picker_script
                                TtsPickerEngineKind.SYSTEM -> R.string.tts_picker_system
                                TtsPickerEngineKind.HTTP -> R.string.tts_picker_http
                            })
                            Surface(shape = composePanelShape(),
                                color = if (entry.key == draft.engineKey) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainer) {
                                Column(Modifier.fillMaxWidth().padding(AppDimens.panelSpacing)) {
                                    Row(Modifier.fillMaxWidth()
                                        .heightIn(min = AppDimens.bookInfoTouchTarget)
                                        .selectable(selected = entry.key == draft.engineKey,
                                            enabled = !pickerState.saving, role = Role.RadioButton,
                                            onClick = {
                                                if (draft.engineKey != entry.key) {
                                                    draft = draft.copy(engineKey = entry.key, voiceId = "", voiceEdited = false)
                                                }
                                            }), verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(selected = entry.key == draft.engineKey, onClick = null)
                                        Column(Modifier.weight(1f).padding(start = AppDimens.panelSpacing)) {
                                            Text(entry.name, style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(listOf(type, entry.detail,
                                                if (!entry.enabled) stringResource(R.string.tts_manager_disabled) else "",
                                                if (entry.key == pickerState.selectedKey) stringResource(R.string.tts_picker_in_use) else "")
                                                .filter { it.isNotBlank() }.joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        if (entry.kind == TtsPickerEngineKind.BUILTIN || entry.kind == TtsPickerEngineKind.SCRIPT) {
                                            TextButton(onClick = {
                                                if (draft.engineKey != entry.key) {
                                                    draft = draft.copy(engineKey = entry.key, voiceId = "", voiceEdited = false)
                                                }
                                                draft = draft.copy(route = "voices")
                                            }, enabled = !pickerState.saving, modifier = Modifier.weight(1f)) {
                                                Text(stringResource(R.string.tts_picker_voice_title))
                                            }
                                        }
                                        if (entry.kind != TtsPickerEngineKind.SYSTEM) {
                                            TextButton(onClick = { actions.onManage(entry) },
                                                enabled = !pickerState.saving, modifier = Modifier.weight(1f)) {
                                                Text(stringResource(R.string.tts_manager_manage))
                                            }
                                        }
                                        entry.loginId?.let { id -> TextButton(onClick = { actions.onLogin(id) }, enabled = !pickerState.saving) {
                                            Text(stringResource(R.string.tts_picker_login))
                                        } }
                                    }
                                }
                            }
                        }
                        if (filtered.isEmpty()) item(key = "empty") { Text(stringResource(R.string.tts_picker_empty)) }
                    }
                    if (selected?.kind == TtsPickerEngineKind.SCRIPT || selected?.kind == TtsPickerEngineKind.BUILTIN) {
                        TextButton(onClick = { draft = draft.copy(route = "voices") }, enabled = !pickerState.saving, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.tts_picker_default_voice,
                                pickerState.voices.firstOrNull { it.id == draft.voiceId }?.name
                                    ?: draft.voiceId.ifBlank { stringResource(R.string.tts_cast_voice_engine_default) }))
                        }
                    }
                    Button(onClick = { actions.onSave(selected, draft.global, draft.voiceId) },
                        enabled = selected != null && selected.enabled && !pickerState.loading && !pickerState.saving &&
                            (selected.kind !in listOf(TtsPickerEngineKind.BUILTIN, TtsPickerEngineKind.SCRIPT) ||
                                (pickerState.voiceEngineKey == draft.engineKey && !pickerState.voicesLoading && pickerState.voiceError == null)),
                        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text(stringResource(R.string.tts_picker_apply))
                    }
                    if (book != null && pickerState.bookOverride) TextButton(
                        onClick = { actions.onSave(null, false, "") }, enabled = !pickerState.saving,
                        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.tts_picker_follow_global)) }
                }
            }
        }
    }
}
