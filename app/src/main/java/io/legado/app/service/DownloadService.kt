package io.legado.app.service

import android.app.DownloadManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.annotation.MainThread
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.globalExecutor
import io.legado.app.help.update.ApkFingerprint
import io.legado.app.model.Download
import io.legado.app.ui.download.DownloadManageActivity
import io.legado.app.utils.IntentType
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import splitties.systemservices.downloadManager
import splitties.systemservices.notificationManager
import java.lang.ref.WeakReference

/** URI 和本次读流取得的指纹一起返回，避免为了记录文件摘要重复打开下载。 */
internal data class CheckedDownload(val uri: Uri, val fingerprint: ApkFingerprint?)

/** 自动打开和稍后重开都读取系统实际返回的 URI，并由调用方回到主线程复核快照。 */
internal suspend fun DownloadTask.checkedDownload(): CheckedDownload? = withContext(Dispatchers.IO) {
    if (isAppUpdate && (!hasValidUpdateSource || (!isVerifying && !canOpenFile))) return@withContext null
    try {
        val uri = downloadManager.getUriForDownloadedFile(id) ?: return@withContext null
        val fingerprint = if (isAppUpdate) {
            appCtx.contentResolver.openInputStream(uri)?.use { verifyApk(it) } ?: return@withContext null
        } else null
        CheckedDownload(uri, fingerprint)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

/**
 * 统一维护系统下载的入队、进度、校验与通知。主线程串行提交快照；系统查询、入队和读文件在 IO 线程。
 * 只用一条轮询链，避免下载完成广播与轮询同时替换任务或重复打开安装器。
 */
class DownloadService : BaseService() {
    private val pending = mutableMapOf<Pair<Boolean, String>, Job>()
    private val finishing = mutableMapOf<Long, Job>()
    private var monitor: Job? = null
    private var lastStartId = 0

    companion object {
        private var active: WeakReference<DownloadService>? = null

        fun getAllTasks(): List<DownloadTask> = DownloadState.getAllTasks()
        fun getTasksFlow() = DownloadState.tasks

        /** 用户明确取消活动任务或从已完成菜单删除文件。清理记录走 [forgetCompletedTask]。 */
        @MainThread
        fun cancelDownload(id: Long) {
            val task = DownloadState.getTask(id) ?: return
            forget(task)
            if (task.removeOnCancel) removeFromSystem(id)
        }

        /** 重试指令只带 ID，服务收到后再次检查来源、类型和当前状态。 */
        @MainThread
        fun retryDownload(context: Context, id: Long) {
            val task = DownloadState.getTask(id)?.takeIf { it.canRetry } ?: return
            try {
                Download.retry(context, id, task.isAppUpdate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                context.toastOnUi(R.string.download_error)
            }
        }

        /** 清除终态记录不会删除用户已下载的文件。 */
        @MainThread
        fun forgetCompletedTask(id: Long) {
            val task = DownloadState.getTask(id)?.takeIf { it.isTerminal } ?: return
            forget(task)
        }

        @MainThread
        fun clearAllTasks() {
            val service = active?.get()
            service?.pending?.values?.toList()?.forEach { it.cancel() }
            getAllTasks().forEach { if (it.isTerminal) forget(it) else cancelDownload(it.id) }
        }

        private fun forget(task: DownloadTask) {
            DownloadState.removeTask(task.id)
            active?.get()?.let { service ->
                service.finishing[task.id]?.cancel()
                service.replacements[task.id]?.cancel()
            }
            dismissNotification(task)
        }

        /** 系统可能在协程取消后才返回新 ID，回收未接管的下载不能依赖已停止的服务。 */
        private fun removeFromSystem(id: Long) {
            globalExecutor.execute {
                try {
                    downloadManager.remove(id)
                } catch (_: Exception) {
                    AppLog.put("无法取消系统下载 $id")
                }
            }
        }

        private fun dismissNotification(task: DownloadTask) {
            notificationManager.cancel("download.${task.id}", task.notificationId)
        }

        /** 文件在公共下载目录中被替换或失效，撤销旧成功通知与打开权限。 */
        @MainThread
        internal fun rejectChangedUpdate(task: DownloadTask) {
            if (DownloadState.rejectChangedUpdate(task)) dismissNotification(task)
        }
    }

    private val replacements = mutableMapOf<Long, Job>()

    // 划走最近任务不会取消正在入队、下载或校验的应用更新。其他服务保持原来的停止策略。
    override val stopOnTaskRemoved: Boolean
        get() = pending.keys.none { it.first } && getAllTasks().none { it.keepsServiceAlive }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        if (!isForegroundStarted) return result
        active = WeakReference(this)
        DownloadState.serviceMonitoring = true
        lastStartId = startId
        when (intent?.action) {
            IntentAction.start -> startDownload(intent)
            IntentAction.stop -> {
                val id = intent.getLongExtra("downloadId", 0L)
                if (DownloadState.getTask(id)?.isTerminal == false) cancelDownload(id)
            }
        }
        if (monitor?.isActive != true) monitor = lifecycleScope.launch { monitorDownloads() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (active?.get() === this) {
            active = null
            DownloadState.serviceMonitoring = false
            for (task in getAllTasks()) {
                if (DownloadState.interruptUpdate(task.id)) {
                    if (task.canDiscardUnverified || (!task.isVerifying && task.removeOnCancel)) {
                        removeFromSystem(task.id)
                    }
                    DownloadState.getTask(task.id)?.let { notifyTask(it) }
                } else if (!task.isTerminal) {
                    dismissNotification(task)
                }
            }
        }
        super.onDestroy()
    }

    private fun startDownload(intent: Intent) {
        val updateRetry = intent.hasExtra("retryUpdateId")
        if (updateRetry || intent.hasExtra("retryDownloadId")) {
            val key = if (updateRetry) "retryUpdateId" else "retryDownloadId"
            val old = DownloadState.getTask(intent.getLongExtra(key, 0L)) ?: return
            if (old.isAppUpdate == updateRetry && old.canRetry) retry(old)
            return
        }
        val url = intent.getStringExtra("url")?.takeIf { it.isNotBlank() } ?: return
        val name = intent.getStringExtra("fileName")?.takeIf { it.isNotBlank() } ?: return
        val update = intent.getBooleanExtra("isAppUpdate", false)
        val request = DownloadTask(
            id = 0L, url = url, fileName = name, notificationId = NotificationId.Download,
            startTime = System.currentTimeMillis(), sourceUrl = intent.getStringExtra("sourceUrl").orEmpty(),
            downloadUrl = url, isAppUpdate = update,
            expectedSize = if (update) intent.getLongExtra("apkSize", 0L) else 0L,
            expectedDigest = if (update) intent.getStringExtra("apkDigest") else null,
        )
        if (update && !request.hasValidUpdateSource) {
            toastOnUi(R.string.update_apk_invalid)
            return
        }
        enqueue(request)
    }

    private fun retry(old: DownloadTask) {
        enqueue(old.copy(url = old.retryUrl, downloadUrl = old.retryUrl), old)
    }

    /**
     * 先保留旧行。系统接受新请求且旧行仍有效才提交替换。普通暂停文件沿用原名，
     * 需先释放旧的未完成下载；更新包每次使用独立文件名，不占用原始附件名。
     */
    private fun enqueue(request: DownloadTask, old: DownloadTask? = null) {
        val key = request.requestKey
        if (key in pending || getAllTasks().any { !it.isTerminal && it.id != old?.id && it.requestKey == key }) {
            toastOnUi(R.string.downloading)
            return
        }
        val waiting = if (old?.isAppUpdate == true) {
            DownloadState.beginReplacement(old) ?: return
        } else null
        val job = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            var unclaimed = 0L
            try {
                if (waiting != null) notifyTask(waiting)
                if (old?.status == DownloadStatus.PAUSED && !old.isAppUpdate) {
                    val row = readDownloads(longArrayOf(old.id))?.firstOrNull() ?: return@launch
                    if (row.status != DownloadStatus.PAUSED) return@launch
                    withContext(Dispatchers.IO) { downloadManager.remove(old.id) }
                    DownloadState.updateTask(old.id, DownloadStatus.FAILED)
                }
                val accepted = withContext(Dispatchers.IO) {
                    request.enqueueWithFallback { attempt ->
                        val platform = DownloadManager.Request(Uri.parse(attempt.url))
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_HIDDEN)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, attempt.destinationName)
                        downloadManager.enqueue(platform).also { unclaimed = it }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (!DownloadState.addTask(
                        accepted.id, accepted.url, accepted.fileName, accepted.notificationId,
                        accepted.sourceUrl, accepted.downloadUrl, accepted.isAppUpdate,
                        accepted.expectedSize, accepted.expectedDigest, old?.id, accepted.destinationName,
                        replacement = waiting,
                    )
                ) return@launch
                unclaimed = 0L
                if (old != null) {
                    dismissNotification(old)
                    if (old.isAppUpdate && old.status == DownloadStatus.PAUSED) removeFromSystem(old.id)
                }
                if (accepted.url != request.url) toastOnUi(R.string.update_mirror_fallback)
                DownloadState.getTask(accepted.id)?.let { notifyTask(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppLog.put("下载入队失败 (${failure.javaClass.simpleName})")
                toastOnUi(R.string.download_error)
                if (old != null && waiting == null) DownloadState.getTask(old.id)?.let { notifyTask(it) }
            } finally {
                pending.remove(key)
                if (old != null) replacements.remove(old.id)
                // 入队报错、提交被拒或协程被取消时，只恢复仍由本次请求持有的旧行。
                if (waiting != null && DownloadState.abortReplacement(waiting)) {
                    DownloadState.getTask(waiting.id)?.let { notifyTask(it) }
                }
                if (unclaimed > 0L) removeFromSystem(unclaimed)
            }
        }
        pending[key] = job
        if (old != null) replacements[old.id] = job
        job.start()
    }

    /** 只查本轮开始时的活动 ID，查询期间增加或替换的任务留到下一轮。 */
    private suspend fun monitorDownloads() {
        while (currentCoroutineContext().isActive) {
            val ids = getAllTasks().filterNot { it.isTerminal || it.isVerifying || it.id in replacements }
                .map { it.id }.toLongArray()
            if (ids.isEmpty() && pending.isEmpty() && finishing.isEmpty()) {
                stopSelfResult(lastStartId)
                return
            }
            if (ids.isNotEmpty()) {
                val rows = readDownloads(ids)?.associateBy { it.id }
                if (rows != null) {
                    for (id in ids) {
                        val task = DownloadState.getTask(id) ?: continue
                        if (task.isTerminal || task.isVerifying || id in replacements) continue
                        val row = rows[id] ?: DownloadProgress(id, DownloadStatus.FAILED, 0L, 0L)
                        applyProgress(task, row)
                    }
                }
            }
            delay(1_000L)
        }
    }

    private fun applyProgress(task: DownloadTask, row: DownloadProgress) {
        if (row.status == DownloadStatus.SUCCESSFUL && task.isAppUpdate) {
            val check = DownloadState.beginVerification(row.id, row.total, row.downloaded) ?: return
            notifyTask(check)
            finishDownload(check)
            return
        }
        val percent = if (row.status == DownloadStatus.SUCCESSFUL) 100 else downloadPercent(row.downloaded, row.total)
        DownloadState.updateTask(row.id, row.status, percent, row.total, row.downloaded)
        val updated = DownloadState.getTask(row.id) ?: return
        when (updated.status) {
            DownloadStatus.SUCCESSFUL -> {
                notifyTask(updated)
                finishDownload(updated)
            }
            DownloadStatus.FAILED -> failed(updated, verification = false)
            else -> if (updated != task) notifyTask(updated)
        }
    }

    /** 校验期间仍能取消。只有当前快照可以发布成功或发起一次 GitHub 回退。 */
    private fun finishDownload(task: DownloadTask) {
        val job = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                val checked = task.checkedDownload()
                if (DownloadState.getTask(task.id) !== task) return@launch
                if (task.isAppUpdate) {
                    if (!DownloadState.finishVerification(task, checked?.fingerprint)) return@launch
                    val result = DownloadState.getTask(task.id) ?: return@launch
                    if (!result.canOpenFile) {
                        if (task.canDiscardUnverified) removeFromSystem(task.id)
                        failed(result, verification = true)
                        return@launch
                    }
                    notifyTask(result)
                }
                val completed = DownloadState.getCompletedTask(task.id) ?: return@launch
                if (checked != null) openWhenVisible(completed, checked.uri)
            } finally {
                finishing.remove(task.id)
            }
        }
        finishing[task.id] = job
        job.start()
    }

    private fun failed(task: DownloadTask, verification: Boolean) {
        if (task.updateFallback != null && task.canRetryUpdate) {
            toastOnUi(R.string.update_mirror_fallback)
            retry(task)
            return
        }
        notifyTask(task)
        val message = if (verification) R.string.update_apk_verify_failed else R.string.download_error
        AppLog.put(getString(message), toast = task.isAppUpdate)
    }

    /** 后台不强行启动安装器。用户点击完成通知后由下载管理页重新校验。 */
    private fun openWhenVisible(task: DownloadTask, uri: Uri) {
        val activity = LifecycleHelp.getCurrentActivity() ?: return
        if (!activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed) return
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, IntentType.from(task.fileName))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: Exception) {
            toastOnUi(R.string.download_open_file_failed)
        }
    }

    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_manage))
            .setContentIntent(manageIntent(null))
            .setOngoing(true)
            .build()
        startForeground(NotificationId.DownloadService, notification)
    }

    private fun manageIntent(task: DownloadTask?): PendingIntent {
        val intent = Intent(this, DownloadManageActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (task != null) {
                action = "${packageName}.download.${task.id}"
                if (task.status == DownloadStatus.SUCCESSFUL && task.canOpenFile) {
                    putExtra(DownloadManageActivity.EXTRA_OPEN_ID, task.id)
                }
            }
        }
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** tag 与完整系统 ID 一一对应，通知 ID 固定使用下载区间，不与自动任务或其他下载冲突。 */
    private fun notifyTask(task: DownloadTask) {
        val status = when (task.status) {
            DownloadStatus.PENDING -> R.string.wait_download
            DownloadStatus.PAUSED -> R.string.download_status_paused
            DownloadStatus.RUNNING -> if (task.isVerifying) R.string.update_apk_verifying else R.string.downloading
            DownloadStatus.SUCCESSFUL -> R.string.download_success
            DownloadStatus.FAILED -> R.string.download_error
        }
        val builder = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(task.fileName)
            .setContentText(getString(status))
            .setContentIntent(manageIntent(task))
            .setOnlyAlertOnce(true)
            .setWhen(task.startTime)
        if (!task.isTerminal) {
            val stop = Intent(this, DownloadService::class.java).apply {
                action = IntentAction.stop
                data = Uri.parse("dieshu-download:/${task.id}")
                putExtra("downloadId", task.id)
            }
            builder.setDeleteIntent(PendingIntent.getService(
                this, 0, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
            builder.setProgress(100, task.progress, task.isVerifying || task.isReplacing || task.totalSize <= 0L)
        }
        try {
            notificationManager.notify("download.${task.id}", task.notificationId, builder.build())
        } catch (_: SecurityException) {
            // 通知权限被拒绝时管理页仍能显示真实状态，并允许重试。
        }
    }
}
