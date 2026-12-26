package io.legado.app.help

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.ui.login.SourceLoginJsExtensions
import org.junit.Assert.assertEquals
import org.junit.Test

class JsShowBrowserTest {
    private fun callFromRule(bridge: JsExtensions) {
        val scope = ScriptBindings().apply { this["java"] = bridge }
        RhinoScriptEngine.eval(
            """
            java.showBrowser('https://example.org/');
            java.showBrowser('https://example.org/', '<p>公告</p>');
            java.showBrowser('https://example.org/', null, 'ready()');
            java.showBrowser('https://example.org/', '<p>公告</p>', 'ready()', '{"heightPercentage":0.5}');
            """.trimIndent(),
            scope,
            null,
        )
    }

    @Test
    fun ordinaryRuleAcceptsAllAritiesWithoutASource() {
        // 没有关联源时四种调用都应直接返回，而不是抛出找不到方法或窗口的异常。
        callFromRule(AnalyzeRule())
    }

    @Test
    fun shortCallsReachTheSameOverrideAsTheFullCall() {
        val probe = BrowserProbe()
        callFromRule(probe)
        val url = "https://example.org/"
        assertEquals(
            listOf(
                listOf(url, null, null, null),
                listOf(url, "<p>公告</p>", null, null),
                listOf(url, null, "ready()", null),
                listOf(url, "<p>公告</p>", "ready()", """{"heightPercentage":0.5}"""),
            ),
            probe.calls,
        )
    }

    @Test
    fun popupCacheUsesTheSourceNamespaceWithoutChangingTheGlobalCache() {
        val first = SourceWebCacheManager("book")
        val second = SourceWebCacheManager("rss")
        val key = "showBrowser.notice"
        try {
            WebCacheManager.putMemory(key, "global")
            first.putMemory(key, "first")
            second.putMemory(key, "second")
            assertEquals("first", WebCacheManager.getFromMemory("v_book_$key"))
            first.deleteMemory(key)
            assertEquals(null, first.getFromMemory(key))
            assertEquals("second", second.getFromMemory(key))
            assertEquals("global", WebCacheManager.getFromMemory(key))
        } finally {
            first.deleteMemory(key)
            second.deleteMemory(key)
            WebCacheManager.deleteMemory(key)
        }
    }

    // 与离线段评取址一样，只覆盖四参入口，不能因为省略参数而打开真正的窗口。
    class BrowserProbe : SourceLoginJsExtensions(null, null) {
        val calls = mutableListOf<List<String?>>()

        override fun showBrowser(url: String, html: String?, preloadJs: String?, config: String?) {
            calls.add(listOf(url, html, preloadJs, config))
        }
    }
}
