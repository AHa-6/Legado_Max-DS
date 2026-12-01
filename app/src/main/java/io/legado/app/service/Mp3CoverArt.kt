package io.legado.app.service

import java.io.OutputStream

/**
 * 只改 MP3 开头的普通 ID3v2.3/v2.4 封面帧，音频数据逐字节透传。
 * 无法安全解析、带扩展头/同步处理/偏移索引的标签原样保留，不能为加封面丢失歌词等元数据。
 */
internal object Mp3CoverArt {
    data class Cover(val bytes: ByteArray, val mimeType: String, val width: Int, val height: Int)

    class CoverOutputStream(
        private val output: OutputStream,
        private val cover: Cover,
        private val imageSize: (ByteArray) -> Pair<Int, Int>?,
    ) : OutputStream() {
        private var prefix: ByteArray? = ByteArray(10)
        private var used = 0
        private var tagEnd = 0
        private var finished = false
        var changed = false
            private set

        override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            check(!finished) { "Stream is finished" }
            require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
            var position = offset
            val end = offset + length
            while (position < end) {
                val buffer = prefix
                if (buffer == null) {
                    output.write(bytes, position, end - position)
                    return
                }
                val count = minOf(buffer.size - used, end - position)
                bytes.copyInto(buffer, used, position, position + count)
                used += count
                position += count
                if (used == buffer.size) processPrefix(buffer)
            }
        }

        /** 只有完整缓存复制成功后才调用；短文件/截断标签也按原字节写出。 */
        fun finish() {
            if (finished) return
            prefix?.let { output.write(it, 0, used) }
            prefix = null
            finished = true
        }

        override fun flush() = output.flush()

        override fun close() {
            try {
                finish()
            } finally {
                output.close()
            }
        }

        private fun processPrefix(bytes: ByteArray) {
            if (tagEnd == 0 && bytes[0] == 'I'.code.toByte() &&
                bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()
            ) {
                val version = unsigned(bytes[3])
                val size = syncSafe(bytes, 6)
                // 非零标签标志包括 CRC/扩展头/unsynchronisation/footer，保留原文件。
                if (version !in 3..4 || unsigned(bytes[4]) != 0 || bytes[5] != 0.toByte() ||
                    size == null || size > MAX_TAG_BYTES
                ) {
                    passThrough(bytes)
                    return
                }
                tagEnd = 10 + size
                prefix = bytes.copyOf(tagEnd + 4)
                return
            }
            if (tagEnd == 0) {
                if (isMp3(bytes, 0)) {
                    writeTag(3, emptyList(), bytes)
                    changed = true
                }
            } else if (isMp3(bytes, tagEnd)) {
                val kept = retainedFrames(bytes)
                if (kept != null) {
                    writeTag(unsigned(bytes[3]), kept, bytes)
                    output.write(bytes, tagEnd, bytes.size - tagEnd)
                    prefix = null
                    changed = true
                    return
                }
            }
            passThrough(bytes)
        }

        private fun passThrough(bytes: ByteArray) {
            output.write(bytes, 0, used)
            prefix = null
        }

        /** null 表示保留原标签；范围包含帧头，保留帧不重新编码。 */
        private fun retainedFrames(bytes: ByteArray): List<IntRange>? {
            val kept = ArrayList<IntRange>()
            var position = 10
            while (position < tagEnd) {
                if (bytes[position] == 0.toByte()) {
                    if ((position until tagEnd).any { bytes[it] != 0.toByte() }) return null
                    break
                }
                if (tagEnd - position < 10) return null
                val id = String(bytes, position, 4, Charsets.ISO_8859_1)
                if (id.any { it !in 'A'..'Z' && it !in '0'..'9' } || id in OFFSET_FRAMES) return null
                if (bytes[position + 8] != 0.toByte() || bytes[position + 9] != 0.toByte()) return null
                val size = if (bytes[3] == 4.toByte()) syncSafe(bytes, position + 4)
                    else bigEndian(bytes, position + 4)
                if (size == null || size <= 0 || size > tagEnd - position - 10) return null
                val start = position + 10
                val end = start + size
                var remove = false
                if (id == "APIC") {
                    val picture = picture(bytes, start, end) ?: return null
                    if (picture.first == 0 || picture.first == 3) {
                        // 任一维度变小都不替换；无法判断原图质量时同样保留原封面。
                        val old = runCatching { imageSize(bytes.copyOfRange(picture.second, end)) }
                            .getOrNull() ?: return null
                        if (old.first > cover.width || old.second > cover.height ||
                            (old.first == cover.width && old.second == cover.height)
                        ) return null
                        remove = true
                    }
                }
                if (!remove) kept.add(position until end)
                position = end
            }
            return kept
        }

