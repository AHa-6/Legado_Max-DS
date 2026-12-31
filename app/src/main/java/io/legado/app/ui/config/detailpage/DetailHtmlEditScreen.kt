package io.legado.app.ui.config.detailpage

import androidx.activity.compose.BackHandler
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.ui.config.detailpage.components.DetailHtmlCodeEditor
import io.legado.app.ui.config.detailpage.components.DetailTemplateGuardDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R

/** 受控 HTML 编辑界面；所有可恢复值和确认状态由 ViewModel 提供。 */
@Composable
internal fun DetailHtmlEditScreen(
    modifier: Modifier = Modifier,
    state: DetailTemplateEditState,
    onDraftChange: ((DetailPageTemplate) -> DetailPageTemplate) -> Unit,
    onSave: () -> Unit,
    onPreview: () -> Unit,
    onBack: () -> Unit,
    onChoice: (DetailTemplateChoice) -> Unit,
    onOpenAssist: () -> Unit,
    onAssistCategoryChange: (DetailHtmlAssistCategory) -> Unit,
    onDismissAssist: () -> Unit,
) {
    val template = state.draft?.value
    BackHandler(onBack = onBack)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
            Text(
                text = stringResource(R.string.detail_html_editor_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onPreview, enabled = !state.busy && !state.loading) {
                Text(stringResource(R.string.detail_template_preview))
            }
            TextButton(onClick = onSave, enabled = !state.busy && !state.loading) {
                Text(stringResource(R.string.action_save))
            }
        }
        if (state.loading || template == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            OutlinedTextField(
                value = template.name,
                enabled = !state.busy,
                onValueChange = { name -> onDraftChange { it.copy(name = name) } },
                label = { Text(stringResource(R.string.detail_template_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            )
            key(requireNotNull(state.draft).token) {
                DetailHtmlCodeEditor(
                    modifier = Modifier.weight(1f),
                    document = template.html,
                    enabled = !state.busy && state.dialog == null,
                    assistCategory = state.htmlAssist,
                    onOpenAssist = onOpenAssist,
                    onAssistCategoryChange = onAssistCategoryChange,
                    onDismissAssist = onDismissAssist,
                    onDocumentChange = { html -> onDraftChange { it.copy(html = html) } },
                )
            }
        }
    }
    DetailTemplateGuardDialog(state = state, onChoice = onChoice)
}
