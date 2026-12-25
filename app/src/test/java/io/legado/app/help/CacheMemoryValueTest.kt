package io.legado.app.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheMemoryValueTest {

    @Test
    fun `permanent value does not expire`() {
        assertFalse(MemoryCacheValue("value", 0L).isExpired(100L))
    }

    @Test
    fun `long TTL converts seconds without integer overflow`() {
        assertEquals(0L, cacheDeadline(1_000L, 0))
        assertEquals(2_592_001_000L, cacheDeadline(1_000L, 30 * 24 * 3600))
    }

    @Test
    fun `value expires at its deadline`() {
        val value = MemoryCacheValue("value", 200L)
        assertFalse(value.isExpired(199L))
        assertTrue(value.isExpired(200L))
        assertTrue(value.isExpired(201L))
    }
}
