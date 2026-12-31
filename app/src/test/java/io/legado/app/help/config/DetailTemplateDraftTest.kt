package io.legado.app.help.config

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DetailTemplateDraftTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun draftRoundtripDoesNotChangeTheAppliedConfigAndClearChecksTheSessionToken() {
        val file = folder.newFile("draft.json").apply { delete() }
        val store = DetailTemplateDraftStore(file)
        val base = DetailPageTemplate(id = "u-draft", name = "模板")
        val draft = DetailTemplateDraft("session", base, base.copy(nameFontSize = 24), base)
        store.write(draft)
        assertEquals(draft, store.read())
        assertTrue(draft.dirty)
        store.clear("another-session")
        assertEquals(draft, store.read())
        store.clear(draft.token)
        assertNull(store.read())
    }

    @Test
    fun olderDraftWithoutNewLayoutFieldsStillRestoresTheOriginalSnapshot() {
        val file = folder.newFile("old-draft.json")
        val base = DetailPageTemplate(id = "u-old", name = "旧草稿")
        val draft = DetailTemplateDraft("old-session", base, base.copy(nameFontSize = 25), base)
        val store = DetailTemplateDraftStore(file)
        store.write(draft)
        val root = io.legado.app.utils.GSON.fromJson(file.readText(), com.google.gson.JsonObject::class.java)
        listOf("initial", "value", "expected").forEach { field ->
            val entry = root.getAsJsonObject(field)
            listOf("classicCoverWidth", "horizontalPadding", "sectionSpacing", "introLineSpacing").forEach(entry::remove)
        }
        file.writeText(root.toString())
        assertEquals(draft, store.read())
    }
}
