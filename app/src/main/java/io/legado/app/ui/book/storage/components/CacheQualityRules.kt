package io.legado.app.ui.book.storage.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.help.book.CacheQualityRule
import io.legado.app.help.book.CacheQualitySettings
import io.legado.app.ui.book.storage.CacheQualitySettingsDraft
import io.legado.app.ui.config.widget.SegmentedTabRow
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog

/** 在报告原入口逐层切换规则列表与单条编辑，返回时保留列表位置和未提交的修改。 */
@Composable
internal fun CacheQualityRules(
    draft: CacheQualitySettingsDraft,
    working: Boolean,
    error: String?,
    onSetAutoClear: (Boolean) -> Unit,
    onConfirmAutoClear: () -> Unit,
    onEditThreshold: (String) -> Unit,
    onOpenRule: (Int?) -> Unit,
    onToggleRule: (Int) -> Unit,
    onEditRule: (String, String) -> Unit,
    onApplyRule: () -> Unit,
    onRemoveRule: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState()
    if (draft.confirmAutoClear) {
        AppConfirmDialog(
            title = stringResource(R.string.cache_quality_auto_confirm_title),
            text = stringResource(R.string.cache_quality_auto_confirm),
            confirmText = stringResource(R.string.cache_quality_save_check),
            destructive = true,
            onConfirm = onConfirmAutoClear,
            onDismissRequest = onDismiss,
        )
        return
    }
    val editor = draft.editor
    if (editor != null) {
        RuleEditor(
            editor = editor,
            original = draft.rules.firstOrNull { it.id == editor.id },
            invalid = draft.invalidPattern,
            onEdit = onEditRule,
            onApply = onApplyRule,
            onRemove = onRemoveRule,
            onDismiss = onDismiss,
        )
        return
    }
    AppAdaptiveDialog(
        title = stringResource(R.string.cache_quality_rules),
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = onDismiss, enabled = !working) { Text(stringResource(R.string.cancel)) }
            Button(onClick = onSave, enabled = !working) { Text(stringResource(R.string.cache_quality_save_check)) }
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.cache_quality_rule_count, draft.rules.count { it.enabled }, draft.rules.size),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
            )
            TextButton(onClick = { onOpenRule(null) }, enabled = !working) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(AppDimens.panelRowIconSize))
                Text(stringResource(R.string.cache_quality_rule_add))
            }
        }
        if (error != null) {
            Text(
                stringResource(R.string.cache_quality_operation_failed, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f, fill = false)) {
            item(key = "cleanupMode") {
                Text(
                    stringResource(R.string.cache_quality_cleanup_mode),
                    style = MaterialTheme.typography.titleSmall,
                )
                SegmentedTabRow(
                    tabs = listOf(false, true),
                    progress = if (draft.autoClear) 1f else 0f,
                    onTabClick = onSetAutoClear,
                    labelText = { auto ->
                        stringResource(if (auto) R.string.cache_quality_auto else R.string.cache_quality_manual)
                    },
                    contentPadding = PaddingValues(vertical = AppDimens.manageRowSpacing),
                )
                Text(
                    stringResource(
                        if (draft.autoClear) R.string.cache_quality_auto_hint else R.string.cache_quality_description,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = AppDimens.manageCardPadding),
                )
                HorizontalDivider()
            }
            if (draft.rules.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.cache_quality_rule_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = AppDimens.manageCardPadding),
                    )
                }
            }
            items(draft.rules, key = { it.id }) { rule ->
                RuleRow(rule, !working, onOpenRule, onToggleRule)
                HorizontalDivider()
            }
            item(key = "threshold") {
                OutlinedTextField(
                    value = draft.threshold,
                    onValueChange = onEditThreshold,
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth().padding(top = AppDimens.screenPadding),
                    label = { Text(stringResource(R.string.cache_quality_threshold)) },
                    supportingText = {
                        Text(stringResource(
                            if (draft.invalidThreshold) R.string.cache_quality_threshold_invalid
                            else R.string.cache_quality_threshold_hint,
                        ))
                    },
                    isError = draft.invalidThreshold,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                Text(
                    stringResource(R.string.cache_quality_rule_scope),
                    modifier = Modifier.padding(top = AppDimens.manageCardPadding),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LaunchedEffect(draft.invalidThreshold) {
            if (draft.invalidThreshold) listState.scrollToItem(draft.rules.size.coerceAtLeast(1) + 1)
        }
    }
}

@Composable
private fun RuleRow(
    rule: CacheQualityRule,
    enabled: Boolean,
    onOpen: (Int) -> Unit,
    onToggle: (Int) -> Unit,
) {
    val title = qualityRuleTitle(rule.name, rule.pattern)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.panelRowMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = stringResource(R.string.edit)) {
                onOpen(rule.id)
            },
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = AppDimens.manageRowSpacing)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (title == rule.pattern) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (title != rule.pattern) {
                Text(
                    rule.pattern,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            Icons.Default.Edit,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppDimens.panelRowIconSize),
        )
        Switch(
            checked = rule.enabled,
            enabled = enabled,
            onCheckedChange = { onToggle(rule.id) },
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun RuleEditor(
    editor: CacheQualityRule,
    original: CacheQualityRule?,
    invalid: Boolean,
    onEdit: (String, String) -> Unit,
    onApply: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmRemoval by rememberSaveable(editor.id) { mutableStateOf(false) }
    if (confirmRemoval && original != null) {
        AppConfirmDialog(
            title = stringResource(R.string.delete),
            text = stringResource(
                R.string.explore_block_rule_delete_confirm,
                qualityRuleTitle(original.name, original.pattern).take(64),
            ),
            confirmText = stringResource(R.string.delete),
            destructive = true,
            onConfirm = onRemove,
            onDismissRequest = { confirmRemoval = false },
        )
        return
    }
    AppAdaptiveDialog(
        title = stringResource(if (original == null) R.string.cache_quality_rule_add else R.string.cache_quality_rule_edit),
        onDismiss = onDismiss,
        buttons = {
            if (original != null) {
                IconButton(onClick = { confirmRemoval = true }) {
                    Icon(Icons.Default.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            Button(onClick = onApply) { Text(stringResource(R.string.ok)) }
        },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardPadding),
        ) {
            OutlinedTextField(
                value = editor.name,
                onValueChange = { onEdit(it, editor.pattern) },
                label = { Text(stringResource(R.string.cache_quality_rule_name)) },
                placeholder = {
                    val defaultName = qualityRuleTitle("", editor.pattern)
                    if (defaultName != editor.pattern) Text(defaultName)
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = editor.pattern,
                onValueChange = { onEdit(editor.name, it) },
                label = { Text(stringResource(R.string.cache_quality_regex)) },
                isError = invalid,
                supportingText = {
                    Text(stringResource(
                        if (invalid) R.string.cache_quality_regex_invalid else R.string.cache_quality_regex_hint,
                    ))
                },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 默认项用本地化名称，旧报告和未命名的自定义项仍能直接看到表达式。 */
@Composable
internal fun qualityRuleTitle(name: String, pattern: String): String = when {
    name.isNotBlank() -> name
    pattern == CacheQualitySettings.FETCH_FAILED -> stringResource(R.string.cache_quality_rule_fetch_failed)
    pattern == CacheQualitySettings.ERROR_CODE -> stringResource(R.string.cache_quality_rule_error_code)
    else -> pattern
}
