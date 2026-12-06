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
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsEngineStore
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
    val importing: Boolean = false,
    val library: Boolean = false,
)
private val pickerDraftSaver = listSaver<TtsEnginePickerDraft, Any>(
    save = { listOf(it.query, it.global, it.engineKey, it.voiceId, it.choosingVoice, it.importing, it.library) },
    restore = { TtsEnginePickerDraft(it[0] as String, it[1] as Boolean, it[2] as String,
        it[3] as String, it[4] as Boolean, it[5] as Boolean, it[6] as Boolean) },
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
    // 试听状态必须活在「音色面板」与「引擎列表」之上：两处都要显示同一份播放状态，
    // 而且面板关闭再打开时正在响的那一段不能被重建掉。
    val previewHost = rememberVoicePreviewHost()
    // 试听身份键需要引擎 id（同一音色 id 在不同引擎里是两套请求），
    // 这里取同一个内置引擎实例，仅用于算 key。
    val previewEngine = remember { TtsEngineStore.builtinEngine() }
    // 导入结果的提示与已导入列表：列表要在导入后立刻变化，因此存在本地状态里，
    // 与 Store 的 pref 读写在同一次点击内串起来（导入是同步 pref 写，不需要额外刷新链路）。
    var importNotice by rememberSaveable(draftKey) { mutableStateOf<String?>(null) }
    var importedEngines by remember {
        mutableStateOf(TtsEngineStore.importedEngines())
    }
    BackHandler(draft.choosingVoice || draft.importing || draft.library) {
        draft = draft.copy(choosingVoice = false, importing = false, library = false)
    }
    Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.fillMaxWidth()
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * DrawerHeightFraction).dp)
            .padding(AppDimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
            if (draft.library) {
                ReadAloudEngineLibraryPanel(
                    onBack = { draft = draft.copy(library = false) },
                )
            } else if (draft.importing) {
                ReadAloudEngineImportPanel(
                    onImported = { name ->
                        draft = draft.copy(importing = false)
                        importNotice = name
                        importedEngines = TtsEngineStore.importedEngines()
                    },
                    onBack = { draft = draft.copy(importing = false) },
                )
            } else if (draft.choosingVoice) {
                TtsEnginePickerVoicePanel(
                    voices = pickerState.voices,
                    selectedVoiceId = draft.voiceId,
                    onSelect = { draft = draft.copy(voiceId = it, choosingVoice = false) },
                    onBack = { draft = draft.copy(choosingVoice = false) },
                    previewStatus = previewHost.status,
                    previewKeyOf = { voice -> previewKeyOf(previewEngine, voice) },
                    onPreview = { voice ->
                        previewHost.preview(previewEngine, voice.toTtsVoice(), null)
                    },
                )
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
                            TtsPickerEngineKind.SCRIPT -> R.string.tts_picker_script
                            TtsPickerEngineKind.HTTP -> R.string.tts_picker_http
                            TtsPickerEngineKind.SYSTEM -> R.string.tts_picker_system
                        })
                        // 内置引擎与导入脚本都给试听：两者下面都挂着音色目录。
                        // 脚本引擎的音色目录要按它自己的脚本取，因此进度条缩进到列表项本身。
                        val previewVoice = pickerState.voices.firstOrNull {
                            it.id == pickerState.voiceId
                        } ?: pickerState.voices.firstOrNull()
                        val previewKey = previewVoice?.takeIf {
                            entry.kind == TtsPickerEngineKind.BUILTIN
                        }?.let { voice -> previewKeyOf(previewEngine, voice) }
                        TtsEnginePickerCard(title = entry.name,
                            detail = listOf(typeLabel, entry.detail,
                                if (entry.key == pickerState.selectedKey) stringResource(R.string.tts_picker_in_use) else "")
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            selected = entry.key == draft.engineKey,
                            // 点一下就选中：选中之后按下方「保存并切换」才落到本书/全局
                            onClick = { if (!pickerState.saving) draft = draft.copy(engineKey = entry.key) },
                            previewState = if (previewKey != null && previewHost.status?.key == previewKey)
                                previewHost.status.state else VoicePreviewState.IDLE,
                            onPreview = previewVoice?.takeIf { entry.kind == TtsPickerEngineKind.BUILTIN }
                                ?.let { voice ->
                                    { previewHost.preview(previewEngine, voice.toTtsVoice(), null) }
                                },
                        )
                    }
                    if (filtered.isEmpty()) item(key = "empty") { Text(stringResource(R.string.tts_picker_empty)) }
                    // 脚本引擎与内置引擎一样有默认音色可选；HTTP 规则的音色由服务自己决定
                    if (selectedEntry?.kind == TtsPickerEngineKind.BUILTIN ||
                        selectedEntry?.kind == TtsPickerEngineKind.SCRIPT
                    ) item(key = "voice") {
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
                    // 脚本导入：NG 允许用户自己加脚本引擎，蝶书此前只有内置那一份。
                    TextButton(
                        onClick = { draft = draft.copy(importing = true) },
                        enabled = !pickerState.saving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.tts_engine_import))
                    }
                    // 引擎库：对应 NG 资源中心的听书引擎栏，直接从 legado-resources 下载
                    TextButton(
                        onClick = { draft = draft.copy(library = true) },
                        enabled = !pickerState.saving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.tts_resource_center))
                    }
                    if (book != null && pickerState.bookOverride) TextButton(
                        onClick = { actions.onSave(null, false, draft.voiceId) }, enabled = !pickerState.saving,
                        modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tts_picker_follow_global)) }
                }
                importNotice?.let { name ->
                    Text(
                        stringResource(R.string.tts_engine_import_done, 1) + " · " + name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                // 已导入引擎：可设为本书引擎 / 可删除。
                // selectedId 取当前生效的脚本引擎 id，用来标出「使用中」并禁用重复点击。
                ReadAloudImportedEngineList(
                    engines = importedEngines,
                    selectedId = TtsCacheParams.scriptEngineId(pickerState.selectedKey),
                    onRemove = { engine ->
                        TtsEngineStore.removeImportedEngine(engine.id)
                        importedEngines = TtsEngineStore.importedEngines()
                        importNotice = null
                    },
                    onSelect = { engine ->
                        // 走与引擎列表完全相同的保存通道：写 Book.ttsEngine = script:<id>，
                        // 由 TtsCacheParams.kind 识别为脚本引擎并路由到 HttpReadAloudService。
                        actions.onSave(
                            TtsPickerEngine(
                                key = TtsCacheParams.scriptSelection(engine.id),
                                name = engine.name,
                                detail = TtsEngineStore.parseVersion(engine.script),
                                kind = TtsPickerEngineKind.SCRIPT,
                                value = engine.id,
                            ),
                            draft.global,
                            draft.voiceId,
                        )
                    },
                )
            }
        }
    }
}
