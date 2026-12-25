package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphBubbleScriptPolicyTest {

    private val bid = "7143038691944959011"
    private val cid = "7143038691944959012"

    private fun fanqieOption(count: Int) = mapOf(
        "style" to "TEXT",
        "type" to "fqpl",
        "click" to "createSvg('$bid','$cid',3,$count,1234567890123)",
        "js" to "createSvg('$bid','$cid',3,$count,1234567890999)"
    )

    @Test
    fun `js copied from click callback is not rendered during layout`() {
        assertTrue(
            ParagraphBubbleScriptPolicy.isClickAlias(
                "createSvg('$bid','$cid',3,12,1234567890999)",
                "createSvg('$bid','$cid',3,12,1234567890123)"
            )
        )
        assertFalse(
            ParagraphBubbleScriptPolicy.isClickAlias("renderBubble()", "openComment()")
        )
    }

    @Test
    fun `static display values mean js execution is unnecessary`() {
        assertTrue(ParagraphBubbleScriptPolicy.hasStaticDisplayHint(fanqieOption(12)))
        assertTrue(ParagraphBubbleScriptPolicy.hasStaticDisplayHint(mapOf("\$num" to "8")))
        assertFalse(ParagraphBubbleScriptPolicy.isClickAlias("open1()", "open2()"))
        assertTrue(
            ParagraphBubbleScriptPolicy.hasStaticDisplayHint(mapOf("COUNT" to "8"))
        )
        assertFalse(
            ParagraphBubbleScriptPolicy.hasStaticDisplayHint(
                mapOf("style" to "TEXT", "type" to "comment", "js" to "renderBubble()")
            )
        )
    }

    @Test
    fun `fallback image options keep the click but do not run it as URL javascript`() {
        val input = mapOf("js" to "showComment()", "pclick" to "showComment()", "width" to "18")
        val safe = ParagraphBubbleScriptPolicy.imageOptions(input)
        assertFalse(safe.containsKey("js"))
        assertTrue(safe["pclick"] == "showComment()" && safe["width"] == "18")
        val render = input + ("js" to "imageUrl()")
        assertTrue(ParagraphBubbleScriptPolicy.imageOptions(render) === render)
    }

    @Test
    fun `only renderable image sources are accepted`() {
        assertTrue(ParagraphBubbleScriptPolicy.isRenderableSrc("https://example.test/a.svg"))
        assertTrue(ParagraphBubbleScriptPolicy.isRenderableSrc("dp:12,{}"))
        assertFalse(ParagraphBubbleScriptPolicy.isRenderableSrc("undefined"))
        assertFalse(ParagraphBubbleScriptPolicy.isRenderableSrc("already opened comment"))
    }
}
