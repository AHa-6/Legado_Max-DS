package io.legado.app.model.jsSource

import cn.hutool.core.codec.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.InflaterInputStream

/**
 * 单文件 JS 源的压缩辅助(字符串进、字符串出)。
 * 二进制数据在 Rhino 边界上一律以 Base64 传递,避免任意字节被当成 UTF-8 文本而损坏。
 */
internal object JsSourceCodec {

    /** 解压后的字节上限,防压缩炸弹 */
    const val MAX_EXPANDED_BYTES = 16 * 1024 * 1024

    fun gzipUtf8ToBase64(value: String): String {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(value.toByteArray(Charsets.UTF_8)) }
        return Base64.encode(output.toByteArray())
    }

    /** 解开 Base64 里的 gzip / zlib 数据;没有压缩头的输入按 UTF-8 原样返回 */
    fun decompressBase64ToUtf8(value: String): String {
        val input = Base64.decode(value) ?: return ""
        val stream: InputStream = when {
            isGzip(input) -> GZIPInputStream(ByteArrayInputStream(input))
            isZlib(input) -> InflaterInputStream(ByteArrayInputStream(input))
            else -> return input.toString(Charsets.UTF_8)
        }
        return stream.use { readLimited(it) }.toString(Charsets.UTF_8)
    }

    private fun isGzip(bytes: ByteArray) =
        bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()

    /** zlib 头:CM=8(deflate),且两字节按大端组成的数能被 31 整除;只看首字节会把以 x 开头的文本误判 */
    private fun isZlib(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        val cmf = bytes[0].toInt() and 0xff
        val flg = bytes[1].toInt() and 0xff
        return cmf and 0x0f == 8 && cmf shr 4 <= 7 && (cmf shl 8 or flg) % 31 == 0
    }

    private fun readLimited(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_EXPANDED_BYTES) { "解压后数据超过 ${MAX_EXPANDED_BYTES / 1024 / 1024}MB 上限" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
