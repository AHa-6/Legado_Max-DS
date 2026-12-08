package io.legado.app.help.storage

import io.legado.app.utils.FileUtils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.UUID

/**
 * 选择性恢复在用户确认前释放共用工作区锁，因此必须持有独立副本。
 * 每次选择使用独立缓存目录，后台备份不会覆盖正在预览/恢复的包；仅清理本类创建的目录。
 */
internal object RestoreStaging {
    private val root: File get() = File(appCtx.cacheDir, "restore_selections")

    suspend fun copyForSelection(sourcePath: String): String = withContext(IO) {
        val source = File(sourcePath)
        require(source.isDirectory)
        val destination = File(root, UUID.randomUUID().toString())
        check(destination.mkdirs())
        try {
            val copyContext = currentCoroutineContext()
            source.walkTopDown().onFail { _, error -> throw error }.forEach { file ->
                copyContext.ensureActive()
                val target = File(destination, file.relativeTo(source).path)
                if (file.isDirectory) {
                    check(target.isDirectory || target.mkdirs())
                } else {
                    file.inputStream().use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                copyContext.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
            destination.absolutePath
        } catch (error: Throwable) {
            FileUtils.delete(destination)
            throw error
        }
    }

    suspend fun release(path: String) = withContext(IO) {
        val directory = File(path).canonicalFile
        if (directory.parentFile == root.canonicalFile) {
            FileUtils.delete(directory)
        }
    }
}