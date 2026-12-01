package io.legado.app.service

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** 合成 ID3/音频头夹具验证字节保真；不代替真实 MP3 播放与封面显示验收。 */
class Mp3CoverArtTest {
    private val audio = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0) +
        ByteArray(512) { (it % 251).toByte() }
    private val image = ByteArray(300) { (it % 239).toByte() }
    private val cover = Mp3CoverArt.Cover(image, "image/jpeg", 800, 800)

    @Test
    fun `untagged mp3 gains original image bytes without changing audio`() {
        val (result, changed) = rewrite(audio)
        val parsed = parse(result)
        assertTrue(changed)
        assertEquals(3, parsed.version)
        assertArrayEquals(audio, parsed.audio)
        assertEquals(listOf("APIC"), parsed.frames.map { it.first })
        assertArrayEquals(apicBody(image), parsed.frames.single().second)
    }

    @Test
    fun `existing lyrics and title frames survive byte for byte`() {
        val lyrics = byteArrayOf(1, 2, 3, 4, 5, 6)
        val title = "\u0000original title".toByteArray()
        val source = tag(3, frame("USLT", lyrics), frame("TIT2", title)) + audio
        val parsed = parse(rewrite(source).first)
        assertArrayEquals(lyrics, parsed.frames.first { it.first == "USLT" }.second)
        assertArrayEquals(title, parsed.frames.first { it.first == "TIT2" }.second)
        assertArrayEquals(audio, parsed.audio)
    }

    @Test
    fun `v24 preserves version and uses syncsafe sizes for large apic`() {
        val source = tag(4, frame("TIT2", byteArrayOf(0, 65), 4)) + audio
        val parsed = parse(rewrite(source).first)
        assertEquals(4, parsed.version)
        assertEquals(300 + 14, parsed.frames.first().second.size)
        assertArrayEquals(apicBody(image), parsed.frames.first().second)
        assertArrayEquals(audio, parsed.audio)
    }

    @Test
    fun `small old front is replaced and back cover is retained`() {
        val front = "small front".toByteArray()
        val back = "back cover".toByteArray()
        val source = tag(3, frame("APIC", apicBody(front)), frame("APIC", apicBody(back, 4))) + audio
        val parsed = parse(rewrite(source, size = { 100 to 100 }).first)
        assertEquals(2, parsed.frames.size)
        assertArrayEquals(apicBody(image), parsed.frames[0].second)
        assertArrayEquals(apicBody(back, 4), parsed.frames[1].second)
        assertArrayEquals(audio, parsed.audio)
    }

    @Test
    fun `larger existing artwork is not downgraded`() {
        val source = tag(3, frame("APIC", apicBody("large front".toByteArray()))) + audio
        val (result, changed) = rewrite(source, size = { 1200 to 1200 })
        assertFalse(changed)
        assertArrayEquals(source, result)
    }

    @Test
    fun `artwork with one larger dimension is retained`() {
        val source = tag(3, frame("APIC", apicBody("tall front".toByteArray()))) + audio
        assertArrayEquals(source, rewrite(source, size = { 400 to 1600 }).first)
    }

    @Test
    fun `unknown existing artwork quality is retained`() {
        val source = tag(3, frame("APIC", apicBody("unknown".toByteArray()))) + audio
        assertArrayEquals(source, rewrite(source, size = { null }).first)
    }

    @Test
    fun `other type artwork used as a cover is replaced when smaller`() {
        val source = tag(3, frame("APIC", apicBody("old".toByteArray(), 0))) + audio
        val parsed = parse(rewrite(source, size = { 100 to 100 }).first)
        assertEquals(1, parsed.frames.size)
        assertArrayEquals(apicBody(image), parsed.frames.single().second)
    }

    @Test
    fun `unsupported tag versions and header flags pass through unchanged`() {
        for ((version, flags) in listOf(2 to 0, 3 to 0x80, 3 to 0x40, 4 to 0x10, 4 to 0x20)) {
            val source = tag(version, frame("TIT2", byteArrayOf(0, 65))).also { it[5] = flags.toByte() } + audio
            val (result, changed) = rewrite(source)
            assertFalse(changed)
            assertArrayEquals(source, result)
        }
    }

    @Test
    fun `frames with flags or absolute offsets preserve original tag`() {
        for (id in listOf("CHAP", "CTOC", "SEEK", "ASPI", "MLLT", "SIGN", "RBUF")) {
            val source = tag(3, frame(id, byteArrayOf(1, 2, 3))) + audio
            assertArrayEquals(source, rewrite(source).first)
        }
        val flagged = frame("USLT", byteArrayOf(1, 2)).also { it[9] = 1 }
        val source = tag(3, flagged) + audio
        assertArrayEquals(source, rewrite(source).first)
    }

    @Test
    fun `malformed and truncated tags retain every input byte`() {
        val badFrame = frame("TIT2", byteArrayOf(1, 2)).also { it[4] = 0x7f }
        val invalidPadding = tag(3, byteArrayOf(0, 0, 1)) + audio
        val truncated = tag(3, frame("TIT2", ByteArray(500))).copyOf(33)
        val invalidSyncSafe = tag(3).also { it[6] = 0xff.toByte() } + audio
        val oversized = tag(3).also { it[6] = 9 } + audio
        for (source in listOf(tag(3, badFrame) + audio, invalidPadding, truncated, invalidSyncSafe, oversized)) {
            assertArrayEquals(source, rewrite(source).first)
        }
    }

    @Test
    fun `non mp3 content and adts are not modified based on extension`() {
        val adts = byteArrayOf(0xff.toByte(), 0xf1.toByte(), 0x50, 0x80.toByte()) + ByteArray(30)
        val m4a = byteArrayOf(0, 0, 0, 24) + "ftypM4A ".toByteArray() + ByteArray(30)
        for (source in listOf(adts, m4a, tag(3) + m4a, byteArrayOf(), byteArrayOf(1, 2, 3))) {
            assertArrayEquals(source, rewrite(source).first)
        }
    }

    @Test
    fun `all prefix and frame chunk boundaries have identical output`() {
        val source = tag(3, frame("TIT2", ByteArray(37) { 65 }), ByteArray(19)) + audio
        val expected = rewrite(source, source.size).first
        for (chunk in 1..73) assertArrayEquals(expected, rewrite(source, chunk).first)
        assertArrayEquals(audio, parse(expected).audio)
    }

    @Test
    fun `flush does not finalize an incomplete tag and finish is idempotent`() {
        val source = tag(3, frame("TIT2", byteArrayOf(0, 65))) + audio
        val output = ByteArrayOutputStream()
        val stream = Mp3CoverArt.CoverOutputStream(output, cover) { null }
        stream.write(source, 0, 8)
        stream.flush()
        assertEquals(0, output.size())
        stream.write(source, 8, source.size - 8)
        stream.finish()
        val expected = output.toByteArray()
        stream.finish()
        assertArrayEquals(expected, output.toByteArray())
        assertArrayEquals(audio, parse(expected).audio)
    }

    @Test
    fun `second leading tag is left intact`() {
        val source = tag(3) + tag(3) + audio
        assertArrayEquals(source, rewrite(source).first)
    }

    @Test
    fun `equal height and larger width may improve an old cover`() {
        val source = tag(3, frame("APIC", apicBody("old".toByteArray()))) + audio
        val (result, changed) = rewrite(source, size = { 400 to 800 })
        assertTrue(changed)
        assertArrayEquals(apicBody(image), parse(result).frames.single().second)
    }

    @Test
    fun `utf16 description terminator is read on code unit boundaries`() {
        val description = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 65, 0, 0, 0)
        val body = byteArrayOf(1) + "image/jpeg".toByteArray() + byteArrayOf(0, 3) +
            description + "old utf16 front".toByteArray()
        val source = tag(3, frame("APIC", body)) + audio
        val (result, changed) = rewrite(source, size = { bytes ->
            assertArrayEquals("old utf16 front".toByteArray(), bytes)
            100 to 100
        })
        assertTrue(changed)
        assertArrayEquals(apicBody(image), parse(result).frames.single().second)
        assertArrayEquals(audio, parse(result).audio)
    }

    private fun rewrite(
        source: ByteArray,
        chunk: Int = 37,
        size: (ByteArray) -> Pair<Int, Int>? = { null },
    ): Pair<ByteArray, Boolean> {
        val output = ByteArrayOutputStream()
        val stream = Mp3CoverArt.CoverOutputStream(output, cover, size)
        var position = 0
        while (position < source.size) {
            val count = minOf(chunk, source.size - position)
            stream.write(source, position, count)
            position += count
        }
        stream.finish()
        return output.toByteArray() to stream.changed
    }

    private fun apicBody(bytes: ByteArray, type: Int = 3): ByteArray =
        byteArrayOf(0) + "image/jpeg".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, type.toByte(), 0) + bytes

    private fun tag(version: Int, vararg frames: ByteArray): ByteArray {
        val body = frames.fold(byteArrayOf()) { result, bytes -> result + bytes }
        return byteArrayOf(73, 68, 51, version.toByte(), 0, 0) + syncSafe(body.size) + body
    }

    private fun frame(id: String, body: ByteArray, version: Int = 3): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) +
            (if (version == 4) syncSafe(body.size) else ByteBuffer.allocate(4).putInt(body.size).array()) +
            byteArrayOf(0, 0) + body

    private fun syncSafe(value: Int): ByteArray =
        byteArrayOf((value ushr 21).toByte(), ((value ushr 14) and 127).toByte(),
            ((value ushr 7) and 127).toByte(), (value and 127).toByte())

    private data class Parsed(val version: Int, val frames: List<Pair<String, ByteArray>>, val audio: ByteArray)

    private fun parse(bytes: ByteArray): Parsed {
        assertEquals("ID3", String(bytes, 0, 3, Charsets.ISO_8859_1))
        val version = bytes[3].toInt()
        fun size(at: Int, sync: Boolean): Int {
            var value = 0
            for (index in at until at + 4) value = value * (if (sync) 128 else 256) + (bytes[index].toInt() and 255)
            return value
        }
        val end = 10 + size(6, true)
        var position = 10
        val frames = ArrayList<Pair<String, ByteArray>>()
        while (position < end) {
            val length = size(position + 4, version == 4)
            frames.add(String(bytes, position, 4, Charsets.ISO_8859_1) to
                bytes.copyOfRange(position + 10, position + 10 + length))
            position += 10 + length
        }
        assertEquals(end, position)
        return Parsed(version, frames, bytes.copyOfRange(end, bytes.size))
    }
}
