package io.legado.app.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceCacheKeyTest {

    @Test
    fun `source keys use the existing source variable namespace`() {
        assertEquals("v_source-a_token", SourceCacheKey.scoped("source-a", "token"))
    }

    @Test
    fun `blank source key has no scoped key`() {
        assertNull(SourceCacheKey.scoped("", "token"))
        assertNull(SourceCacheKey.scoped(null, "token"))
    }
}
