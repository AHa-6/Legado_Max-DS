package io.legado.app.ui.book.storage.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.ui.book.storage.CacheQualityNotice
import io.legado.app.ui.book.storage.CacheQualityUiState
import io.legado.app.ui.book.storage.CacheQualityViewModel
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog

/** 缓存管理和缓存/导出共用同一组操作，退出规则编辑后保留原报告的滚动位置。 */
@Composable
internal fun CacheQualityDialogHost(
    qualityState: CacheQualityUiState,
    qualityViewModel: CacheQualityViewModel,
) {
    val reportListState = rememberLazyListState()
    val draft = qualityState.settingsDialog
    if (draft != null) {
        CacheQualityRules(
            draft = draft,
            working = qualityState.working,
            error = qualityState.error,
            onSetAutoClear = qualityViewModel::setAutoClear,
            onConfirmAutoClear = qualityViewModel::confirmAutoClear,
            onEditThreshold = qualityViewModel::editThreshold,
            onOpenRule = qualityViewModel::openRule,
            onToggleRule = qualityViewModel::toggleRule,
            onEditRule = qualityViewModel::editRule,
            onApplyRule = qualityViewModel::applyRule,
            onRemoveRule = qualityViewModel::removeRule,
            onSave = qualityViewModel::saveSettings,
            onDismiss = qualityViewModel::dismissSettings,
        )
    } else {
        CacheQualityDialogs(
            state = qualityState,
            listState = reportListState,
            onDismiss = qualityViewModel::dismiss,
            onCheck = qualityViewModel::check,
            onOpenSettings = qualityViewModel::openSettings,
            onToggleSelection = qualityViewModel::toggleSelection,
            onSelectAll = qualityViewModel::toggleSelectAll,
            onRequestDelete = qualityViewModel::requestDelete,
            onConfirmDelete = qualityViewModel::confirmDelete,
            onDismissDelete = qualityViewModel::dismissDelete,
            onRetry = qualityViewModel::retry,
        )
    }
}

/** 显示各书最近的检查结果。请求失败单列，未自动清理的正文仍可人工复核。 */
@Composable
fun CacheQualityDialogs(
    state: CacheQualityUiState,
    listState: LazyListState,
    onDismiss: () -> Unit,
    onCheck: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSelection: (String) -> Unit,
    onSelectAll: () -> Unit,
    onRequestDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onRetry: (CacheQualityFailure) -> Unit,
) {
    val busy = state.loading || state.working
    AppAdaptiveDialog(
        title = stringResource(R.string.cache_quality_title),
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            Button(onClick = onCheck, enabled = !busy) {
                Text(
                    stringResource(
                        if (state.settings.autoClear) R.string.cache_quality_auto_check else R.string.cache_quality_check,
                    ),
                )
            }
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    R.string.cache_quality_summary,
                    state.checkedBooks,
                    state.bookUrls.size,
                    state.checkedChapters,
                ),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenSettings, enabled = !busy) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(AppDimens.panelRowIconSize))
                Text(stringResource(R.string.cache_quality_rules))
            }
        }
        if (state.autoCleared > 0) {
            Text(
                stringResource(R.string.cache_quality_auto_cleared, state.autoCleared),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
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
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
        ) {
            item {
                Text(
                    stringResource(
                        if (state.settings.autoClear) R.string.cache_quality_auto_hint
                        else R.string.cache_quality_description,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.failures.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.cache_quality_failures, state.failures.size),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            items(state.failures, key = { "failure:${it.id}" }) { failure ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.cache_quality_chapter, failure.bookName, failure.chapterTitle),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            stringResource(R.string.cache_quality_failure_detail, failure.attempts, failure.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    TextButton(onClick = { onRetry(failure) }, enabled = !busy) {
                        Text(stringResource(R.string.retry))
                    }
                }
                HorizontalDivider()
            }
            if (state.issues.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.cache_quality_suspicious, state.issues.size),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            items(state.issues, key = { "issue:${it.id}" }) { issue ->
                QualityIssueRow(
                    issue = issue,
                    selected = issue.id in state.selectedIds,
                    enabled = !busy,
                    onSelect = { onToggleSelection(issue.id) },
                )
                HorizontalDivider()
            }
            if (!busy && !state.rulesChanged && state.error == null && state.issues.isEmpty() && state.failures.isEmpty()) {
                item {
                    Text(
                        stringResource(
                            when {
                                state.checkedBooks == 0 -> R.string.cache_quality_not_checked
                                state.checkedBooks < state.bookUrls.size -> R.string.cache_quality_partial
                                state.checkedChapters == 0 -> R.string.cache_quality_no_chapters
                                state.autoCleared > 0 -> R.string.cache_quality_no_pending
                                else -> R.string.cache_quality_no_findings
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (state.issues.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
                TextButton(onClick = onSelectAll, enabled = !busy) {
                    Text(
                        stringResource(
                            if (state.allSelected) R.string.rr_cancel_selection else R.string.select_all,
                        ),
                    )
                }
                TextButton(onClick = onRequestDelete, enabled = state.selectedIds.isNotEmpty() && !busy) {
                    Text(stringResource(R.string.cache_quality_clear_selected, state.selectedIds.size))
                }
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
}

@Composable
private fun QualityIssueRow(
    issue: CacheQualityIssue,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.manageChapterRowHeight).toggleable(
            value = selected,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { onSelect() },
        ).padding(vertical = AppDimens.manageRowSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
        Column(modifier = Modifier.weight(1f).padding(start = AppDimens.manageActionSpacing)) {
            Text(
                stringResource(R.string.cache_quality_chapter, issue.bookName, issue.chapterTitle),
                style = MaterialTheme.typography.titleSmall,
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
                    stringResource(
                        R.string.cache_quality_rule_match,
                        qualityRuleTitle(match.name, match.rule),
                        match.text,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = AppDimens.manageCardTitleSpacing),
                )
            }
            Text(
                issue.preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
