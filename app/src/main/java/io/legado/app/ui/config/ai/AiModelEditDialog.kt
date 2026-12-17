package io.legado.app.ui.config.ai

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.legado.app.R
import io.legado.app.ui.config.widget.ConfigEditDialogFrame

/** 模型参数与传输方式在原编辑入口统一配置，保存前检查每个字段及预算关系。 */
@Composable
internal fun AiModelEditDialog(
    modifier: Modifier = Modifier,
    draft: AiModelDraft,
    saving: Boolean,
    error: AiConfigFeedback?,
    onChange: (AiModelDraft.() -> AiModelDraft) -> Unit,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    val validation = draft.validate()
    ConfigEditDialogFrame(
        modifier = modifier,
        title = stringResource(if (draft.base.id.isBlank()) R.string.ai_model_add else R.string.ai_model_edit),
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
        confirmEnabled = !saving && validation.isValid,
    ) {
        AiTextField(value = draft.modelId, label = stringResource(R.string.ai_model_id),
            placeholder = stringResource(R.string.ai_model_id_hint), error = validation.modelId,
            enabled = !saving, onValueChange = { value -> onChange { copy(modelId = value) } })
        AiTextField(value = draft.name, label = stringResource(R.string.ai_model_display_name),
            placeholder = stringResource(R.string.ai_model_display_name_hint), enabled = !saving,
            onValueChange = { value -> onChange { copy(name = value) } })
        AiTextField(value = draft.temperature, label = stringResource(R.string.ai_model_temperature),
            placeholder = stringResource(R.string.ai_model_temperature_hint), error = validation.temperature,
            enabled = !saving, keyboardType = KeyboardType.Decimal,
            onValueChange = { value -> onChange { copy(temperature = value) } })
        AiTextField(value = draft.maxTokens, label = stringResource(R.string.ai_model_max_tokens),
            placeholder = stringResource(R.string.ai_model_max_tokens_hint), error = validation.maxTokens,
            enabled = !saving, keyboardType = KeyboardType.Number,
            onValueChange = { value -> onChange { copy(maxTokens = value) } })
        AiTextField(value = draft.contextWindow, label = stringResource(R.string.ai_model_context_window),
            placeholder = stringResource(R.string.ai_model_context_window_hint), error = validation.contextWindow,
            enabled = !saving, keyboardType = KeyboardType.Number,
            onValueChange = { value -> onChange { copy(contextWindow = value) } })
        AiFormHint(text = stringResource(R.string.ai_model_budget_summary))
        AiSwitchRow(checked = draft.streaming, title = stringResource(R.string.ai_model_streaming),
            summary = stringResource(R.string.ai_model_streaming_summary), enabled = !saving,
            onCheckedChange = { value -> onChange { copy(streaming = value) } })
        AiSwitchRow(checked = draft.supportsReasoning, title = stringResource(R.string.ai_model_supports_reasoning),
            summary = stringResource(R.string.ai_model_supports_reasoning_summary), enabled = !saving,
            onCheckedChange = { value -> onChange { copy(supportsReasoning = value) } })
        if (saving) Text(stringResource(R.string.ai_config_saving), style = MaterialTheme.typography.bodySmall)
        error?.let { Text(aiConfigFeedbackText(it), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
    }
}
