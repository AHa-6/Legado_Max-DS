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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.ui.theme.AppDimens

/** 复用内置脚本的真实音色目录；返回与保存均在当前窗口，避免叠窗输入法焦点问题。 */
@Composable
internal fun TtsEnginePickerVoicePanel(
    voices: List<TtsPickerVoice>,
    selectedVoiceId: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable(selectedVoiceId) { mutableStateOf(selectedVoiceId) }
    val filtered = remember(voices, query) {
        voices.filter { voice ->
            query.isBlank() || listOf(voice.name, voice.id, voice.language.orEmpty(),
                voice.gender.orEmpty(), voice.tags.joinToString(" ")).any { it.contains(query.trim(), true) }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)) {
        Row {
            Text(stringResource(R.string.tts_picker_voice_title), modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onBack) { Text(stringResource(R.string.cancel)) }
        }
        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text(stringResource(R.string.tts_picker_voice_search)) }, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = { onSelect("") }, modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)) {
            Text(stringResource(R.string.tts_picker_voice_inherit))
        }
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            items(filtered, key = { it.id }) { voice ->
                TtsEnginePickerCard(title = voice.name,
                    detail = listOf(voice.language.orEmpty(), voice.gender.orEmpty(), voice.id)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    selected = selectedVoiceId == voice.id, onClick = { onSelect(voice.id) })
            }
            if (filtered.isEmpty()) item {
                Text(stringResource(R.string.tts_picker_voice_empty), style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedTextField(value = manual, onValueChange = { manual = it }, singleLine = true,
            label = { Text(stringResource(R.string.tts_picker_voice_manual)) }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { onSelect(manual.trim()) }, enabled = manual.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.tts_picker_voice_use))
        }
    }
}
