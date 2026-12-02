package io.legado.app.help.debug

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import io.legado.app.constant.AppLog
import splitties.init.appCtx
import java.io.File

/**
 * LeakCanary 产物落盘辅助（debug 构建专用）。
 *
 * ## 两类产物的真实位置（已核对 LeakCanary 2.14 源码）
 *
 * 1. **hprof 堆快照** —— `LeakDirectoryProvider.newHeapDumpFile()`：
 *    优先 `externalStorageDirectory()` =
 *    `getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)/leakcanary-<包名>`，
 *    写不进去才回退 `context.cacheDir/leakcanary`。
 *    所以外部目录名是 LeakCanary 自己拼的（`"leakcanary-" + packageName`），
 *    `Config` 里没有目录项可以改它。
 *
 * 2. **leaks.db 分析结果** —— `LeaksDbHelper : SQLiteOpenHelper(context, "leaks.db", null, 25)`。
 *    只给了文件名没给目录，`SQLiteOpenHelper` 走 `context.getDatabasePath()`，
 *    即应用私有的 `/data/data/<包名>/databases/leaks.db`。
 *    **这份数据永远不在 Download 里**，外部工具和系统文件选择器都够不到。
 *
 * ## 因此这里的职责
 *
 * - `externalDir()`：拿到（或创建）上面那个外部 hprof 目录，用于导出。
 * - `exportLeaksDb()`：把私有目录里的 `leaks.db`（连同 `-wal`/`-shm`）复制到外部目录。
 *   这是把分析结果带出应用沙盒的唯一现实通道 —— 需要 `MANAGE_EXTERNAL_STORAGE`。
 *
 * ## 权限说明
 *
 * Android 11+ 写公共 Download 必须「所有文件访问」，只能在系统设置里手动开，
 * 运行时对话框拿不到；`requestLegacyExternalStorage` 已被系统忽略。
 * 这里不静默申请：debug 包装在主力机上，启动即弹窗会被当成流氓行为。
 * 正确时机是用户主动点「导出泄漏数据」时再提示去开权限。
 */
object LeakCanaryStorage {

    /**
     * hprof 外部目录名。
     *
     * 必须与 LeakCanary 的 `"leakcanary-" + context.packageName` 完全一致，
     * 否则导出的文件会散落到两个目录里。包名从 `appCtx.packageName` 取，
     * 不写死，免得改 applicationId 后这里悄悄失配。
     */
    private val DIR_NAME: String = "leakcanary-" + appCtx.packageName

    /** Android 11+ 才算「真正能写公共目录」。 */
    private fun hasWriteAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                appCtx,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * 取可用的外部泄漏目录。
     *
     * @return 目标目录；没有写权限或创建失败时返回 null（调用方应继续用内部目录，不要抛错）
     */
    fun externalDir(): File? {
        if (!hasWriteAccess()) return null
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(base, DIR_NAME)
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return null
            // 真正验证可写：`mkdirs` 在分区存储下可能「成功」但写入仍被拒
            val probe = File(dir, ".write_probe")
            probe.writeText("ok")
            probe.delete()
            dir
        }.onFailure {
            AppLog.put("LeakCanary 外部目录不可用", it)
        }.getOrNull()
    }

    /** 当前是否具备写公共下载目录的权限（供设置页据此显示引导文案）。 */
    fun canWriteExternal(): Boolean = hasWriteAccess()

    /** LeakCanary 自己的内部回退目录（外部不可写时 hprof 会落这里）。 */
    private fun internalHprofDir(): File = File(appCtx.cacheDir, "leakcanary")

    /** 应用私有的 leaks.db 所在目录。 */
    private fun internalDbFile(): File = appCtx.getDatabasePath("leaks.db")

    /**
     * 把内部目录里已有的 hprof 复制到外部目录。
     *
     * 修正点：LeakCanary 的回退目录是 `cacheDir/leakcanary`，不是 `filesDir/leakcanary`。
     * 之前写成 `filesDir` 会永远复制不到东西。
     *
     * @return 成功复制的文件名列表；无权限时返回空表
     */
    fun exportInternalDumps(): List<String> {
        val target = externalDir() ?: return emptyList()
        val internal = internalHprofDir()
        if (!internal.isDirectory) return emptyList()
        return copyFiles(internal, target) { it.name.endsWith(".hprof") }
    }

    /**
     * 把私有目录里的 `leaks.db` 复制到外部泄漏目录。
     *
     * 为什么需要它：`leaks.db` 是 SQLite 打开的，直接复制主文件可能丢数据，
     * 所以连 `-wal`、`-shm` 一起带走。调用方应尽量在应用空闲时触发。
     *
     * @return 实际复制出的文件名列表；无权限或库不存在时返回空表
     */
    fun exportLeaksDb(): List<String> {
        val target = externalDir() ?: return emptyList()
        val db = internalDbFile()
        if (!db.isFile) return emptyList()
        val dbDir = db.parentFile ?: return emptyList()
        val baseName = db.name
        return copyFiles(dbDir, target) { f ->
            f.name == baseName ||
                f.name == "$baseName-wal" ||
                f.name == "$baseName-shm"
        }
    }

    /**
     * 一次性导出全部可带出的产物：hprof + leaks.db。
     *
     * @return 实际复制出的文件名列表（可能为空）
     */
    fun exportAll(): List<String> {
        return exportInternalDumps() + exportLeaksDb()
    }

    private inline fun copyFiles(
        from: File,
        to: File,
        predicate: (File) -> Boolean,
    ): List<String> {
        val copied = mutableListOf<String>()
        from.listFiles()?.forEach { src ->
            if (!src.isFile || !predicate(src)) return@forEach
            runCatching {
                src.copyTo(File(to, src.name), overwrite = true)
                copied.add(src.name)
            }.onFailure {
                AppLog.put("导出泄漏文件失败：${src.name}", it)
            }
        }
        return copied
    }
}
