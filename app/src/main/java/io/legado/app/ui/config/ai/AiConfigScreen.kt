package io.legado.app.ui.config.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.ChatModelPicker
import io.legado.app.ui.theme.pageCardContainerColor

/**
 * AI 设置页。
 *
 * 三层结构（供应商 → 模型 → 功能绑定）是这一页的全部内容：
 * 用户先在供应商里填地址与密钥，再在它下面挂模型，最后给每个 AI 功能指定用哪个模型。
 *
 * 为什么功能绑定要单独一组而不是「全局默认模型」：
 * 净化是章节级的批量小请求，要便宜快；分角色要判断人物与语气，值得贵模型。
 * 一个全局默认会把两者绑死，用户只能二选一。
 *
 * 所有写操作都直接落 [AiConfigStore]（SharedPreferences），没有「保存」按钮：
 * 这些是配置不是文档，编辑完立刻生效更符合预期；误改的代价也只是重新填一遍。
 */
@Composable
internal fun AiConfigScreen(
    modifier: Modifier = Modifier,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(scope) { AiConfigState(scope, onToast) }
    with(state) {
        val providers = remember(revision) { AiConfigStore.all() }

        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AiSectionTitle(stringResource(R.string.ai_provider_section))
            AiCard {
                if (providers.isEmpty()) {
                    AiEmptyHint(stringResource(R.string.ai_provider_empty))
                } else {
                    providers.forEachIndexed { index, provider ->
                        AiProviderRow(
                            provider = provider,
                            showDivider = index != providers.lastIndex,
                            onEdit = {
                                editingProvider = provider
                                showProviderDialog = true
                            },
                            onDelete = {
                                removeProvider(provider.id)
                            },
                            onAddModel = {
                                editingModelTarget = provider.id
                                editingModel = null
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { refreshModels(provider) },
                                enabled = provider.id !in fetching,
                            ) {
                                Text(stringResource(R.string.ai_models_refresh))
                            }
                            if (provider.id in fetching) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                            Text(
                                text = stringResource(R.string.ai_models_count, provider.models.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        discoveryErrors[provider.id]?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        val expanded = provider.id in expandedProviders
                        val visibleModels = if (expanded) provider.models else provider.models.take(6)
                        visibleModels.forEach { model ->
                            AiModelRow(
                                model = model,
                                testing = testingRef == AiModelRef(provider.id, model.id),
                                onEdit = {
                                    editingModelTarget = provider.id
                                    editingModel = model
                                },
                                onDelete = {
                                    removeModel(provider.id, model.id)
                                },
                                onTest = {
                                    testModel(provider, model)
                                },
                            )
                        }
                        if (provider.models.size > 6) {
                            TextButton(onClick = { toggleExpanded(provider.id) }) {
                                Text(stringResource(if (expanded) R.string.ai_models_collapse else R.string.ai_models_expand))
                            }
                        }
                    }
                }
                AiActionRow(
                    text = stringResource(R.string.ai_provider_add),
                    showDivider = false,
                    onClick = {
                        editingProvider = null
                        showProviderDialog = true
                    },
                )
            }

            AiSectionTitle(stringResource(R.string.ai_binding_section))
            AiCard {
                AiBindingRow(
                    title = stringResource(R.string.ai_chat_title),
                    summary = stringResource(R.string.ai_binding_chat_summary),
                    providers = providers,
                    ref = ChatModelPicker.resolve(),
                    onPick = { ref ->
                        ChatModelPicker.bind(ref)
                        revision++
                    },
                )
                AiBindingRow(
                    title = stringResource(R.string.ai_binding_purify),
                    providers = providers,
                    summary = stringResource(R.string.ai_binding_purify_summary),
                    ref = AiConfigStore.purifyModel(),
                    onPick = { ref ->
                        AiConfigStore.setPurifyModel(ref)
                        revision++
                    },
                )
                AiBindingRow(
                    title = stringResource(R.string.ai_binding_casting),
                    providers = providers,
                    summary = stringResource(R.string.ai_binding_casting_summary),
                    ref = AiConfigStore.castingModel(),
                    showDivider = false,
                    onPick = { ref ->
                        AiConfigStore.setCastingModel(ref)
                        revision++
                    },
                )
            }

            Text(
                text = stringResource(R.string.ai_config_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        if (showProviderDialog) {
            AiProviderEditDialog(
                initial = editingProvider,
                onDismissRequest = { showProviderDialog = false },
                onConfirm = { provider ->
                    val saved = if (editingProvider == null) {
                        AiConfigStore.add(provider)
                    } else {
                        // 编辑弹窗期间模型请求可能完成，保留仓库中最新的模型列表。
                        val latest = AiConfigStore.provider(provider.id)
                        provider.copy(models = latest?.models ?: provider.models).also(AiConfigStore::upsert)
                    }
                    showProviderDialog = false
                    revision++
                    refreshModels(saved)
                },
            )
        }

        val modelTarget = editingModelTarget
        if (modelTarget != null) {
            AiModelEditDialog(
                initial = editingModel,
                onDismissRequest = { editingModelTarget = null },
                onConfirm = { model ->
                    val providerId = modelTarget
                    val withId = if (model.id.isBlank()) {
                        model.copy(id = AiConfigStore.newModelId(providerId, model.modelId))
                    } else {
                        model
                    }
                    saveModel(providerId, withId)
                    editingModelTarget = null
                },
            )
        }
    }
}

/** 分组标题：小号、字重中等、左边缩进 4dp，与卡片左边缘不齐但视觉上更贴近下方的卡片。 */
@Composable
private fun AiSectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun AiCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(pageCardContainerColor()),
        content = content,
    )
}

@Composable
private fun AiEmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
    )
}

@Composable
private fun AiProviderRow(
    provider: AiProviderConfig,
    showDivider: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAddModel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_magic_star),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = provider.displayName,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = provider.baseUrl,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        AiIconAction(R.drawable.ic_add, R.string.ai_model_add, onAddModel)
        AiIconAction(R.drawable.ic_edit, R.string.edit, onEdit)
        AiIconAction(R.drawable.ic_outline_delete, R.string.delete, onDelete)
    }
    if (showDivider) AiRowDivider()
}

