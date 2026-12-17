package io.legado.app.ui.book.read.config

import io.legado.app.domain.model.TtsPickerVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 筛选与恢复行为测试源；本轮仅检查源码，不运行 JUnit。 */
class TtsVoicePickerDraftTest {
    private val voice = TtsPickerVoice(
        id = "zh-CN-XiaoxiaoNeural",
        name = "晓晓",
        language = "zh-CN",
        gender = "Female",
        tags = listOf("General"),
        style = "chat",
    )

    @Test
    fun searchesRealMetadataWithoutInventingLabels() {
        for (query in listOf("晓晓", " xiaoxiao ", "ZH-cn", "female", "general", "CHAT")) {
            assertTrue(query, TtsVoicePickerDraft(query = query).matches(voice))
        }
        assertFalse(TtsVoicePickerDraft(query = "成熟").matches(voice))
    }

    @Test
    fun combinesLanguageGenderAndLegacyChineseCondition() {
        assertTrue(TtsVoicePickerDraft(language = "ZH-cn", gender = "female", chineseOnly = true).matches(voice))
        assertFalse(TtsVoicePickerDraft(language = "en-US").matches(voice))
        assertFalse(TtsVoicePickerDraft(gender = "Male").matches(voice))
        assertFalse(TtsVoicePickerDraft(chineseOnly = true).matches(voice.copy(language = null)))
        assertFalse(TtsVoicePickerDraft(language = "zh-CN").matches(voice.copy(language = null)))
    }

    @Test
    fun blankFiltersKeepVoicesWithMissingMetadata() {
        val unknown = TtsPickerVoice(id = "custom", name = "自定义")
        assertTrue(TtsVoicePickerDraft(query = "  ").matches(unknown))
        assertFalse(TtsVoicePickerDraft(gender = "Female").matches(unknown))
        assertFalse(TtsVoicePickerDraft(query = "chat").matches(unknown))
        assertFalse(TtsVoicePickerDraft(query = "  ").hasFilters)
    }

    @Test
    fun locatingClearsOnlyFiltersAndPreservesManualAndSample() {
        val before = TtsVoicePickerDraft(
            query = "hidden", gender = "Male", chineseOnly = true, showManual = true,
            sample = "用于试听", manual = "custom-id", language = "en-US", filtersExpanded = true,
        )
        assertTrue(before.hasFilters)
        assertFalse(before.matches(voice))
        val after = before.clearFilters()
        assertFalse(after.hasFilters)
        assertTrue(after.matches(voice))
        assertEquals(before.manual, after.manual)
        assertEquals(before.sample, after.sample)
        assertEquals(before.showManual, after.showManual)
        assertEquals(before.filtersExpanded, after.filtersExpanded)
    }

    @Test
    fun restoresOldSixValueSavedDraftWithoutDroppingText() {
        val restored = TtsVoicePickerDraft.Saver.restore(
            listOf("query", "Female", true, true, "sample", "manual"),
        )!!
        assertEquals("query", restored.query)
        assertEquals("Female", restored.gender)
        assertTrue(restored.chineseOnly)
        assertTrue(restored.showManual)
        assertEquals("sample", restored.sample)
        assertEquals("manual", restored.manual)
        assertEquals("", restored.language)
        assertFalse(restored.filtersExpanded)
    }

    @Test
    fun restoresNewFiltersAndVisibility() {
        val restored = TtsVoicePickerDraft.Saver.restore(
            listOf("", "", false, false, "sample", "custom-id", "en-US", true),
        )!!
        assertEquals("en-US", restored.language)
        assertTrue(restored.filtersExpanded)
        assertTrue(restored.hasFilters)
        assertEquals("sample", restored.sample)
        assertEquals("custom-id", restored.manual)
    }
}
