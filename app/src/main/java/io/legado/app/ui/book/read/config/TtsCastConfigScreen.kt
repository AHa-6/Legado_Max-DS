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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.help.tts.TtsEngineStore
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
)

/** NG 式角色名册与默认音色分区；所有 Store/DB/分析调用都由状态持有者负责。 */
@Composable
internal fun TtsCastConfigScreen(
    castState: TtsEnginePickerCastState,
    actions: TtsEnginePickerCastActions,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val cast = castState.cast
    val editable = !castState.loading && !castState.busy && !castState.analyzing
    // 试听宿主挂在屏幕根上：面板会被切来切去，播放状态必须活在更外层
    val previewHost = rememberVoicePreviewHost()
    val previewEngine = remember { TtsEngineStore.builtinEngine() }
    val speakers = remember(cast.speakers, query) {
        cast.speakers.filter { query.isBlank() || it.name.contains(query.trim(), true) ||
            it.aliases.any { name -> name.contains(query.trim(), true) } }
    }
    BackHandler(castState.voiceTarget != null || castState.clearConfirmation) {
        actions.onVoiceTarget(null)
        actions.onClearConfirm(false)
    }
    when {
        castState.voiceTarget != null -> {
            val target = castState.voiceTarget
            val voiceId = target.speaker?.let { cast.speaker(it)?.voiceId }
                ?: target.kind?.let { cast.fallbackVoice(it) }.orEmpty()
            TtsEnginePickerVoicePanel(
                voices = if (castState.kind == TtsPickerEngineKind.BUILTIN ||
                    castState.kind == TtsPickerEngineKind.SCRIPT
                ) castState.voices else emptyList(),
                selectedVoiceId = voiceId,
                onSelect = actions.onSaveVoice,
                onBack = { actions.onVoiceTarget(null) },
                previewStatus = previewHost.status,
                previewKeyOf = { voice -> previewKeyOf(previewEngine, voice) },
                onPreview = { voice -> previewHost.preview(previewEngine, voice.toTtsVoice(), null) },
            )
        }
        castState.clearConfirmation -> {
            Column(verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
                Text(stringResource(R.string.tts_cast_clear_confirm_message), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { actions.onClearConfirm(false) }) { Text(stringResource(R.string.cancel)) }
                Button(onClick = actions.onClear, enabled = editable) { Text(stringResource(R.string.tts_cast_clear)) }
            }
        }
        else -> LazyColumn(
            verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
        ) {
            item(key = "mode") {
                Row(modifier = Modifier.fillMaxWidth()
                    .toggleable(cast.enabled, enabled = editable && (castState.kind != TtsPickerEngineKind.SYSTEM || cast.enabled),
                        role = Role.Switch, onValueChange = actions.onEnabled)
                    .heightIn(min = AppDimens.panelRowMinHeight), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.tts_cast_enable), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.tts_cast_enable_summary), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = cast.enabled, onCheckedChange = null,
                        enabled = editable && (castState.kind != TtsPickerEngineKind.SYSTEM || cast.enabled))
                }
                if (castState.loading || castState.busy || castState.analyzing) LinearProgressIndicator(Modifier.fillMaxWidth())
                TtsEnginePickerCastFeedback(castState, actions.onRetry)
            }
            item(key = "engine") {
                Text(stringResource(when (castState.kind) {
                    TtsPickerEngineKind.SYSTEM -> R.string.tts_picker_cast_system_hint
                    TtsPickerEngineKind.HTTP -> R.string.tts_picker_cast_http_hint
                    TtsPickerEngineKind.BUILTIN -> R.string.tts_picker_cast_builtin_hint
                    // 脚本引擎同样有音色目录，多角色可用；提示与内置一致即可
                    TtsPickerEngineKind.SCRIPT -> R.string.tts_picker_cast_builtin_hint
                }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    TextButton(onClick = actions.onPicker, enabled = editable, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.speak_engine))
                    }
                    if (castState.kind != TtsPickerEngineKind.BUILTIN) TextButton(onClick = actions.onBuiltin,
                        enabled = editable, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tts_picker_use_builtin))
                    }
                }
            }
            // 分析入口在未启用多人时也可发现：用户能先识别人名再决定如何朗读。
            item(key = "analysis") { TtsEnginePickerCastAnalysisCard(castState = castState, actions = actions) }
            if (cast.enabled && castState.kind != TtsPickerEngineKind.SYSTEM) {
                item(key = "defaults") {
                    Text(stringResource(R.string.tts_cast_fallback_section), style = MaterialTheme.typography.titleSmall)
                    Column(verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
                        TtsPickerSpeakerKind.entries.forEach { kind ->
                            TtsEnginePickerCard(title = stringResource(ttsPickerKindLabel(kind)),
                                detail = ttsPickerVoiceName(cast.fallbackVoice(kind), castState), selected = false,
                                onClick = { if (editable) actions.onVoiceTarget(TtsEnginePickerVoiceTarget(kind = kind)) })
                        }
                    }
                }
                item(key = "search") {
                    Text(stringResource(R.string.tts_picker_cast_count, cast.speakers.size), style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                        label = { Text(stringResource(R.string.tts_picker_cast_search)) }, modifier = Modifier.fillMaxWidth())
                    if (speakers.isEmpty()) Text(stringResource(R.string.tts_cast_speaker_empty),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = AppDimens.panelSpacing))
                }
                items(speakers, key = { "speaker:${it.name}" }) { speaker ->
                    TtsEnginePickerCastSpeakerCard(speaker = speaker, castState = castState, actions = actions)
                }
            }
            if (castState.kind != TtsPickerEngineKind.SYSTEM) {
                item(key = "apply") {
                    Text(stringResource(R.string.tts_picker_cast_saved_hint), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = actions.onApply, enabled = editable,
                        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text(stringResource(R.string.tts_cast_apply_now))
                    }
                    TextButton(onClick = { actions.onClearConfirm(true) }, enabled = editable,
                        modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text(stringResource(R.string.tts_cast_clear), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
