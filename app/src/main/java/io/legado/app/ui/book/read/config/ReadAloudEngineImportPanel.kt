package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.ui.theme.AppDimens

/**
 * 导入朗读引擎脚本（对齐 NG 的引擎导入）。
 *
 * 交互刻意保持最简：粘贴脚本 → 选冲突策略 → 导入。
 * 不在这里做脚本语法校验（那需要在主线程跑 Rhino），只校验头部元信息；
 * 真正的可用性由用户在试听里验证——试听按钮就在隔壁列表里。
 *
 * @param onImported 导入成功后回调，带上引擎名，用于提示与刷新列表
 */
@Composable
internal fun ReadAloudEngineImportPanel(
    onImported: (String) -> Unit,
    onBack: () -> Unit,
) {
    var script by rememberSaveable { mutableStateOf("") }
    var overwrite by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val emptyHint = stringResource(R.string.tts_engine_import_empty)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.tts_engine_import),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onBack) { Text(stringResource(R.string.cancel)) }
        }
        Text(
            stringResource(R.string.tts_engine_import_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = script,
            onValueChange = {
                script = it
                error = null
            },
            label = { Text("JavaScript") },
            minLines = 8,
            maxLines = 14,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.tts_engine_import_conflict),
            style = MaterialTheme.typography.labelMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
            // 两个互斥选项用 TextButton + 勾选前缀：与项目其他「二选一」保持同一写法，
            // 不为这一处单独引入 RadioButton 的排版
            TextButton(
                onClick = { overwrite = true },
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
            ) {
                Text((if (overwrite) "✓ " else "") + stringResource(R.string.tts_engine_import_overwrite))
            }
            TextButton(
                onClick = { overwrite = false },
                modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
            ) {
                Text((if (!overwrite) "✓ " else "") + stringResource(R.string.tts_engine_import_duplicate))
            }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = {
                if (script.isBlank()) {
                    error = emptyHint
                    return@Button
                }
                val conflict = if (overwrite) TtsEngineStore.ImportConflict.OVERWRITE
                else TtsEngineStore.ImportConflict.KEEP_BOTH
                TtsEngineStore.importScript(script, conflict)
                    .onSuccess { engine ->
                        script = ""
                        onImported(engine.name)
                    }
                    .onFailure { throwable ->
                        error = throwable.localizedMessage ?: throwable.javaClass.simpleName
                    }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
        ) {
            Text(stringResource(R.string.tts_engine_import))
        }
    }
}

/**
 * 已导入引擎列表。
 *
 * [onSelect] 不为空时每一项都能直接设为本书（或全局）引擎：
 * 引擎列表里也已经列出这些脚本，这里再给一份入口是因为用户刚导入完就站在这个面板里，
 * 让他滑回列表顶部再找一遍是不必要的往返。
 */
@Composable
internal fun ReadAloudImportedEngineList(
    engines: List<TtsEngineStore.ImportedEngine>,
    selectedId: String?,
    onRemove: (TtsEngineStore.ImportedEngine) -> Unit,
    onSelect: ((TtsEngineStore.ImportedEngine) -> Unit)? = null,
) {
    if (engines.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
        Text(
            stringResource(R.string.tts_engine_import),
            style = MaterialTheme.typography.labelMedium,
        )
        engines.forEach { engine ->
            val active = engine.id == selectedId
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = engine.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                )
                if (onSelect != null) {
                    TextButton(
                        onClick = { onSelect(engine) },
                        enabled = !active,
                        modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                    ) {
                        Text(
                            stringResource(
                                if (active) R.string.tts_picker_in_use else R.string.tts_engine_use
                            )
                        )
                    }
                }
                TextButton(
                    onClick = { onRemove(engine) },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                ) {
                    Text(stringResource(R.string.delete))
                }
            }
        }
    }
}