package io.legado.app.service

import android.app.DownloadManager
import io.legado.app.help.update.ApkFingerprint
import io.legado.app.help.update.DieshuReleases
import io.legado.app.help.update.UpdateMirror
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import splitties.systemservices.downloadManager
import java.io.IOException
import java.io.InputStream
import java.util.UUID

private val updateDestination = Regex("""dieshu-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\.apk""")

/** 先转浮点再计算百分比，避免安装包超过约 20 MiB 时乘法溢出。 */
internal fun downloadPercent(downloaded: Long, total: Long): Int = when {
    total <= 0L || downloaded <= 0L -> 0
    downloaded >= total -> 100
    else -> (downloaded.toDouble() * 100 / total).toInt().coerceIn(0, 99)
}

internal fun downloadPercent(downloaded: Int, total: Int): Int =
    downloadPercent(downloaded.toLong(), total.toLong())

/**
 * 下载任务的不可变快照。更新任务保留 GitHub 附件名 [fileName] 供来源核对，
 * [destinationName] 是本次实际写入 Downloads 的文件名。普通任务的来源可能只是网页。
 */
data class DownloadTask(
    val id: Long,
    val url: String,
    val fileName: String,
    val notificationId: Int,
    val startTime: Long,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val progress: Int = 0,
    val totalSize: Long = 0L,
    val downloadedSize: Long = 0L,
    val speed: Long = 0L,
    val sourceUrl: String = "",
    val downloadUrl: String = "",
    val isAppUpdate: Boolean = false,
    val expectedSize: Long = 0L,
    val expectedDigest: String? = null,
    val destinationName: String = fileName,
    val isVerifying: Boolean = false,
    val verifiedApk: ApkFingerprint? = null,
    val replacingStatus: DownloadStatus? = null,
) {
    internal val isReplacing: Boolean get() = replacingStatus != null
    internal val keepsServiceAlive: Boolean get() = isAppUpdate && !isTerminal

    /** 取消替换只处置原本还在下载的任务。失败记录可能来自用户已拿到的旧文件。 */
    internal val removeOnCancel: Boolean
        get() = (replacingStatus ?: status) != DownloadStatus.FAILED

    /** 仅回收首次校验前由本次更新分配的独立文件。已交付的文件即使重开失败也不自动移除。 */
    internal val canDiscardUnverified: Boolean
        get() = isVerifying && status == DownloadStatus.RUNNING && verifiedApk == null &&
            hasValidUpdateSource && updateDestination.matches(destinationName)

    internal val updateFallback: String?
        get() = if (isAppUpdate) UpdateMirror.fallbackUrl(url, sourceUrl, fileName) else null

    internal val retryUrl: String get() = updateFallback ?: url

    /** 同一附件手动重试、切换镜像以及自动回退时只允许有一个活动请求。 */
    internal val requestKey: Pair<Boolean, String>
        get() = isAppUpdate to if (isAppUpdate) sourceUrl else url

    internal val canRetry: Boolean
        get() = if (isAppUpdate) canRetryUpdate else
            status == DownloadStatus.PAUSED || status == DownloadStatus.FAILED

    internal val hasValidUpdateSource: Boolean
        get() = isAppUpdate && expectedSize >= 0L && UpdateMirror.isValidDigest(expectedDigest) &&
            (if (url == sourceUrl) DieshuReleases.isDownload(url, fileName) else updateFallback != null)

    internal val isTerminal: Boolean
        get() = status == DownloadStatus.SUCCESSFUL || status == DownloadStatus.FAILED

    internal val canOpenFile: Boolean
        get() = !isAppUpdate || (status == DownloadStatus.SUCCESSFUL && !isVerifying && verifiedApk != null)

    internal val canRetryUpdate: Boolean
        get() = isAppUpdate && !isVerifying && !isReplacing &&
            (status == DownloadStatus.PAUSED || status == DownloadStatus.FAILED) && hasValidUpdateSource

    /** 第一次验证发布方提供的字段，重开还要比对首次读流的实际内容。 */
    internal suspend fun verifyApk(input: InputStream): ApkFingerprint? {
        if (!hasValidUpdateSource || (!isVerifying && (!canOpenFile || verifiedApk == null))) return null
        val actual = UpdateMirror.inspectApk(input, expectedSize, expectedDigest) ?: return null
        return actual.takeIf { isVerifying || it == verifiedApk }
    }

    /** 镜像返回网页时系统也可能已写入同名文件，每次重试都另选短文件名。 */
    internal fun newDestinationName(): String =
        if (isAppUpdate) "dieshu-${UUID.randomUUID()}.apk" else fileName
}

