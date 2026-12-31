package io.legado.app.ui.book.info.html

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import com.bumptech.glide.Glide
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.webView.WebViewPool
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.utils.setDarkeningAllowed
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * 一份文档独占一个 WebView，不复用已注入书源权限的简介 WebView。
 * 换模板或换书由组合释放旧实例；首次加载期间仅保留最后一次增量快照。
 */
internal class BookInfoHtmlRenderer(
    private val lifecycle: Lifecycle,
    handler: BookInfoHtmlPageHandler?,
    private val onRenderError: () -> Unit,
) {
    private var webView: WebView? = null
    private var released = false
    private var failed = false
    private var loading = false
    private var ready = false
    private var pending: String? = null
    private var touchTime: Long? = null
    private val bridge = handler?.let { BookInfoHtmlBridge(it, ::acceptAction) }

    // 只处理前台页面最近一次触摸触发的操作，不允许加载脚本自动改书架。
    private fun acceptAction(): Boolean {
        val time = touchTime ?: return false
        touchTime = null
        return !released && !failed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            SystemClock.elapsedRealtime() - time < 1500L
    }

    private data class Cover(val path: String, val origin: String?, val url: String)
    @Volatile private var cover: Cover? = null
    private var coverVersion = 0

    /** 仅向文档提供当前封面的虚拟地址，不传本地路径，也不按网页传来的文件名读取。 */
    fun coverUrl(path: String?, origin: String?): String {
        if (path.isNullOrBlank()) {
            cover = null
            return ""
        }
        val previous = cover
        if (previous != null && previous.path == path && previous.origin == origin) return previous.url
        val url = "${BASE_URL}cover/${++coverVersion}"
        cover = Cover(path, origin, url)
        return url
    }

    // WebView 资源线程；使用现有图片加载器的来源参数和缓存，不再另写 PNG 缓存。
    private fun coverResponse(image: Cover): WebResourceResponse? = runCatching {
        val request = ImageLoader.loadBitmap(appCtx, image.path)
        image.origin?.let { request.set(OkHttpModelLoader.sourceOriginOption, it) }
        val target = request.fitCenter().submit(512, 768)
        try {
            val bytes = ByteArrayOutputStream()
            val bitmap = target.get(15, TimeUnit.SECONDS)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            WebResourceResponse("image/png", null, bytes.toByteArray().inputStream()).apply {
                responseHeaders = mapOf("Cache-Control" to "no-store")
            }
        } finally {
            Glide.with(appCtx).clear(target)
        }
    }.getOrNull()

    @android.annotation.SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun attach(container: FrameLayout) {
        if (released || failed || webView != null) return
        try {
            val view = WebView(container.context)
            WebViewPool.registerExternalWebView()
            webView = view
            // 池可能在此页面创建前已暂停全局定时器，onResume 本身不会恢复。
            view.resumeTimers()
            view.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setDarkeningAllowed(AppConfig.isNightTheme)
            }
            bridge?.let { view.addJavascriptInterface(it, BRIDGE_NAME) }
            view.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> touchTime = SystemClock.elapsedRealtime()
                    MotionEvent.ACTION_CANCEL -> touchTime = null
                }
                false
            }
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (request.url.host != "detail.invalid") return null
                    val current = cover
                    if (current != null && request.url.toString() == current.url) {
                        coverResponse(current)?.let { return it }
                    }
                    return WebResourceResponse("text/plain", "utf-8", null)
                }

                // 不允许任意外部文档接管带原生操作的窗口。旧签名覆盖 API 23。
                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                    !url.startsWith("$BASE_URL#")

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !request.url.toString().startsWith("$BASE_URL#")

                override fun onPageFinished(view: WebView, url: String?) {
                    if (released || failed || !loading) return
                    ready = true
                    pending?.let { updateBookData(it) }
                    pending = null
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) reportRenderError(container)
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // 进程丢失的实例不可再调用 onPause/stopLoading 等常规方法。
                    if (webView === view) unregisterWebView()
                    container.removeView(view)
                    view.destroy()
                    reportRenderError(container)
                    return true
                }
            }
            container.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } catch (_: Exception) {
            unregisterWebView()?.let { view ->
                runCatching {
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.removeJavascriptInterface(BRIDGE_NAME)
                    view.destroy()
                }
            }
            reportRenderError(container)
        }
    }

    private fun reportRenderError(container: FrameLayout) {
        if (released || failed) return
        failed = true
        container.post { if (!released) onRenderError() }
    }

    /** 首次装配与数据更新共用一个协程，避免首帧更新在 loadData 返回前丢失。 */
    suspend fun render(template: DetailPageTemplate, buildData: suspend () -> JSONObject) {
        val view = webView ?: return
        if (released || failed) return
        try {
            val data = buildData()
            if (loading) {
                val json = encodeForScript(data)
                if (ready) updateBookData(json) else pending = json
                return
            }
            val html = requireNotNull(DetailPageTemplateConfig.loadTemplateHtml(template))
            val page = assemblePage(html, data)
            loading = true
            view.loadDataWithBaseURL(BASE_URL, page, "text/html", "utf-8", null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (!failed && !released) {
                failed = true
                onRenderError()
            }
        }
    }

    private fun updateBookData(json: String) {
        webView?.evaluateJavascript(
            "(function(){var d=$json;window.bookData=d;" +
                "if(typeof window.onBookDataChanged==='function'){window.onBookDataChanged(d);}})();",
            null,
        )
    }

    fun pause() {
        touchTime = null
        webView?.onPause()
    }

    fun resume() { webView?.onResume() }

    fun release() {
        released = true
        bridge?.clearPending()
        cover = null
        pending = null
        unregisterWebView()?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.removeJavascriptInterface(BRIDGE_NAME)
            view.stopLoading()
            view.destroy()
        }
    }

    // 先清除所有权并注销，再执行可能失败的原生清理，避免漏记或重复注销。
    private fun unregisterWebView(): WebView? {
        val view = webView ?: return null
        webView = null
        WebViewPool.unregisterExternalWebView()
        return view
    }

    private fun assemblePage(rawHtml: String, bookData: JSONObject): String {
        val html = replacePlaceholders(rawHtml, bookData)
        val policy = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; " +
            "script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src https: data:; " +
            "frame-src 'self'; base-uri 'none'; form-action 'none'\">"
        val insertion = HEAD.find(html)?.range?.last?.plus(1) ?: 0
        // 书源按钮在清理后只剩文字和引用，跨页更新后仍由同一个监听器处理。
        val buttons = if (bridge == null) "" else """
            <script>document.addEventListener('click', function(e) {
              var el = e.target;
              if (!e.isTrusted || el.tagName !== 'BUTTON') return;
              var ref = el.getAttribute('data-detail-button');
              if (ref) window.AppBookInfo.onButtonClick(el.textContent, ref);
            });</script>
        """.trimIndent()
        val bootstrap = policy + buildThemeCss() + buildDataScript(bookData) + buttons
        return StringBuilder(html).insert(insertion, bootstrap).toString()
    }

    /**
     * `{{key}}` 纯文本替换：单次正则扫描（避免替换结果被二次替换），
     * 字符串 HTML 转义、数组以 ", " 连接、对象原样 JSON；未提供的 key 保留字面量。
     */
    private fun replacePlaceholders(html: String, bookData: JSONObject): String =
        PLACEHOLDER_REGEX.replace(html) { match ->
            val key = match.groupValues[1]
            when (val value = bookData.opt(key)) {
                null, JSONObject.NULL -> match.value
                is JSONArray -> (0 until value.length())
                    .joinToString(", ") { escapeHtml(value.optString(it)) }
                is JSONObject -> escapeHtml(value.toString())
                else -> escapeHtml(value.toString())
            }
        }

    /** 主题 CSS 变量：与 ThemeStore/LegadoTheme 同源取色，模板可用可不用 */
    private fun buildThemeCss(): String {
        val context = appCtx
        fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)
        return "<style id=\"app-theme-vars\">:root{" +
            "--app-primary:${hex(ThemeStore.primaryColor(context))};" +
            "--app-accent:${hex(ThemeStore.accentColor(context))};" +
            "--app-background:${hex(ThemeStore.backgroundColor(context))};" +
            "--app-surface:${hex(ThemeStore.bottomBackground(context))};" +
            "--app-text:${hex(ThemeStore.textColorPrimary(context))};" +
            "--app-text-secondary:${hex(ThemeStore.textColorSecondary(context))};" +
            "}</style>"
    }

    /** window.bookData 初始注入（模板在 load 后即可同步读取） */
    private fun buildDataScript(bookData: JSONObject): String =
        "<script id=\"app-book-data\">window.bookData=${encodeForScript(bookData)};</script>"

    /**
     * 把 JSON 编码为可安全嵌入 JS/HTML 的文本：`<` 转 `\u003c` 防止远程书目
     * 字段中的 `</script>` 提前闭合脚本注入任意 JS（并注意行分隔符转义）。
     */
    private fun encodeForScript(data: JSONObject): String = data.toString()
        .replace("<", "\\u003c")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private companion object {
        const val BASE_URL = "https://detail.invalid/"
        val HEAD = Regex("""<head(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)

        /** JS 桥对象名：模板内经 window.AppBookInfo 调用宿主能力 */
        const val BRIDGE_NAME = "AppBookInfo"

        /** 占位符正则：{{key}}，key 仅字母数字下划线 */
        val PLACEHOLDER_REGEX = Regex("\\{\\{([A-Za-z0-9_]+)\\}\\}")
    }
}
