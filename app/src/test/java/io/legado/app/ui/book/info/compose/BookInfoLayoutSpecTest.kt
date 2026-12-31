package io.legado.app.ui.book.info.compose

import io.legado.app.help.config.DetailPageTemplate
import org.junit.Assert.assertEquals
import org.junit.Test

class BookInfoLayoutSpecTest {
    @Test
    fun oldClassicWidthDoesNotAccidentallyUseTheMd3Baseline() {
        val classic = DetailPageTemplate()
        assertEquals(110f, bookInfoPortraitSpec(classic).coverWidth.value, 0.001f)
        assertEquals(165f, bookInfoLandscapeSpec(classic).coverWidth.value, 0.001f)
        assertEquals(176f, bookInfoHeaderHeight(bookInfoPortraitSpec(classic)).value, 0.001f)
    }

    @Test
    fun explicitClassicWidthScalesBothOrientationsAndThePortraitHeader() {
        val classic = DetailPageTemplate(classicCoverWidth = 100)
        val portrait = bookInfoPortraitSpec(classic)
        assertEquals(100f, portrait.coverWidth.value, 0.001f)
        assertEquals(150f, bookInfoLandscapeSpec(classic).coverWidth.value, 0.001f)
        assertEquals(8f + 168f * 100f / 110f, bookInfoHeaderHeight(portrait).value, 0.001f)
    }
}