/** 系统拒绝入队也算本次下载失败。接受过请求后即返回其真实 ID，取消时由服务回收这个 ID。 */
internal suspend fun DownloadTask.enqueueWithFallback(enqueue: (DownloadTask) -> Long): DownloadTask {
    require(!isAppUpdate || hasValidUpdateSource)
    val addresses = listOfNotNull(url, updateFallback)
    for (address in addresses) {
        currentCoroutineContext().ensureActive()
        val request = copy(url = address, downloadUrl = address, destinationName = newDestinationName())
        try {
            val newId = enqueue(request)
            if (newId <= 0L) throw IOException("DownloadManager rejected request")
            return request.copy(id = newId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (address == addresses.last()) throw error
        }
    }
    error("Missing download address")
}

enum class DownloadStatus {
    PENDING, RUNNING, PAUSED, SUCCESSFUL, FAILED
}

/** 只在 IO 线程读取系统游标，关闭游标后再提交状态，避免在遍历期间操作下载队列。 */
internal data class DownloadProgress(
    val id: Long,
    val status: DownloadStatus,
    val total: Long,
    val downloaded: Long,
)

/** null 表示系统查询暂时不可用，空列表表示系统中没有这些任务。 */
internal suspend fun readDownloads(ids: LongArray): List<DownloadProgress>? = withContext(Dispatchers.IO) {
    if (ids.isEmpty()) return@withContext emptyList()
    try {
        val query = DownloadManager.Query().setFilterById(*ids)
        downloadManager.query(query)?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val bytes = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val total = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val status = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            buildList {
                while (cursor.moveToNext()) {
                    val state = when (cursor.getInt(status)) {
                        DownloadManager.STATUS_PAUSED -> DownloadStatus.PAUSED
                        DownloadManager.STATUS_RUNNING -> DownloadStatus.RUNNING
                        DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.SUCCESSFUL
                        DownloadManager.STATUS_FAILED -> DownloadStatus.FAILED
                        else -> DownloadStatus.PENDING
                    }
                    add(DownloadProgress(cursor.getLong(id), state, cursor.getLong(total), cursor.getLong(bytes)))
                }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

/** 是否属于「进行中」：等待、下载中、暂停都算未完成，统一口径避免各处重复罗列状态。 */
val DownloadStatus.isInProgress: Boolean
    get() = this == DownloadStatus.PENDING ||
        this == DownloadStatus.RUNNING ||
        this == DownloadStatus.PAUSED

/**
 * 下载列表的唯一状态源。系统查询及文件校验在锁外完成，回调只更新仍存在的任务。
 * 更新包的系统成功状态需要经 [beginVerification] 和 [finishVerification] 两步提交。
 */
object DownloadState {
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    private val taskMap = mutableMapOf<Long, DownloadTask>()

    @Volatile
    internal var serviceMonitoring = false

    /** 仅在新任务已入队且旧任务仍可替换时交换两行，禁止替换时丢失校验条件。 */
    @Synchronized
    fun addTask(
        id: Long,
        url: String,
        fileName: String,
        notificationId: Int,
        sourceUrl: String = "",
        downloadUrl: String = "",
        isAppUpdate: Boolean = false,
        expectedSize: Long = 0L,
        expectedDigest: String? = null,
        replacingId: Long? = null,
        destinationName: String = fileName,
        replacement: DownloadTask? = null,
    ): Boolean {
        if (id <= 0 || id in taskMap) return false
        if (replacement != null && replacement.id != replacingId) return false
        val task = DownloadTask(
            id = id, url = url, fileName = fileName, notificationId = notificationId,
            startTime = System.currentTimeMillis(), sourceUrl = sourceUrl, downloadUrl = downloadUrl,
            isAppUpdate = isAppUpdate, expectedSize = expectedSize, expectedDigest = expectedDigest,
            destinationName = destinationName,
        )
        if (isAppUpdate && !task.hasValidUpdateSource) return false
        if (downloadUrl.isNotEmpty() && downloadUrl != url) return false
        if (replacingId != null) {
            val old = taskMap[replacingId] ?: return false
            if (isAppUpdate != old.isAppUpdate || old.isVerifying || old.status == DownloadStatus.SUCCESSFUL ||
                url != old.retryUrl || fileName != old.fileName || sourceUrl != old.sourceUrl ||
                expectedSize != old.expectedSize || expectedDigest != old.expectedDigest
            ) return false
            if (isAppUpdate) {
                if (replacement == null) {
                    if (!old.canRetryUpdate) return false
                } else if (old !== replacement || !old.isReplacing || !old.hasValidUpdateSource) {
                    return false
                }
            } else if (replacement != null || !old.canRetry || destinationName != old.destinationName) {
                return false
            }
            taskMap.remove(replacingId)
        }
        publish(task)
        return true
    }

    /** 系统接受替换前原行仍可取消，清除已完成任务不会将等待中的更新误清掉。 */
    @Synchronized
    internal fun beginReplacement(task: DownloadTask): DownloadTask? {
        if (taskMap[task.id] !== task || !task.canRetryUpdate || task.isReplacing) return null
        return task.copy(
            status = DownloadStatus.PENDING, replacingStatus = task.status, speed = 0L,
        ).also(::publish)
    }

    /** 入队失败恢复之前的失败或暂停状态。已取消的任务不能被迟到的回调恢复。 */
    @Synchronized
    internal fun abortReplacement(waiting: DownloadTask): Boolean {
        val previous = waiting.replacingStatus ?: return false
        if (taskMap[waiting.id] !== waiting) return false
        publish(waiting.copy(status = previous, replacingStatus = null))
        return true
    }

    /** 轮询只更新活动中的任务。更新任务的来源和终态不能被迟到的系统事件覆盖。 */
    @Synchronized
    fun updateTask(
        id: Long,
        status: DownloadStatus,
        progress: Int = 0,
        totalSize: Long = 0L,
        downloadedSize: Long = 0L,
        sourceUrl: String? = null,
        downloadUrl: String? = null,
    ) {
        val old = taskMap[id] ?: return
        if (old.isVerifying || old.isReplacing || old.isTerminal ||
            (old.isAppUpdate && status == DownloadStatus.SUCCESSFUL)
        ) return
        val bytes = downloadedSize.coerceAtLeast(0L)
        val speed = when {
            status != DownloadStatus.RUNNING -> 0L
            bytes > old.downloadedSize -> bytes - old.downloadedSize
            else -> old.speed
        }
        publish(old.copy(
            status = status, progress = progress.coerceIn(0, 100), totalSize = totalSize,
            downloadedSize = bytes, speed = speed,
            sourceUrl = if (old.isAppUpdate) old.sourceUrl else sourceUrl ?: old.sourceUrl,
            downloadUrl = if (old.isAppUpdate) old.downloadUrl else downloadUrl ?: old.downloadUrl,
        ))
    }

    /** 广播和轮询可能同时看到系统成功，校验中的快照也是唯一有效的提交凭据。 */
    @Synchronized
    internal fun beginVerification(id: Long, totalSize: Long, downloadedSize: Long): DownloadTask? {
        val old = taskMap[id] ?: return null
        if (old.isTerminal || old.isVerifying || old.isReplacing || !old.hasValidUpdateSource) return null
        return old.copy(
            status = DownloadStatus.RUNNING, isVerifying = true, speed = 0L, progress = 100,
            totalSize = totalSize, downloadedSize = downloadedSize.coerceAtLeast(0L),
        ).also(::publish)
    }

    /** 返回是否由当前快照提交，结果是否通过由终态和指纹共同表示。 */
    @Synchronized
    internal fun finishVerification(check: DownloadTask, fingerprint: ApkFingerprint?): Boolean {
        if (!check.isVerifying || taskMap[check.id] !== check) return false
        val verified = fingerprint?.takeIf {
            it.size > 4L && UpdateMirror.isValidDigest(it.digest) &&
                (check.expectedSize == 0L || check.expectedSize == it.size) &&
                (check.expectedDigest == null || check.expectedDigest.equals(it.digest, ignoreCase = true))
        }
        publish(check.copy(
            isVerifying = false, verifiedApk = verified,
            status = if (verified != null) DownloadStatus.SUCCESSFUL else DownloadStatus.FAILED,
            totalSize = verified?.size ?: check.totalSize,
            downloadedSize = verified?.size ?: check.downloadedSize,
        ))
        return true
    }

    /** 服务被系统终止时保留重试入口，绝不把未完成的校验当成下载成功。 */
    @Synchronized
    internal fun interruptUpdate(id: Long): Boolean {
        val old = taskMap[id] ?: return false
        if (!old.isAppUpdate || old.isTerminal) return false
        publish(old.copy(
            status = DownloadStatus.FAILED, speed = 0L, isVerifying = false,
            verifiedApk = null, replacingStatus = null,
        ))
        return true
    }

    /** 手动打开公共目录中的旧文件前需重新校验，复核失败只撤销同一条成功记录。 */
    @Synchronized
    internal fun rejectChangedUpdate(task: DownloadTask): Boolean {
        if (!task.isAppUpdate || !task.canOpenFile || taskMap[task.id] !== task) return false
        publish(task.copy(status = DownloadStatus.FAILED, speed = 0L, verifiedApk = null))
        return true
    }

    @Synchronized
    fun removeTask(id: Long) {
        if (taskMap.remove(id) != null) updateFlow()
    }

    @Synchronized
    fun getTask(id: Long): DownloadTask? = taskMap[id]

    /** 通知与菜单只认最终成功记录。异步复核完成后再按引用比对，防止打开已移除或替换的任务。 */
    internal fun getCompletedTask(id: Long): DownloadTask? = getTask(id)?.takeIf {
        it.status == DownloadStatus.SUCCESSFUL && it.canOpenFile
    }

    @Synchronized
    fun getAllTasks(): List<DownloadTask> = taskMap.values.toList()

    @Synchronized
    fun hasTask(url: String): Boolean = taskMap.values.any { it.url == url }

    private fun publish(task: DownloadTask) {
        taskMap[task.id] = task
        updateFlow()
    }

    private fun updateFlow() {
        _tasks.value = taskMap.values.sortedByDescending { it.startTime }
    }

    /** 服务运行时页面只取快照。服务已退出时仅为普通文件补查系统状态。 */
    suspend fun queryAllTaskStatus(): List<DownloadTask> {
        val snapshot = getAllTasks()
        if (serviceMonitoring) return snapshot
        val ids = snapshot.filterNot { it.isAppUpdate || it.isTerminal }.map { it.id }.toLongArray()
        if (ids.isEmpty()) return snapshot
        val rows = readDownloads(ids) ?: return getAllTasks()
        if (!serviceMonitoring) {
            for (row in rows) {
                updateTask(row.id, row.status, downloadPercent(row.downloaded, row.total), row.total, row.downloaded)
            }
        }
        return getAllTasks()
    }
}
