package io.legado.app.ui.config.backup

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.BackupFileValidator
import io.legado.app.help.storage.BackupInfoHelper
import io.legado.app.help.storage.BackupManifest
import io.legado.app.help.storage.Restore
import io.legado.app.help.storage.RestorePolicy
import io.legado.app.help.storage.RestoreProgress
import io.legado.app.help.storage.ValidationResult
import io.legado.app.help.storage.ValidationState
import io.legado.app.ui.widget.components.dialog.MultiSelectItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 恢复文件选择器的 UI 状态；进度只在当前恢复存活期间保留。 */
data class RestoreFileSelectorUiState(
    val files: List<BackupInfoHelper.BackupFileInfo> = emptyList(),
    val selectedKeys: Set<String> = emptySet(),
    val validationResults: Map<String, ValidationResult> = emptyMap(),
    val detailResult: ValidationResult? = null,
    val isRestoring: Boolean = false,
    val isCancelling: Boolean = false,
    val restoreProgress: String = "",
    val restoreProgressDetail: RestoreProgress? = null,
    val restoreError: String? = null,
    val restoreComplete: Boolean = false,
    val policy: RestorePolicy = RestorePolicy.Merge,
    val manifestSummary: String? = null,
)

/** 一次性事件；恢复成功的关闭请求在页面重新 STARTED 后仍须送达。 */
sealed class RestoreFileSelectorEvent {
    data class Toast(val message: String) : RestoreFileSelectorEvent()
    data object Dismiss : RestoreFileSelectorEvent()
}

/**
 * 扫描、验证和选择性恢复均在 BaseViewModel 的 IO 任务中运行。
 *
 * 恢复任务使用延迟启动，先安装回调和完成监听，再执行；取消后等待实际 Job 结束，
 * 不让弹窗提前关闭而后台继续写入。恢复策略、文件选择和备份格式由存储层决定。
 */
class RestoreFileSelectorViewModel(application: Application) : BaseViewModel(application) {

    private val _uiState = MutableStateFlow(RestoreFileSelectorUiState())
    val uiState: StateFlow<RestoreFileSelectorUiState> = _uiState.asStateFlow()

    private val _events = Channel<RestoreFileSelectorEvent>(Channel.UNLIMITED)
    val events: Flow<RestoreFileSelectorEvent> = _events.receiveAsFlow()

    private var loadJob: Coroutine<Unit>? = null
    private var validationJob: Coroutine<Unit>? = null
    private var restoreJob: Coroutine<Unit>? = null
    private var loadedPath: String? = null
    @Volatile
    private var restoreRunId = 0L

    /** 扫描解压目录；同一 ViewModel 的视图重建不覆盖现有选择和恢复状态。 */
    fun loadFiles(backupPath: String, policyKey: String? = null) {
        if (loadedPath == backupPath || loadJob?.isActive == true) return
        loadJob = executeLazy {
            val files = BackupInfoHelper.scanRestoreDirectory(backupPath)
            if (files.isEmpty()) {
                _events.trySend(RestoreFileSelectorEvent.Toast(context.getString(R.string.restore_progress_empty)))
                _events.trySend(RestoreFileSelectorEvent.Dismiss)
                return@executeLazy
            }

            val policy = RestorePolicy.fromKey(policyKey)
            val manifest = BackupManifest.read(File(backupPath, BackupManifest.FILE_NAME))
            val summary = manifest?.let {
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(Date(it.createdAt))
                val device = it.deviceName.ifBlank { "-" }
                context.getString(R.string.fvd_manifest_summary, time, device, it.entries.size)
            }
            currentCoroutineContext().ensureActive()
            _uiState.update {
                it.copy(
                    files = files,
                    selectedKeys = files.map { file -> file.fileName }.toSet(),
                    policy = policy,
                    manifestSummary = summary,
                )
            }
        }.onSuccess {
            loadedPath = backupPath
        }.onError { error ->
            AppLog.put("扫描恢复目录失败\n${error.localizedMessage}", error)
            _events.trySend(
                RestoreFileSelectorEvent.Toast(
                    error.localizedMessage ?: context.getString(R.string.restore_progress_failed),
                ),
            )
            _events.trySend(RestoreFileSelectorEvent.Dismiss)
        }.onFinally {
            loadJob = null
        }
        loadJob?.start()
    }

    fun onSelectionChange(key: String, isSelected: Boolean) {
        _uiState.update { state ->
            val selectedKeys = if (isSelected) state.selectedKeys + key else state.selectedKeys - key
            state.copy(selectedKeys = selectedKeys)
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            state.copy(selectedKeys = state.files.map { it.fileName }.toSet())
        }
    }

    fun deselectAll() {
        _uiState.update { it.copy(selectedKeys = emptySet()) }
    }

    fun formatTotalSize(selectedItems: List<MultiSelectItem>): String {
        return BackupInfoHelper.formatSize(selectedItems.sumOf { it.rawSize ?: 0L })
    }

