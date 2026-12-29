package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudDiagnosticTest {
    @Test
    fun `session trace starts at zero and advances in event order`() {
        var now = 100L
        val trace = ReadAloudDiagnostic { now }

        val started = trace.start(chapterIndex = 4)
        now = 147L
        val ready = trace.record(ReadAloudTraceEvent.CHAPTER_READY, chapterIndex = 4, textLength = 120)

        assertTrue(started.contains("sid=1 seq=1 ms=0 event=session_start"))
        assertTrue(ready!!.contains("sid=1 seq=2 ms=47 event=chapter_ready"))
        assertTrue(ready.contains("chapter=4 chars=120"))
    }

    @Test
    fun `next session resets clock and sequence while session id stays unique`() {
        var now = 500L
        val trace = ReadAloudDiagnostic { now }
        trace.start(chapterIndex = 0)
        now += 80
        trace.finish()
        now += 20

        val started = trace.start(chapterIndex = 7)

        assertTrue(started.contains("sid=2 seq=1 ms=0 event=session_start"))
        assertTrue(started.contains("chapter=7"))
    }

    @Test
    fun `stopped session ignores late callbacks`() {
        val trace = ReadAloudDiagnostic { 10L }
        trace.start(chapterIndex = 0)

        val stopped = trace.finish()

        assertTrue(stopped!!.contains("event=session_stop"))
        assertNull(trace.record(ReadAloudTraceEvent.PLAYER_STARTED))
        assertFalse(trace.isActive())
    }

    @Test
    fun `trace contains only enumerated event and numeric diagnostics`() {
        val trace = ReadAloudDiagnostic { 0L }
        val line = trace.start(chapterIndex = 2) + trace.record(
            ReadAloudTraceEvent.MEDIA_TRANSITION,
            chapterIndex = 2,
            paragraphIndex = 6,
            characterOffset = 19,
            textLength = 31,
            byteCount = 2048,
        )

        assertEquals(
            "ttsTrace sid=1 seq=1 ms=0 event=session_start chapter=2" +
                "ttsTrace sid=1 seq=2 ms=0 event=media_transition chapter=2 para=6 offset=19 chars=31 bytes=2048",
            line,
        )
        assertTrue(line.contains("event=media_transition"))
        assertTrue(line.contains("chapter=2 para=6 offset=19 chars=31 bytes=2048"))
    }

    @Test
    fun `old audio cannot enter a new session and voice references are session local`() {
        val trace = ReadAloudDiagnostic { 1L }
        trace.start(0)
        val previous = trace.sessionId
        trace.start(1)
        assertNull(trace.record(ReadAloudTraceEvent.AUDIO_READY, expectedSession = previous))
        val line = trace.record(ReadAloudTraceEvent.SYNTHESIS_START, engineCode = 2, voiceRef = 98371)
        assertEquals("ttsTrace sid=2 seq=2 ms=0 event=synthesis_start engine=2 voice=1", line)
        assertTrue(trace.record(ReadAloudTraceEvent.AUDIO_READY, voiceRef = 98371)!!.endsWith("voice=1"))
        assertTrue(trace.record(ReadAloudTraceEvent.AUDIO_READY, voiceRef = 72635)!!.endsWith("voice=2"))
        trace.start(2)
        assertTrue(trace.record(ReadAloudTraceEvent.AUDIO_READY, voiceRef = 72635)!!.endsWith("voice=1"))
    }

    @Test
    fun `clock rollback cannot produce a negative elapsed duration`() {
        var now = 70L
        val trace = ReadAloudDiagnostic { now }
        trace.start(chapterIndex = 1)
        now = 20L

        val line = trace.record(ReadAloudTraceEvent.PLAYER_READY)

        assertTrue(line!!.contains("seq=2 ms=0 event=player_ready"))
    }
}
