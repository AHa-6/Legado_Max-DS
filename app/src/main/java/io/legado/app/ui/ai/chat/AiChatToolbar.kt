package io.legado.app.ui.ai.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.ui.theme.pageTopBarColors

/** 紧凑顶栏保留模型辨识，历史/新建/设置各有单一入口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiChatToolbar(
    modifier: Modifier = Modifier,
    state: AiChatUiState,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
) {
    val colors = pageTopBarColors()
    TopAppBar(modifier = modifier.pageTopBarBackground(colors),
        title = { Column {
            Text(stringResource(R.string.ai_chat_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
            state.selectedModel?.name?.let { Text(it, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } },
        navigationIcon = { IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
        } },
        actions = {
            IconButton(onClick = onHistory, enabled = !state.sending && !state.loading) {
                Icon(Icons.Default.History, stringResource(R.string.history))
            }
            IconButton(onClick = onNew, enabled = !state.sending && !state.loading) {
                Icon(Icons.Default.Add, stringResource(R.string.ai_chat_new))
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, stringResource(R.string.ai_setting))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent, titleContentColor = colors.contentColor,
            navigationIconContentColor = colors.contentColor, actionIconContentColor = colors.contentColor))
}
