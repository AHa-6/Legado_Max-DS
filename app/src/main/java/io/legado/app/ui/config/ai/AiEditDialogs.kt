package io.legado.app.ui.config.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.ui.config.widget.ConfigEditDialogFrame
import io.legado.app.ui.theme.AppDimens
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource

/**
 * 供应商编辑弹窗。
 *
 * 只编辑「连得上」必需的四项：名称、接口地址、密钥、自定义请求头。
 * 模型列表不在这里——一家供应商下常有几个模型，塞进同一个弹窗会让表单长到要滚动两屏，
 * 而模型编辑本身还有温度、上下文窗口等字段，独立弹窗更清楚。
 *
 * @param initial 传入已有供应商即为编辑；传 null 为新增
 */
@Composable
fun AiProviderEditDialog(
    initial: AiProviderConfig?,
    onDismissRequest: () -> Unit,
    onConfirm: (AiProviderConfig) -> Unit,
) {
    val base = initial ?: AiProviderConfig(id = "")
    var name by remember { mutableStateOf(base.name) }
    var baseUrl by remember { mutableStateOf(base.baseUrl) }
    var apiKey by remember { mutableStateOf(base.apiKey) }
    var headers by remember { mutableStateOf(base.headers) }
    var keyVisible by remember { mutableStateOf(false) }

    ConfigEditDialogFrame(
        title = stringResource(
            if (initial == null) R.string.ai_provider_add else R.string.ai_provider_edit
        ),
        onDismissRequest = onDismissRequest,
        onConfirm = {
            onConfirm(
                base.copy(
                    name = name.trim(),
                    baseUrl = baseUrl.trim(),
                    apiKey = apiKey.trim(),
                    headers = headers.trim(),
                )
            )
        },
        // 名称与地址是硬门槛：缺任一项都没法发请求
        confirmEnabled = name.isNotBlank() && baseUrl.isNotBlank(),
    ) {
        AiTextField(
            value = name,
            onValueChange = { name = it },
            label = stringResource(R.string.ai_provider_name),
            placeholder = "DeepSeek",
        )
        AiTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = stringResource(R.string.ai_provider_base_url),
            placeholder = "https://api.deepseek.com/v1",
            keyboardType = KeyboardType.Uri,
        )
        AiTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = stringResource(R.string.ai_provider_api_key),
            placeholder = "sk-...",
            visualTransformation = if (keyVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardType = KeyboardType.Password,
            trailing = {
                IconButton(
                    onClick = { keyVisible = !keyVisible },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        painter = painterResource(
                            if (keyVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off
                        ),
                        contentDescription = stringResource(
                            if (keyVisible) R.string.sensitive_text_hide else R.string.sensitive_text_show
                        ),
                    )
                }
            },
        )
        AiTextField(
            value = headers,
            onValueChange = { headers = it },
            label = stringResource(R.string.ai_provider_headers),
            placeholder = "X-Custom: value",
            singleLine = false,
            minLines = 2,
            keyboardType = KeyboardType.Text,
        )
        Text(
            text = stringResource(R.string.ai_provider_headers_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = AppDimens.panelRowHorizontalPadding),
        )
    }
}

/**
 * 模型编辑弹窗。
 *
 * `modelId` 是发给服务端的模型名（如 `deepseek-chat`），`name` 只是给人看的显示名，
 * 允许留空并回落到 `modelId`——大多数时候两者一样，不逼用户填两遍。
 */
@Composable
fun AiModelEditDialog(
    initial: AiModelConfig?,
    onDismissRequest: () -> Unit,
    onConfirm: (AiModelConfig) -> Unit,
) {
    val base = initial ?: AiModelConfig(id = "")
    var modelId by remember { mutableStateOf(base.modelId) }
    var name by remember { mutableStateOf(base.name) }
    var maxTokens by remember {
        mutableStateOf(base.maxTokens?.toString().orEmpty())
    }
    var temperature by remember {
        mutableStateOf(base.temperature?.toString().orEmpty())
    }
    var contextWindow by remember {
        mutableStateOf(base.contextWindow?.toString().orEmpty())
    }
    var supportsReasoning by remember { mutableStateOf(base.supportsReasoning) }

    ConfigEditDialogFrame(
        title = stringResource(
            if (initial == null) R.string.ai_model_add else R.string.ai_model_edit
        ),
        onDismissRequest = onDismissRequest,
        onConfirm = {
            onConfirm(
                base.copy(
                    modelId = modelId.trim(),
                    name = name.trim(),
                    maxTokens = maxTokens.trim().toIntOrNull(),
                    temperature = temperature.trim().toFloatOrNull(),
                    contextWindow = contextWindow.trim().toIntOrNull(),
                    supportsReasoning = supportsReasoning,
                )
            )
        },
        confirmEnabled = modelId.isNotBlank(),
    ) {
        AiTextField(
            value = modelId,
            onValueChange = { modelId = it },
            label = stringResource(R.string.ai_model_id),
            placeholder = "deepseek-chat",
        )
        AiTextField(
            value = name,
            onValueChange = { name = it },
            label = stringResource(R.string.ai_model_display_name),
            placeholder = stringResource(R.string.ai_model_display_name_hint),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AiTextField(
                value = maxTokens,
                onValueChange = { maxTokens = it.filter(Char::isDigit) },
                label = stringResource(R.string.ai_model_max_tokens),
                placeholder = "4096",
                keyboardType = KeyboardType.Number,
                modifier = Modifier.weight(1f),
            )
            AiTextField(
                value = temperature,
                onValueChange = { input ->
                    // 只放行数字与一个小数点：温度是 0~2 的浮点，别的字符一定是误触
                    temperature = input.filter { it.isDigit() || it == '.' }
                },
                label = stringResource(R.string.ai_model_temperature),
                placeholder = "0.3",
                keyboardType = KeyboardType.Decimal,
                modifier = Modifier.weight(1f),
            )
        }
        AiTextField(
            value = contextWindow,
            onValueChange = { contextWindow = it.filter(Char::isDigit) },
            label = stringResource(R.string.ai_model_context_window),
            placeholder = "128000",
            keyboardType = KeyboardType.Number,
        )
        Text(
            text = stringResource(R.string.ai_model_context_window_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = AppDimens.panelRowHorizontalPadding),
        )
        AiSwitchRow(
            checked = supportsReasoning,
            onCheckedChange = { supportsReasoning = it },
            title = stringResource(R.string.ai_model_supports_reasoning),
            summary = stringResource(R.string.ai_model_supports_reasoning_summary),
        )
    }
}

/**
 * 表单里统一样式的输入框。
 *
 * 单独包一层而不是每处直接写 `OutlinedTextField`：错误提示位置、字距、
 * 单行/多行切换这三件事每个字段都要重复一遍，漏一处就不齐。
 */
@Composable
internal fun AiTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    minLines: Int = 1,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        modifier = modifier.fillMaxWidth(),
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

/** 开关行：标题 + 说明 + 右侧 Switch，整行可点。 */
@Composable
internal fun AiSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    summary: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickableText { onCheckedChange(!checked) }
            .padding(
                horizontal = AppDimens.panelRowHorizontalPadding,
                vertical = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

/**
 * 只做点击、不画涟漪的最小封装。
 *
 * 用于表单开关行，避免整行的涟漪与右侧 Switch 的反馈叠加。
 */
@Composable
internal fun Modifier.clickableText(onClick: () -> Unit): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return this.clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
    )
}
