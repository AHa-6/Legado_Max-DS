package io.legado.app.ui.config.detailpage.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.config.detailpage.DetailHtmlAssistCategory
import io.legado.app.ui.config.detailpage.detailHtmlSnippets
import io.legado.app.ui.theme.AppDimens

/** 仅展示既有公开能力并回传文本；不访问书籍、脚本或运行中的 WebView。 */
@Composable
internal fun DetailHtmlAssistDialog(
    modifier: Modifier = Modifier,
    category: DetailHtmlAssistCategory,
    onCategoryChange: (DetailHtmlAssistCategory) -> Unit,
    onInsert: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = modifier.eInkGrayscale(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_html_assist_title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = AppDimens.dialogEditMaxHeight),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
            ) {
                TabRow(selectedTabIndex = category.ordinal) {
                    DetailHtmlAssistCategory.entries.forEach { option ->
                        Tab(
                            selected = category == option,
                            onClick = { onCategoryChange(option) },
                            text = { Text(stringResource(option.labelRes)) },
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                        )
                    }
                }
                key(category) {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
                    ) {
                        item(key = "assist-overview") { Text(stringResource(R.string.detail_html_assist_hint)) }
                        item(key = "assist-usage") {
                            Text(text = stringResource(category.hintRes), style = MaterialTheme.typography.bodySmall)
                        }
                        items(detailHtmlSnippets(category), key = { it.key }) { snippet ->
                            val insertLabel = stringResource(R.string.detail_html_assist_insert_entry, snippet.key)
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .semantics { isTraversalGroup = true }
                                    .padding(vertical = AppDimens.manageRowSpacing),
                                verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = snippet.key,
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { onInsert(snippet.code) },
                                        modifier = Modifier.sizeIn(
                                            minWidth = AppDimens.bookInfoTouchTarget,
                                            minHeight = AppDimens.bookInfoTouchTarget,
                                        ).semantics { contentDescription = insertLabel },
                                    ) { Text(stringResource(R.string.detail_html_assist_insert)) }
                                }
                                Text(stringResource(snippet.descriptionRes), style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = snippet.code,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minHeight = AppDimens.bookInfoTouchTarget),
            ) { Text(stringResource(R.string.close)) }
        },
    )
}
