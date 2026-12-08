package io.legado.app.ui.book.read.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/** 大脚本留在窗口状态中，不放进 Bundle，避免 Binder 大载荷。 */
internal data class TtsScriptEditorState(val key: String = "", val script: String = "", val importing: Boolean = false, val overwrite: Boolean = false)

@Composable
internal fun TtsScriptEditorPanel(
    state: TtsScriptEditorState,
    busy: Boolean,
    error: String?,
    onChange: (TtsScriptEditorState) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    BackHandler(!busy) { onBack() }
    Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.85f).dp).imePadding().verticalScroll(rememberScrollState()).padding(AppDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
        Text(stringResource(if (state.importing) R.string.tts_manager_import else R.string.edit),
            style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.tts_manager_import_hint), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = state.script, onValueChange = { onChange(state.copy(script = it)) },
            label = { Text(stringResource(R.string.tts_manager_source)) }, minLines = 8, maxLines = 16,
            enabled = !busy, modifier = Modifier.fillMaxWidth())
        if (state.importing) {
            Text(stringResource(R.string.tts_engine_import_conflict), style = MaterialTheme.typography.labelMedium)
            Row(Modifier.fillMaxWidth()) {
                FilterChip(selected = !state.overwrite,
                    onClick = { onChange(state.copy(overwrite = false)) }, enabled = !busy,
                    label = { Text(stringResource(R.string.tts_engine_import_duplicate)) })
                Spacer(Modifier.width(AppDimens.bookInfoSmallSpacing))
                FilterChip(selected = state.overwrite,
                    onClick = { onChange(state.copy(overwrite = true)) }, enabled = !busy,
                    label = { Text(stringResource(R.string.tts_engine_import_overwrite)) })
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = onBack, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.cancel))
            }
            Button(onClick = onSave, enabled = !busy && state.script.isNotBlank(), modifier = Modifier.weight(1f)) {
                Text(stringResource(if (state.importing) R.string.tts_manager_import_action else R.string.tts_manager_save))
            }
        }
    }
}
