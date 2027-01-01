package io.legado.app.ui.book.read.config

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.legado.app.R
import io.legado.app.help.tts.resource.*
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/** 引擎库和已安装引擎共用身份：下载后可立即选择，更新保留原书籍引用。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadAloudEngineLibraryPanel(
    onBack: () -> Unit,
    onUse: (String) -> Unit,
    onNestedBack: ((() -> Unit)?) -> Unit,
    onInstalled: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val holder = remember { TtsLibraryStateHolder(scope) }
    val state = holder.state
    val latestInstalled by rememberUpdatedState(onInstalled)
    LaunchedEffect(state.installGeneration) {
        if (state.installGeneration > 0) latestInstalled()
    }
    var draft by rememberSaveable(stateSaver = TtsLibraryDraft.Saver) {
        mutableStateOf(TtsLibraryDraft(repository = TtsResourceProtocol.resolveRepository(),
            branch = TtsResourceProtocol.resolveCatalogBranch(), mirror = GitHubRelay.resolveMirrorPrefix()))
    }
    LaunchedEffect(holder) { holder.reload() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.isImeVisible
    val requestBack: () -> Unit = {
        keyboard?.hide()
        focus.clearFocus()
        if (!imeVisible) {
            if (draft.source) draft = draft.copy(source = false) else onBack()
        }
    }
    val libraryList = rememberLazyListState()
    val latestBack by rememberUpdatedState(requestBack)
    DisposableEffect(Unit) {
        onNestedBack({ latestBack() })
        onDispose { onNestedBack(null) }
    }
    androidx.activity.compose.BackHandler(onBack = requestBack)
    if (draft.source) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing)) {
            Text(stringResource(R.string.tts_resource_source_settings), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.tts_resource_source_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(draft.repository, { draft = draft.copy(repository = it, sourceError = false) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tts_resource_repository_label)) })
            OutlinedTextField(draft.branch, { draft = draft.copy(branch = it, sourceError = false) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tts_resource_branch_label)) })
            OutlinedTextField(draft.mirror, { draft = draft.copy(mirror = it, sourceError = false) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.tts_resource_mirror_label)) })
            if (draft.sourceError) Text(stringResource(R.string.tts_resource_source_invalid),
                color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = requestBack, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cancel))
                }
                Button(onClick = {
                    if (!TtsResourceProtocol.isValidRepository(draft.repository.trim()) ||
                        !TtsResourceProtocol.isValidBranch(draft.branch.trim()) ||
                        !GitHubRelay.isValidMirrorPrefix(draft.mirror.trim())) {
                        draft = draft.copy(sourceError = true)
                    } else {
                        keyboard?.hide()
                        focus.clearFocus()
                        holder.configure(draft.repository.trim(), draft.branch.trim(), draft.mirror.trim())
                        draft = draft.copy(source = false)
                    }
                }, enabled = state.downloading == null, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.tts_manager_save))
                }
            }
        }
        return
    }
    val shown = state.catalog?.resources.orEmpty().filter { entry ->
        (!draft.installedOnly || entry.id in state.installed) && (draft.query.isBlank() ||
            listOf(entry.name, entry.description, entry.tags.joinToString(" ")).any { it.contains(draft.query.trim(), true) })
    }
    LazyColumn(Modifier.fillMaxSize(), state = libraryList, verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
        item(key = 0) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                TtsPickerSearchHeader(
                    query = draft.query,
                    onQueryChange = { draft = draft.copy(query = it) },
                    hint = stringResource(R.string.tts_library_search),
                ) {
                    Text(stringResource(R.string.tts_resource_center), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { draft = draft.copy(source = true) }, enabled = !state.loading && state.downloading == null) {
                        Text(stringResource(R.string.setting))
                    }
                    TextButton(onClick = requestBack) { Text(stringResource(R.string.tts_library_back)) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(draft.installedOnly, { draft = draft.copy(installedOnly = !draft.installedOnly) },
                        label = { Text(stringResource(R.string.tts_library_installed)) })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = holder::reload, enabled = !state.loading && state.downloading == null) {
                        Text(stringResource(R.string.tts_resource_center_retry))
                    }
                }
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.catalog?.fromCache == true) Text(stringResource(R.string.tts_library_cached),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Text(stringResource(R.string.tts_resource_center_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!state.loading && shown.isEmpty()) item(key = 1) {
            if (draft.installedOnly || draft.query.isNotBlank()) {
                Text(stringResource(R.string.query_no_result), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { draft = draft.copy(query = "", installedOnly = false) }) {
                    Text(stringResource(R.string.tts_cast_role_clear_filters))
                }
            } else Text(stringResource(R.string.tts_resource_center_empty), style = MaterialTheme.typography.bodyMedium)
        }
        items(shown, key = { it.id }) { entry ->
            val key = state.installed[entry.id]
            val downloading = state.downloading == entry.id
            Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(AppDimens.cardSpacing),
                    verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(entry.versionName, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Text(entry.description, style = MaterialTheme.typography.bodySmall)
                    Text(listOf(entry.author, entry.tags.joinToString(" · "),
                        if (entry.payload.size > 0) "${entry.payload.size / 1024} KB" else "")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (downloading) {
                        val progress = state.progress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (key != null) TextButton(onClick = { onUse(key) }, enabled = !state.loading && state.downloading == null) {
                            Text(stringResource(R.string.tts_library_use))
                        }
                        if (entry.installable && key != "builtin" && (key == null || entry.id in state.updatable)) {
                            Button(onClick = { holder.install(entry) }, enabled = !state.loading && state.downloading == null) {
                                Text(stringResource(if (downloading) R.string.tts_library_downloading
                                    else if (key != null) R.string.tts_resource_update else R.string.tts_resource_download))
                            }
                        }
                    }
                    if (!entry.installable) Text(stringResource(R.string.tts_library_offline_runtime),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item(key = 2) {
            Text(stringResource(R.string.tts_resource_source_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.tts_resource_source, state.catalog?.repository ?: TtsResourceProtocol.resolveRepository()),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
