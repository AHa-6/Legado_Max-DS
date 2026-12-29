package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/**
 * 音色选择面板（复用内置脚本的真实音色目录）。
 *
 * 返回与保存都在当前窗口内完成，避免叠窗带来的输入法焦点问题。
 *
 * [previewKeyOf] / [onPreview] 为第 6 项新增：每一行右侧可以试听。
 * 试听状态从外部传进来而不是在面板内部持有——面板会被重建（切搜索词、
 * 返回再进），播放器却必须跨重建继续响，因此状态归调用方；
 * 这里只负责「这一行现在是什么状态」与「点一下要试听谁」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TtsEnginePickerVoicePanel(
    voices: List<TtsPickerVoice>,
    selectedVoiceId: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
    previewStatus: VoicePreviewStatus? = null,
    previewKeyOf: ((TtsPickerVoice) -> String)? = null,
    onPreview: ((TtsPickerVoice) -> Unit)? = null,
    onPreviewText: ((TtsPickerVoice, String) -> Unit)? = null,
    saving: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    var draft by rememberSaveable(selectedVoiceId, voices.isEmpty(), stateSaver = TtsVoicePickerDraft.Saver) {
        mutableStateOf(TtsVoicePickerDraft(showManual = voices.isEmpty(), manual = selectedVoiceId))
    }
    val filtered = remember(voices, draft.query, draft.gender, draft.chineseOnly) {
        voices.filter { voice ->
            (draft.gender.isBlank() || voice.gender.equals(draft.gender, true)) &&
                (!draft.chineseOnly || voice.language?.startsWith("zh", true) == true) &&
                (draft.query.isBlank() || listOf(
                voice.name, voice.id, voice.language.orEmpty(),
                voice.gender.orEmpty(), voice.tags.joinToString(" "),
            ).any { it.contains(draft.query.trim(), true) })
        }
    }
    val currentVoiceLabel = voices.firstOrNull { it.id == selectedVoiceId }?.name
        ?: selectedVoiceId.ifBlank { stringResource(R.string.tts_cast_voice_engine_default) }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
            verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.tts_picker_voice_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onBack, enabled = !saving) { Text(stringResource(R.string.cancel)) }
        }
        Surface(
            shape = composePanelShape(),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(AppDimens.panelSpacing),
                verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
            ) {
                Text(stringResource(R.string.tts_picker_current_voice, currentVoiceLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(stringResource(R.string.tts_picker_voice_count, filtered.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            if (onRetry != null) TextButton(onClick = onRetry, enabled = !saving,
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
                Text(stringResource(R.string.retry))
            }
        }
        OutlinedTextField(
            enabled = !saving,
            value = draft.query,
            onValueChange = { draft = draft.copy(query = it) },
            singleLine = true,
            label = { Text(stringResource(R.string.tts_picker_voice_search)) },
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
            FilterChip(enabled = !saving, selected = draft.gender.isBlank(), onClick = { draft = draft.copy(gender = "") },
                label = { Text(stringResource(R.string.tts_voice_all)) })
            FilterChip(enabled = !saving, selected = draft.gender == "Male", onClick = { draft = draft.copy(gender = "Male") },
                label = { Text(stringResource(R.string.tts_cast_kind_male)) })
            FilterChip(enabled = !saving, selected = draft.gender == "Female", onClick = { draft = draft.copy(gender = "Female") },
                label = { Text(stringResource(R.string.tts_cast_kind_female)) })
            FilterChip(enabled = !saving, selected = draft.chineseOnly, onClick = { draft = draft.copy(chineseOnly = !draft.chineseOnly) },
                label = { Text(stringResource(R.string.tts_voice_chinese)) })
        }
        if (onPreviewText != null || onPreview != null) Text(stringResource(R.string.tts_preview_pauses_reading),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        previewStatus?.error?.let { Text(it, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
        TextButton(
            onClick = { if (!saving) onSelect("") },
            enabled = !saving,
            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
        ) {
            Text(stringResource(R.string.tts_picker_voice_inherit))
        }
        LazyColumn(
            Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing),
        ) {
            items(filtered, key = { it.id }) { voice ->
                val key = previewKeyOf?.invoke(voice)
                TtsEnginePickerCard(
                    title = voice.name,
                    detail = listOf(voice.language.orEmpty(), voice.gender.orEmpty(), voice.style.orEmpty(), voice.tags.joinToString(" · "))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    selected = selectedVoiceId == voice.id,
                    onClick = { if (!saving) onSelect(voice.id) },
                    enabled = !saving,
                    previewState = when {
                        key == null || previewStatus?.key != key -> VoicePreviewState.IDLE
                        else -> previewStatus.state
                    },
                    onPreview = if (onPreviewText != null) { { onPreviewText(voice, draft.sample) } }
                    else onPreview?.let { preview -> { preview(voice) } },
                )
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.tts_picker_voice_empty),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        TextButton(onClick = { draft = draft.copy(showManual = !draft.showManual) }, enabled = !saving) {
            Text(stringResource(R.string.tts_picker_voice_manual))
        }
        if (draft.showManual) {
        if (onPreviewText != null) OutlinedTextField(draft.sample, { draft = draft.copy(sample = it) }, singleLine = true,
            enabled = !saving, label = { Text(stringResource(R.string.tts_voice_sample)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            enabled = !saving,
            value = draft.manual,
            onValueChange = { draft = draft.copy(manual = it) },
            singleLine = true,
            label = { Text(stringResource(R.string.tts_picker_voice_manual)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { if (!saving) onSelect(draft.manual.trim()) },
            enabled = !saving && draft.manual.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tts_picker_voice_use))
        }
        }
    }
}