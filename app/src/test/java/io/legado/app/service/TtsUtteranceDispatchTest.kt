package io.legado.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsUtteranceDispatchTest {

    @Test
    fun laterCallbackCannotPassAnUnfinishedSpokenParagraph() {
        assertFalse(
            TtsUtteranceDispatch.canAdvanceOverSkippedUtterances(
                contentList = listOf("前一句正文", "。", "后一句正文"),
                currentIndex = 0,
                currentOffset = 0,
                targetIndex = 2,
            ),
        )
    }

    @Test
    fun callbackCanPassOnlySilentParagraphs() {
        assertTrue(
            TtsUtteranceDispatch.canAdvanceOverSkippedUtterances(
                contentList = listOf("。", "　", "后一句正文"),
                currentIndex = 0,
                currentOffset = 0,
                targetIndex = 2,
            ),
        )
    }

    @Test
    fun seekOffsetCanMakeTheRestOfCurrentParagraphSilent() {
        assertTrue(
            TtsUtteranceDispatch.canAdvanceOverSkippedUtterances(
                contentList = listOf("当前正文", "后一句正文"),
                currentIndex = 0,
                currentOffset = "当前正文".length,
                targetIndex = 1,
            ),
        )
    }

    @Test
    fun invalidTargetAndBackwardCallbackAreRejected() {
        val contents = listOf("正文", "下一句")
        assertFalse(
            TtsUtteranceDispatch.canAdvanceOverSkippedUtterances(
                contents, currentIndex = 1, currentOffset = 0, targetIndex = 0,
            ),
        )
        assertFalse(
            TtsUtteranceDispatch.canAdvanceOverSkippedUtterances(
                contents, currentIndex = 0, currentOffset = 0, targetIndex = 2,
            ),
        )
    }
}
