package io.legado.app.data.repository

import androidx.room.RoomDatabase
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.help.ai.TtsCastSpeakerMergeChange
import io.legado.app.help.ai.TtsCastSpeakerMergeUndo
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.ai.TtsCastVoiceSnapshot
import io.legado.app.help.tts.TtsCacheParams
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** 角色合并与撤销命令必须经由现有书级 Store，测试源不运行。 */
class TtsCastSpeakerMergeRepositoryTest {
    private val books = mockk<BookDao>()
    private val book = Book(bookUrl = "book", name = "书")
    private val source = TtsCastSpeaker("甲", aliases = listOf("小甲"), kind = TtsSpeakerKind.FEMALE,
        voiceId = "voice-a", occurrenceCount = 3, kindManuallySet = true)
    private val targetBefore = TtsCastSpeaker("乙", aliases = listOf("小乙"), occurrenceCount = 4)
    private val targetAfter = targetBefore.copy(aliases = listOf("小乙", "甲", "小甲"),
        kind = TtsSpeakerKind.FEMALE, voiceId = "voice-a", occurrenceCount = 7, kindManuallySet = true)
    private val initial = TtsCastConfig(speakers = listOf(
        TtsCastSpeaker("丙", occurrenceCount = 2), source, targetBefore, TtsCastSpeaker("丁"),
    ))
    private val merged = TtsCastConfig(speakers = listOf(
        TtsCastSpeaker("丙", occurrenceCount = 2), targetAfter, TtsCastSpeaker("丁"),
    ))
    private val change = TtsCastSpeakerMergeChange(
        merged,
        TtsCastSpeakerMergeUndo(
            expectedRevision = 1L,
            source = source,
            targetBefore = targetBefore,
            mergedTarget = targetAfter,
            sourceIndex = 1,
            targetIndex = 2,
        ),
    )
    private var stored = merged
    private val repository = TtsPickerRepository(
        books,
        mockk<BookChapterDao>(relaxed = true),
        mockk<HttpTTSDao>(relaxed = true),
        mockk<RoomDatabase>(relaxed = true),
    )

    @Before fun setUp() {
        mockkObject(TtsCastStore, TtsCacheParams)
        every { books.getBook("book") } returns book
        every { TtsCacheParams.selectionKey(book) } returns "builtin"
        every { TtsCastStore.mergeSpeakerWithUndo("book", "甲", "乙") } returns change
        every { TtsCastStore.restoreSpeakerMergeIfCurrent("book", any()) } answers {
            stored = initial
            initial
        }
        every { TtsCastStore.voiceSnapshot("book") } answers { TtsCastVoiceSnapshot(stored, 2L) }
    }

    @After fun tearDown() { unmockkAll() }

    @Test fun `合并命令返回可撤销凭据且撤销恢复书内原角色`() = runTest {
        val result = repository.changeCast("book", TtsPickerCastChange.MergeSpeaker("甲", "乙"))

        assertEquals(listOf("丙", "乙", "丁"), result.speakers.map { it.name })
        assertEquals(listOf("小乙", "甲", "小甲"), result.speaker("乙")?.aliases)
        assertEquals("voice-a", result.speaker("乙")?.voiceId)
        assertNotNull(result.speakerMergeUndo)
        val receipt = requireNotNull(result.speakerMergeUndo)

        val restored = repository.changeCast("book", TtsPickerCastChange.UndoSpeakerMerge(receipt))
        assertEquals(listOf("丙", "甲", "乙", "丁"), restored.speakers.map { it.name })
        assertEquals(listOf("小甲"), restored.speaker("甲")?.aliases)
        assertEquals(listOf("小乙"), restored.speaker("乙")?.aliases)
        assertNull(restored.speakerMergeUndo)
        verify(exactly = 1) { TtsCastStore.mergeSpeakerWithUndo("book", "甲", "乙") }
        verify(exactly = 1) { TtsCastStore.restoreSpeakerMergeIfCurrent("book", change.undo) }
    }
}
