package io.legado.app.ui.about

import io.legado.app.help.update.AppUpdate.UpdateInfo
import io.legado.app.ui.about.UpdateDialogUiState.Details
import io.legado.app.ui.about.UpdateDialogUiState.Loading
import io.legado.app.ui.about.UpdateDialogUiState.Packages
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class UpdateDialogUiStateTest {
    private val variants = listOf(
        UpdateInfo("3.26.120912", "", "https://example.org/a.apk", "a.apk"),
        UpdateInfo("3.26.120912", "", "https://example.org/b.apk", "b.apk"),
    )

    @Test
    fun `超长正文或附件列表不能直接进入弹窗参数和恢复状态`() {
        assertEquals(true, UpdateDialogPayload.inlineBody("短说明"))
        assertEquals(false, UpdateDialogPayload.inlineBody("长".repeat(32_001)))
        assertEquals(true, UpdateDialogPayload.inlineVariants(variants))
        assertEquals(false, UpdateDialogPayload.inlineVariants(List(500) { variants.first() }))
        val longUrl = variants.first().copy(downloadUrl = "a".repeat(4096))
        assertEquals(false, UpdateDialogPayload.inlineVariants(List(8) { longUrl }))
        val longNotes = variants.last().copy(updateLog = "b".repeat(32_001))
        assertEquals(false, UpdateDialogPayload.inlineVariants(listOf(longNotes)))
    }

    @Test
    fun `手动检查带有列表时直接打开并在返回详情后复用附件`() = runTest {
        val details = UpdateDialogUiState.restore(variants, listWasOpen = false) as Details
        val list = details.openPackages() as Packages
        assertSame(variants, list.variants)
        assertEquals(details, list.backToDetails())
        assertEquals(list, list.backToDetails().openPackages())
    }

    @Test
    fun `无缓存时按需加载且空结果回到可重试的详情`() = runTest {
        assertSame(Loading, Details().openPackages())
        val empty = Loading.complete(emptyList()) as Details
        assertSame(Loading, empty.openPackages())
        val list = Loading.complete(variants) as Packages
        assertEquals(list, list.backToDetails().openPackages())
    }

    @Test
    fun `恢复已打开的列表时保留所有选项且缺少数据时不显示空弹窗`() = runTest {
        val list = UpdateDialogUiState.restore(variants, listWasOpen = true) as Packages
        assertEquals(variants, list.variants)
        assertEquals(Details(), UpdateDialogUiState.restore(emptyList(), listWasOpen = true))
    }
}