    /** 兼容验证器未回填文件名的历史结果。 */
    fun showValidationDetail(fileName: String) {
        val results = _uiState.value.validationResults
        val result = results[fileName] ?: results.values.singleOrNull() ?: return
        _uiState.update { it.copy(detailResult = result) }
    }

    fun hideValidationDetail() {
        _uiState.update { it.copy(detailResult = null) }
    }

    fun clearRestoreError() {
        _uiState.update { it.copy(restoreError = null) }
    }

    /** 校验不修改实际备份；任务随 ViewModel 清理而取消。 */
    fun validateFiles(backupPath: String) {
        if (_uiState.value.isRestoring) return
        validationJob?.cancel()
        val files = _uiState.value.files
        if (files.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                validationResults = files.associate {
                    it.fileName to ValidationResult(
                        state = ValidationState.VALIDATING,
                        fileName = it.fileName,
                    )
                },
            )
        }
        validationJob = executeLazy {
            val validationContext = currentCoroutineContext()
            BackupFileValidator.validateFiles(backupPath, files.map { it.fileName }) { fileName, result ->
                validationContext.ensureActive()
                _uiState.update { state ->
                    state.copy(
                        validationResults = state.validationResults +
                            (fileName to result.copy(fileName = fileName)),
                    )
                }
            }
            Unit
        }.onError { error ->
            AppLog.put("验证恢复文件失败\n${error.localizedMessage}", error)
            _events.trySend(
                RestoreFileSelectorEvent.Toast(
                    error.localizedMessage ?: context.getString(R.string.restore_progress_failed),
                ),
            )
        }
        validationJob?.start()
    }

    /** 执行恢复；异常不标成功，取消不标错误，取消期间不启动第二次写入。 */
    fun restoreSelected(backupPath: String) {
        if (_uiState.value.isRestoring) return
        val state = _uiState.value
        val selectedFiles = state.selectedKeys.toList()
        if (selectedFiles.isEmpty()) {
            _events.trySend(
                RestoreFileSelectorEvent.Toast(context.getString(R.string.fvd_select_at_least_one)),
            )
            return
        }
        validationJob?.cancel()
        val runId = ++restoreRunId
        _uiState.update {
            it.copy(
                isRestoring = true,
                isCancelling = false,
                restoreProgress = "",
                restoreProgressDetail = null,
                restoreError = null,
                restoreComplete = false,
                detailResult = null,
            )
        }
        restoreJob = executeLazy {
            Restore.restoreSelected(
                context,
                backupPath,
                selectedFiles,
                state.policy,
                progressListener = { detail ->
                    if (runId == restoreRunId) {
                        _uiState.update { it.copy(restoreProgress = detail.stage, restoreProgressDetail = detail) }
                    }
                },
            )
        }.onSuccess {
            if (runId == restoreRunId) {
                _uiState.update {
                    it.copy(
                        isRestoring = false,
                        isCancelling = false,
                        restoreProgress = "",
                        restoreProgressDetail = null,
                        restoreComplete = true,
                    )
                }
                _events.trySend(RestoreFileSelectorEvent.Dismiss)
            }
        }.onError { error ->
            if (runId == restoreRunId) {
                AppLog.put("选择性恢复失败\n${error.localizedMessage}", error)
                _uiState.update {
                    it.copy(
                        isRestoring = false,
                        isCancelling = false,
                        restoreProgress = "",
                        restoreProgressDetail = null,
                        restoreComplete = false,
                        restoreError = error.localizedMessage ?: context.getString(R.string.restore_progress_failed),
                    )
                }
            }
        }.onCancel {
            // 包装类的 onCancel 可能在 IO 尚未退栈时触发；真正的清理在 Job 完成监听中执行。
            if (runId == restoreRunId) {
                _uiState.update { if (it.isRestoring) it.copy(isCancelling = true) else it }
            }
        }
        restoreJob?.invokeOnCompletion { cause ->
            if (runId == restoreRunId) {
                restoreJob = null
                if (cause is CancellationException) {
                    _uiState.update {
                        it.copy(
                            isRestoring = false,
                            isCancelling = false,
                            restoreProgress = "",
                            restoreProgressDetail = null,
                            restoreError = null,
                            restoreComplete = false,
                        )
                    }
                    _events.trySend(
                        RestoreFileSelectorEvent.Toast(context.getString(R.string.restore_progress_cancelled)),
                    )
                } else {
                    _uiState.update {
                        it.copy(
                            isRestoring = false,
                            isCancelling = false,
                            restoreProgress = "",
                            restoreProgressDetail = null,
                        )
                    }
                }
            }
        }
        restoreJob?.start()
    }

    /** 请求取消真实恢复 Job；保持进度弹窗直到 IO/事务已停止或回滚。 */
    fun cancelRestore() {
        if (!_uiState.value.isRestoring || _uiState.value.isCancelling) return
        _uiState.update { it.copy(isCancelling = true) }
        restoreJob?.cancel()
    }
}