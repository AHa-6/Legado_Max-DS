package io.legado.app.help.source

import io.legado.app.help.CacheManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExploreSourceCacheTest {
    @Test
    fun sameKeyBelongsToItsSourceAndDoesNotReplaceGlobalData() {
        val first = ExploreSourceCache("sourceA")
        val second = ExploreSourceCache("sourceB")
        val key = "explore.filter.test"
        try {
            CacheManager.putMemory(key, "global")
            first.putMemory(key, "hot")
            second.putMemory(key, "new")
            assertEquals("hot", CacheManager.getFromMemory("v_sourceA_$key"))
            first.deleteMemory(key)
            assertNull(first.getFromMemory(key))
            assertEquals("new", second.getFromMemory(key))
            assertEquals("global", CacheManager.getFromMemory(key))
        } finally {
            first.deleteMemory(key)
            second.deleteMemory(key)
            CacheManager.deleteMemory(key)
        }
    }
}
