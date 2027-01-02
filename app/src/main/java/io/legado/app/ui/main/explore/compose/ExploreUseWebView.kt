package io.legado.app.ui.main.explore.compose

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.collection.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookSource
import io.legado.app.help.WebCacheManager
import io.legado.app.help.source.ExploreSourceCache
import io.legado.app.help.webView.ExploreWebViewStartup
import io.legado.app.help.webView.Scope
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.buildUseWebInjection
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebViewPool
import io.legado.app.help.webView.WebViewPool.currentInlineContentGeneration
import io.legado.app.help.webView.WebViewPool.installInlineContentRefitOnTouch
import io.legado.app.help.webView.WebViewPool.prepareForInlineContent
import io.legado.app.help.webView.WebViewPool.scheduleInlineContentFit
import io.legado.app.lib.theme.accentColor
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.activity
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.openUrl
import io.legado.app.utils.startActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val TAG = "AppTag.ExploreUseWeb"

/**
 * `useweb` 内容的进程内高度缓存。
 *
 * 行被回收后再回来时先用上次测出的高度占位，避免内容从占位高度跳到真实高度的闪动。
 * 键由书源 URL + 内容 + infoMap 上下文 + 页码签名得到（见 [buildExploreUseWebLayoutKey]）。
 */
private val exploreWebViewHeightCache = LruCache<String, Int>(99)

/** 发现页单独添加的书源缓存桥，随该容器释放，不改其它内联网页的注入协议。 */
internal val nameSourceCache by lazy { "s$nameCache" }

private data class PreparedWebContent(val html: String, val injection: String, val layoutKey: String)

/** 签名和脚本库可能包含大量文本或需要读磁盘，在 IO 线程拼装一次供首屏和后续注入共用。 */
private fun prepareExploreWebContent(
    payload: String,
    source: BookSource,
    infoMap: Map<String, String>,
): PreparedWebContent? {
    val end = payload.lastIndexOf('<')
    if (end < HTML_KIND_USE_WEB.length) return null
    val html = payload.substring(HTML_KIND_USE_WEB.length, end)
    val stateKey = buildExploreUseWebStateKey(source, html, infoMap)
    val page = infoMap["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val injection = buildString {
        appendLine("try{var globalCache=$nameCache,sourceCache=$nameSourceCache;}catch(e){}")
        appendLine(buildUseWebInjection(source))
        append(buildExploreUseWebPageInjection(stateKey, page))
    }
    return PreparedWebContent(
        wrapExploreUseWebHtml(html, injection), injection, buildExploreUseWebLayoutKey(stateKey, page),
    )
}

// 预热、首次创建的分帧等待都可能跨过 onPause；暂停时不能再创建或加载新页。
private suspend fun Lifecycle.awaitResumed() {
    currentStateFlow.first { it == Lifecycle.State.RESUMED }
}

