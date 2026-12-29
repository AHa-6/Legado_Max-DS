package io.legado.app.help.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class TtsOpeningCacheTest {
    @Test
    fun aSingleSlotEngineDoesNotStartPlaybackSynthesisOnTopOfTheBatch() = runTest {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val batch = launch(start = CoroutineStart.UNDISPATCHED) {
            TtsCacheManager.withSpeechPermit(1) {
                gate.await()
                events.add("batch")
            }
        }
        val playback = launch(start = CoroutineStart.UNDISPATCHED) {
            TtsCacheManager.withSpeechPermit(1) { events.add("playback") }
        }
        gate.complete(Unit)
        batch.join()
        playback.join()
        assertEquals(listOf("batch", "playback"), events)
    }

    @Test
    fun cancelledBatchReleasesTheOpeningForPlayback() = runTest {
        val file = File("cancelled-B1")
        val gate = CompletableDeferred<Unit>()
        val batch = launch(start = CoroutineStart.UNDISPATCHED) {
            TtsCacheManager.withOpeningFile(file) { gate.await() }
        }
        batch.cancel()
        batch.join()
        assertEquals("retry", TtsCacheManager.withOpeningFile(file) { "retry" })
    }

    @Test
    fun playbackRechecksTheSameFileAfterBatchCommit() = runTest {
        val file = File("B1") // Identity only: no disk access.
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val batch = launch(start = CoroutineStart.UNDISPATCHED) {
            TtsCacheManager.withOpeningFile(file) {
                release.await()
                events.add("commit")
            }
        }
        val playback = launch(start = CoroutineStart.UNDISPATCHED) {
            TtsCacheManager.withOpeningFile(file) { events.add("read") }
        }
        TtsCacheManager.withOpeningFile(File("other")) { events.add("other") }
        release.complete(Unit)
        batch.join()
        playback.join()
        assertEquals(listOf("other", "commit", "read"), events)
    }
}