@Composable
private fun AiModelRow(
    model: AiModelConfig,
    testing: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 62.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.displayName,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val meta = buildList {
                add(model.modelId)
                model.temperature?.let { add("T=$it") }
                model.maxTokens?.let { add("${it} tok") }
            }.joinToString(" · ")
            Text(
                text = meta,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (testing) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(8.dp))
        } else {
            TextButton(onClick = onTest) {
                Text(
                    text = stringResource(R.string.ai_test),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        AiIconAction(R.drawable.ic_edit, R.string.edit, onEdit)
        AiIconAction(R.drawable.ic_outline_delete, R.string.delete, onDelete)
    }
    AiRowDivider()
}

/**
 * 功能绑定行：点整行弹出模型选择。
 *
 * 没配任何模型时点它会话术化提示，而不是弹出空列表——空列表让人以为是 bug。
 */
@Composable
private fun AiBindingRow(
    title: String,
    summary: String,
    providers: List<AiProviderConfig>,
    ref: AiModelRef,
    showDivider: Boolean = true,
    onPick: (AiModelRef) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    val current = providers.firstOrNull { it.id == ref.providerId }?.model(ref.modelId)
    val valueText = current?.displayName
        ?: stringResource(R.string.ai_binding_none)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickableText { showPicker = true }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = summary,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = valueText,
            fontSize = 13.sp,
            color = if (current == null) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.primary
            },
            maxLines = 1,
        )
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp),
        )
    }
    if (showDivider) AiRowDivider()

    if (showPicker) {
        AiModelPickerDialog(
            providers = providers,
            selected = ref,
            onDismissRequest = { showPicker = false },
            onPick = {
                showPicker = false
                onPick(it)
            },
        )
    }
}

/** 卡片底部的纯文字动作行（如「添加供应商」）。 */
@Composable
private fun AiActionRow(
    text: String,
    showDivider: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickableText(onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    if (showDivider) AiRowDivider()
}

/** 图标动作按钮。点击热区 40dp 而不是 24dp：图标按钮太容易点空。 */
@Composable
private fun AiIconAction(iconRes: Int, descriptionRes: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickableText(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = stringResource(descriptionRes),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun AiRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 62.dp, end = 14.dp),
        thickness = 0.6.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

/** 取字符串的快捷方式：Composable 里拿不到 Context 的场合（如协程回调）用它。 */
internal fun appCtxGetString(resId: Int): String = splitties.init.appCtx.getString(resId)