/** 由 Compose 控制外层可见高度，WebView 保持实测的内容高度，避免两套布局动画互相覆盖。 */
@Composable
internal fun ExploreUseWebContent(
    modifier: Modifier,
    payload: String,
    sourceUrl: String,
    controller: ExploreKindsController,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val density = LocalDensity.current
    val loadingHeight = with(density) { AppDimens.exploreWebLoadingHeight.roundToPx() }
    key(context, lifecycle, controller, payload, sourceUrl, loadingHeight) {
        val container = remember { FrameLayout(context) }
        val height = remember { Animatable(loadingHeight.toFloat()) }
        AndroidView(
            modifier = modifier.fillMaxWidth().height(with(density) { height.value.toDp() }),
            factory = { container },
            onReset = null,
            onRelease = { controller.releaseWebView(it) },
        )
        // 高度动画需要组合提供的帧时钟；离开组合时同时取消准备、分帧等待和动画。
        LaunchedEffect(container) {
            val loading = createLoadingIndicator(context, loadingHeight)
            container.addView(loading)
            try {
                val source = controller.source(sourceUrl)
                val content = source?.let {
                    withContext(IO) {
                        prepareExploreWebContent(payload, it, controller.infoMap(sourceUrl).snapshot())
                    }
                }
                if (source == null || content == null) {
                    height.snapTo(0f)
                    return@LaunchedEffect
                }
                var target = exploreWebViewHeightCache[content.layoutKey]?.takeIf { it > 1 } ?: loadingHeight
                height.snapTo(target.toFloat())
                ExploreWebViewStartup.awaitReady()
                lifecycle.awaitResumed()
                ensureActive()
                val pooled = WebViewPool.acquire(context, Scope.INLINE)
                val view = pooled.realWebView
                var transition: Job? = null
                val renderGone = CompletableDeferred<Unit>()
                fun resize(firstDraw: Boolean) {
                    if (!controller.ownsWebView(container, view)) return
                    val measured = view.layoutParams?.height ?: return
                    if (measured <= 1) return
                    exploreWebViewHeightCache.put(content.layoutKey, measured)
                    if (measured == target) return
                    target = measured
                    transition?.cancel()
                    transition = launch {
                        if (abs(height.value - measured) < 50f) {
                            height.snapTo(measured.toFloat())
                        } else {
                            if (firstDraw) ExploreWebViewStartup.awaitFirstDraw(view)
                            if (controller.ownsWebView(container, view)) {
                                height.animateTo(measured.toFloat(), tween(durationMillis = 200))
                            }
                        }
                    }
                }
                // 新实例在挂载前就登记所有权。等待下一帧时折叠/换源也能完整归还。
                controller.attachWebView(container, pooled) { resize(false) }
                if (pooled.lastUseTime == 0L) {
                    ExploreWebViewStartup.awaitLoadFrame()
                    lifecycle.awaitResumed()
                    ensureActive()
                    if (!controller.ownsWebView(container, view)) return@LaunchedEffect
                }
                bindExploreWebView(
                    container, view, source, content, target, loading, ::resize,
                    onRenderGone = { brokenView ->
                        val discarded = controller.discardWebView(container, brokenView)
                        if (discarded) {
                            transition?.cancel()
                            renderGone.complete(Unit)
                        }
                        discarded
                    },
                )
                // 故障后结束本次装载任务，释放其持有的实例；重新展开/刷新才创建新网页。
                renderGone.await()
                height.snapTo(0f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("发现网页加载失败", e)
                height.snapTo(0f)
            } finally {
                controller.releaseWebView(container)
                container.removeView(loading)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun bindExploreWebView(
    container: FrameLayout,
    webView: WebView,
    source: BookSource,
    content: PreparedWebContent,
    initialHeight: Int,
    loading: ProgressBar,
    onHeightMeasured: (Boolean) -> Unit,
    onRenderGone: (WebView) -> Boolean,
) {
    val activity = container.activity
    prepareForInlineContent(webView, initialHeight)
    WebViewPool.applyInlineContentHardwareLayer(webView)
    webView.visibility = View.INVISIBLE
    webView.webViewClient = ExploreInlineWebViewClient(
        container, activity, content.injection, loading, currentInlineContentGeneration(webView), onHeightMeasured,
        onRenderGone,
    )
    installInlineContentRefitOnTouch(webView) { onHeightMeasured(false) }
    webView.addJavascriptInterface(WebCacheManager, nameCache)
    webView.addJavascriptInterface(ExploreSourceCache(source.getKey()), nameSourceCache)
    webView.addJavascriptInterface(source, nameSource)
    webView.addJavascriptInterface(WebJsExtensions(source, activity, webView), nameJava)
    container.addView(webView)
    val baseUrl = source.bookSourceUrl.takeIf { it.startsWith("http", true) }
    webView.loadDataWithBaseURL(baseUrl, content.html, "text/html", "utf-8", baseUrl)
}

private fun createLoadingIndicator(context: Context, heightPx: Int): ProgressBar = ProgressBar(context).apply {
    layoutParams = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        heightPx,
        Gravity.CENTER,
    )
    indeterminateTintList = ColorStateList.valueOf(context.accentColor)
}

/** 回调必须同时属于当前代次和当前宿主，池内复用的 WebView 不接收前一页的状态。 */
private class ExploreInlineWebViewClient(
    private val container: FrameLayout,
    private val activity: AppCompatActivity?,
    private val jsStr: String,
    private val loadingIndicator: ProgressBar,
    private val generation: Long,
    private val onHeightMeasured: (Boolean) -> Unit,
    private val onRenderGone: (WebView) -> Boolean,
) : WebViewClient() {
    private var renderProcessGone = false

    private fun isCurrent(webView: WebView): Boolean =
        !renderProcessGone && currentInlineContentGeneration(webView) == generation && webView.parent === container

    // 该回调由 Android 8.0+ 分发；旧系统保留原来的网页装载路径。
    @RequiresApi(Build.VERSION_CODES.O)
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        if (renderProcessGone) return true
        val current = isCurrent(view)
        renderProcessGone = true
        if (onRenderGone(view) && current) {
            loadingIndicator.visibility = View.GONE
            runCatching {
                activity?.findViewById<View>(android.R.id.content)
                    ?.longSnackbar(R.string.explore_web_render_gone)
            }
        }
        val crashed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && detail.didCrash()
        AppLog.put("$TAG: 发现网页渲染进程退出（crashed=$crashed）")
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        if (view == null || !isCurrent(view)) return true
        request?.let {
            val uri = it.url
            return when (uri.scheme) {
                "http", "https" -> false
                "legado", "yuedu" -> {
                    activity?.startActivity<OnLineImportActivity> { data = uri }
                    true
                }

                else -> {
                    activity?.findViewById<View>(android.R.id.content)
                        ?.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                            activity.openUrl(uri)
                        }
                    true
                }
            }
        }
        return true
    }

    private fun injectPageState(webView: WebView, delayedRetries: LongArray = longArrayOf()) {
        if (jsStr.isBlank() || !isCurrent(webView)) return
        webView.evaluateJavascript(jsStr, null)
        delayedRetries.forEach { delayMillis ->
            webView.postDelayed({
                if (!webView.isAttachedToWindow || !isCurrent(webView)) return@postDelayed
                webView.evaluateJavascript(jsStr, null)
            }, delayMillis)
        }
    }

    private fun cacheMeasuredHeight(webView: WebView) {
        if (!isCurrent(webView)) return
        val firstDraw = webView.visibility != View.VISIBLE
        if (firstDraw) {
            loadingIndicator.visibility = View.GONE
            webView.visibility = View.VISIBLE
        }
        onHeightMeasured(firstDraw)
    }

    private fun fitAndCacheHeight(webView: WebView, delayed: Boolean) {
        if (!isCurrent(webView)) return
        if (delayed) {
            scheduleInlineContentFit(webView, { cacheMeasuredHeight(webView) }, longArrayOf(120L, 360L, 720L))
        } else {
            WebViewPool.fitInlineContent(
                webView,
                generation,
                afterLayout = { cacheMeasuredHeight(webView) },
            )
        }
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        view?.let { webView -> injectPageState(webView) }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        view?.let { webView ->
            injectPageState(webView, longArrayOf(120L, 360L))
            fitAndCacheHeight(webView, delayed = false)
            fitAndCacheHeight(webView, delayed = true)
        }
    }
}

// ── 页面状态 / 布局签名（对齐原实现，保证相同书源与上下文复用同一页与同一高度） ──

private fun buildExploreUseWebStateKey(
    source: BookSource?,
    html: String,
    infoMap: Map<String, String>,
): String {
    val contextSignature = buildExploreUseWebContextSignature(infoMap)
    return buildString {
        append("useweb_state_")
        append(source?.bookSourceUrl?.let(MD5Utils::md5Encode16) ?: "default")
        append('_')
        append(MD5Utils.md5Encode16(html))
        append('_')
        append(contextSignature)
    }
}

private fun buildExploreUseWebLayoutKey(stateKey: String, page: Int): String = "${stateKey}_layout_${page.coerceAtLeast(1)}"

/** 上下文签名：排除 `page` 字段后对 infoMap 签名，用于判断"同一份内容的不同上下文" */
private fun buildExploreUseWebContextSignature(infoMap: Map<String, String>): String {
    if (infoMap.isEmpty()) return "default"
    val normalizedContext = infoMap.entries
        .asSequence()
        .filter { (key, _) -> !key.equals("page", ignoreCase = true) }
        .sortedBy { it.key }
        .joinToString("&") { (key, value) -> "$key=$value" }
    return if (normalizedContext.isBlank()) {
        "default"
    } else {
        MD5Utils.md5Encode16(normalizedContext)
    }
}

/**
 * 注入 `page` 属性的读写能力，让书源脚本里的分页状态在 WebView 重载后仍能恢复。
 * 对齐原 `ExploreAdapter.buildExploreUseWebPageInjection`。
 */
private fun buildExploreUseWebPageInjection(pageKey: String, initialPage: Int): String {
    val safePage = initialPage.coerceAtLeast(1)
    val keyJson = GSON.toJson(pageKey)
    return """
        try{
            const __useWebPageKey = $keyJson;
            const __useWebDefaultPage = $safePage;
            const __readUseWebPage = () => {
                const cachedPage = parseInt(cache.getFromMemory(__useWebPageKey), 10);
                return Number.isFinite(cachedPage) && cachedPage > 0 ? cachedPage : __useWebDefaultPage;
            };
            const __writeUseWebPage = value => {
                const nextPage = parseInt(value, 10);
                const safeNextPage = Number.isFinite(nextPage) && nextPage > 0 ? nextPage : __useWebDefaultPage;
                cache.putMemory(__useWebPageKey, String(safeNextPage));
                return safeNextPage;
            };
            Object.defineProperty(window, 'page', {
                configurable: true,
                get() {
                    return __readUseWebPage();
                },
                set(value) {
                    __writeUseWebPage(value);
                }
            });
            if (typeof Element !== 'undefined' && !Object.getOwnPropertyDescriptor(Element.prototype, 'page')) {
                Object.defineProperty(Element.prototype, 'page', {
                    configurable: true,
                    get() {
                        return window.page;
                    },
                    set(value) {
                        window.page = value;
                    }
                });
            }
            if (java && typeof java.open === 'function' && !java.__exploreUseWebPageWrapped) {
                const __rawOpen = java.open.bind(java);
                java.open = function(name, url, title, origin) {
                    if (name === 'explore' && typeof url === 'string') {
                        const match = url.match(/[?&]page=(\d+)/i);
                        if (match) {
                            __writeUseWebPage(parseInt(match[1], 10) + 1);
                        }
                    }
                    return __rawOpen(name, url, title, origin);
                };
                java.__exploreUseWebPageWrapped = true;
            }
        }catch(e){}
    """.trimIndent()
}

/**
 * 包装 useweb 的 HTML：透明背景 + 注入脚本。
 *
 * 透明背景是必须的——发现页的壁纸由主界面承载，WebView 自己画白底会盖住壁纸。
 */
private fun wrapExploreUseWebHtml(html: String, injection: String): String {
    val inlineStyle = """
        <style>
        html,body{background:transparent;}
        </style>
    """.trimIndent()
    val safeInjection = Regex("(?i)</script>").replace(injection, "<\\\\/script>")
    return "$inlineStyle\n<script>\n$safeInjection\n</script>\n$html"
}
