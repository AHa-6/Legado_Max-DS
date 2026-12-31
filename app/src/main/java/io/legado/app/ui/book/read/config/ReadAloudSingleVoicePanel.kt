package io.legado.app.ui.book.read.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor

/**
 * 同一听书抽屉中的本书单人声音目录；继承宿主主题，不创建窗口或写入全局默认。
 *
 * [onSelect] 只提交 ID（空值恢复引擎默认），宿主等待 VM 成功事件后再返回。
 * [onEngine] 进入同窗引擎页；撤销回调交由持有原始数据层凭据的 VM 处理。
 */
@Composable
internal fun ReadAloudSingleVoicePanel(
    castState: TtsEnginePickerCastState,
    onSelect: (String) -> Unit,
    onEngine: () -> Unit,
    onUndo: () -> Unit,
    onDismissUndo: () -> Unit,
    onRetry: () -> Unit,
) {
    val editable = !castState.loading && !castState.busy && !castState.analyzing && !castState.localAnalyzing
    val preview = rememberVoicePreviewHost()
    val engine = rememberPreviewEngine(castState.engineKey, castState.catalogGeneration)
    var query by rememberSaveable(castState.bookUrl, castState.engineKey) { mutableStateOf("") }
    val filtered = remember(castState.voices, query) {
        castState.voices.filter { voice -> voice.id.isNotBlank() && (query.isBlank() || listOf(
            voice.name, voice.id, voice.language.orEmpty(), voice.gender.orEmpty(),
            voice.style.orEmpty(), voice.tags.joinToString(" "),
        ).any { it.contains(query.trim(), ignoreCase = true) }) }
    }
    DisposableEffect(castState.bookUrl, castState.engineKey, castState.catalogGeneration) { onDispose { preview.stop() } }
    LaunchedEffect(castState.busy, castState.analyzing, castState.localAnalyzing) {
        if (castState.busy || castState.analyzing || castState.localAnalyzing) preview.stop()
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
        item(key = 0) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                TtsPickerSearchHeader(
                    query = query,
                    onQueryChange = { query = it },
                    hint = stringResource(R.string.tts_picker_voice_search),
                    enabled = editable && castState.singleVoiceSupported,
                ) {
                    Text(stringResource(R.string.tts_single_voice_title), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { preview.stop(); onEngine() }, enabled = editable) {
                        Text(stringResource(R.string.speak_engine))
                    }
                }
                Text(stringResource(R.string.tts_single_voice_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (preview.status?.state == VoicePreviewState.PLAYING ||
                    preview.status?.state == VoicePreviewState.LOADING) {
                    TextButton(onClick = preview.stop,
                        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        Text(stringResource(R.string.tts_preview_stop))
                    }
                }
                TtsEnginePickerVoiceUndoCard(castState, onUndo = { preview.stop(); onUndo() }, onDismissUndo = onDismissUndo)
                if (!editable) LinearProgressIndicator(Modifier.fillMaxWidth())
                castState.error?.let { error ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.tts_picker_error, error), Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { preview.stop(); onRetry() }, enabled = editable,
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
                preview.status?.error?.let { Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall) }
                if (!castState.loading && castState.error == null && !castState.singleVoiceSupported) {
                    Text(stringResource(R.string.tts_single_voice_unsupported), style = MaterialTheme.typography.bodyMedium)
                } else if (castState.singleVoiceSupported) {
                    // 显示真实有效声音；选择态仍使用覆盖 ID，不能误保存引擎默认值为本书覆盖。
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.tts_picker_current_voice,
                            ttsPickerVoiceName(castState.effectiveSingleVoiceId, castState)), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.tts_picker_voice_count, filtered.size),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { preview.stop(); onSelect("") }, enabled = editable,
                        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)) {
                        RadioButton(selected = castState.singleVoiceId.isEmpty(), onClick = null, enabled = editable)
                        Text(stringResource(R.string.tts_picker_voice_inherit))
                    }
                }
            }
        }
        if (castState.singleVoiceSupported) {
            items(filtered, key = { it.id }) { voice ->
                val status = preview.status?.takeIf { engine != null && it.key == previewKeyOf(engine, voice) }
                SingleVoiceChoiceCard(voice, castState.singleVoiceId == voice.id, editable,
                    status?.state ?: VoicePreviewState.IDLE, engine != null && editable,
                    onSelect = { preview.stop(); onSelect(voice.id) },
                    onPreview = {
                        if (status?.state == VoicePreviewState.PLAYING || status?.state == VoicePreviewState.LOADING) {
                            preview.stop()
                        } else if (engine != null) preview.preview(engine, voice.toTtsVoice(), null)
                    })
            }
            if (filtered.isEmpty()) item(key = 1) {
                if (query.isNotBlank()) {
                    Text(stringResource(R.string.query_no_result), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { query = "" }, enabled = editable) {
                        Text(stringResource(R.string.bcs_clear_search))
                    }
                } else Text(stringResource(R.string.tts_picker_voice_empty), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** 选择与试听分别持有可禁用的命中区域；忙态下不发送重复写入。 */
@Composable
private fun SingleVoiceChoiceCard(
    voice: TtsPickerVoice,
    selected: Boolean,
    editable: Boolean,
    previewState: VoicePreviewState,
    canPreview: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
) {
    Surface(modifier = Modifier.semantics { isTraversalGroup = true }, shape = composePanelShape(),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else pageCardContainerColor(),
        border = BorderStroke(AppDimens.panelRowDividerThickness,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.panelSpacing, vertical = AppDimens.bookInfoSmallSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            Row(Modifier.weight(1f).heightIn(min = AppDimens.bookInfoTouchTarget)
                .selectable(selected, enabled = editable, role = Role.RadioButton, onClick = onSelect)
                .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(voice.name, style = MaterialTheme.typography.titleSmall)
                    Text(listOf(voice.language.orEmpty(), voice.gender.orEmpty(), voice.style.orEmpty(),
                        voice.tags.joinToString(" · ")).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RadioButton(selected, onClick = null, enabled = editable)
            }
            IconButton(onClick = onPreview, enabled = canPreview, modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
                val description = stringResource(if (previewState == VoicePreviewState.IDLE) R.string.tts_preview_play
                    else R.string.tts_preview_stop)
                if (previewState == VoicePreviewState.LOADING) {
                    CircularProgressIndicator(modifier = Modifier.size(AppDimens.panelRowIconSize)
                        .semantics { contentDescription = description }, strokeWidth = AppDimens.shelfLoadingStrokeWidth)
                } else Icon(if (previewState == VoicePreviewState.PLAYING) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = description, modifier = Modifier.size(AppDimens.panelRowIconSize))
            }
        }
    }
}