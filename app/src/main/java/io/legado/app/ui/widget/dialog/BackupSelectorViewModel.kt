package io.legado.app.ui.widget.dialog

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.storage.BackupInfoHelper
import io.legado.app.help.storage.BackupSelectorConfig
import io.legado.app.help.storage.BackupSelectorConfig.Scope
import io.legado.app.help.storage.BackupSensitiveData
import io.legado.app.help.storage.BackupSensitiveSelection
import io.legado.app.ui.widget.components.dialog.MultiSelectGroup
import io.legado.app.ui.widget.components.dialog.MultiSelectItem
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BackupSelectorEvent { Dismiss }

/** 备份弹窗展示状态；两个目标各自保留文件选择和敏感选项草稿。 */
sealed class BackupSelectorUiState {
    object Loading : BackupSelectorUiState()
    object Failed : BackupSelectorUiState()

    data class Content(
        val groups: List<MultiSelectGroup>,
        val scope: Scope,
        val selections: Map<Scope, Set<String>>,
        val sensitiveSelections: Map<Scope, BackupSensitiveSelection>,
        val saving: Boolean = false,
        val saveFailed: Boolean = false,
    ) : BackupSelectorUiState() {
        val selectedKeys: Set<String>
            get() = selections[scope].orEmpty()

        val sensitiveSelection: BackupSensitiveSelection
            get() = sensitiveSelections[scope] ?: BackupSensitiveSelection()

        // 敏感选项只是列表里的开关，不进入配置层的真实文件名列表或大小统计。
        val selectedOptionKeys: Set<String>
            get() = selectedKeys + sensitiveSelection.selectedKeys
    }
}

/** 加载备份概览、维护按目标的草稿，确认关闭时统一在 IO 上持久化。 */
class BackupSelectorViewModel(application: Application) : BaseViewModel(application) {

    private val _uiState = MutableStateFlow<BackupSelectorUiState>(BackupSelectorUiState.Loading)
    val uiState: StateFlow<BackupSelectorUiState> = _uiState.asStateFlow()

    private val _events = Channel<BackupSelectorEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()

    init {
        load()
    }

    fun load() {
        _uiState.value = BackupSelectorUiState.Loading
        execute {
            buildUiState()
        }.onSuccess {
            _uiState.value = it
        }.onError {
            _uiState.value = BackupSelectorUiState.Failed
        }
    }

    /** 切换只改变展示目标，另一目标的草稿保留。 */
    fun onScopeChange(scope: Scope) {
        updateContent { it.copy(scope = scope) }
    }

    /** 文件和敏感选项使用不同草稿，只有当前目标发生变化。 */
    fun onSelectionChange(key: String, isSelected: Boolean) {
        updateContent { content ->
            if (key in BackupSensitiveData.optionKeys) {
                val selection = content.sensitiveSelection.withSelection(key, isSelected)
                content.copy(sensitiveSelections = content.sensitiveSelections + (content.scope to selection))
            } else {
                val keys = content.selectedKeys
                val newKeys = if (isSelected) keys + key else keys - key
                content.copy(selections = content.selections + (content.scope to newKeys))
            }
        }
    }

    fun selectAll() {
        updateContent { content ->
            content.copy(
                selections = content.selections + (content.scope to allKeys()),
                sensitiveSelections = content.sensitiveSelections +
                    (content.scope to BackupSensitiveSelection()),
            )
        }
    }

    fun deselectAll() {
        updateContent { content ->
            content.copy(
                selections = content.selections + (content.scope to emptySet()),
                sensitiveSelections = content.sensitiveSelections +
                    (content.scope to BackupSensitiveSelection(false, false, false)),
            )
        }
    }

    /** 保存成功才关闭；失败保留草稿，用户可再次确认重试。 */
    fun saveSelection() {
        val content = _uiState.value as? BackupSelectorUiState.Content ?: return
        if (content.saving) return
        _uiState.value = content.copy(saving = true, saveFailed = false)
        execute {
            content.selections.forEach { (scope, keys) ->
                BackupSelectorConfig.setSelectedKeys(keys, scope)
            }
            content.sensitiveSelections.forEach { (scope, selection) ->
                BackupSelectorConfig.setSensitiveSelection(selection, scope)
            }
            BackupSelectorConfig.save()
        }.onSuccess {
            _uiState.value = content.copy(saving = false, saveFailed = false)
            _events.trySend(BackupSelectorEvent.Dismiss)
        }.onError {
            _uiState.value = content.copy(saving = false, saveFailed = true)
        }
    }

    fun formatTotalSize(selectedItems: List<MultiSelectItem>): String =
        BackupInfoHelper.formatSize(selectedItems.sumOf { it.rawSize ?: 0L })

    private fun updateContent(
        block: (BackupSelectorUiState.Content) -> BackupSelectorUiState.Content
    ) {
        val content = _uiState.value as? BackupSelectorUiState.Content ?: return
        if (!content.saving) _uiState.value = block(content)
    }

    private fun allKeys(): Set<String> = BackupSelectorConfig.allItems.map { it.key }.toSet()

    private fun buildUiState(): BackupSelectorUiState.Content {
        val overview = BackupInfoHelper.getBackupOverview()
        val fileInfoByName = overview.items.associateBy { it.fileName }
        val selections = Scope.values().associateWith { BackupSelectorConfig.getSelectedKeys(it) }
        val sensitiveSelections = Scope.values().associateWith { BackupSelectorConfig.getSensitiveSelection(it) }
        val localKeys = selections[Scope.Local].orEmpty()
        val groups = BackupSelectorConfig.groupItems.map { (groupName, items) ->
            MultiSelectGroup(
                name = groupName,
                iconEmoji = BackupSelectorConfig.getGroupIcon(groupName),
                items = items.map { item ->
                    val fileInfo = fileInfoByName[item.overviewFileName()]
                    val countInfo = BackupInfoHelper.getItemCount(item.key)
                        .takeIf { it > 0 }
                        ?.let { "$it 个" }
                    MultiSelectItem(
                        key = item.key,
                        title = item.title,
                        subtitle = item.fileName,
                        size = fileInfo?.let { BackupInfoHelper.formatSize(it.size) },
                        rawSize = fileInfo?.size,
                        count = countInfo,
                        group = item.group,
                        iconEmoji = item.iconEmoji,
                        selected = item.key in localKeys
                    )
                }
            )
        }
        return BackupSelectorUiState.Content(
            groups = groups,
            scope = Scope.Local,
            selections = selections,
            sensitiveSelections = sensitiveSelections,
        )
    }

    private fun BackupSelectorConfig.BackupItem.overviewFileName(): String = when (key) {
        // 持久化名称和概览统计使用的名称不同，兼容原有选择 key。
        "backgroundImages" -> "backgroundImages"
        "readShareConfig" -> ReadBookConfig.shareConfigFileName
        "directLinkRule" -> DirectLinkUpload.ruleFileName
        else -> fileName
    }
}