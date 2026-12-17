package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the HTTP cast queue handoff; no Android player or model calls. */
class HttpReadAloudCastPlaybackTest {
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
