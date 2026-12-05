package io.legado.app.ui.book.info

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog

internal data class AiChapterPurifyActions(
    val onDismiss: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onChapterCountChange: (Float) -> Unit,
    val onTypeChange: (AiPurifyType, Boolean) -> Unit,
    val onStart: () -> Unit,
    val onStop: () -> Unit,
)

/** 纯展示与交互转发；任务、进度收尾和规则刷新均由 ViewModel 管理。 */
@Composable
internal fun AiChapterPurifyContent(state: AiChapterPurifyUiState, actions: AiChapterPurifyActions) {
    AppAdaptiveDialog(title = stringResource(R.string.ai_chapter_purify), onDismiss = actions.onDismiss) {
        if (!state.hasBook) {
            Text(stringResource(R.string.ai_purify_missing_book))
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.ai_purify_description, state.startChapterIndex + 1),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!state.hasModel && !state.refreshingModel) {
                    Text(stringResource(R.string.ai_purify_no_model),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = actions.onOpenSettings, enabled = !state.running) {
                    Text(stringResource(R.string.ai_setting))
                }
                HorizontalDivider()
                Text(stringResource(R.string.ai_purify_chapter_count, state.chapterCount))
                Slider(value = state.chapterCount.toFloat(), onValueChange = actions.onChapterCountChange,
                    valueRange = 1f..20f, steps = 18, enabled = !state.running)
                Text(stringResource(R.string.ai_purify_types), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiPurifyTypeChip(stringResource(R.string.ai_purify_type_ad), state.enableAd, !state.running) {
                        actions.onTypeChange(AiPurifyType.AD, it)
                    }
                    AiPurifyTypeChip(stringResource(R.string.ai_purify_type_typo), state.enableTypo, !state.running) {
                        actions.onTypeChange(AiPurifyType.TYPO, it)
                    }
                    AiPurifyTypeChip(stringResource(R.string.ai_purify_type_noise), state.enableNoise, !state.running) {
                        actions.onTypeChange(AiPurifyType.NOISE, it)
                    }
                }
                val status = when (state.status) {
                    AiPurifyStatus.IDLE -> ""
                    AiPurifyStatus.LOADING -> stringResource(R.string.loading)
                    AiPurifyStatus.PROGRESS -> state.progress?.let { purifyProgressText(it) }.orEmpty()
                    AiPurifyStatus.SELECT_TYPE -> stringResource(R.string.ai_purify_select_type)
                    AiPurifyStatus.NO_MODEL -> stringResource(R.string.ai_purify_no_model)
                    AiPurifyStatus.CANCELLED -> stringResource(R.string.ai_purify_cancelled)
                }
                if (state.running || status.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.running) CircularProgressIndicator()
                        Text(status, style = MaterialTheme.typography.bodySmall)
                    }
                }
                state.result?.let { result ->
                    Text(
                        text = if (result.noChapters) stringResource(R.string.ai_purify_no_chapters)
                        else stringResource(R.string.ai_purify_result, result.inspected, result.addedRules,
                            result.skippedCompleted, result.skippedUncached, result.failedChapters),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (state.failed) {
                    Text(state.error?.takeIf(String::isNotBlank) ?: stringResource(R.string.ai_purify_failed),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                if (state.refreshFailed) {
                    Text(stringResource(R.string.ai_purify_failed),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = if (state.running) actions.onStop else actions.onDismiss,
                        enabled = !state.stopping,
                    ) { Text(stringResource(if (state.running) R.string.cancel else R.string.close)) }
                    if (!state.running) {
                        Button(enabled = state.canStart, onClick = actions.onStart) {
                            Text(stringResource(if (state.failed || (state.result?.failedChapters ?: 0) > 0)
                                R.string.retry else R.string.ai_purify_start))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiPurifyTypeChip(text: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    if (checked) {
        Button(onClick = { onChange(false) }, enabled = enabled) { Text(text) }
    } else {
        OutlinedButton(onClick = { onChange(true) }, enabled = enabled) { Text(text) }
    }
}

@Composable
private fun purifyProgressText(progress: AiPurifyProgress): String = when (progress) {
    is AiPurifyProgress.ChapterStarted ->
        stringResource(R.string.ai_purify_chapter_started, progress.index, progress.total, progress.title)
    is AiPurifyProgress.ChapterFinished ->
        stringResource(R.string.ai_purify_chapter_finished, progress.index, progress.total, progress.rules)
    is AiPurifyProgress.ChapterSkipped -> {
        val reason = when (progress.reason) {
            AiPurifySkipReason.UNCACHED -> stringResource(R.string.ai_purify_skip_uncached)
            AiPurifySkipReason.COMPLETED -> stringResource(R.string.ai_purify_skip_completed)
            AiPurifySkipReason.EMPTY -> stringResource(R.string.ai_purify_skip_empty)
            AiPurifySkipReason.OTHER -> progress.detail
        }
        stringResource(R.string.ai_purify_chapter_skipped, progress.index, progress.total, reason)
    }
    is AiPurifyProgress.ChunkStarted -> stringResource(R.string.ai_purify_chunk_started, progress.index, progress.total)
    is AiPurifyProgress.ChunkFinished ->
        stringResource(R.string.ai_purify_chunk_finished, progress.index, progress.total, progress.rules)
    is AiPurifyProgress.ChunkRetry -> stringResource(R.string.ai_purify_chunk_retry, progress.index, progress.total, progress.attempt)
}
