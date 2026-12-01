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
 * LeakCanary 堆转储目录辅助（debug 构建专用）。
 *
 * ## 问题
 *
 * LeakCanary 2.14 的 `LeakDirectoryProvider` 会优先尝试
 * `getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)/leakcanary`，
 * 拿不到写权限才退回 `filesDir/leakcanary`。
 *
 * 蝶书清单里第 15 项要求泄漏库落在
 * `/sdcard/Download/leakcanary-io.legado.app.dieshu.debug/leaks.db`。
 * 实测那边目录存在但为空 —— 原因是「目录存在」与「能写」是两件事：
 * `mkdirs()` 成功不代表写入成功，而 Android 11+ 上
 * `requestLegacyExternalStorage` 已被完全忽略（清单里那行是历史遗留，实际无效），
 * `WRITE_EXTERNAL_STORAGE` 也只在 API 28 及以下才有实际作用。
 *
 * ## 做法
 *
 * Android 11+ 写公共 Download 目录必须 `MANAGE_EXTERNAL_STORAGE`（所有文件访问）。
 * 该权限需用户在系统设置里手动授予，无法用运行时对话框拿到。
 * 因此这里只做两件事：
 * 1. 判断当前是否具备写权限（分版本判定，不用一个 `checkSelfPermission` 糊过去）；
 * 2. 具备时确保目标目录存在并返回它；不具备时返回 null，由调用方决定是否提示用户。
 *
 * **不静默申请权限**：debug 包也装在用户主力机上，启动即弹「所有文件访问」
 * 会被当成流氓行为。正确时机是用户在设置里主动点「导出泄漏库」时再引导。
 */
object LeakCanaryStorage {

    /** 目标子目录名。与 LeakCanary 自身使用的名字区分开，避免两套数据混在一起。 */
    private const val DIR_NAME = "leakcanary-io.legado.app.dieshu.debug"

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

    /**
     * 把内部目录里已有的泄漏库复制到外部目录。
     *
     * 提供这个方法的原因：LeakCanary 自己决定写哪里，而我们无法在它初始化前
     * 改掉那个决策（`Config` 没有目录项）。因此采用「它写内部、我们搬出去」的折中：
     * 用户想看泄漏数据时点一下，就把内部的那份同步到 Download。
     *
     * @return 成功复制的文件名列表；无权限时返回空表
     */
    fun exportInternalDumps(): List<String> {
        val target = externalDir() ?: return emptyList()
        val internal = File(appCtx.filesDir, "leakcanary")
        if (!internal.isDirectory) return emptyList()
        val copied = mutableListOf<String>()
        internal.listFiles()?.forEach { src ->
            if (!src.isFile) return@forEach
            runCatching {
                val dst = File(target, src.name)
                src.copyTo(dst, overwrite = true)
                copied.add(src.name)
            }.onFailure {
                AppLog.put("导出泄漏文件失败：${src.name}", it)
            }
        }
        return copied
    }
}