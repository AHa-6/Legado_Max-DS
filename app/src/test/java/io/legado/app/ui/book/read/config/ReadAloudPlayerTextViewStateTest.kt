package io.legado.app.ui.book.read.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudPlayerTextViewStateTest {

    @Test
    fun browsingKeepsItsChapterWhenPlaybackMoves() {
        val browsing = ReadAloudPlayerTextViewState(chapterIndex = 4)
            .browseTo(chapterIndex = 9)
            .onPlaybackChapterChanged(chapterIndex = 5)

        assertEquals(9, browsing.chapterIndex)
        assertFalse(browsing.followsPlayback)
    }

    @Test
    fun followingMovesWithPlaybackAndCanReturnAfterBrowsing() {
        val following = ReadAloudPlayerTextViewState(chapterIndex = 4)
            .onPlaybackChapterChanged(chapterIndex = 5)
            .browseTo(chapterIndex = 8)
            .returnToPlayback(chapterIndex = 6)

        assertEquals(6, following.chapterIndex)
        assertTrue(following.followsPlayback)
    }

    @Test
    fun changingViewedChapterDoesNotIssueAPlaybackCommand() {
        val view = ReadAloudPlayerTextViewState(chapterIndex = 3).browseTo(chapterIndex = 7)

        assertEquals(7, view.chapterIndex)
        assertFalse(view.followsPlayback)
    }

    @Test
    fun selectingAParagraphStartsFromTheBrowsedChapterAndStableId() {
        val view = ReadAloudPlayerTextViewState(chapterIndex = 3).browseTo(chapterIndex = 7)
        val paragraphs = listOf(
            ReadAloudPlayerParagraph(id = 10, text = "前段"),
            ReadAloudPlayerParagraph(id = 30, text = "选中段"),
        )

        assertEquals(
            ReadAloudPlayerAction.PlayFromTextParagraph(chapterIndex = 7, paragraphIndex = 30),
            readAloudPlayerStartAction(view, paragraphs, paragraphId = 30),
        )
        assertFalse(view.followsPlayback)
        assertEquals(7, view.chapterIndex)
    }

    @Test
    fun selectingAParagraphRequiresAValidViewedChapterAndParagraph() {
        val view = ReadAloudPlayerTextViewState(chapterIndex = 7).browseTo(chapterIndex = 8)
        val paragraphs = listOf(ReadAloudPlayerParagraph(id = 10, text = "正文"))

        assertEquals(null, readAloudPlayerStartAction(view, paragraphs, paragraphId = 99))
        assertEquals(
            null,
            readAloudPlayerStartAction(ReadAloudPlayerTextViewState(), paragraphs, paragraphId = 10),
        )
    }

    @Test
    fun playbackHighlightDoesNotLeakIntoAnotherViewedChapter() {
        val paragraph = ReadAloudPlayerParagraph(id = 4, text = "朗读中的句子")
        val progress = io.legado.app.service.ReadAloudProgress(
            chapterIndex = 3,
            position = 0,
            total = 1,
            kind = io.legado.app.service.ReadAloudProgress.Kind.PARAGRAPH,
        )

        assertEquals(-1, readAloudPlayerCurrentParagraph(listOf(paragraph), progress, "朗读中的句子", 7))
    }
}
