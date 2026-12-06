package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.ui.theme.AppDimens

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
@Composable
internal fun TtsEnginePickerVoicePanel(
    voices: List<TtsPickerVoice>,
    selectedVoiceId: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
    previewStatus: VoicePreviewStatus? = null,
    previewKeyOf: ((TtsPickerVoice) -> String)? = null,
    onPreview: ((TtsPickerVoice) -> Unit)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable(selectedVoiceId) { mutableStateOf(selectedVoiceId) }
    val filtered = remember(voices, query) {
        voices.filter { voice ->
            query.isBlank() || listOf(
                voice.name, voice.id, voice.language.orEmpty(),
                voice.gender.orEmpty(), voice.tags.joinToString(" "),
            ).any { it.contains(query.trim(), true) }
        }
    }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
    ) {
        Row {
            Text(
                stringResource(R.string.tts_picker_voice_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onBack) { Text(stringResource(R.string.cancel)) }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text(stringResource(R.string.tts_picker_voice_search)) },
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(
            onClick = { onSelect("") },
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
                    detail = listOf(voice.language.orEmpty(), voice.gender.orEmpty(), voice.id)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    selected = selectedVoiceId == voice.id,
                    onClick = { onSelect(voice.id) },
                    previewState = when {
                        key == null || previewStatus?.key != key -> VoicePreviewState.IDLE
                        else -> previewStatus.state
                    },
                    onPreview = onPreview?.let { preview -> { preview(voice) } },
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
        if (onPreview != null) {
            Text(
                stringResource(R.string.tts_preview_long_press_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = manual,
            onValueChange = { manual = it },
            singleLine = true,
            label = { Text(stringResource(R.string.tts_picker_voice_manual)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onSelect(manual.trim()) },
            enabled = manual.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tts_picker_voice_use))
        }
    }
}