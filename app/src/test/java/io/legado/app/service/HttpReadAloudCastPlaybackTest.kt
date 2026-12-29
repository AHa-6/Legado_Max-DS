package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the HTTP cast queue handoff; no Android player or model calls. */
class HttpReadAloudCastPlaybackTest {
    @Test
    fun preparedB1WaitsForA4AndIsClaimedOnlyOnce() {
        val slot = HttpReadAloudOpening<String>(target = 1)
        assertTrue(slot.offer(1, "B1"))
        assertNull(slot.take(paused = false))
        assertTrue(slot.finish(1))
        assertFalse(slot.finish(1))
        assertEquals("B1", slot.take(paused = false))
        assertNull(slot.take(paused = false))
        assertFalse(slot.offer(1, "late B1"))
    }

    @Test
    fun delayedB1DoesNotResumeAfterUserPause() {
        val slot = HttpReadAloudOpening<String>(target = 1)
        assertTrue(slot.finish(1))
        assertNull(slot.take(paused = false))
        assertFalse(slot.offer(2, "C1"))
        assertTrue(slot.offer(1, "B1"))
        assertNull(slot.take(paused = true))
        assertEquals("B1", slot.take(paused = false))
    }

    @Test
    fun chapterTimerOrManualJumpDiscardsEvenAnAlreadyPreparedOpening() {
        val slot = HttpReadAloudOpening<String>(target = 1)
        assertFalse(slot.finish(2))
        assertTrue(slot.offer(1, "B1"))
        slot.cancel()
        assertFalse(slot.finish(1))
        assertNull(slot.take(paused = false))
        assertFalse(slot.offer(1, "late B1"))
    }

    @Test
    fun firstOfferWinsAndCancellingDuringPauseAlsoDiscardsTheFinishedSlot() {
        val slot = HttpReadAloudOpening<String>(target = 1)
        assertTrue(slot.finish(1))
        assertTrue(slot.offer(1, "B1"))
        assertFalse(slot.offer(1, "duplicate"))
        assertNull(slot.take(paused = true))
        slot.cancel()
        assertNull(slot.take(paused = false))
        assertFalse(slot.offer(1, "late B1"))
    }

    @Test
    fun onlyAnEnabledIdlePreloaderMayRequestSpeechBeforeCompletion() {
        val slot = HttpReadAloudOpening<String>(target = 1)
        assertFalse(slot.maySynthesize(preload = false, cacheBusy = false))
        assertFalse(slot.maySynthesize(preload = true, cacheBusy = true))
        assertTrue(slot.maySynthesize(preload = true, cacheBusy = false))
        assertTrue(slot.finish(1))
        assertTrue(slot.maySynthesize(preload = false, cacheBusy = true))
        slot.cancel()
        assertFalse(slot.maySynthesize(preload = true, cacheBusy = false))
    }

    @Test
    fun aRejectedOpeningBypassesBothCacheLayersOnlyForThatAudioFile() {
        val failed = HttpReadAloudRejectedFile()
        assertFalse(failed.matches("B1.mp3"))
        failed.reject("B1.mp3")
        assertTrue(failed.matches("B1.mp3"))
        assertFalse(failed.matches("B2.mp3"))
        failed.started("B2.mp3")
        assertTrue(failed.matches("B1.mp3"))
        failed.started("B1.mp3")
        assertFalse(failed.matches("B1.mp3"))
    }

    @Test
    fun stopRejectsLateResultEvenWhenTheSameChapterStartsAgain() {
        val state = HttpReadAloudCastState()
        val old = state.begin()
        state.stop()
        val fresh = state.begin()
        assertFalse(state.accepts(old))
        assertTrue(state.accepts(fresh))
    }

    @Test
    fun settingsChangeRejectsPreparedResultWithoutStoppingCurrentAudio() {
        val state = HttpReadAloudCastState()
        val initial = state.begin()
        val queue = state.newQueue()
        val next = state.settingsChanged()!!
        assertFalse(state.accepts(initial))
        assertTrue(state.accepts(next))
        assertTrue(state.acceptsQueue(initial.session, queue))
    }

    @Test
    fun replacingQueueRejectsAnOldDownloaderAppend() {
        val state = HttpReadAloudCastState()
        val session = state.begin().session
        val old = state.newQueue()
        val next = state.newQueue()
        assertFalse(state.acceptsQueue(session, old))
        assertTrue(state.acceptsQueue(session, next))
        state.stop()
        assertFalse(state.acceptsQueue(session, next))
    }

    @Test
    fun stoppedSettingsCannotResurrectAChapter() {
        val state = HttpReadAloudCastState()
        state.begin()
        state.stop()
        assertNull(state.settingsChanged())
    }

    @Test
    fun sameParagraphBoundaryUsesOriginalCharacterOffset() {
        assertEquals(HttpReadAloudCastCursor(1, 23), HttpReadAloudCastCursor.after(
            paragraphIndex = 1, charStart = 12, textLength = 11,
            paragraphEnd = false, paragraphLengths = listOf(15, 70, 9),
        ))
    }

    @Test
    fun paragraphBoundaryStartsNextParagraphAtZero() {
        assertEquals(HttpReadAloudCastCursor(2, 0), HttpReadAloudCastCursor.after(
            paragraphIndex = 1, charStart = 44, textLength = 26,
            paragraphEnd = true, paragraphLengths = listOf(15, 70, 9),
        ))
    }

    @Test
    fun finalChapterBoundaryHasNoCursorToRestart() {
        assertNull(HttpReadAloudCastCursor.after(
            paragraphIndex = 2, charStart = 0, textLength = 9,
            paragraphEnd = true, paragraphLengths = listOf(15, 70, 9),
        ))
    }

    @Test
    fun invalidBoundaryDoesNotInventAResumePosition() {
        assertNull(HttpReadAloudCastCursor.after(
            paragraphIndex = 9, charStart = 0, textLength = 10,
            paragraphEnd = false, paragraphLengths = listOf(15),
        ))
    }

    @Test
    fun namespacesSeparateReplacedQueuesAndRepeatedParagraphIds() {
        val old = HttpReadAloudMediaNamespace(1, 2)
        val replacement = HttpReadAloudMediaNamespace(1, 3)
        val restarted = HttpReadAloudMediaNamespace(2, 4)
        val mediaId = old.mediaId("paragraph:3")
        assertEquals("paragraph:3", old.originalId(mediaId))
        assertNull(replacement.originalId(mediaId))
        assertNull(restarted.originalId(mediaId))
        assertNull(old.originalId("paragraph:3"))
    }

    @Test
    fun latestSettingsPreparationWinsWhileTheSoundingQueueRemainsValid() {
        val state = HttpReadAloudCastState()
        val initial = state.begin()
        val queue = state.newQueue()
        val manualEdit = state.settingsChanged()!!
        val laterEdit = state.settingsChanged()!!
        assertFalse(state.accepts(manualEdit))
        assertTrue(state.accepts(laterEdit))
        assertTrue(state.acceptsQueue(initial.session, queue))
    }

    @Test
    fun boundaryClampsAnEndOffsetToTheOriginalParagraph() {
        assertEquals(HttpReadAloudCastCursor(0, 15), HttpReadAloudCastCursor.after(
            paragraphIndex = 0, charStart = 12, textLength = 10,
            paragraphEnd = false, paragraphLengths = listOf(15),
        ))
    }
}
