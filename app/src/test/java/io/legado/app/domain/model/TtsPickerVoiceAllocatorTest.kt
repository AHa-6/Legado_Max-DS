package io.legado.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 角色音色自动补齐规则测试。
 *
 * 被测对象是 [TtsPickerVoiceAllocator]，也就是
 * [io.legado.app.data.repository.TtsPickerRepository.assignMissingVoices] 实际调用的那段
 * 规则。覆盖：中文优先、性别匹配、避免重复、候选耗尽回退、空表。
 */
class TtsPickerVoiceAllocatorTest {

    private fun voice(id: String, gender: String?, language: String? = "zh-CN") =
        TtsPickerVoice(id = id, name = id, language = language, gender = gender)

    private val mixed = listOf(
        voice("en-male", "Male", "en-US"),
        voice("en-female", "Female", "en-US"),
        voice("zh-male", "Male"),
        voice("zh-female", "Female"),
        voice("zh-female-2", "Female"),
    )

    @Test
    fun `中文音色优先于英文`() {
        val preferred = TtsPickerVoiceAllocator.preferred(mixed)
        assertTrue(preferred.all { it.language?.startsWith("zh") == true })
        assertEquals(listOf("zh-male", "zh-female", "zh-female-2"), preferred.map { it.id })
    }

    @Test
    fun `没有中文时回落到全部音色`() {
        val english = mixed.filter { it.language?.startsWith("en") == true }
        assertEquals(english, TtsPickerVoiceAllocator.preferred(english))
    }

    @Test
    fun `男声角色选中匹配性别的音色`() {
        val id = TtsPickerVoiceAllocator.next(
            TtsPickerVoiceAllocator.preferred(mixed), TtsPickerSpeakerKind.MALE, mutableSetOf(),
        )
        assertEquals("zh-male", id)
    }

    @Test
    fun `连续分配优先使用未占用的同性别音色`() {
        val preferred = TtsPickerVoiceAllocator.preferred(mixed)
        val used = mutableSetOf<String>()
        assertEquals("zh-female", TtsPickerVoiceAllocator.next(preferred, TtsPickerSpeakerKind.FEMALE, used))
        assertEquals("zh-female-2", TtsPickerVoiceAllocator.next(preferred, TtsPickerSpeakerKind.FEMALE, used))
        assertEquals(setOf("zh-female", "zh-female-2"), used)
    }

    @Test
    fun `候选耗尽时回落到组内首个而不是留空`() {
        val preferred = TtsPickerVoiceAllocator.preferred(mixed)
        val used = mutableSetOf("zh-female", "zh-female-2")
        // 原实现的既定行为：宁可与别的角色共用音色，也不给角色留空。
        assertEquals("zh-female", TtsPickerVoiceAllocator.next(preferred, TtsPickerSpeakerKind.FEMALE, used))
    }

    @Test
    fun `旁白与未知角色不限制性别`() {
        val preferred = TtsPickerVoiceAllocator.preferred(mixed)
        assertEquals(
            "zh-male",
            TtsPickerVoiceAllocator.next(preferred, TtsPickerSpeakerKind.NARRATOR, mutableSetOf()),
        )
        assertEquals(
            "zh-male",
            TtsPickerVoiceAllocator.next(preferred, TtsPickerSpeakerKind.UNKNOWN, mutableSetOf()),
        )
    }

    @Test
    fun `空音色表返回null而不是崩溃`() {
        assertNull(
            TtsPickerVoiceAllocator.next(emptyList(), TtsPickerSpeakerKind.MALE, mutableSetOf()),
        )
    }
}