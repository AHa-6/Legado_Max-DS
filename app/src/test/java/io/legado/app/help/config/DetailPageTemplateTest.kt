package io.legado.app.help.config

import io.legado.app.help.config.DetailPageTemplateConfig.Loaded
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPageTemplateTest {
    @Test
    fun md3CopyRetainsLayoutAndIsIndependentOfTheBuiltin() {
        val original = md3Template("MD3版")
        val copy = original.copy(
            id = "u1", name = "副本", builtin = false, coverWidth = 92, tintCover = false,
            sections = original.sections.map {
                if (it.key == DetailSectionKey.SOURCE_ACTION) it.copy(visible = false) else it
            },
        ).normalized()
        assertEquals("builtin_md3", original.id)
        assertEquals(DetailTemplateType.MD3, copy.type)
        assertEquals(92, copy.coverWidth)
        assertFalse(copy.tintCover)
        assertTrue(original.isSectionVisible(DetailSectionKey.SOURCE_ACTION))
        assertFalse(copy.isSectionVisible(DetailSectionKey.SOURCE_ACTION))
    }

    @Test
    fun normalizeKeepsOnlyValidKeysAndOrderWithinEachMd3Region() {
        val template = md3Template("MD3版").copy(sections = listOf(
            SectionSpec(DetailSectionKey.INTRO),
            SectionSpec(DetailSectionKey.AUTHOR, false),
            SectionSpec(DetailSectionKey.AUTHOR),
            SectionSpec(DetailSectionKey.SOURCE_ACTION),
            SectionSpec(DetailSectionKey.TOC_ACTION),
        )).normalized()
        val order = template.sections.map { it.key }
        assertEquals(order.distinct(), order)
        assertFalse(template.isSectionVisible(DetailSectionKey.AUTHOR))
        assertTrue(order.indexOf(DetailSectionKey.NAME) < order.indexOf(DetailSectionKey.INTRO))
        assertTrue(order.indexOf(DetailSectionKey.INTRO) < order.indexOf(DetailSectionKey.SUMMARY))
        assertTrue(order.indexOf(DetailSectionKey.SOURCE_ACTION) < order.indexOf(DetailSectionKey.TOC_ACTION))
        assertFalse(template.canMove(0, 1))
        assertEquals(template, template.normalized())
    }

    @Test
    fun maxSupportsTwelveItemsAndDoesNotInheritMd3Buttons() {
        val max = DetailPageTemplate(sections = listOf(
            SectionSpec(DetailSectionKey.INTRO), SectionSpec(DetailSectionKey.SHELF_ACTION),
        )).normalized()
        assertEquals(12, max.sections.size)
        assertEquals(DetailSectionKey.INTRO, max.visibleKeys().first())
        assertTrue(max.canMove(0, 1))
        assertFalse(max.isSectionVisible(DetailSectionKey.SHELF_ACTION))
        assertFalse(max.canMove(0, -1))
    }

    @Test
    fun htmlRequiresDocumentOrBundledAsset() {
        val blank = DetailPageTemplate(type = DetailTemplateType.HTML, html = "   ")
        assertTrue(blank.isHtmlContentBlank())
        assertFalse(blank.copy(html = "<p>{{name}}</p>").isHtmlContentBlank())
        assertFalse(blank.copy(assetPath = "html/detailPage/neon.html").isHtmlContentBlank())
        assertFalse(md3Template("MD3版").isHtmlContentBlank())
    }

    @Test
    fun `删除四种内置风格保留两种原生模板和自定义副本并回退到经典`() = runTest {
        val md3 = md3Template("MD3版")
        val classic = DetailPageTemplate(id = "builtin_max", name = "经典", builtin = true)
        val styles = listOf("anime", "newspaper", "magazine", "neon").map { name ->
            DetailPageTemplate(id = "builtin_html_$name", builtin = true, type = DetailTemplateType.HTML)
        }
        val copy = styles.first().copy(id = "u1", builtin = false, html = "<p>copy</p>")
        val builtins = listOf(classic, md3) + styles
        val selected = builtins.map { it.id }.toSet()
        val initial = Loaded(builtins + copy, styles.last().id)
        val result = initial.without(selected)

        assertEquals(listOf(classic, md3, copy), result.templates)
        assertEquals(classic.id, result.activeId)
        assertEquals(styles.map { it.id }.toSet(), result.deletedBuiltinHtmlIds)
        assertEquals(result, result.without(selected))
    }

    @Test
    fun `分次删除只记录内置风格且不影响当前经典布局`() = runTest {
        val classic = DetailPageTemplate(id = "builtin_max", name = "经典", builtin = true)
        val neon = DetailPageTemplate(id = "builtin_html_neon", builtin = true, type = DetailTemplateType.HTML)
        val anime = neon.copy(id = "builtin_html_anime")
        val custom = md3Template("自定义").copy(id = "u1", builtin = false)
        val builtins = listOf(classic, md3Template("MD3版"), neon, anime)
        val initial = Loaded(builtins + custom, classic.id)
        val first = initial.without(setOf(neon.id))
        assertEquals(builtins - neon + custom, first.templates)
        val second = first.without(setOf(anime.id, custom.id))
        assertEquals(classic.id, second.activeId)
        assertEquals(setOf(neon.id, anime.id), second.deletedBuiltinHtmlIds)
        val reloaded = Loaded(builtins, classic.id).without(second.deletedBuiltinHtmlIds)
        assertEquals(second, reloaded)
    }

    @Test
    fun `经典排第一且为默认而已保存的MD3仍可激活`() = runTest {
        val native = DetailPageTemplateConfig.builtinComposeTemplates("经典", "MD3版")
        assertEquals(listOf("builtin_max", "builtin_md3"), native.map { it.id })
        assertEquals(listOf(DetailTemplateType.COMPOSE, DetailTemplateType.MD3), native.map { it.type })
        assertEquals(native.first().id, DetailPageTemplateConfig.BUILTIN_DEFAULT_ID)
        val old = """{"templates":[],"activeId":"builtin_md3"}"""
        assertEquals(native.last().id, DetailPageTemplateConfig.parseBackup(old, native).activeId)
    }

    @Test
    fun `备份还原自定义排版和HTML及删除记录但不携带内置模板本体`() = runTest {
        val native = DetailPageTemplateConfig.builtinComposeTemplates("经典", "MD3版")
        val anime = DetailPageTemplate(
            id = "builtin_html_anime", name = "动漫风", builtin = true,
            type = DetailTemplateType.HTML, assetPath = "html/detailPage/anime.html",
        )
        val neon = anime.copy(id = "builtin_html_neon", name = "霓虹风", assetPath = "neon.html")
        val builtins = native + anime + neon
        val custom = native.last().copy(
            id = "u1", name = "我的排版", builtin = false, coverWidth = 88, tintCover = false,
            sections = native.last().sections.map {
                if (it.key == DetailSectionKey.COVER) it.copy(visible = false) else it
            },
        )
        val html = anime.copy(
            id = "u2", name = "我的网页", builtin = false, assetPath = "", html = "<p>{{name}}</p>",
        ).normalized()
        val original = Loaded(builtins + custom + html, html.id).without(setOf(neon.id))
        val json = DetailPageTemplateConfig.encodeBackup(original)
        assertFalse(json.contains(anime.id))
        assertFalse(json.contains("assetPath"))
        val restored = DetailPageTemplateConfig.parseBackup(json, builtins)
        assertEquals(original, restored.restoreOnto(null))
    }

    @Test
    fun `合并保留本机激活和删除记录且同名同ID异内容并存并可重复恢复`() = runTest {
        val native = DetailPageTemplateConfig.builtinComposeTemplates("经典", "MD3版")
        val anime = DetailPageTemplate(
            id = "builtin_html_anime", name = "动漫风", builtin = true, type = DetailTemplateType.HTML,
        )
        val neon = anime.copy(id = "builtin_html_neon", name = "霓虹风")
        val localCopy = native.last().copy(id = "u1", name = "排版", builtin = false)
        val remoteCopy = localCopy.copy(coverWidth = 80)
        val other = remoteCopy.copy(id = "u2", name = "排版_1", coverWidth = 90)
        val local = Loaded(native + anime + localCopy, localCopy.id, setOf(neon.id))
        val backup = Loaded(native + neon + remoteCopy + other, neon.id, setOf(anime.id))
        val merged = backup.restoreOnto(local)
        assertEquals(local.templates, merged.templates.take(local.templates.size))
        assertEquals(local.activeId, merged.activeId)
        assertEquals(local.deletedBuiltinHtmlIds, merged.deletedBuiltinHtmlIds)
        val added = merged.templates.takeLast(2)
        assertEquals(80, added.first().coverWidth)
        assertTrue(added.first().id != localCopy.id)
        assertEquals("排版_2", added.first().name)
        assertEquals(other, added.last())
        assertEquals(merged, backup.restoreOnto(merged))
        assertEquals(backup, backup.restoreOnto(null))
    }

    @Test
    fun `损坏模板不能按默认配置覆盖本机`() = runTest {
        val native = DetailPageTemplateConfig.builtinComposeTemplates("经典", "MD3版")
        val custom = native.first().copy(id = "u1", name = "自定义", builtin = false)
        val valid = DetailPageTemplateConfig.encodeBackup(Loaded(native + custom, native.first().id))
        val invalid = listOf(
            "[]", "{}", """{"templates":[],"activeId":"missing"}""",
            """{"templates":[],"activeId":"builtin_max","deletedBuiltinHtmlIds":["builtin_md3"]}""",
            valid.replace("u1", "builtin_forged"), valid.replace("COMPOSE", "HTML"),
            valid.replace("自定义", " "), valid.dropLast(1),
        )
        invalid.forEach { json ->
            val error = runCatching { DetailPageTemplateConfig.parseBackup(json, native) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
        }
    }
}
