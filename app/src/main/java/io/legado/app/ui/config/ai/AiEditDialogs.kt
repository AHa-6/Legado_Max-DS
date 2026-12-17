package io.legado.app.ui.config.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.ai.AiApiProtocol
import io.legado.app.ui.theme.AppDimens

/** 编辑表单公用输入：原始文本、校验反馈与主题排版，不读写配置。 */
@Composable
internal fun AiTextField(
    modifier: Modifier = Modifier,
    value: String,
    label: String,
    placeholder: String? = null,
    error: AiFormError? = null,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    minLines: Int = 1,
    onValueChange: (String) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = enabled,
        isError = error != null,
        supportingText = if (error != null) { { Text(aiFormErrorText(error)) } } else null,
        singleLine = singleLine,
        minLines = minLines,
        visualTransformation = visualTransformation,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default,
        ),
        trailingIcon = trailing,
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** 整行只有一个 Switch 语义焦点，48dp 触区并使用默认按压反馈。 */
@Composable
internal fun AiSwitchRow(
    modifier: Modifier = Modifier,
    checked: Boolean,
    title: String,
    summary: String,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = AppDimens.panelRowHorizontalPadding, vertical = AppDimens.panelTopPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            AiFormHint(text = summary)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun AiFormHint(modifier: Modifier = Modifier, text: String) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun aiFormErrorText(error: AiFormError): String = stringResource(when (error) {
    AiFormError.NAME_REQUIRED -> R.string.ai_form_name_required
    AiFormError.MODEL_ID_REQUIRED -> R.string.ai_form_model_id_required
    AiFormError.ENDPOINT_INVALID -> R.string.ai_endpoint_invalid
    AiFormError.API_KEY_INVALID -> R.string.ai_form_api_key_invalid
    AiFormError.HEADERS_INVALID -> R.string.ai_request_headers_invalid
    AiFormError.POSITIVE_INTEGER -> R.string.ai_form_positive_integer
    AiFormError.TIMEOUT_RANGE -> R.string.ai_form_timeout_range
    AiFormError.TEMPERATURE_RANGE -> R.string.ai_form_temperature_range
    AiFormError.OUTPUT_EXCEEDS_CONTEXT -> R.string.ai_form_output_exceeds_context
})

internal fun AiApiProtocol.labelResource(): Int = when (this) {
    AiApiProtocol.OPENAI -> R.string.ai_protocol_openai
    AiApiProtocol.ANTHROPIC -> R.string.ai_protocol_anthropic
    AiApiProtocol.GEMINI -> R.string.ai_protocol_gemini
}

/** 保留模块既有调用名，统一恢复 Material 按压反馈。 */
internal fun Modifier.clickableText(onClick: () -> Unit): Modifier = clickable(onClick = onClick)

