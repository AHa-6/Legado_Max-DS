package io.legado.app.ui.config.detailpage

import android.app.Application
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateEditConflict
import io.legado.app.help.config.DetailTemplatePreview
import io.legado.app.help.config.classicTemplate
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 仅校验编辑状态流；不启动 Activity、WebView 或真实书籍读取。 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailTemplateEditViewModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private val application = mockk<Application>(relaxed = true)
    private val base = classicTemplate("经典").copy(id = "u-test", name = "我的模板", builtin = false)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { application.filesDir } returns folder.root
        every { application.getString(any(), *anyVararg()) } returns "模板副本"
        mockkObject(DetailPageTemplateConfig, DetailTemplatePreview)
        every { DetailPageTemplateConfig.loadTemplates() } returns listOf(base)
        every { DetailPageTemplateConfig.getTemplateById(base.id) } returns base
        every { DetailPageTemplateConfig.saveEdited(any(), any()) } just Runs
        every { DetailTemplatePreview.put(any()) } returns "preview-key"
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun dirtyExitCanKeepAndRecoverTheSameDraft() = runTest(dispatcher) {
        val first = DetailTemplateEditViewModel(application)
        first.openNative(base, creating = false)
        ready(first)
        first.updateDraft { it.copy(nameFontSize = 25) }
        first.requestClose()
        assertEquals(DetailTemplateDialog.EXIT, first.uiState.value.dialog)
        first.choose(DetailTemplateChoice.KEEP_EXIT)
        first.uiState.first { it.draft == null && !it.busy }
        assertNull(first.uiState.value.draft)
        val reopened = DetailTemplateEditViewModel(application)
        reopened.openNative(base, creating = false)
        ready(reopened)
        assertEquals(DetailTemplateDialog.RECOVERY, reopened.uiState.value.dialog)
        reopened.choose(DetailTemplateChoice.RECOVER)
        assertEquals(25, reopened.uiState.value.draft?.value?.nameFontSize)
        verify(exactly = 0) { DetailPageTemplateConfig.saveEdited(any(), any()) }
    }

    @Test
    fun repeatedSaveOnlyWritesOnceAndUsesTheOriginalSnapshot() = runTest(dispatcher) {
        val editor = DetailTemplateEditViewModel(application)
        editor.openNative(base, creating = false)
        ready(editor)
        editor.updateDraft { it.copy(nameFontSize = 26) }
        editor.save()
        editor.save()
        assertTrue(editor.uiState.value.busy)
        editor.uiState.first { it.draft == null && !it.busy }
        verify(exactly = 1) {
            DetailPageTemplateConfig.saveEdited(match { it.id == base.id && it.nameFontSize == 26 }, base)
        }
        assertNull(editor.uiState.value.draft)
    }

    @Test
    fun conflictPreservesDraftAndPreviewNeverSavesOrAppliesTheTemplate() = runTest(dispatcher) {
        val editor = DetailTemplateEditViewModel(application)
        editor.openNative(base, creating = false)
        ready(editor)
        editor.updateDraft { it.copy(nameFontSize = 23) }
        editor.preview()
        ready(editor)
        verify(exactly = 1) { DetailTemplatePreview.put(match { it.nameFontSize == 23 }) }
        verify(exactly = 0) { DetailPageTemplateConfig.saveEdited(any(), any()) }
        every { DetailPageTemplateConfig.saveEdited(any(), any()) } throws DetailTemplateEditConflict()
        editor.save()
        editor.uiState.first { it.dialog == DetailTemplateDialog.CONFLICT }
        assertEquals(DetailTemplateDialog.CONFLICT, editor.uiState.value.dialog)
        assertEquals(23, editor.uiState.value.draft?.value?.nameFontSize)
        verify(exactly = 0) { DetailPageTemplateConfig.applyTemplate(any()) }
    }
    @Test
    fun `HTML辅助切组和返回不改草稿且不保存或应用`() = runTest(dispatcher) {
        val html = base.copy(type = DetailTemplateType.HTML, html = "<p>{{name}}</p>")
        every { DetailPageTemplateConfig.getTemplateById(base.id) } returns html
        coEvery { DetailPageTemplateConfig.loadTemplateHtml(html) } returns html.html
        val editor = DetailTemplateEditViewModel(application)
        editor.openHtml(base.id, null)
        ready(editor)
        val original = editor.uiState.value.draft
        editor.showHtmlAssist()
        assertEquals(DetailHtmlAssistCategory.FIELDS, editor.uiState.value.htmlAssist)
        editor.selectHtmlAssist(DetailHtmlAssistCategory.THEME)
        assertEquals(DetailHtmlAssistCategory.THEME, editor.uiState.value.htmlAssist)
        editor.save()
        editor.preview()
        assertFalse(editor.uiState.value.busy)
        editor.requestClose()
        assertNull(editor.uiState.value.htmlAssist)
        assertEquals(original, editor.uiState.value.draft)
        assertNull(editor.uiState.value.dialog)
        verify(exactly = 0) { DetailPageTemplateConfig.saveEdited(any(), any()) }
        verify(exactly = 0) { DetailPageTemplateConfig.applyTemplate(any()) }
        verify(exactly = 0) { DetailTemplatePreview.put(any()) }
    }

    @Test
    fun `原生编辑和退出确认期间不能打开HTML辅助`() = runTest(dispatcher) {
        val editor = DetailTemplateEditViewModel(application)
        editor.openNative(base, creating = false)
        ready(editor)
        editor.showHtmlAssist()
        assertNull(editor.uiState.value.htmlAssist)
        val html = base.copy(type = DetailTemplateType.HTML, html = "<p>{{name}}</p>")
        every { DetailPageTemplateConfig.getTemplateById(base.id) } returns html
        coEvery { DetailPageTemplateConfig.loadTemplateHtml(html) } returns html.html
        val htmlEditor = DetailTemplateEditViewModel(application)
        htmlEditor.openHtml(base.id, null)
        ready(htmlEditor)
        htmlEditor.updateDraft { it.copy(html = it.html + "<p>编辑</p>") }
        htmlEditor.requestClose()
        htmlEditor.showHtmlAssist()
        assertEquals(DetailTemplateDialog.EXIT, htmlEditor.uiState.value.dialog)
        assertNull(htmlEditor.uiState.value.htmlAssist)
    }

    @Test
    fun `插入关闭辅助后仍走草稿及未保存预览不应用模板`() = runTest(dispatcher) {
        val html = base.copy(type = DetailTemplateType.HTML, html = "<p>原文</p>")
        every { DetailPageTemplateConfig.getTemplateById(base.id) } returns html
        coEvery { DetailPageTemplateConfig.loadTemplateHtml(html) } returns html.html
        val editor = DetailTemplateEditViewModel(application)
        editor.openHtml(base.id, null)
        ready(editor)
        editor.showHtmlAssist()
        editor.dismissHtmlAssist()
        val inserted = insertDetailHtmlSnippet(
            androidx.compose.ui.text.input.TextFieldValue(html.html, androidx.compose.ui.text.TextRange(3)),
            "{{name}}",
        )
        editor.updateDraft { it.copy(html = inserted.text) }
        assertTrue(requireNotNull(editor.uiState.value.draft).dirty)
        assertEquals("<p>{{name}}原文</p>", editor.uiState.value.draft?.value?.html)
        editor.preview()
        ready(editor)
        verify(exactly = 1) { DetailTemplatePreview.put(match { it.html == inserted.text }) }
        verify(exactly = 0) { DetailPageTemplateConfig.saveEdited(any(), any()) }
        verify(exactly = 0) { DetailPageTemplateConfig.applyTemplate(any()) }
    }

    // IO 任务不在测试调度器中；等待状态断言，而不是用 advanceUntilIdle 猜它已完成。
    private suspend fun ready(editor: DetailTemplateEditViewModel) {
        editor.uiState.first { !it.loading && !it.busy && it.draft != null }
    }
}