        private fun writeTag(version: Int, kept: List<IntRange>, original: ByteArray) {
            val mime = cover.mimeType.toByteArray(Charsets.ISO_8859_1)
            // encoding + MIME + NUL + front-cover type + empty description + image
            val pictureSize = 1 + mime.size + 3 + cover.bytes.size
            val tagSize = kept.sumOf { it.last - it.first + 1 } + 10 + pictureSize
            val header = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
                version.toByte(), 0, 0, 0, 0, 0, 0)
            putSyncSafe(header, 6, tagSize)
            output.write(header)
            val frame = byteArrayOf('A'.code.toByte(), 'P'.code.toByte(), 'I'.code.toByte(),
                'C'.code.toByte(), 0, 0, 0, 0, 0, 0)
            if (version == 4) putSyncSafe(frame, 4, pictureSize) else putBigEndian(frame, 4, pictureSize)
            output.write(frame)
            output.write(0)
            output.write(mime)
            output.write(byteArrayOf(0, 3, 0))
            output.write(cover.bytes)
            kept.forEach { output.write(original, it.first, it.last - it.first + 1) }
        }
    }

    private const val MAX_TAG_BYTES = 16 * 1024 * 1024
    private val OFFSET_FRAMES = setOf("CHAP", "CTOC", "SEEK", "ASPI", "MLLT", "SIGN", "RBUF")

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    private fun isMp3(bytes: ByteArray, offset: Int): Boolean {
        if (offset + 4 > bytes.size || unsigned(bytes[offset]) != 0xff) return false
        val second = unsigned(bytes[offset + 1])
        val third = unsigned(bytes[offset + 2])
        return (second and 0xe0) == 0xe0 && ((second ushr 3) and 3) != 1 &&
            ((second ushr 1) and 3) != 0 && (third ushr 4) in 1..14 && ((third ushr 2) and 3) != 3
    }

    /** APIC 的图片类型和原始图片起始位置。 */
    private fun picture(bytes: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
        if (end - start < 4) return null
        val encoding = unsigned(bytes[start])
        if (encoding !in 0..3) return null
        var position = start + 1
        while (position < end && bytes[position] != 0.toByte()) position++
        if (position + 1 >= end) return null
        val type = unsigned(bytes[++position])
        position++
        val step = if (encoding == 1 || encoding == 2) 2 else 1
        while (position + step <= end) {
            if (bytes[position] == 0.toByte() && (step == 1 || bytes[position + 1] == 0.toByte())) {
                position += step
                return if (position < end) type to position else null
            }
            position += step
        }
        return null
    }

    private fun syncSafe(bytes: ByteArray, offset: Int): Int? {
        var value = 0
        for (index in offset until offset + 4) {
            val part = unsigned(bytes[index])
            if (part > 0x7f) return null
            value = (value shl 7) or part
        }
        return value
    }

    private fun bigEndian(bytes: ByteArray, offset: Int): Int? {
        if (unsigned(bytes[offset]) > 0x7f) return null
        var value = 0
        for (index in offset until offset + 4) value = (value shl 8) or unsigned(bytes[index])
        return value
    }

    private fun putSyncSafe(bytes: ByteArray, offset: Int, value: Int) {
        for (index in 0..3) bytes[offset + index] = (value ushr (7 * (3 - index)) and 0x7f).toByte()
    }

    private fun putBigEndian(bytes: ByteArray, offset: Int, value: Int) {
        for (index in 0..3) bytes[offset + index] = (value ushr (8 * (3 - index))).toByte()
    }
}
