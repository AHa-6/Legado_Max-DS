package io.legado.app.ui.config.detailpage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import io.legado.app.R
import io.legado.app.ui.config.detailpage.DetailHtmlAssistCategory
import io.legado.app.ui.config.detailpage.insertDetailHtmlSnippet
import io.legado.app.ui.config.detailpage.syncDetailHtmlEditor
import io.legado.app.ui.theme.AppDimens

/** 文档仍由草稿持有；selection/composition 只留组合内存，不把大 HTML 放入 saved-state。 */
@Composable
internal fun DetailHtmlCodeEditor(
    modifier: Modifier = Modifier,
    document: String,
    enabled: Boolean,
    assistCategory: DetailHtmlAssistCategory?,
    onOpenAssist: () -> Unit,
    onAssistCategoryChange: (DetailHtmlAssistCategory) -> Unit,
    onDismissAssist: () -> Unit,
    onDocumentChange: (String) -> Unit,
) {
    var editorValue by remember { mutableStateOf(TextFieldValue(document)) }
    var restoreFocus by remember { mutableStateOf(false) }
    val displayedValue = syncDetailHtmlEditor(editorValue, document)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val codeLabel = stringResource(R.string.detail_html_code)
    LaunchedEffect(document) { editorValue = syncDetailHtmlEditor(editorValue, document) }
    LaunchedEffect(restoreFocus, assistCategory, enabled) {
        if (restoreFocus && assistCategory == null && enabled) {
            focusRequester.requestFocus()
            keyboard?.show()
            restoreFocus = false
        }
    }
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = AppDimens.panelHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = codeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onOpenAssist,
                enabled = enabled,
                modifier = Modifier.sizeIn(minHeight = AppDimens.bookInfoTouchTarget),
            ) { Text(stringResource(R.string.detail_html_assist_title)) }
        }
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = AppDimens.panelHorizontalPadding)
                .padding(bottom = AppDimens.panelHorizontalPadding)
                .background(
                    // 沿用原 HTML 编辑器的背景，不随本轮辅助功能换视觉风格。
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    shape = MaterialTheme.shapes.medium,
                )
                .verticalScroll(rememberScrollState())
                .padding(AppDimens.panelRowVerticalPadding),
        ) {
            BasicTextField(
                value = displayedValue,
                enabled = enabled,
                onValueChange = { value ->
                    if (enabled) {
                        editorValue = value
                        if (value.text != document) onDocumentChange(value.text)
                    }
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                    .semantics { contentDescription = codeLabel },
            )
        }
    }
    if (assistCategory != null) {
        DetailHtmlAssistDialog(
            category = assistCategory,
            onCategoryChange = onAssistCategoryChange,
            onDismiss = onDismissAssist,
            onInsert = { snippet ->
                if (enabled) {
                    val inserted = insertDetailHtmlSnippet(syncDetailHtmlEditor(editorValue, document), snippet)
                    onDismissAssist()
                    editorValue = inserted
                    onDocumentChange(inserted.text)
                    restoreFocus = true
                }
            },
        )
    }
}
