package io.legado.app.ui.config.detailpage

import android.app.Application
import android.util.Log
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.classicTemplate
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class DetailTemplateTransferViewModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private val application = mockk<Application>(relaxed = true)
    private val base = classicTemplate("经典")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { application.cacheDir } returns folder.root
        mockkObject(DetailPageTemplateConfig)
        mockkStatic(Log::class)
        every { Log.e(any(), any(), any<Throwable>()) } returns 0
        every { DetailPageTemplateConfig.templates() } returns listOf(base)
        every { DetailPageTemplateConfig.activeId() } returns base.id
        every { DetailPageTemplateConfig.importSingleTemplate(any()) } just Runs
        every { DetailPageTemplateConfig.exportSingleTemplate(any()) } returns "{\"format\":\"test\"}"
    }

    @After
    fun tearDown() { unmockkAll(); Dispatchers.resetMain() }

    @Test
    fun repeatedImportIsGuardedAndDoesNotApplyAnything() = runTest(dispatcher) {
        val vm = DetailPageManageViewModel(application)
        val reads = AtomicInteger()
        vm.importTemplate { reads.incrementAndGet(); "synthetic-json" }
        vm.importTemplate { error("duplicate import") }
        assertTrue(vm.transferBusy.value)
        vm.transferBusy.first { !it }
        assertEquals(1, reads.get())
        verify(exactly = 1) { DetailPageTemplateConfig.importSingleTemplate("synthetic-json") }
        verify(exactly = 0) { DetailPageTemplateConfig.applyTemplate(any()) }
    }

    @Test
    fun exportRemainsBusyUntilTheFilePickerReturns() = runTest(dispatcher) {
        val vm = DetailPageManageViewModel(application)
        vm.exportTemplate(base.id)
        val event = vm.events.first { it is DetailPageEvent.ExportFile } as DetailPageEvent.ExportFile
        assertEquals("{\"format\":\"test\"}", event.file.readText())
        assertTrue(vm.transferBusy.value)
        vm.exportTemplate(base.id)
        verify(exactly = 1) { DetailPageTemplateConfig.exportSingleTemplate(base.id) }
        vm.finishExport()
        assertFalse(vm.transferBusy.value)
    }

    @Test
    fun failedReadReleasesTheImportGuardWithoutWritingAnything() = runTest(dispatcher) {
        val vm = DetailPageManageViewModel(application)
        vm.importTemplate { throw IllegalStateException("synthetic read failure") }
        vm.transferBusy.first { !it }
        verify(exactly = 0) { DetailPageTemplateConfig.importSingleTemplate(any()) }
    }
}
