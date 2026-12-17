package io.legado.app.ui.config.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.ai.AiApiProtocol
import io.legado.app.ui.config.widget.ConfigEditDialogFrame
import io.legado.app.ui.theme.AppDimens

/** 既有供应商入口的完整连接表单；输入与可见状态由页面 ViewModel 持有。 */
@Composable
internal fun AiProviderEditDialog(
    modifier: Modifier = Modifier,
    draft: AiProviderDraft,
    keyVisible: Boolean,
    saving: Boolean,
    error: AiConfigFeedback?,
    onChange: (AiProviderDraft.() -> AiProviderDraft) -> Unit,
    onToggleKey: () -> Unit,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    val validation = draft.validate()
    ConfigEditDialogFrame(
        modifier = modifier,
        title = stringResource(if (draft.base.id.isBlank()) R.string.ai_provider_add else R.string.ai_provider_edit),
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
        confirmEnabled = !saving && validation.isValid,
    ) {
        AiTextField(value = draft.name, label = stringResource(R.string.ai_provider_name),
            placeholder = stringResource(R.string.ai_provider_name_hint), error = validation.name,
            enabled = !saving, onValueChange = { value -> onChange { copy(name = value) } })
        AiProtocolSelector(protocol = draft.protocol, enabled = !saving,
            onSelect = { value -> onChange { copy(protocol = value) } })
        AiTextField(value = draft.baseUrl, label = stringResource(R.string.ai_provider_base_url),
            placeholder = draft.protocol.defaultEndpointHint(), error = validation.baseUrl,
            enabled = !saving, keyboardType = KeyboardType.Uri,
            onValueChange = { value -> onChange { copy(baseUrl = value) } })
        AiFormHint(text = stringResource(R.string.ai_provider_endpoint_summary, draft.protocol.defaultEndpointHint()))
        AiTextField(value = draft.apiKey, label = stringResource(R.string.ai_provider_api_key),
            placeholder = stringResource(R.string.ai_provider_key_hint), error = validation.apiKey,
            enabled = !saving, keyboardType = KeyboardType.Password,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            onValueChange = { value -> onChange { copy(apiKey = value) } },
            trailing = {
                IconButton(onClick = onToggleKey, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painter = painterResource(if (keyVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off),
                        contentDescription = stringResource(if (keyVisible) R.string.sensitive_text_hide else R.string.sensitive_text_show))
                }
            })
        AiFormHint(text = stringResource(R.string.ai_provider_key_summary))
        AiTextField(value = draft.headers, label = stringResource(R.string.ai_provider_headers),
            placeholder = stringResource(R.string.ai_provider_headers_hint), error = validation.headers,
            enabled = !saving, singleLine = false, minLines = 2,
            onValueChange = { value -> onChange { copy(headers = value) } })
        AiFormHint(text = stringResource(R.string.ai_provider_headers_override_summary))
        AiTextField(value = draft.timeoutSeconds, label = stringResource(R.string.ai_provider_timeout),
            placeholder = stringResource(R.string.ai_provider_timeout_hint), error = validation.timeoutSeconds,
            enabled = !saving, keyboardType = KeyboardType.Number,
            onValueChange = { value -> onChange { copy(timeoutSeconds = value) } })
        AiFormHint(text = stringResource(R.string.ai_provider_timeout_summary))
        if (saving) Text(stringResource(R.string.ai_config_saving), style = MaterialTheme.typography.bodySmall)
        error?.let { Text(aiConfigFeedbackText(it), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun AiProtocolSelector(
    protocol: AiApiProtocol,
    enabled: Boolean,
    onSelect: (AiApiProtocol) -> Unit,
) {
    Text(stringResource(R.string.ai_provider_protocol), style = MaterialTheme.typography.labelLarge)
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing)) {
        listOf(AiApiProtocol.OPENAI, AiApiProtocol.ANTHROPIC, AiApiProtocol.GEMINI).forEach { option ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected = option == protocol, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(option) })
                .padding(horizontal = AppDimens.panelTopPadding), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = option == protocol, onClick = null, enabled = enabled)
                Text(stringResource(option.labelResource()), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = AppDimens.panelRowTrailingSpacing))
            }
        }
    }
    AiFormHint(text = stringResource(R.string.ai_provider_protocol_summary))
}
