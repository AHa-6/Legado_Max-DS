package io.legado.app.help.exoplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlinePlaylistDataTest {

    @Test
    fun `recognizes inline m3u8 data urls only`() {
        assertTrue(InlinePlaylistData.isPlaylist("data:application/vnd.apple.mpegurl,%23EXTM3U"))
        assertTrue(InlinePlaylistData.isPlaylist("data:text/plain,.m3u8"))
        assertFalse(InlinePlaylistData.isPlaylist("https://example.test/list.m3u8"))
        assertFalse(InlinePlaylistData.isPlaylist("data:text/plain,hello"))
    }

    @Test
    fun `decodes percent encoded playlist while preserving plus signs`() {
        val uri = "data:application/vnd.apple.mpegurl,%23EXTM3U%0A%23EXTINF%3A4%2C%0Ahttps%3A%2F%2Fexample.test%2Fa%2Bb.aac"
        assertEquals(
            "#EXTM3U\n#EXTINF:4,\nhttps://example.test/a+b.aac",
            InlinePlaylistData.decode(uri)
        )
    }

    @Test
    fun `supports base64 and fragment hints without decoding a segment URL twice`() {
        assertEquals("#EXTM3U", InlinePlaylistData.decode("data:text/plain;base64,I0VYVE0zVQ==#.m3u8"))
        val uri = "data:audio/mpegurl,%23EXTM3U%0Ahttps%3A%2F%2Fexample.test%2Fa+b%252Fc"
        assertEquals("#EXTM3U\nhttps://example.test/a+b%2Fc", InlinePlaylistData.decode(uri))
    }

    @Test
    fun `rejects malformed or non playlist payloads`() {
        assertNull(InlinePlaylistData.decode("data:application/vnd.apple.mpegurl"))
        assertNull(InlinePlaylistData.decode("data:text/plain,not a playlist"))
    }
}
