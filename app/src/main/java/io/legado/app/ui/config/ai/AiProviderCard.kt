package io.legado.app.ui.config.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.AiConfigModel
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigProvider
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor

/** 每个供应商和模型以稳定业务 ID 进入同一个列表，不保留平行管理入口。 */
internal fun LazyListScope.aiProviderItems(state: AiConfigUiState, viewModel: AiConfigViewModel) {
    state.snapshot.providers.forEach { provider ->
        item(key = "provider:${provider.id}") {
            AiProviderRow(provider = provider, enabled = !state.saving,
                onEdit = { viewModel.editProvider(provider) }, onDelete = { viewModel.removeProvider(provider.id) },
                onAddModel = { viewModel.editModel(provider.id, null) })
        }
        item(key = "discovery:${provider.id}") {
            AiDiscoveryRow(count = provider.models.size, fetching = provider.id in state.fetching,
                enabled = !state.saving, result = state.discoveryResults[provider.id],
                onRefresh = { viewModel.refreshModels(provider) }, onCancel = { viewModel.cancelRefresh(provider.id) })
        }
        val expanded = provider.id in state.expandedProviders
        val visible = if (expanded) provider.models else provider.models.take(6)
        visible.forEach { model ->
            val ref = AiConfigModelRef(provider.id, model.id)
            item(key = "model:${provider.id}:${model.id}") {
                AiModelRow(model = model, testing = state.testingRef == ref, enabled = !state.saving,
                    result = state.testResults[ref], onEdit = { viewModel.editModel(provider.id, model) },
                    onDelete = { viewModel.removeModel(provider.id, model.id) },
                    onTest = { viewModel.testModel(provider, model) }, onCancel = viewModel::cancelTest)
            }
        }
        if (provider.models.size > 6) item(key = "expand:${provider.id}") {
            TextButton(onClick = { viewModel.toggleExpanded(provider.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (expanded) R.string.ai_models_collapse else R.string.ai_models_expand))
            }
        }
    }
}

@Composable
private fun AiProviderRow(
    provider: AiConfigProvider,
    enabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAddModel: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(composePanelShape()).background(pageCardContainerColor())
        .padding(AppDimens.panelRowTrailingSpacing)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
            Column(Modifier.weight(1f).padding(start = AppDimens.panelTopPadding)) {
                Text(provider.displayName, style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                val timeout = provider.requestTimeoutSeconds?.let { stringResource(R.string.ai_config_timeout_value, it) }
                    ?: stringResource(R.string.ai_config_timeout_default)
                Text(stringResource(R.string.ai_config_provider_meta, stringResource(provider.protocol.labelResource()), timeout),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AiIconAction(iconRes = R.drawable.ic_edit, descriptionRes = R.string.edit, enabled = enabled, onClick = onEdit)
            AiIconAction(iconRes = R.drawable.ic_outline_delete, descriptionRes = R.string.delete, enabled = enabled, onClick = onDelete)
        }
        // 查询参数可含网关认证信息，列表只展示去掉查询/fragment 后的地址；编辑器保留原值。
        Text(provider.baseUrl.substringBefore('?').substringBefore('#'),
            modifier = Modifier.padding(horizontal = AppDimens.panelTopPadding),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onAddModel, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ai_model_add))
        }
    }
}

@Composable
private fun AiDiscoveryRow(
    count: Int,
    fetching: Boolean,
    enabled: Boolean,
    result: AiConfigFeedback?,
    onRefresh: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = AppDimens.panelTopPadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = if (fetching) onCancel else onRefresh, enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (fetching) R.string.stop else R.string.ai_models_refresh))
            }
            if (fetching) CircularProgressIndicator(Modifier.size(AppDimens.panelRowIconSize), strokeWidth = 2.dp)
            Text(stringResource(R.string.ai_models_count, count), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = AppDimens.panelTopPadding))
        }
        result?.let { AiRequestFeedback(feedback = it) }
    }
}

@Composable
private fun AiModelRow(
    model: AiConfigModel,
    testing: Boolean,
    enabled: Boolean,
    result: AiConfigFeedback?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = AppDimens.panelRowHorizontalPadding,
        end = AppDimens.panelTopPadding).semantics { isTraversalGroup = true }) {
        Text(model.displayName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(stringResource(R.string.ai_config_model_meta, model.modelId,
            stringResource(if (model.usesStreaming) R.string.ai_config_streaming_on else R.string.ai_config_streaming_off)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        model.temperature?.let { Text(stringResource(R.string.ai_config_model_temperature, it.toString()),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        model.maxTokens?.let { Text(stringResource(R.string.ai_config_model_output, it),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        model.contextWindow?.let { Text(stringResource(R.string.ai_config_model_window, it),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (testing) CircularProgressIndicator(Modifier.size(AppDimens.panelRowIconSize), strokeWidth = 2.dp)
            TextButton(onClick = if (testing) onCancel else onTest, enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (testing) R.string.stop else R.string.ai_test))
            }
            AiIconAction(iconRes = R.drawable.ic_edit, descriptionRes = R.string.edit, enabled = enabled, onClick = onEdit)
            AiIconAction(iconRes = R.drawable.ic_outline_delete, descriptionRes = R.string.delete, enabled = enabled, onClick = onDelete)
        }
        result?.let { AiRequestFeedback(feedback = it) }
        HorizontalDivider(thickness = AppDimens.panelRowDividerThickness, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun AiRequestFeedback(modifier: Modifier = Modifier, feedback: AiConfigFeedback) {
    val failed = feedback.kind in setOf(AiConfigFeedbackKind.MODELS_FAILED, AiConfigFeedbackKind.TEST_FAILED,
        AiConfigFeedbackKind.SAVE_FAILED, AiConfigFeedbackKind.LOAD_FAILED)
    Text(aiConfigFeedbackText(feedback), modifier = modifier.padding(vertical = AppDimens.panelTopPadding),
        style = MaterialTheme.typography.bodySmall,
        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 独立操作保留独立读屏焦点和完整 48dp 命中范围。 */
@Composable
private fun AiIconAction(iconRes: Int, descriptionRes: Int, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(painterResource(iconRes), contentDescription = stringResource(descriptionRes),
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(AppDimens.panelRowIconSize))
    }
}
