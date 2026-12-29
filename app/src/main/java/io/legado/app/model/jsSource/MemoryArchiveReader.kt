package io.legado.app.model.jsSource

import android.system.OsConstants.S_ISREG
import cn.hutool.core.codec.Base64
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * 只在内存里解开书源自带的(Base64)压缩包,供 `java.getArchiveByteArrayContent` 使用。
 *
 * 不落盘:书源可以携带任意数据,条目名不可信(可能含路径穿越),这里只按名字查找并返回字节,
 * entryName 不参与任何文件路径拼接。解压前限制输入大小,解压中限制展开大小、条目数量与耗时,
 * 被跳过的条目同样计入展开配额,避免压缩炸弹。
 */
internal object MemoryArchiveReader {
    private const val MAX_BASE64_CHARS = 2_000_000
    private const val MAX_EXPANDED_BYTES = 8 * 1024 * 1024
    private const val MAX_ENTRIES = 128
    private const val MAX_NANOS = 15_000_000_000L

    /** @return 条目内容;压缩包里没有这个条目(或它不是普通文件)时返回 null */
    fun read(base64: String, entryName: String): ByteArray? {
        require(base64.length in 1..MAX_BASE64_CHARS) { "压缩包数据为空或超过 2,000,000 个 Base64 字符" }
        require(entryName.length in 1..1024 && entryName.none { it.code < 32 }) { "压缩包条目名不合规" }
        val bytes = Base64.decode(base64)
        require(bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_BASE64_CHARS * 3 / 4) {
            "压缩包数据为空或过大"
        }
        val input = ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            flip()
        }
        val archive = Archive.readNew()
        val started = System.nanoTime()
        fun checkRunning() {
            check(!Thread.currentThread().isInterrupted) { "解压被中断" }
            check(System.nanoTime() - started < MAX_NANOS) { "解压超时" }
        }
        try {
            Archive.setCharset(archive, "UTF-8".toByteArray())
            Archive.readSupportFormatTar(archive)
            Archive.readSupportFormatZip(archive)
            Archive.readSupportFormat7zip(archive)
            Archive.readSupportFilterGzip(archive)
            Archive.readSupportFilterBzip2(archive)
            Archive.readSupportFilterXz(archive)
            Archive.readSupportFilterZstd(archive)
            Archive.readOpenMemory(archive, input)
            val chunk = ByteBuffer.allocateDirect(64 * 1024)
            val copy = ByteArray(chunk.capacity())
            var expanded = 0L
            var entries = 0
            while (true) {
                checkRunning()
                val entry = Archive.readNextHeader(archive)
                if (entry == 0L) return null
                check(++entries <= MAX_ENTRIES) { "压缩包条目数超过 $MAX_ENTRIES" }
                check(ArchiveEntry.size(entry) <= MAX_EXPANDED_BYTES - expanded) { "压缩包展开后超过 8MB 上限" }
                val name = ArchiveEntry.pathnameUtf8(entry)
                    ?: ArchiveEntry.pathname(entry)?.toString(Charsets.UTF_8)
                val output = if (name == entryName && S_ISREG(ArchiveEntry.stat(entry).stMode)) {
                    ByteArrayOutputStream()
                } else {
                    null
                }
                while (true) {
                    checkRunning()
                    chunk.clear()
                    Archive.readData(archive, chunk)
                    chunk.flip()
                    val count = chunk.remaining()
                    if (count == 0) break
                    expanded += count
                    check(expanded <= MAX_EXPANDED_BYTES) { "压缩包展开后超过 8MB 上限" }
                    if (output != null) {
                        chunk.get(copy, 0, count)
                        output.write(copy, 0, count)
                    }
                }
                if (output != null) return output.toByteArray()
            }
        } finally {
            Archive.free(archive)
            // 原生层释放之前, 输入缓冲必须一直可达
            input.clear()
        }
    }
}
