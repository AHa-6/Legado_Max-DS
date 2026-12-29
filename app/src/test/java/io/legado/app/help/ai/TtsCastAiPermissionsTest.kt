package io.legado.app.help.ai

import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.domain.model.TtsCastAiMode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 与生产共用决策、登记和撤销；仅使用内存偏好与假目标。 */
class TtsCastAiPermissionsTest {
    private val values = mutableMapOf<String, String?>()
    private var target = "recipient-a"
    private fun permissions() = TtsCastAiPermissions(values::get, { key, value -> values[key] = value }, { target })

    @Test fun `无记录和损坏记录拒绝授权且不会改写旧偏好`() {
        val permissions = permissions()
        val off = permissions.snapshot("Aa")
        assertEquals(TtsCastAiMode.OFF, off.mode)
        assertTrue(values.isEmpty())
        val grant = permissions.select("Aa", TtsCastAiMode.AUTO, off)
        assertEquals(grant, this.permissions().snapshot("Aa"))
        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertEquals(TtsCastAiMode.OFF, permissions.snapshot("BB").mode)
        assertFalse(values.values.single().orEmpty().contains(target))
        values[values.keys.single()] = "auto"
        assertEquals(TtsCastAiMode.OFF, permissions.snapshot("Aa").mode)
    }

    @Test fun `选择必须对应页面显示的目标而禁用不要求模型可用`() {
        val permissions = permissions()
        val shown = permissions.snapshot("book")
        permissions.select("book", TtsCastAiMode.AUTO, shown)
        target = "recipient-b"
        assertEquals(TtsCastAiMode.OFF, permissions.snapshot("book").mode)
        assertTrue(runCatching { permissions.select("book", TtsCastAiMode.AUTO, shown) }.isFailure)
        target = ""
        permissions.select("book", TtsCastAiMode.OFF, shown)
        target = "recipient-a"
        assertEquals(TtsCastAiMode.OFF, permissions.snapshot("book").mode)
    }

    @Test fun `换接收方与返回旧模型不自动恢复权限`() {
        val permissions = permissions()
        val first = permissions.select("book", TtsCastAiMode.AUTO, permissions.snapshot("book"))
        target = "recipient-b-v2"
        assertFalse(permissions.isCurrent("book", first))
        target = "recipient-a-v3"
        assertEquals(TtsCastAiMode.OFF, permissions.snapshot("book").mode)
    }

    @Test fun `实际接收端和模型变化需要重选而改显示名不需要`() {
        val model = AiModelConfig("stable", modelId = "v1")
        val provider = AiProviderConfig("p", baseUrl = "https://one.invalid", models = listOf(model))
        val ref = AiModelRef("p", "stable")
        val original = castRecipient(ref, provider)
        assertNotEquals(original, castRecipient(ref, provider.copy(baseUrl = "https://two.invalid")))
        assertNotEquals(original, castRecipient(ref, provider.copy(models = listOf(model.copy(modelId = "v2")))))
        assertEquals(original, castRecipient(ref, provider.copy(name = "改名")))
    }

    @Test fun `收紧时取消同书活动任务和等待者而不影响其他书且重授后旧票仍无效`() = runTest {
        val permissions = permissions()
        fun grant(book: String) = permissions.select(book, TtsCastAiMode.AUTO, permissions.snapshot(book))
        val first = grant("a")
        val second = grant("b")
        fun watch(book: String) = launch(start = CoroutineStart.UNDISPATCHED) {
            permissions.whileGranted<Unit>(book, if (book == "a") first else second) { awaitCancellation() }
        }
        val running = watch("a")
        val queued = watch("a")
        val unrelated = watch("b")
        try {
            permissions.select("a", TtsCastAiMode.MANUAL, first)
            testScheduler.runCurrent()
            assertTrue(running.isCancelled && queued.isCancelled)
            assertTrue(unrelated.isActive)
            assertNotEquals(first, grant("a"))
            var sent = false
            permissions.whileGranted("a", first) { sent = true }
            assertFalse(sent)
            permissions.cancelAll()
            testScheduler.runCurrent()
            assertTrue(unrelated.isCancelled)
        } finally {
            running.cancel(); queued.cancel(); unrelated.cancel()
        }
    }
}
