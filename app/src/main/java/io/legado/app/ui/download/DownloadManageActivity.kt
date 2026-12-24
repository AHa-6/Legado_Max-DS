package io.legado.app.ui.download

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import io.legado.app.R
import io.legado.app.service.DownloadService
import io.legado.app.service.DownloadState
import io.legado.app.service.checkedDownload
import io.legado.app.ui.theme.initLegadoComposeTheme
import io.legado.app.ui.theme.setLegadoContent
import io.legado.app.utils.IntentType
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 下载列表和完成通知共用打开入口，安装包每次重新打开前都要复核公共目录中的文件。 */
class DownloadManageActivity : AppCompatActivity() {

    companion object {
        internal const val EXTRA_OPEN_ID = "download.openId"
    }

    private val viewModel: DownloadManageViewModel by viewModels {
        DownloadManageViewModel.Factory
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        initLegadoComposeTheme()
        super.onCreate(savedInstanceState)
        collectEvents()
        setLegadoContent {
            DownloadManageScreen(viewModel = viewModel, onBackClick = { finish() })
        }
        if (savedInstanceState == null) intent?.let(::consumeOpenRequest)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenRequest(intent)
    }

    /** 通知只传 ID，消耗后移除，避免旋转屏幕或从最近任务返回时再次唤起安装器。 */
    private fun consumeOpenRequest(intent: Intent) {
        if (!intent.hasExtra(EXTRA_OPEN_ID)) return
        val id = intent.getLongExtra(EXTRA_OPEN_ID, 0L)
        intent.removeExtra(EXTRA_OPEN_ID)
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (id > 0L && DownloadState.getCompletedTask(id) != null) {
            viewModel.openFile(id)
        } else {
            toastOnUi(R.string.download_open_file_failed)
        }
    }

    /** 页面不可见时取消复核。新打开请求取代前一个，复制路径与提示仍能独立消费。 */
    private fun collectEvents() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.toasts.collect { showToast(it) } }
                var opening: Job? = null
                viewModel.events.collect { event ->
                    when (event) {
                        is DownloadEvent.OpenFile -> {
                            opening?.cancel()
                            opening = launch { openFile(event.taskId) }
                        }
                        DownloadEvent.OpenFolder -> {
                            opening?.cancel()
                            openFolder()
                        }
                        is DownloadEvent.CopyPath -> copyPathToClipboard(event.path)
                        is DownloadEvent.Toast -> showToast(event)
                    }
                }
            }
        }
    }

    private fun showToast(event: DownloadEvent.Toast) {
        if (event.args.isEmpty()) {
            toastOnUi(event.msgRes)
        } else {
            toastOnUi(getString(event.msgRes, *event.args.toTypedArray()))
        }
    }

    private suspend fun openFile(taskId: Long) {
        val task = lifecycle.withResumed { DownloadState.getCompletedTask(taskId) } ?: return
        val uri = task.checkedDownload()?.uri
        if (isFinishing || isDestroyed || DownloadState.getCompletedTask(taskId) !== task) return
        if (uri == null) {
            if (task.isAppUpdate) {
                DownloadService.rejectChangedUpdate(task)
                toastOnUi(R.string.update_apk_verify_failed)
            } else {
                toastOnUi(R.string.download_open_file_failed)
            }
            return
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        try {
            val mimeType = if (task.isAppUpdate) {
                IntentType.from(task.fileName)
            } else {
                MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(task.fileName.substringAfterLast('.', "").lowercase()) ?: "*/*"
            }
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            toastOnUi(R.string.download_open_file_failed)
        }
    }

    private fun openFolder() {
        // MediaStore.Downloads 从 API 29 才有；低版本直接走下载管理器降级
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            openDownloadsManager()
            return
        }
        kotlin.runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "resource/folder"
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }.onFailure {
            openDownloadsManager()
        }
    }

    private fun openDownloadsManager() {
        // 降级：打开系统下载管理器
        kotlin.runCatching {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
            startActivity(intent)
        }.onFailure {
            toastOnUi(R.string.download_open_folder_failed)
        }
    }

    private fun copyPathToClipboard(path: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("file path", path))
    }
}
