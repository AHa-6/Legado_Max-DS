package io.legado.app.service

import io.legado.app.help.update.ApkFingerprint
import io.legado.app.help.update.UpdateMirror
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.security.MessageDigest

class UpdateDownloadTest {
    private val name = "dieshu-20261209-0456-e789473.apk"
    private val source = "https://github.com/AHa-6/Legado_Max-DS/releases/download/build-e789473/$name"
    private val proxy = "https://mirror.example/github/$source"
    private val sample = ApkFingerprint(400L, "sha256:" + "c".repeat(64))
    private val task = DownloadTask(
        id = 12L, url = proxy, fileName = name, notificationId = 10000, startTime = 0L,
        sourceUrl = source, downloadUrl = proxy, isAppUpdate = true,
    )

    @Test
    fun `只有标记为应用更新的镜像任务能回退且直连不会循环`() {
        assertEquals(source, task.updateFallback)
        assertEquals(source, task.retryUrl)
        val direct = task.copy(url = source, downloadUrl = source)
        assertNull(direct.updateFallback)
        assertEquals(source, direct.retryUrl)
        val web = task.copy(isAppUpdate = false)
        assertNull(web.updateFallback)
        assertEquals(proxy, web.retryUrl)
        assertEquals(proxy, web.copy(sourceUrl = "https://example.org/article").retryUrl)
    }

    @Test
    fun `伪造来源和无关下载地址不能触发回退`() {
        assertNull(task.copy(sourceUrl = "").updateFallback)
        assertNull(task.copy(sourceUrl = source.replace("Legado_Max-DS", "Another")).updateFallback)
        assertNull(task.copy(fileName = "another.apk").updateFallback)
        assertNull(task.copy(url = "https://mirror.example/$name").updateFallback)
        assertNull(task.copy(url = "http://mirror.example/$source").updateFallback)
        assertNull(task.copy(url = "https://mirror.example/?url=$source").updateFallback)
    }

    @Test
    fun `应用更新只允许成功后打开且仅暂停或失败允许手动重试`() = runTest {
        for (status in DownloadStatus.entries) {
            val current = task.copy(status = status, verifiedApk = sample)
            assertEquals(status == DownloadStatus.SUCCESSFUL, current.canOpenFile)
            assertFalse(current.copy(verifiedApk = null).canOpenFile)
            assertEquals(status == DownloadStatus.PAUSED || status == DownloadStatus.FAILED, current.canRetryUpdate)
            assertFalse(current.copy(isAppUpdate = false).canRetryUpdate)
        }
        assertTrue(task.copy(isAppUpdate = false).canOpenFile)
    }

    @Test
    fun `更新任务替换后旧任务回调失效且直连保留长度与摘要`() = runTest {
        val digest = "sha256:" + "b".repeat(64)
        val first = 20001L
        val second = 20002L
        try {
            DownloadState.addTask(first, proxy, name, 10001, source, proxy, true, 8192L, digest)
            DownloadState.updateTask(first, DownloadStatus.RUNNING, 100, 8192, 8192)
            val verifying = checkNotNull(DownloadState.getTask(first))
            assertFalse(verifying.canOpenFile)
            assertFalse(verifying.canRetryUpdate)
            assertEquals(DownloadStatus.RUNNING, DownloadState.queryAllTaskStatus().single { it.id == first }.status)
            assertFalse(DownloadState.addTask(
                second, source, name, verifying.notificationId, source, source,
                true, verifying.expectedSize, verifying.expectedDigest, replacingId = first,
            ))
            assertNull(DownloadState.beginReplacement(verifying))
            DownloadState.updateTask(first, DownloadStatus.FAILED)
            assertTrue(DownloadState.addTask(
                second, verifying.retryUrl, name, verifying.notificationId, source, verifying.retryUrl,
                true, verifying.expectedSize, verifying.expectedDigest, replacingId = first,
            ))
            DownloadState.updateTask(first, DownloadStatus.SUCCESSFUL)
            assertNull(DownloadState.getTask(first))
            val replacement = checkNotNull(DownloadState.getTask(second))
            assertNull(replacement.updateFallback)
            assertEquals(source, replacement.url)
            assertEquals(8192L, replacement.expectedSize)
            assertEquals(digest, replacement.expectedDigest)
            assertEquals(DownloadStatus.PENDING, replacement.status)
            DownloadState.removeTask(second)
            DownloadState.updateTask(second, DownloadStatus.SUCCESSFUL)
            assertNull(DownloadState.getTask(second))
        } finally {
            DownloadState.removeTask(first)
            DownloadState.removeTask(second)
        }
    }

