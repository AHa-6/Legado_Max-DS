package io.legado.app.ui.book.read.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerBook
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

internal class TtsEnginePickerActions(
    val onSave: (TtsPickerEngine?, Boolean, String) -> Unit,
    val onManage: () -> Unit,
    val onLogin: (Long) -> Unit,
    val onRetry: () -> Unit,
    val onClose: () -> Unit,
)

private const val DrawerHeightFraction = 0.70f
private const val GLOBAL_DRAFT_KEY = "global"
private data class TtsEnginePickerDraft(
    val query: String = "",
    val global: Boolean,
    val engineKey: String = "",
    val voiceId: String = "",
    val choosingVoice: Boolean = false,
)
private val pickerDraftSaver = listSaver<TtsEnginePickerDraft, Any>(
    save = { listOf(it.query, it.global, it.engineKey, it.voiceId, it.choosingVoice) },
    restore = { TtsEnginePickerDraft(it[0] as String, it[1] as Boolean, it[2] as String,
        it[3] as String, it[4] as Boolean) },
)

/** 搜索和选择草稿按稳定 key 保存；标题与保存按钮固定，窄屏说明及引擎列表可滚动。 */
@Composable
internal fun TtsEnginePickerScreen(
    pickerState: TtsEnginePickerState,
    book: TtsPickerBook?,
    actions: TtsEnginePickerActions,
) {
    // 草稿只跟随稳定的书籍身份；读取结果刷新时不能重建草稿。
    val draftKey = book?.bookUrl ?: GLOBAL_DRAFT_KEY
    var draft by rememberSaveable(draftKey, stateSaver = pickerDraftSaver) {
        mutableStateOf(TtsEnginePickerDraft(global = book == null))
    }
    var seeded by rememberSaveable(draftKey) { mutableStateOf(false) }
    // 只在首次拿到已加载结果时补默认值：空值说明用户还没选，保留其已有编辑。
    if (!seeded && !pickerState.loading) {
        seeded = true
        draft = draft.copy(
            engineKey = draft.engineKey.ifBlank { pickerState.selectedKey },
            voiceId = draft.voiceId.ifBlank { pickerState.voiceId },
        )
    }
    val defaultName = stringResource(R.string.tts_picker_system_default)
    val builtinName = stringResource(R.string.tts_builtin_microsoft)
    val entries = remember(pickerState.entries, defaultName, builtinName) {
        listOf(
            TtsPickerEngine("system", defaultName, "", TtsPickerEngineKind.SYSTEM,
                ""),
            TtsPickerEngine("builtin", builtinName, "", TtsPickerEngineKind.BUILTIN, null),
        ) + pickerState.entries
    }
    val filtered = remember(entries, draft.query) {
        entries.filter { draft.query.isBlank() || it.name.contains(draft.query.trim(), true) ||
            it.detail.contains(draft.query.trim(), true) || it.key.contains(draft.query.trim(), true) }
    }
    val selectedEntry = entries.firstOrNull { it.key == draft.engineKey }
    val currentName = entries.firstOrNull { it.key == pickerState.selectedKey }?.name
        ?: stringResource(R.string.tts_picker_unavailable)
    // 全局入口没有书籍身份，草稿必须按全局语义展示作用范围。
    if (book == null && !draft.global) draft = draft.copy(global = true)
    BackHandler(draft.choosingVoice) { draft = draft.copy(choosingVoice = false) }
    Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.fillMaxWidth()
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * DrawerHeightFraction).dp)
            .padding(AppDimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
            if (draft.choosingVoice) {
                TtsEnginePickerVoicePanel(voices = pickerState.voices, selectedVoiceId = draft.voiceId,
                    onSelect = { draft = draft.copy(voiceId = it, choosingVoice = false) },
                    onBack = { draft = draft.copy(choosingVoice = false) })
            } else {
                Row(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.speak_engine), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = actions.onClose, enabled = !pickerState.saving) { Text(stringResource(R.string.close)) }
                }
                Text(stringResource(R.string.tts_picker_current, currentName,
                    stringResource(if (pickerState.bookOverride) R.string.tts_picker_scope_book else R.string.tts_picker_scope_global)),
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = draft.query, onValueChange = { draft = draft.copy(query = it) }, singleLine = true,
                    label = { Text(stringResource(R.string.tts_picker_search)) }, modifier = Modifier.fillMaxWidth())
                if (pickerState.loading || pickerState.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
                    item(key = "scope") {
                        if (book != null) Row {
                            TextButton(onClick = { draft = draft.copy(global = false) }, enabled = !pickerState.saving,
                                modifier = Modifier.semantics { selected = !draft.global }.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                                Text((if (!draft.global) "✓ " else "") + stringResource(R.string.book))
                            }
                            TextButton(onClick = { draft = draft.copy(global = true) }, enabled = !pickerState.saving,
                                modifier = Modifier.semantics { selected = draft.global }.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                                Text((if (draft.global) "✓ " else "") + stringResource(R.string.general))
                            }
                        }
                        Text(stringResource(if (draft.global) R.string.tts_picker_global_hint else R.string.tts_picker_book_hint,
                            book?.name.orEmpty()), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    pickerState.error?.let { error -> item(key = "error") {
                        Text(stringResource(R.string.tts_picker_error, error), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = actions.onRetry, enabled = !pickerState.saving) { Text(stringResource(R.string.tts_picker_retry)) }
                    } }
                    items(filtered, key = { it.key }) { entry ->
                        val typeLabel = stringResource(when (entry.kind) {
                            TtsPickerEngineKind.BUILTIN -> R.string.tts_picker_builtin
                            TtsPickerEngineKind.HTTP -> R.string.tts_picker_http
                            TtsPickerEngineKind.SYSTEM -> R.string.tts_picker_system
                        })
                        TtsEnginePickerCard(title = entry.name,
                            detail = listOf(typeLabel, entry.detail,
                                if (entry.key == pickerState.selectedKey) stringResource(R.string.tts_picker_in_use) else "")
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            selected = entry.key == draft.engineKey,
                            onClick = { if (!pickerState.saving) draft = draft.copy(engineKey = entry.key) })
                    }
                    if (filtered.isEmpty()) item(key = "empty") { Text(stringResource(R.string.tts_picker_empty)) }
                    if (selectedEntry?.kind == TtsPickerEngineKind.BUILTIN) item(key = "voice") {
                        TextButton(onClick = { draft = draft.copy(choosingVoice = true) }, enabled = !pickerState.loading && !pickerState.saving,
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                            Text(stringResource(R.string.tts_picker_default_voice,
                                pickerState.voices.firstOrNull { it.id == draft.voiceId }?.name
                                    ?: draft.voiceId.ifBlank { stringResource(R.string.tts_cast_voice_engine_default) }))
                        }
                        Text(stringResource(R.string.tts_picker_voice_global), style = MaterialTheme.typography.bodySmall)
                    }
                    selectedEntry?.loginId?.let { loginId -> item(key = "login") {
                        TextButton(onClick = { actions.onLogin(loginId) }, enabled = !pickerState.saving) {
                            Text(stringResource(R.string.tts_picker_login))
                        }
                    } }
                }
                Button(onClick = { actions.onSave(selectedEntry, draft.global, draft.voiceId) },
                    enabled = selectedEntry != null && !pickerState.loading && !pickerState.saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                    Text(stringResource(R.string.tts_picker_apply))
                }
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = actions.onManage, enabled = !pickerState.saving, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tts_picker_manage))
                    }
                    if (book != null && pickerState.bookOverride) TextButton(
                        onClick = { actions.onSave(null, false, draft.voiceId) }, enabled = !pickerState.saving,
                        modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tts_picker_follow_global)) }
                }
            }
        }
    }
}
