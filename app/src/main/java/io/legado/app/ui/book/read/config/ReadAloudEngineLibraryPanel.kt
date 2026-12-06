package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.help.tts.resource.TtsResourceCatalog
import io.legado.app.help.tts.resource.GitHubRelay
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.resource.TtsResourceEntry
import io.legado.app.help.tts.resource.TtsResourceInstaller
import io.legado.app.help.tts.resource.TtsResourceProtocol
import io.legado.app.help.tts.resource.TtsResourceRepository
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 一条资源的下载态。整库只有一个下载在跑，避免并发写 pref 互相覆盖。 */
private data class ResourceUiState(
    val loading: Boolean = true,
    val catalog: TtsResourceCatalog? = null,
    val error: String? = null,
    val downloadingId: String? = null,
    /** 当前下载进度 0f~1f；null 表示目录没声明体积，不显示假进度。 */
    val downloadProgress: Float? = null,
    val installedIds: Set<String> = emptySet(),
    val updatableIds: Set<String> = emptySet(),
    val notice: String? = null,
    /** 是否展开「来源」编辑区。 */
    val editingSource: Boolean = false,
    val repositoryDraft: String = "",
    val branchDraft: String = "",
    val mirrorDraft: String = "",
    val sourceError: String? = null,
    /** 待确认删除的资源（删除是不可逆操作，先问一次）。 */
    val confirmingRemove: TtsResourceEntry? = null,
)

/**
 * 朗读引擎库（对应 NG 的「资源中心 → 听书 → 朗读引擎」）。
 *
 * 与 NG 的差异：NG 那套是通用资源中心（主题 / 宠物 / 阅读预设 / 小组件皮肤 / 离线语音包），
 * 蝶书这里只做听书引擎这一栏，且只收 `js` 脚本——离线语音包要解压到私有目录并注册系统 TTS，
 * 是另一档工作量，不在本次范围内；目录里被过滤掉的条目不会显示成「点了没反应」。
 */
