package io.legado.app.ui.book.storage.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import io.legado.app.R
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.ui.book.storage.CacheQualityNotice
import io.legado.app.ui.book.storage.CacheQualitySettingsDraft
import io.legado.app.ui.book.storage.CacheQualityUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog

/** 本地质量报告：请求失败与疑似正文分开显示，只有勾选并确认后才清理。 */
@Composable
fun CacheQualityDialogs(
    state: CacheQualityUiState,
    onDismiss: () -> Unit,
    onCheck: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSelection: (String) -> Unit,
    onSelectAll: () -> Unit,
    onRequestDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onRetry: (CacheQualityFailure) -> Unit,
    onEditThreshold: (String) -> Unit,
    onEditRules: (String) -> Unit,
    onSaveSettings: () -> Unit,
    onDismissSettings: () -> Unit,
) {
    if (!state.visible) return
    AppAdaptiveDialog(
        title = stringResource(R.string.cache_quality_title),
        description = stringResource(R.string.cache_quality_description),
        onDismiss = onDismiss,
        buttons = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
            TextButton(onClick = onCheck, enabled = !state.loading && !state.working) {
                Text(stringResource(R.string.cache_quality_check))
            }
            TextButton(onClick = onOpenSettings, enabled = !state.loading && !state.working) {
                Text(stringResource(R.string.cache_quality_rules))
            }
        }
        if (state.loading || state.working) CircularProgressIndicator()
        state.error?.let {
            Text(
                stringResource(R.string.cache_quality_operation_failed, it),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.rulesChanged) {
            Text(
                stringResource(R.string.cache_quality_rules_changed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        state.notice?.let { notice ->
            Text(
                text = when (notice) {
                    CacheQualityNotice.CHECKED -> stringResource(R.string.cache_quality_checked)
                    CacheQualityNotice.DELETED -> stringResource(R.string.cache_quality_deleted, state.resultCount)
                    CacheQualityNotice.QUEUED -> stringResource(R.string.cache_quality_queued)
                    CacheQualityNotice.RETRY_UNAVAILABLE -> stringResource(R.string.cache_quality_retry_unavailable)
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            stringResource(R.string.cache_quality_summary, state.checkedBooks, state.checkedChapters),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
        ) {
            item {
                Text(
                    stringResource(R.string.cache_quality_failures, state.failures.size),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(state.failures, key = { "failure:${it.id}" }) { failure ->
                Column {
                    Text(
                        stringResource(R.string.cache_quality_chapter, failure.bookName, failure.chapterTitle),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(R.string.cache_quality_failure_detail, failure.attempts, failure.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { onRetry(failure) }, enabled = !state.working) {
                        Text(stringResource(R.string.retry))
                    }
                }
                HorizontalDivider()
            }
            item {
                Text(
                    stringResource(R.string.cache_quality_suspicious, state.issues.size),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(state.issues, key = { "issue:${it.id}" }) { issue ->
                QualityIssueRow(
                    issue = issue,
                    selected = issue.id in state.selectedIds,
                    enabled = !state.working,
                    onSelect = { onToggleSelection(issue.id) },
                )
                HorizontalDivider()
            }
            if (!state.loading && state.issues.isEmpty() && state.failures.isEmpty()) {
                item {
                    Text(
                        stringResource(
                            if (state.checkedBooks == 0) R.string.cache_quality_not_checked
                            else R.string.cache_quality_no_findings,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
            TextButton(onClick = onSelectAll, enabled = state.issues.isNotEmpty() && !state.working) {
                Text(stringResource(R.string.select_all))
            }
            TextButton(onClick = onRequestDelete, enabled = state.selectedIds.isNotEmpty() && !state.working) {
                Text(stringResource(R.string.cache_quality_clear_selected, state.selectedIds.size))
            }
        }
    }
    if (state.confirmDelete.isNotEmpty()) {
        AppConfirmDialog(
            title = stringResource(R.string.cache_quality_clear),
            text = stringResource(R.string.cache_quality_clear_confirm, state.confirmDelete.size),
            confirmText = stringResource(R.string.cache_quality_clear),
            destructive = true,
            onConfirm = onConfirmDelete,
            onDismissRequest = onDismissDelete,
        )
    }
    state.settingsDialog?.let { draft ->
        QualitySettingsDialog(draft, state.working, onEditThreshold, onEditRules, onSaveSettings, onDismissSettings)
    }
}

@Composable
private fun QualityIssueRow(
    issue: CacheQualityIssue,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(
            value = selected,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { onSelect() },
        ).padding(vertical = AppDimens.manageRowSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.cache_quality_chapter, issue.bookName, issue.chapterTitle),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.cache_quality_effective_count, issue.effectiveCharacterCount),
                style = MaterialTheme.typography.bodySmall,
            )
            if (issue.tooShort) {
                Text(
                    stringResource(R.string.cache_quality_too_short),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            issue.matches.forEach { match ->
                Text(
                    stringResource(R.string.cache_quality_rule_match, match.rule, match.text),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(issue.preview, style = MaterialTheme.typography.bodySmall, maxLines = 4)
        }
    }
}

@Composable
private fun QualitySettingsDialog(
    draft: CacheQualitySettingsDraft,
    working: Boolean,
    onThreshold: (String) -> Unit,
    onRules: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAdaptiveDialog(
        title = stringResource(R.string.cache_quality_rules),
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = onDismiss, enabled = !working) { Text(stringResource(R.string.cancel)) }
            TextButton(onClick = onSave, enabled = !working) { Text(stringResource(R.string.cache_quality_save_check)) }
        },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
        ) {
            OutlinedTextField(
                value = draft.threshold,
                onValueChange = onThreshold,
                enabled = !working,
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
            OutlinedTextField(
                value = draft.rules,
                onValueChange = onRules,
                enabled = !working,
                label = { Text(stringResource(R.string.cache_quality_regex)) },
                supportingText = {
                    Text(if (draft.invalidRuleLine != null) {
                        stringResource(R.string.cache_quality_regex_invalid, draft.invalidRuleLine)
                    } else {
                        stringResource(R.string.cache_quality_regex_hint)
                    })
                },
                isError = draft.invalidRuleLine != null,
                minLines = 3,
                maxLines = 8,
            )
        }
    }
}
