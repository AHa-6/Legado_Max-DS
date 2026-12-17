package io.legado.app.ui.config.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigSnapshot
import io.legado.app.domain.model.AiFeatureBinding
import io.legado.app.ui.theme.AppDimens

/** 原功能绑定行，选择状态由同一个页面 ViewModel 持有。 */
@Composable
internal fun AiBindingRow(
    modifier: Modifier = Modifier,
    feature: AiFeatureBinding,
    snapshot: AiConfigSnapshot,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val ref = snapshot.binding(feature)
    val provider = snapshot.providers.firstOrNull { it.id == ref.providerId }
    val model = provider?.model(ref.modelId)
    Column(modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) { }
        .then(if (enabled) Modifier.clickableText(onClick) else Modifier)
        .padding(horizontal = AppDimens.panelRowHorizontalPadding, vertical = AppDimens.panelRowVerticalPadding)) {
        Text(stringResource(feature.titleResource()), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface)
        Text(stringResource(feature.summaryResource()), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (model != null) stringResource(R.string.ai_config_binding_value,
            provider?.displayName.orEmpty(), model.displayName) else stringResource(R.string.ai_binding_none),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

internal fun AiConfigSnapshot.binding(feature: AiFeatureBinding): AiConfigModelRef = when (feature) {
    AiFeatureBinding.CHAT -> chat
    AiFeatureBinding.PURIFY -> purify
    AiFeatureBinding.CASTING -> casting
}
private fun AiFeatureBinding.titleResource(): Int = when (this) {
    AiFeatureBinding.CHAT -> R.string.ai_chat_title
    AiFeatureBinding.PURIFY -> R.string.ai_binding_purify
    AiFeatureBinding.CASTING -> R.string.ai_binding_casting
}
private fun AiFeatureBinding.summaryResource(): Int = when (this) {
    AiFeatureBinding.CHAT -> R.string.ai_binding_chat_summary
    AiFeatureBinding.PURIFY -> R.string.ai_binding_purify_summary
    AiFeatureBinding.CASTING -> R.string.ai_binding_casting_summary
}