@Composable
internal fun ReadAloudEngineLibraryPanel(
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(ResourceUiState()) }
    val invalidRepoMessage = stringResource(R.string.tts_resource_source_invalid)
    val invalidMirrorMessage = stringResource(R.string.tts_resource_mirror_invalid)

    fun reload() {
        state = state.copy(loading = true, error = null, notice = null)
        scope.launch {
            try {
                val catalog = TtsResourceRepository.fetchCatalog()
                state = state.copy(
                    loading = false,
                    catalog = catalog,
                    error = null,
                    installedIds = catalog.resources.filter { TtsResourceInstaller.isInstalled(it) }
                        .mapTo(mutableSetOf()) { it.id },
                    // 已装但本地版本与目录不同 → 可更新（界面显示「更新」而不是「已安装」）
                    updatableIds = catalog.resources.filter { TtsResourceInstaller.hasUpdate(it) }
                        .mapTo(mutableSetOf()) { it.id },
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                state = state.copy(
                    loading = false,
                    error = error.localizedMessage ?: error.javaClass.simpleName,
                )
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    fun download(entry: TtsResourceEntry) {
        val commit = state.catalog?.sourceCommit ?: return
        if (state.downloadingId != null) return
        state = state.copy(
            downloadingId = entry.id,
            downloadProgress = null,
            error = null,
            notice = null,
        )
        scope.launch {
            try {
                val result = TtsResourceInstaller.install(
                    entry = entry,
                    catalogCommit = commit,
                    // 已装过就按「更新」处理：覆盖同名引擎，保留其在书上的使用关系
                    replace = entry.id in state.installedIds,
                    // 用与目录同一个仓库，避免中途改设置导致目录与脚本不同源
                    repository = state.catalog?.repository
                        ?: TtsResourceProtocol.resolveRepository(),
                    onProgress = { value ->
                        // 回调来自 IO 线程，写 Compose 状态必须在主线程
                        scope.launch(Dispatchers.Main) {
                            state = state.copy(downloadProgress = value)
                        }
                    },
                )
                state = state.copy(
                    downloadingId = null,
                    downloadProgress = null,
                    installedIds = state.installedIds + entry.id,
                    updatableIds = state.updatableIds - entry.id,
                    notice = result.engineName,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                state = state.copy(
                    downloadingId = null,
                    downloadProgress = null,
                    error = error.localizedMessage ?: error.javaClass.simpleName,
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.tts_resource_center),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = { reload() }, enabled = !state.loading) {
                Text(stringResource(R.string.tts_resource_center_retry))
            }
            TextButton(onClick = onBack) { Text(stringResource(R.string.close)) }
        }
        Text(
            text = stringResource(R.string.tts_resource_center_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 来源必须可见：这个仓库是个人仓库、无 license，用户有权知道内容从哪来
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.tts_resource_source,
                    state.catalog?.repository ?: TtsResourceProtocol.resolveRepository(),
                ),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = {
                    state = state.copy(
                        editingSource = !state.editingSource,
                        repositoryDraft = TtsResourceProtocol.resolveRepository(),
                        branchDraft = TtsResourceProtocol.resolveCatalogBranch(),
                        mirrorDraft = GitHubRelay.resolveMirrorPrefix(),
                        sourceError = null,
                    )
                }
            ) {
                Text(
                    stringResource(
                        if (state.editingSource) R.string.close else R.string.tts_resource_save_source
                    )
                )
            }
        }
        if (state.editingSource) {
            Text(
                text = stringResource(R.string.tts_resource_source_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.repositoryDraft,
                onValueChange = { state = state.copy(repositoryDraft = it, sourceError = null) },
                singleLine = true,
                label = { Text(stringResource(R.string.tts_resource_repository_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.branchDraft,
                onValueChange = { state = state.copy(branchDraft = it, sourceError = null) },
                singleLine = true,
                label = { Text(stringResource(R.string.tts_resource_branch_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            // 镜像不是可选优化：直连 GitHub 在部分网络下直接读超时，这层决定功能能不能用
            OutlinedTextField(
                value = state.mirrorDraft,
                onValueChange = { state = state.copy(mirrorDraft = it, sourceError = null) },
                singleLine = true,
                label = { Text(stringResource(R.string.tts_resource_mirror_label)) },
                supportingText = { Text(stringResource(R.string.tts_resource_mirror_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            state.sourceError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = {
                    val repo = state.repositoryDraft.trim()
                    val branch = state.branchDraft.trim()
                    if (!TtsResourceProtocol.isValidRepository(repo)) {
                        state = state.copy(
                            sourceError = invalidRepoMessage
                        )
                        return@Button
                    }
                    if (!TtsResourceProtocol.isValidBranch(branch)) {
                        state = state.copy(sourceError = invalidRepoMessage)
                        return@Button
                    }
                    val mirror = state.mirrorDraft.trim()
                    if (!GitHubRelay.isValidMirrorPrefix(mirror)) {
                        state = state.copy(sourceError = invalidMirrorMessage)
                        return@Button
                    }
                    AppConfig.ttsResourceRepository = repo
                    AppConfig.ttsResourceCatalogBranch = branch
                    AppConfig.ttsResourceMirror = mirror
                    state = state.copy(
                        editingSource = false,
                        sourceError = null,
                        notice = null,
                    )
                    reload()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget),
            ) {
                Text(stringResource(R.string.tts_resource_save_source))
            }
        }
        // 删除确认：删除会把这本书从「使用该引擎」回落到全局引擎，不可逆，所以先问一次
        state.confirmingRemove?.let { pending ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = AppDimens.bookInfoSmallSpacing),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            ) {
                Text(
                    text = stringResource(R.string.tts_resource_remove_confirm, pending.name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                ) {
                    TextButton(
                        onClick = { state = state.copy(confirmingRemove = null) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                    Button(
                        onClick = {
                            val engineId = pending.payload.engineId
                            TtsEngineStore.importedEngines()
                                .firstOrNull {
                                    it.name == pending.name || (engineId.isNotBlank() && it.id == engineId)
                                }
                                ?.let { TtsEngineStore.removeImportedEngine(it.id) }
                            state = state.copy(
                                confirmingRemove = null,
                                installedIds = state.installedIds - pending.id,
                                updatableIds = state.updatableIds - pending.id,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.delete))
                    }
                }
            }
        }
        state.notice?.let { name ->
            Text(
                text = stringResource(R.string.tts_resource_install_done, name) + " " +
                    stringResource(R.string.tts_resource_use_after_install),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        state.error?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        when {
            state.loading -> Row(
                modifier = Modifier.fillMaxWidth().padding(AppDimens.cardSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                    strokeWidth = AppDimens.shelfLoadingStrokeWidth,
                )
                Text(
                    text = stringResource(R.string.tts_resource_center_loading),
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            state.catalog.isNullOrEmpty() -> Text(
                text = stringResource(R.string.tts_resource_center_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing),
            ) {
                items(state.catalog!!.resources, key = { it.id }) { entry ->
                    val installed = entry.id in state.installedIds
                    val updatable = entry.id in state.updatableIds
                    val downloading = state.downloadingId == entry.id
                    // 用专用卡片而不是 TtsEnginePickerCard：那条是「单选项 + 试听」的语义，
                    // 这里要的是「条目 + 右侧动作（下载 / 更新 / 已安装）」。
                    TtsResourceRow(
                        entry = entry,
                        installed = installed,
                        updatable = updatable,
                        downloading = downloading,
                        progress = if (downloading) state.downloadProgress else null,
                        enabled = state.downloadingId == null,
                        onDownload = { download(entry) },
                        onRemove = if (installed) {
                            { state = state.copy(confirmingRemove = entry) }
                        } else null,
                    )
                }
            }
        }
    }
}

/**
 * 资源行：名称 + 版本/描述 + 右侧动作。
 *
 * 动作四态：下载（未装）/ 更新（已装但版本不同）/ 已安装（禁用）/ 下载中（带百分比）。
 * 刻意不用开关或单选：这里表达的是「一次安装动作」，不是「选中某个配置」。
 *
 * [onRemove] 只在已安装时给：未安装的条目没有可删的东西，
 * 给一个禁用按钮比不给更容易让人以为"是不是坏了"。
 */
@Composable
private fun TtsResourceRow(
    entry: TtsResourceEntry,
    installed: Boolean,
    updatable: Boolean,
    downloading: Boolean,
    progress: Float?,
    enabled: Boolean,
    onDownload: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val version = entry.versionName
    val detail = listOf(
        version.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.tts_resource_version, it) }.orEmpty(),
        entry.description,
    ).filter { it.isNotBlank() }.joinToString(" · ")
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = composePanelShape(),
        color = pageCardContainerColor(),
        border = BorderStroke(
            AppDimens.panelRowDividerThickness,
            MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppDimens.panelRowMinHeight)
                .padding(
                    start = AppDimens.panelRowHorizontalPadding,
                    end = AppDimens.manageActionSpacing,
                    top = AppDimens.panelRowVerticalPadding,
                    bottom = AppDimens.panelRowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 已安装且可更新时，把本地版本也写出来：只看「更新」不知道差在哪
                if (installed && updatable) {
                    TtsResourceInstaller.localVersion(entry)?.takeIf { it.isNotBlank() }?.let { local ->
                        Text(
                            text = stringResource(R.string.tts_resource_installed_version, local),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            when {
                downloading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                ) {
                    if (progress == null) {
                        // 目录没声明体积：不确定态用转圈，不假装有进度
                        CircularProgressIndicator(
                            modifier = Modifier.size(AppDimens.panelRowIconSize),
                            strokeWidth = AppDimens.shelfLoadingStrokeWidth,
                        )
                    } else {
                        // 确定性进度自己画一条细线：CircularProgressIndicator(progress=...) /
                        // LinearProgressIndicator(progress=...) 在各 Compose 版本里签名不同
                        // （Float 与 ()->Float 两种），仓库里也没用过，自己画不赌版本。
                        Box(
                            modifier = Modifier
                                .width(AppDimens.manageCoverWidth)
                                .height(AppDimens.shelfProgressThickness)
                                .clip(RoundedCornerShape(AppDimens.shelfProgressThickness))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                                    .clip(RoundedCornerShape(AppDimens.shelfProgressThickness))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                    Text(
                        text = if (progress != null) {
                            stringResource(R.string.tts_resource_percent, (progress * 100).toInt())
                        } else {
                            stringResource(R.string.tts_resource_downloading)
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                installed && updatable -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                ) {
                    TextButton(
                        onClick = onDownload,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                    ) {
                        Text(stringResource(R.string.tts_resource_update))
                    }
                    if (onRemove != null) {
                        TextButton(
                            onClick = onRemove,
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                        ) {
                            Text(stringResource(R.string.delete))
                        }
                    }
                }

                installed -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.tts_resource_installed),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (onRemove != null) {
                        TextButton(
                            onClick = onRemove,
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                        ) {
                            Text(stringResource(R.string.delete))
                        }
                    }
                }

                else -> TextButton(
                    onClick = onDownload,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                ) {
                    Text(stringResource(R.string.tts_resource_download))
                }
            }
        }
    }
}
