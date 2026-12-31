package io.legado.app.help.config

import com.google.gson.JsonObject
import io.legado.app.help.config.DetailPageTemplateConfig.Loaded
import io.legado.app.utils.GSON
import org.junit.Assert.*
import org.junit.Test

/** 合成模板，不读取用户配置、真实备份或书籍内容。 */
class DetailTemplateTransferTest {
    @Test
    fun nativeExportHasOnePortableTemplateAndNoMachineState() {
        listOf(classicTemplate("经典"), md3Template("MD3版")).forEach { base ->
            val template = base.copy(horizontalPadding = 0, sectionSpacing = 6, introLineSpacing = 4)
            val json = DetailPageTemplateConfig.encodeSingleTemplate(template)
            val root = GSON.fromJson(json, JsonObject::class.java)
            assertEquals(setOf("format", "version", "template"), root.keySet())
            val payload = root.getAsJsonObject("template")
            listOf("id", "builtin", "assetPath", "activeId", "deletedBuiltinHtmlIds", "token").forEach {
                assertFalse(payload.has(it))
            }
            assertEquals(template.normalized().copy(id = "", builtin = false),
                DetailPageTemplateConfig.parseSingleTemplate(json))
        }
    }

    @Test
    fun htmlIsInlineAndPreservedWithoutLocalAssetReferences() {
        val html = "<!doctype html><p>{{name}}</p><script>window.demo=1</script>"
        val template = DetailPageTemplate(id = "u-html", name = "网页", type = DetailTemplateType.HTML, html = html).normalized()
        val json = DetailPageTemplateConfig.encodeSingleTemplate(template)
        val parsed = DetailPageTemplateConfig.parseSingleTemplate(json)
        assertEquals(html, parsed.html)
        assertEquals(DetailTemplateType.HTML, parsed.type)
        assertEquals("", parsed.assetPath)
        assertTrue(runCatching { DetailPageTemplateConfig.encodeSingleTemplate(template.copy(assetPath = "private/test.html")) }.isFailure)
    }

    @Test
    fun importOnlyAppendsWithANewIdAndNumberedName() {
        val native = DetailPageTemplateConfig.builtinComposeTemplates("经典", "MD3版")
        val original = native.first().copy(id = "u-existing", builtin = false, name = "排版")
        val numbered = original.copy(id = "u-numbered", name = "排版_1")
        val local = Loaded(native + original + numbered, original.id, setOf("builtin_html_neon"))
        val incoming = original.copy(id = "", nameFontSize = 26)
        val imported = local.withImported(incoming, "u-imported")
        assertEquals(local.templates, imported.templates.dropLast(1))
        assertEquals(local.activeId, imported.activeId)
        assertEquals(local.deletedBuiltinHtmlIds, imported.deletedBuiltinHtmlIds)
        assertEquals(incoming.copy(id = "u-imported", name = "排版_2"), imported.templates.last())
    }

    @Test
    fun backupMalformedHtmlAndForbiddenStateAreRejectedWithoutTheirContentInTheError() {
        val source = DetailPageTemplate(id = "u-test", name = "网页", type = DetailTemplateType.HTML, html = "<p>synthetic-secret</p>").normalized()
        val json = DetailPageTemplateConfig.encodeSingleTemplate(source)
        fun changed(change: (JsonObject) -> Unit): String {
            val root = GSON.fromJson(json, JsonObject::class.java)
            change(root)
            return root.toString()
        }
        val bad = listOf("{}", "[]", json.dropLast(1),
            changed { it.getAsJsonObject("template").addProperty("html", " ") },
            changed { it.addProperty("version", 99) },
            changed { it.getAsJsonObject("template").addProperty("assetPath", "private/test.html") },
            changed { it.getAsJsonObject("template").addProperty("activeId", "builtin_md3") },
            "{\"templates\":[],\"activeId\":\"builtin_max\"}"
        )
        bad.forEach { invalid ->
            val error = runCatching { DetailPageTemplateConfig.parseSingleTemplate(invalid) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertFalse(error?.message.orEmpty().contains("synthetic-secret"))
            assertNull(error?.cause)
        }
    }
}