    @Test
    fun `下载进度计算兼容大于二十兆的安装包和未知长度`() = runTest {
        assertEquals(75, downloadPercent(60 * 1024 * 1024, 80 * 1024 * 1024))
        assertEquals(100, downloadPercent(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(100, downloadPercent(501, 500))
        assertEquals(0, downloadPercent(99, -1))
        assertEquals(0, downloadPercent(-1, 99))
        assertEquals(75, downloadPercent(3_000_000_000L, 4_000_000_000L))
        assertEquals(100, downloadPercent(Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test
    fun `只有可信原始链接或对应的镜像可以创建更新下载`() {
        assertTrue(task.hasValidUpdateSource)
        assertTrue(task.copy(url = source).hasValidUpdateSource)
        assertFalse(task.copy(url = "https://example.org/other.apk").hasValidUpdateSource)
        assertFalse(task.copy(sourceUrl = "").hasValidUpdateSource)
        assertFalse(task.copy(expectedSize = -1L).hasValidUpdateSource)
        assertFalse(task.copy(expectedDigest = "sha256:bad").hasValidUpdateSource)
        assertFalse(task.copy(isAppUpdate = false).hasValidUpdateSource)
    }

    @Test
    fun `系统成功不能跳过校验且校验回调只能提交一次`() = runTest {
        val id = 20003L
        try {
            DownloadState.addTask(id, proxy, name, 10002, source, proxy, isAppUpdate = true)
            DownloadState.updateTask(id, DownloadStatus.SUCCESSFUL, 100)
            assertFalse(checkNotNull(DownloadState.getTask(id)).canOpenFile)
            val check = checkNotNull(DownloadState.beginVerification(id, 400L, 400L))
            assertTrue(check.isVerifying)
            assertFalse(check.canOpenFile)
            assertNull(DownloadState.beginVerification(id, 400L, 400L))
            DownloadState.updateTask(id, DownloadStatus.PAUSED)
            assertTrue(DownloadState.getTask(id) === check)
            assertTrue(DownloadState.finishVerification(check, sample))
            assertFalse(DownloadState.finishVerification(check, null))
            val done = checkNotNull(DownloadState.getTask(id))
            assertTrue(done.canOpenFile)
            assertFalse(done.isVerifying)
            assertNull(DownloadState.beginVerification(id, 400L, 400L))
        } finally {
            DownloadState.removeTask(id)
        }
    }

    @Test
    fun `直连校验失败后保留重试入口且系统成功不能翻转失败`() = runTest {
        val id = 20004L
        try {
            DownloadState.addTask(id, source, name, 10003, source, source, isAppUpdate = true)
            val check = checkNotNull(DownloadState.beginVerification(id, -1L, 400L))
            assertNull(check.updateFallback)
            assertTrue(DownloadState.finishVerification(check, null))
            DownloadState.updateTask(id, DownloadStatus.SUCCESSFUL)
            val failed = checkNotNull(DownloadState.getTask(id))
            assertEquals(DownloadStatus.FAILED, failed.status)
            assertTrue(failed.canRetryUpdate)
            assertFalse(failed.canOpenFile)
            assertFalse(failed.isVerifying)
            assertNull(DownloadState.beginVerification(id, -1L, 400L))
        } finally {
            DownloadState.removeTask(id)
        }
    }

    @Test
    fun `取消后校验和迟到的入队结果均不能恢复已移除任务`() = runTest {
        val id = 20005L
        try {
            DownloadState.addTask(id, proxy, name, 10004, source, proxy, isAppUpdate = true)
            val check = checkNotNull(DownloadState.beginVerification(id, 400L, 400L))
            DownloadState.removeTask(id)
            assertFalse(DownloadState.finishVerification(check, sample))
            assertFalse(DownloadState.addTask(
                id + 1, source, name, 10004, source, source, isAppUpdate = true, replacingId = id,
            ))
            assertNull(DownloadState.getTask(id))
            assertNull(DownloadState.getTask(id + 1))
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `拒绝无效入队和篡改校验信息的替换并保留原任务`() = runTest {
        val first = 20007L
        val next = first + 1
        val digest = "sha256:" + "a".repeat(64)
        try {
            assertFalse(DownloadState.addTask(first, proxy, name, 10005, "", proxy, true))
            assertTrue(DownloadState.addTask(first, proxy, name, 10005, source, proxy, true, 99L, digest))
            DownloadState.updateTask(first, DownloadStatus.PAUSED)
            val paused = checkNotNull(DownloadState.getTask(first))
            assertTrue(paused.canRetryUpdate)
            assertFalse(DownloadState.addTask(next, source, name, 10005, source, source, true, 99L, null, first))
            assertFalse(DownloadState.addTask(next, source, name, 10005, source, source, true, 1L, digest, first))
            assertFalse(DownloadState.addTask(next, proxy, name, 10005, source, proxy, true, 99L, digest, first))
            assertTrue(DownloadState.getTask(first) === paused)
            assertNull(DownloadState.getTask(next))
            assertTrue(DownloadState.addTask(
                next, source, name, 10005, source, source, true, 99L, digest, first,
                destinationName = "dieshu-distinct.apk",
            ))
            val direct = checkNotNull(DownloadState.getTask(next))
            assertEquals(name, direct.fileName)
            assertEquals("dieshu-distinct.apk", direct.destinationName)
        } finally {
            DownloadState.removeTask(first)
            DownloadState.removeTask(next)
        }
    }

    @Test
    fun `校验期间和成功后禁止迟到替换且服务中断可以重试`() = runTest {
        val id = 20009L
        try {
            assertTrue(DownloadState.addTask(id, proxy, name, 10006, source, proxy, true))
            val check = checkNotNull(DownloadState.beginVerification(id, 400L, 400L))
            assertFalse(DownloadState.addTask(id + 1, source, name, 10006, source, source, true, replacingId = id))
            assertFalse(DownloadState.finishVerification(check.copy(), sample))
            assertTrue(DownloadState.interruptUpdate(id))
            assertFalse(DownloadState.finishVerification(check, sample))
            assertTrue(checkNotNull(DownloadState.getTask(id)).canRetryUpdate)
            assertTrue(DownloadState.addTask(id + 1, source, name, 10006, source, source, true, replacingId = id))
            val direct = checkNotNull(DownloadState.beginVerification(id + 1, 400L, 400L))
            assertTrue(DownloadState.finishVerification(direct, sample))
            assertFalse(DownloadState.interruptUpdate(id + 1))
            assertFalse(DownloadState.addTask(id, source, name, 10006, source, source, true, replacingId = id + 1))
            assertTrue(checkNotNull(DownloadState.getTask(id + 1)).canOpenFile)
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `每次更新落盘名称不同而普通下载使用原文件名`() {
        val destination = task.newDestinationName()
        assertTrue(destination.endsWith(".apk"))
        assertFalse(destination == name)
        assertFalse(destination == task.newDestinationName())
        assertEquals(name, task.copy(isAppUpdate = false).newDestinationName())
    }

    @Test
    fun `双击重试不能复用已经替换的任务且不能把普通网页误识别为更新`() {
        val id = 20011L
        try {
            assertTrue(DownloadState.addTask(id, proxy, name, 10007, source, proxy))
            val web = checkNotNull(DownloadState.getTask(id))
            assertNull(web.updateFallback)
            assertNull(DownloadState.beginVerification(id, 50, 50))
            assertFalse(DownloadState.addTask(id + 1, source, name, 10007, source, source, true, replacingId = id))
            DownloadState.updateTask(id, DownloadStatus.SUCCESSFUL, 100)
            assertTrue(checkNotNull(DownloadState.getTask(id)).canOpenFile)
            assertTrue(DownloadState.addTask(id + 1, proxy, name, 10008, source, proxy, true))
            DownloadState.updateTask(id + 1, DownloadStatus.FAILED)
            assertTrue(DownloadState.addTask(id + 2, source, name, 10008, source, source, true, replacingId = id + 1))
            assertFalse(DownloadState.addTask(id + 3, source, name, 10008, source, source, true, replacingId = id + 1))
            assertNull(DownloadState.getTask(id + 3))
        } finally {
            for (key in id..(id + 3)) DownloadState.removeTask(key)
        }
    }

    @Test
    fun `通知与菜单只允许打开仍在列表中的成功快照`() {
        val id = 20023L
        try {
            assertNull(DownloadState.getCompletedTask(id))
            assertTrue(DownloadState.addTask(id, source, name, 10013, source, source, true))
            assertNull(DownloadState.getCompletedTask(id))
            val check = checkNotNull(DownloadState.beginVerification(id, 99L, 99L))
            assertNull(DownloadState.getCompletedTask(id))
            assertTrue(DownloadState.finishVerification(check, sample.copy(size = 99L)))
            val opened = checkNotNull(DownloadState.getCompletedTask(id))
            assertTrue(DownloadState.getCompletedTask(id) === opened)
            assertTrue(DownloadState.rejectChangedUpdate(opened))
            assertNull(DownloadState.getCompletedTask(id))
            DownloadState.removeTask(id)
            assertTrue(DownloadState.addTask(id, proxy, "book.epub", 10014))
            DownloadState.updateTask(id, DownloadStatus.PAUSED)
            assertNull(DownloadState.getCompletedTask(id))
            DownloadState.updateTask(id, DownloadStatus.SUCCESSFUL)
            assertTrue(checkNotNull(DownloadState.getCompletedTask(id)) !== opened)
            DownloadState.removeTask(id)
            assertNull(DownloadState.getCompletedTask(id))
        } finally {
            DownloadState.removeTask(id)
        }
    }

    @Test
    fun `下载完成后文件变化应撤销打开权限且旧的复核结果不能影响重试`() {
        val id = 20015L
        try {
            assertTrue(DownloadState.addTask(id, source, name, 10009, source, source, true))
            assertFalse(DownloadState.rejectChangedUpdate(checkNotNull(DownloadState.getTask(id))))
            val check = checkNotNull(DownloadState.beginVerification(id, 99L, 99L))
            assertTrue(DownloadState.finishVerification(check, sample.copy(size = 99L)))
            val completed = checkNotNull(DownloadState.getTask(id))
            assertFalse(DownloadState.rejectChangedUpdate(completed.copy()))
            assertTrue(DownloadState.rejectChangedUpdate(completed))
            val failed = checkNotNull(DownloadState.getTask(id))
            assertFalse(failed.canOpenFile)
            assertTrue(failed.canRetryUpdate)
            assertTrue(DownloadState.addTask(id + 1, source, name, 10009, source, source, true, replacingId = id))
            assertFalse(DownloadState.rejectChangedUpdate(completed))
            assertEquals(DownloadStatus.PENDING, DownloadState.getTask(id + 1)?.status)
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `普通暂停任务只允许同源重试并保留文件名`() {
        val id = 20017L
        try {
            assertTrue(DownloadState.addTask(id, proxy, "book.epub", 10010, source, proxy))
            DownloadState.updateTask(id, DownloadStatus.PAUSED)
            assertFalse(DownloadState.addTask(id + 1, source, "book.epub", 10010, source, source, replacingId = id))
            assertTrue(DownloadState.addTask(id + 1, proxy, "book.epub", 10010, source, proxy, replacingId = id))
            assertNull(DownloadState.getTask(id))
            val web = checkNotNull(DownloadState.getTask(id + 1))
            assertFalse(web.isAppUpdate)
            assertEquals("book.epub", web.destinationName)
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `重试只能使用自己的任务类型且不能替换正在下载的普通任务`() {
        val id = 20019L
        try {
            assertTrue(DownloadState.addTask(id, proxy, name, 10011, source, proxy))
            DownloadState.updateTask(id, DownloadStatus.RUNNING)
            assertFalse(checkNotNull(DownloadState.getTask(id)).canRetry)
            assertFalse(DownloadState.addTask(id + 1, proxy, name, 10011, source, proxy, replacingId = id))
            DownloadState.updateTask(id, DownloadStatus.FAILED)
            val web = checkNotNull(DownloadState.getTask(id))
            assertTrue(web.canRetry)
            assertFalse(web.canRetryUpdate)
            assertFalse(DownloadState.addTask(id + 1, proxy, name, 10011, "", proxy, replacingId = id))
            assertFalse(DownloadState.addTask(id + 1, proxy, name, 10011, source, source, replacingId = id))
            assertFalse(DownloadState.addTask(
                id + 1, proxy, name, 10011, source, proxy, replacingId = id, destinationName = "another.apk",
            ))
            assertTrue(DownloadState.getTask(id) === web)
            assertTrue(DownloadState.addTask(id + 1, proxy, name, 10011, source, proxy, replacingId = id))
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `同一更新的镜像与直连共享去重标识且隔离普通下载`() {
        val direct = task.copy(url = source, downloadUrl = source)
        assertEquals(task.requestKey, direct.requestKey)
        assertFalse(task.requestKey == direct.copy(isAppUpdate = false).requestKey)
        assertFalse(task.requestKey == task.copy(isAppUpdate = false).requestKey)
        assertFalse(task.copy(status = DownloadStatus.FAILED, expectedSize = -1L).canRetry)
        assertTrue(task.copy(status = DownloadStatus.PAUSED).canRetry)
        assertFalse(task.copy(status = DownloadStatus.SUCCESSFUL).canRetry)
    }

    @Test
    fun `镜像校验失败后只从直连重试一次且禁止降级为普通下载`() {
        val id = 20021L
        try {
            assertTrue(DownloadState.addTask(id, proxy, name, 10012, source, proxy, isAppUpdate = true))
            val check = checkNotNull(DownloadState.beginVerification(id, 12L, 12L))
            assertTrue(DownloadState.finishVerification(check, null))
            val failed = checkNotNull(DownloadState.getTask(id))
            assertTrue(failed.canRetry)
            assertEquals(source, failed.updateFallback)
            assertFalse(DownloadState.addTask(id + 1, source, name, 10012, source, source, replacingId = id))
            assertTrue(DownloadState.addTask(id + 1, source, name, 10012, source, source, true, replacingId = id))
            DownloadState.updateTask(id + 1, DownloadStatus.FAILED)
            val direct = checkNotNull(DownloadState.getTask(id + 1))
            assertNull(direct.updateFallback)
            assertTrue(direct.canRetryUpdate)
            assertFalse(DownloadState.finishVerification(check, sample.copy(size = 12L)))
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `入队抛错或系统拒绝时只对镜像更新再入队一次`() = runTest {
        for (throwing in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val withMeta = task.copy(expectedSize = 123L, expectedDigest = "sha256:" + "c".repeat(64))
            val accepted = withMeta.enqueueWithFallback { attempt ->
                calls += attempt.url
                if (attempt.url == source) 42L else if (throwing) throw java.io.IOException() else -1L
            }
            assertEquals(listOf(proxy, source), calls)
            assertEquals(source, accepted.url)
            assertEquals(source, accepted.downloadUrl)
            assertEquals(42L, accepted.id)
            assertEquals(withMeta.expectedSize, accepted.expectedSize)
            assertEquals(withMeta.expectedDigest, accepted.expectedDigest)
            assertFalse(accepted.destinationName == name)
            assertNull(accepted.updateFallback)
        }
        for (input in listOf(task.copy(isAppUpdate = false), task.copy(url = source))) {
            var count = 0
            try {
                input.enqueueWithFallback { count++; -1L }
                error("Expected enqueue error")
            } catch (_: java.io.IOException) {
                assertEquals(1, count)
            }
        }
    }

    @Test
    fun `取消入队和来源无效时不能发起回退`() = runTest {
        var count = 0
        val cancelled = CancellationException("cancel")
        try {
            task.enqueueWithFallback { count++; throw cancelled }
            error("Expected cancellation")
        } catch (e: CancellationException) {
            assertTrue(e === cancelled)
        }
        assertEquals(1, count)
        try {
            task.copy(expectedSize = -1L).enqueueWithFallback { count++; 99L }
            error("Expected invalid metadata")
        } catch (_: IllegalArgumentException) {
            assertEquals(1, count)
        }
    }

    @Test
    fun `等待镜像回退时可以取消且迟到的直连不能接管同号新任务`() {
        val id = 20024L
        try {
            assertTrue(DownloadState.addTask(id, proxy, name, 10015, source, proxy, true))
            DownloadState.updateTask(id, DownloadStatus.FAILED)
            val failed = checkNotNull(DownloadState.getTask(id))
            val pending = checkNotNull(DownloadState.beginReplacement(failed))
            assertEquals(DownloadStatus.PENDING, pending.status)
            assertFalse(pending.isTerminal)
            assertTrue(pending.isReplacing)
            assertFalse(pending.canRetry)
            assertNull(DownloadState.beginReplacement(failed))
            assertNull(DownloadState.beginVerification(id, 42L, 42L))
            DownloadState.updateTask(id, DownloadStatus.FAILED)
            assertTrue(DownloadState.getTask(id) === pending)
            DownloadState.removeTask(id)
            assertTrue(DownloadState.addTask(id, proxy, name, 10015, source, proxy, true))
            DownloadState.updateTask(id, DownloadStatus.FAILED)
            assertFalse(DownloadState.addTask(
                id + 1, source, name, 10015, source, source, true, replacingId = id, replacement = pending,
            ))
            assertFalse(DownloadState.abortReplacement(pending))
            assertNull(DownloadState.getTask(id + 1))
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `状态提交核对实际指纹与发布信息且拒绝空摘要和异常长度`() {
        val id = 20029L
        for (actual in listOf(
            sample.copy(size = 401L), sample.copy(digest = "sha256:" + "d".repeat(64)),
            sample.copy(digest = ""), sample.copy(size = 4L), sample,
        )) {
            try {
                assertTrue(DownloadState.addTask(
                    id, source, name, 10018, source, source, true,
                    if (actual.size == 4L) 0L else sample.size,
                    if (actual.digest.isEmpty()) null else sample.digest.uppercase(),
                ))
                val checking = checkNotNull(DownloadState.beginVerification(id, -1L, 0L))
                assertTrue(DownloadState.finishVerification(checking, actual))
                val result = checkNotNull(DownloadState.getTask(id))
                if (actual == sample) {
                    assertEquals(sample, result.verifiedApk)
                    assertEquals(sample.size, result.totalSize)
                    assertEquals(sample.size, result.downloadedSize)
                    assertTrue(result.canOpenFile)
                } else {
                    assertNull(result.verifiedApk)
                    assertTrue(result.canRetryUpdate)
                    assertNull(DownloadState.getCompletedTask(id))
                }
            } finally {
                DownloadState.removeTask(id)
            }
        }
    }

    @Test
    fun `复核失败后取消重试或服务中断均保留已交付文件且不恢复过时等待状态`() {
        val id = 20030L
        try {
            assertTrue(DownloadState.addTask(id, source, name, 10019, source, source, true))
            val check = checkNotNull(DownloadState.beginVerification(id, 400L, 400L))
            assertTrue(DownloadState.finishVerification(check, sample))
            val done = checkNotNull(DownloadState.getCompletedTask(id))
            assertTrue(done.removeOnCancel)
            assertTrue(DownloadState.rejectChangedUpdate(done))
            val failed = checkNotNull(DownloadState.getTask(id))
            assertFalse(failed.removeOnCancel)
            assertNull(failed.verifiedApk)
            val waiting = checkNotNull(DownloadState.beginReplacement(failed))
            assertFalse(waiting.removeOnCancel)
            assertTrue(DownloadState.interruptUpdate(id))
            val interrupted = checkNotNull(DownloadState.getTask(id))
            assertFalse(interrupted.isReplacing)
            assertFalse(interrupted.isVerifying)
            assertTrue(interrupted.canRetryUpdate)
            assertFalse(DownloadState.abortReplacement(waiting))
            assertNull(DownloadState.beginVerification(id, 400L, 400L))
            assertFalse(DownloadState.finishVerification(check, sample))
        } finally {
            DownloadState.removeTask(id)
        }
    }

    @Test
    fun `回退入队失败恢复原状态且只有当前等待快照能提交替换`() {
        val id = 20026L
        try {
            assertTrue(DownloadState.addTask(id, proxy, name, 10016, source, proxy, true))
            DownloadState.updateTask(id, DownloadStatus.PAUSED)
            val waiting = checkNotNull(DownloadState.beginReplacement(checkNotNull(DownloadState.getTask(id))))
            assertTrue(waiting.removeOnCancel)
            assertTrue(DownloadState.abortReplacement(waiting))
            assertEquals(DownloadStatus.PAUSED, DownloadState.getTask(id)?.status)
            DownloadState.updateTask(id, DownloadStatus.FAILED)
            val firstFailure = checkNotNull(DownloadState.beginReplacement(checkNotNull(DownloadState.getTask(id))))
            assertFalse(firstFailure.removeOnCancel)
            assertTrue(DownloadState.abortReplacement(firstFailure))
            assertEquals(DownloadStatus.FAILED, DownloadState.getTask(id)?.status)
            val next = checkNotNull(DownloadState.beginReplacement(checkNotNull(DownloadState.getTask(id))))
            assertFalse(DownloadState.abortReplacement(firstFailure))
            assertFalse(DownloadState.addTask(id + 1, source, name, 10016, source, source, true, replacingId = id))
            assertTrue(DownloadState.addTask(
                id + 1, source, name, 10016, source, source, true, replacingId = id, replacement = next,
            ))
            assertNull(DownloadState.getTask(id))
            val direct = checkNotNull(DownloadState.getTask(id + 1))
            assertNull(direct.updateFallback)
            assertFalse(direct.isReplacing)
            assertFalse(DownloadState.abortReplacement(next))
        } finally {
            DownloadState.removeTask(id)
            DownloadState.removeTask(id + 1)
        }
    }

    @Test
    fun `划走最近任务时仅活动更新需要继续监控`() {
        for (status in DownloadStatus.entries) {
            val current = task.copy(status = status)
            assertEquals(!current.isTerminal, current.keepsServiceAlive)
            assertFalse(current.copy(isAppUpdate = false).keepsServiceAlive)
        }
        assertTrue(task.copy(status = DownloadStatus.RUNNING, isVerifying = true).keepsServiceAlive)
    }

    @Test
    fun `只有本次更新首次校验失败的独立文件允许按系统任务回收`() {
        val checking = task.copy(
            status = DownloadStatus.RUNNING, isVerifying = true, destinationName = task.newDestinationName(),
        )
        assertTrue(checking.canDiscardUnverified)
        assertFalse(checking.copy(isAppUpdate = false).canDiscardUnverified)
        assertFalse(checking.copy(isVerifying = false).canDiscardUnverified)
        assertFalse(checking.copy(destinationName = name).canDiscardUnverified)
        assertFalse(checking.copy(destinationName = "../${checking.destinationName}").canDiscardUnverified)
        assertFalse(checking.copy(status = DownloadStatus.SUCCESSFUL).canDiscardUnverified)
    }

    @Test
    fun `历史附件首次校验所得摘要可拦截同长度的文件变化且不改发布信息`() = runTest {
        val id = 20028L
        val bytes = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 7, 8)
        val changed = bytes.copyOf().apply { this[lastIndex] = 9 }
        try {
            assertTrue(DownloadState.addTask(id, source, name, 10017, source, source, true))
            val check = checkNotNull(DownloadState.beginVerification(id, -1L, 6L))
            val fingerprint = checkNotNull(check.verifyApk(bytes.inputStream()))
            assertEquals(6L, fingerprint.size)
            assertEquals("sha256:" + MessageDigest.getInstance("SHA-256").digest(bytes).toHexString(), fingerprint.digest)
            assertTrue(DownloadState.finishVerification(check, fingerprint))
            val done = checkNotNull(DownloadState.getCompletedTask(id))
            assertEquals(0L, done.expectedSize)
            assertNull(done.expectedDigest)
            assertEquals(fingerprint, done.verifyApk(bytes.inputStream()))
            assertNull(done.verifyApk(changed.inputStream()))
            assertNull(done.copy(verifiedApk = null).verifyApk(bytes.inputStream()))
            assertNull(done.copy(expectedSize = 10L).verifyApk(bytes.inputStream()))
            assertNull(done.copy(expectedDigest = "sha256:" + "5".repeat(64)).verifyApk(bytes.inputStream()))
        } finally {
            DownloadState.removeTask(id)
        }
    }

    @Test
    fun `镜像文件必须有 ZIP 文件头且符合已提供的长度与摘要`() = runTest {
        val bytes = byteArrayOf(0x50, 0x4b, 0x03, 0x04) + ByteArray(81920) { 1 }
        val size = bytes.size.toLong()
        val sha = "sha256:" + MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        assertTrue(UpdateMirror.matchesApk(bytes.inputStream(), size, sha))
        assertTrue(UpdateMirror.matchesApk(bytes.inputStream(), 0L, null))
        assertFalse(UpdateMirror.matchesApk(bytes.inputStream(), -1L, sha))
        assertFalse(UpdateMirror.matchesApk(bytes.inputStream(), size, "md5:abcd"))
        assertFalse(UpdateMirror.matchesApk(bytes.inputStream(), size + 1, sha))
        assertFalse(UpdateMirror.matchesApk(bytes.inputStream(), size, "sha256:" + "0".repeat(64)))
        assertFalse(UpdateMirror.matchesApk("<html>blocked</html>".byteInputStream(), 0L, null))
        assertFalse(UpdateMirror.matchesApk(byteArrayOf(0x50, 0x4b).inputStream(), 0L, null))
    }

    @Test
    fun `读取镜像文件时取消不可当作文件损坏`() = runTest {
        val cancelled = CancellationException("stop")
        val stream = object : InputStream() {
            override fun read(): Int = throw cancelled
        }
        try {
            UpdateMirror.matchesApk(stream, 0L, null)
            error("Expected cancellation")
        } catch (e: CancellationException) {
            assertTrue(e === cancelled)
        }
    }
}
