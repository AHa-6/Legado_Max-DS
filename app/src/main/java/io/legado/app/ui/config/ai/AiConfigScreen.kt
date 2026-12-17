package io.legado.app.ui.config.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.domain.model.AiFeatureBinding
import io.legado.app.ui.theme.AppDimens

/** 既有 AI 设置入口；只绑定状态、事件和表单，存储与请求全部由 ViewModel 管理。 */
@Composable
internal fun AiConfigScreen(
    modifier: Modifier = Modifier,
    viewModel: AiConfigViewModel,
    onToast: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val notify by rememberUpdatedState(onToast)
    LaunchedEffect(owner, viewModel) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { notify(context.aiConfigFeedbackText(it)) }
        }
    }
    DisposableEffect(viewModel) { onDispose { viewModel.cancelRequests() } }
    BackHandler(enabled = state.providerDraft != null || state.modelEditor != null || state.bindingPicker != null) {
        if (state.bindingPicker != null) viewModel.showBindingPicker(null) else viewModel.dismissEditor()
    }

    LazyColumn(modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = AppDimens.panelRowHorizontalPadding, vertical = AppDimens.panelHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.panelTopPadding)) {
        item(key = "providers-title") {
            Text(stringResource(R.string.ai_provider_section), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
        }
        if (state.loading) item(key = "loading") { CircularProgressIndicator() }
        state.loadError?.let { error -> item(key = "load-error") {
            AiRequestFeedback(feedback = error)
            TextButton(onClick = viewModel::reload, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.ai_config_load_retry))
            }
        } }
        state.actionError?.let { error -> item(key = "action-error") { AiRequestFeedback(feedback = error) } }
        if (!state.loading && state.loadError == null && state.snapshot.providers.isEmpty()) item(key = "empty") {
            AiFormHint(text = stringResource(R.string.ai_provider_empty))
        }
        aiProviderItems(state, viewModel)
        item(key = "provider-add") {
            TextButton(onClick = { viewModel.editProvider(null) }, enabled = !state.saving,
                modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ai_provider_add)) }
            AiFormHint(text = stringResource(R.string.ai_config_generation_test_summary))
        }
        item(key = "binding-title") {
            Text(stringResource(R.string.ai_binding_section), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
        }
        listOf(AiFeatureBinding.CHAT, AiFeatureBinding.PURIFY, AiFeatureBinding.CASTING).forEach { feature ->
            item(key = "binding:${feature.name}") {
                AiBindingRow(feature = feature, snapshot = state.snapshot, enabled = !state.saving,
                    onClick = { viewModel.showBindingPicker(feature) })
            }
        }
        item(key = "footer") { AiFormHint(text = stringResource(R.string.ai_config_footer)) }
    }

    state.providerDraft?.let { draft ->
        AiProviderEditDialog(draft = draft, keyVisible = state.keyVisible, saving = state.saving,
            error = state.editError, onChange = viewModel::updateProvider, onToggleKey = viewModel::toggleKeyVisibility,
            onDismissRequest = viewModel::dismissEditor, onConfirm = viewModel::saveProvider)
    }
    state.modelEditor?.let { editor ->
        AiModelEditDialog(draft = editor.draft, saving = state.saving, error = state.editError,
            onChange = viewModel::updateModel, onDismissRequest = viewModel::dismissEditor, onConfirm = viewModel::saveModel)
    }
    state.bindingPicker?.let { feature ->
        AiModelPickerDialog(providers = state.snapshot.providers, selected = state.snapshot.binding(feature),
            onDismissRequest = { viewModel.showBindingPicker(null) }, onPick = { viewModel.bind(feature, it) },
            enabled = !state.saving)
    }
}
