package io.legado.app.ui.login

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnAttach
import androidx.core.view.isVisible
import com.script.rhino.runScriptWithContext
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.databinding.DialogLoginBinding
import io.legado.app.help.http.CookieStore
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.accentColor
import io.legado.app.model.login.LoginUiUseWeb
import io.legado.app.model.login.LoginUiUseWebScriptEngine
import io.legado.app.model.login.LoginUiUseWebSession
import io.legado.app.model.login.LoginUseWebDomCollectScript
import io.legado.app.model.login.LoginUseWebPalette
import io.legado.app.model.login.LoginUseWebReloadTracker
import io.legado.app.model.login.isLoginUiScriptCancellation
import io.legado.app.utils.GSON
import io.legado.app.utils.applyTint
import io.legado.app.utils.dpToPx
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getCompatColor
import io.legado.app.utils.isTaskSourceKey
import io.legado.app.utils.openUrl
import io.legado.app.utils.setDarkeningAllowed
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext

/**
 * 登录页 useweb 宿主：在登录弹窗内装载 `<useweb>` HTML、注入 `window.loginUI` 异步桥，
 * 并把页面请求严格按到达顺序串行交给书源 `loginUrl` 脚本执行。
 *
 * 关键契约（依据辞晨样本实测反推）：
 * - 页面侧只暴露 `window.loginUI` 五方法，不暴露原生 `java`/`source`/`cache`；
 * - 脚本侧使用会话级独立 Rhino 作用域（`LoginUiUseWebScriptEngine`），保证 jsLib 函数也能读到
 *   同作用域的 `source` / `java` / `result`，且不污染全局共享作用域；
 * - 页面不 await `setData` 直接调 `action` 时，单消费者队列保证先落盘后执行动作；
 * - 脚本内调用 `java.reLoginView()` 时只在脚本结束、Promise 回包投递后延迟原位刷新页面，
 *   不提前销毁当前文档，也不因此关闭登录弹窗（样本源作者解锁分支依赖此行为留在页面）。
 */
class LoginUseWebHost(
    private val activity: AppCompatActivity?,
    private val binding: DialogLoginBinding,
    private val source: BaseSource,
    private val loginJs: String?,
    private val book: Book?,
    private val chapter: BookChapter?,
    private val headerMap: Map<String, String>,
    private val bookType: Int = 0,
    private val scriptEngine: LoginUiUseWebScriptEngine,
    scope: CoroutineScope,
    initialValues: Map<String, String>,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        /** 登录脚本确认成功（返回非 false 且未请求 reLoginView），由宿主关闭对话框与 Activity */
        fun onLoginSuccessDismiss()

        /** 页面主动调用 `loginUI.close()`，由宿主关闭登录界面 */
        fun onRequestClose()

        /** 脚本请求 `reLoginView()`，在脚本结束并回包后由宿主刷新 `<useweb>` 内容（保留弹窗） */
        fun onRequestUseWebReload()

        /** 表单字段变更或 `java.upLoginData` 推送后同步回 ViewModel */
        fun onExternalLoginData(data: Map<String, Any?>?)
    }

    private val bridgeName = "luiNative_" + UUID.randomUUID().toString().replace("-", "")
    private val callbackName = "__loginUiDone_" + UUID.randomUUID().toString().replace("-", "")

    private val hostJob = SupervisorJob(scope.coroutineContext[Job])
    private val hostScope = CoroutineScope(scope.coroutineContext + hostJob + Dispatchers.Main.immediate)
    private val requestQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val submitRunning = AtomicBoolean(false)
    private val reloadTracker = LoginUseWebReloadTracker()

    private var webView: WebView? = null
    private val cardColor = binding.root.context.getCompatColor(R.color.background_card)
    private var contentSize: LoginUiUseWeb.ContentSize? = null
    private val visibleFrame = Rect()
    private val rootLocation = IntArray(2)
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { updateLayout() }
    private var layoutObserver: ViewTreeObserver? = null
    private var pageBaseUrl: String = resolveBaseUrl(source.getKey())
        private set
    private var pageRendered = false
    @Volatile
    private var destroyed = false

    private val session = LoginUiUseWebSession(
        initialValues = initialValues,
        readStored = { readStoredLoginInfo() },
        writeStored = { values -> source.putLoginInfo(GSON.toJson(values)) },
    )

    /** 专供 useweb 动作/提交脚本使用的 java 扩展：upLoginData 同步写会话 overlay，reLoginView 仅记录刷新标记 */
    private val scriptJsExtensions = SourceLoginJsExtensions(
        activity,
        source,
        bookType,
        object : SourceLoginJsExtensions.Callback {
            override fun upUiData(data: Map<String, Any?>?) {
                if (destroyed) return
                session.mergeExternal(data)
                callbacks.onExternalLoginData(data)
            }

            override fun reUiView(deltaUp: Boolean) {
                if (destroyed) return
                reloadTracker.markReloadRequested()
            }
        },
    )

    init {
        hostScope.launch {
            for (task in requestQueue) {
                try {
                    task()
                } catch (e: CancellationException) {
                    if (!hostJob.isActive) break
                    AppLog.put("登录页 useweb 任务被取消: ${e.message}")
                } catch (e: Throwable) {
                    AppLog.put("登录页 useweb 请求处理异常: ${e.localizedMessage}", e)
                }
            }
        }
    }

    /** 装载完整的 `<useweb>…</useweb>` 文本；重复调用复用同一 WebView 重新加载文档 */
    fun render(rawUseWeb: String?) {
        val html = LoginUiUseWeb.unwrapHtml(rawUseWeb)
        if (html == null) {
            AppLog.put("登录页 useweb 内容无效：未找到完整的 <useweb>…</useweb>，原始长度=${rawUseWeb?.length}")
            activity?.toastOnUi(R.string.login_ui_web_invalid)
            return
        }
        if (destroyed) return
        mountWebViewIfNeeded()
        val view = webView ?: return
        val ctx = view.context
        val pageHtml = LoginUiUseWeb.injectBridgeIntoHtml(
            html,
            LoginUiUseWeb.buildBridgeScript(bridgeName, callbackName),
            LoginUseWebPalette.fromArgb(cardColor, ThemeStore.textColorPrimary(ctx), ctx.accentColor),
        )
        pageBaseUrl = resolveBaseUrl(source.getKey())
        pageRendered = true
        view.loadDataWithBaseURL(pageBaseUrl, pageHtml, "text/html", "utf-8", pageBaseUrl)
    }

    /**
     * 工具栏 ✓：点击瞬间先在串行队列占位（保持与随后桥请求的先后顺序），
     * 同时异步收集带 name 的控件值；走无参 `login()`（对齐原生 SourceLoginDialog）。
     */
    fun submitFromToolbar() {
        if (destroyed || !submitRunning.compareAndSet(false, true)) return
        val view = webView
        if (view == null) {
            enqueue {
                try {
                    runSubmit(session.values(), id = null, toolbar = true)
                } finally {
                    submitRunning.set(false)
                }
            }
            return
        }
        val domDeferred = CompletableDeferred<Map<String, String>>()
        enqueue {
            try {
                val domValues = withTimeoutOrNull(DOM_COLLECT_TIMEOUT_MS) { domDeferred.await() }
                    .orEmpty()
                runSubmit(session.values() + domValues, id = null, toolbar = true)
            } finally {
                submitRunning.set(false)
            }
        }
        try {
            view.evaluateJavascript(LoginUseWebDomCollectScript.collectJs) { rawJson ->
                domDeferred.complete(parseJsonStringMapResult(rawJson))
            }
        } catch (e: Throwable) {
            domDeferred.complete(emptyMap())
        }
    }

    /** 外部 `upUiData` 回调（如非本宿主来源推送）：同步合入 overlay */
    fun mergeExternalData(data: Map<String, Any?>?) {
        if (data.isNullOrEmpty() || destroyed) return
        session.mergeExternal(data)
    }

    /** 关闭弹窗前把未落盘的 `java.upLoginData` 会话值补写进 `loginInfo`（不覆盖脚本直接写入的键） */
    fun persistOnClose(): Boolean {
        return runCatching { session.persistOnClose() }
            .onFailure { AppLog.put("登录页 useweb 关闭前保存登录信息失败: ${it.localizedMessage}", it) }
            .getOrDefault(false)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        layoutObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(layoutListener)
        layoutObserver = null
        requestQueue.close()
        hostJob.cancel()
        webView?.let { view ->
            runCatching {
                view.removeJavascriptInterface(bridgeName)
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.webChromeClient = WebChromeClient()
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
        }
        webView = null
    }

    // 登录页由本地 HTML 生成并主动与原生桥通信，需要开启 JS 与 DOM Storage
    @SuppressLint("SetJavaScriptEnabled")
    private fun mountWebViewIfNeeded() {
        if (webView != null || destroyed) return
        val ctx = activity ?: return
        val parent = binding.vwBg
        (binding.flexbox.parent as? android.view.View)?.isVisible = false
        parent.background = GradientDrawable().apply {
            setColor(cardColor)
            cornerRadius = 12f.dpToPx()
        }
        parent.clipToOutline = true
        val contentTint = LoginUseWebPalette.contrastOn(cardColor)
        binding.toolBar.apply {
            setBackgroundColor(cardColor)
            elevation = 0f
            setTitle(R.string.login)
            setTitleTextColor(contentTint)
            menu.applyTint(context, tintColor = contentTint)
            overflowIcon = overflowIcon?.mutate()?.apply { setTint(contentTint) }
        }

        val view = WebView(ctx)
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 320.dpToPx())
        view.setBackgroundColor(cardColor)
        parent.addView(view, 1)
        webView = view
        binding.root.doOnAttach { root ->
            if (destroyed) return@doOnAttach
            layoutObserver = root.viewTreeObserver.also { it.addOnGlobalLayoutListener(layoutListener) }
            updateLayout()
        }

        view.settings.apply {
            // 网页已有日夜配色，避免 WebView 对书源指定的颜色二次反转。
            setDarkeningAllowed(false)
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            headerMap[AppConst.UA_NAME]?.let { userAgentString = it }
        }
        view.addJavascriptInterface(BridgeImpl(), bridgeName)
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                return handleUri(request.url)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(v: WebView, url: String): Boolean {
                return handleUri(Uri.parse(url))
            }

            /**
             * 原生桥句柄 `bridgeName` 常驻于该 WebView；若允许页内跳转到第三方页面，
             * 新文档会重新暴露未包装的 `window[bridgeName]`。
             * 因此所有外部链接一律交给外部打开，本 WebView 只保留初始内联登录文档。
             */
            private fun handleUri(uri: Uri): Boolean {
                if (uri.scheme.equals("about", ignoreCase = true)) return false
                activity?.openUrl(uri)
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // 只有初始登录文档（非跳转后的外部网页）才回写 Cookie
                if (!pageRendered || url != pageBaseUrl) return
                val cookieKey = if (isTaskSourceKey(source.getKey()) && !url.isNullOrBlank()) {
                    url
                } else {
                    source.getKey()
                }
                url?.let { android.webkit.CookieManager.getInstance().getCookie(it) }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { CookieStore.setCookie(cookieKey, it) }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: android.net.http.SslError?,
            ) {
                // 登录页涉及账号凭据，证书错误默认拒绝继续加载
                handler?.cancel()
            }
        }
    }

    /** 只有 WebView 受可见高度限制；超长页面在内部滚动，键盘收起后按原始尺寸恢复。 */
    private fun updateLayout() {
        if (destroyed) return
        val view = webView ?: return
        val root = binding.root
        if (root.width <= 0 || root.height <= 0) return

        val card = binding.vwBg
        val cardWidth = (root.width - root.paddingLeft - root.paddingRight).coerceIn(1, 480.dpToPx())
        val params = card.layoutParams
        if (params.width != cardWidth || params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            params.width = cardWidth
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            card.layoutParams = params
        }

        root.getWindowVisibleDisplayFrame(visibleFrame)
        root.getLocationOnScreen(rootLocation)
        val visibleHeight = (visibleFrame.bottom - rootLocation[1]).coerceIn(1, root.height)
        // 部分窗口弹出键盘时只缩小可见区域，根布局仍为全高；卡片需在可见部分居中。
        val offsetY = (visibleHeight - root.height) / 2f
        if (card.translationY != offsetY) card.translationY = offsetY
        val toolbarHeight = binding.toolBar.height.takeIf { it > 0 } ?: 56.dpToPx()
        val maxHeight = (visibleHeight - root.paddingTop - root.paddingBottom - toolbarHeight).coerceAtLeast(1)
        val pageHeight = contentSize?.heightPx(view.width) ?: 320.dpToPx()
        val webHeight = minOf(pageHeight, maxHeight)
        if (view.layoutParams.height != webHeight) {
            view.layoutParams = view.layoutParams.apply { height = webHeight }
        }
    }

    private fun enqueue(block: suspend () -> Unit) {
        if (destroyed) return
        requestQueue.trySend(block)
    }

    private inner class BridgeImpl {
        /** 布局不排队等待登录脚本；只在当前宿主的主线程作用域操作视图。 */
        @JavascriptInterface
        fun reportLayout(height: Double, width: Double) {
            if (destroyed) return
            val size = LoginUiUseWeb.ContentSize(height, width)
            if (!size.isValid) return
            hostScope.launch {
                if (destroyed) return@launch
                contentSize = size
                updateLayout()
            }
        }

        @JavascriptInterface
        fun request(method: String, payloadJson: String?, id: String) {
            val request = LoginUiUseWeb.parseRequest(method, payloadJson)
            enqueue {
                if (request.error != null || request.op == null) {
                    deliver(id, false, request.error ?: "invalid_request")
                    return@enqueue
                }
                when (request.op) {
                    LoginUiUseWeb.Op.GET_DATA -> {
                        val data = withContext(Dispatchers.IO) {
                            session.getData(request.keys)
                        }
                        deliver(id, true, GSON.toJson(data))
                    }

                    LoginUiUseWeb.Op.SET_DATA -> {
                        val saved = withContext(Dispatchers.IO) { session.setData(request.values) }
                        if (saved) {
                            callbacks.onExternalLoginData(session.values())
                            deliver(id, true, "true")
                        } else {
                            deliver(id, false, "save_failed")
                        }
                    }

                    LoginUiUseWeb.Op.ACTION -> {
                        runCustomAction(request.name.orEmpty(), request.values, id)
                    }

                    LoginUiUseWeb.Op.SUBMIT -> {
                        if (!submitRunning.compareAndSet(false, true)) {
                            deliver(id, false, "submit_in_progress")
                        } else {
                            try {
                                runSubmit(request.values, id, toolbar = false)
                            } finally {
                                submitRunning.set(false)
                            }
                        }
                    }

                    LoginUiUseWeb.Op.CLOSE -> {
                        withContext(Dispatchers.IO) { session.persistOnClose() }
                        deliver(id, true, "true")
                        callbacks.onRequestClose()
                    }
                }
            }
        }
    }

    private suspend fun runCustomAction(name: String, values: Map<String, String>, id: String) {
        val actionJs = LoginUiUseWeb.buildActionJs(name)
        if (actionJs == null) {
            deliver(id, false, "invalid_action_name")
            return
        }
        if (loginJs.isNullOrBlank()) {
            deliver(id, false, "login_url_missing")
            return
        }
        reloadTracker.consumeAndReset()
        try {
            val resultJson = executeScriptSafely(actionJs, values)
            deliver(id, true, resultJson)
            maybeReloadAfterScript()
        } catch (e: CancellationException) {
            if (!hostJob.isActive) throw e
            AppLog.put("登录页 useweb 动作 $name 执行超时")
            deliver(id, false, "action_timeout")
        } catch (e: Throwable) {
            if (e.isLoginUiScriptCancellation()) {
                throw CancellationException("action cancelled").also { it.initCause(e) }
            }
            AppLog.put("登录页 useweb 动作 $name 执行失败: ${e.localizedMessage}", e)
            deliver(id, false, "action_error")
            maybeReloadAfterScript()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { session.finishAction(values) }
            }
        }
    }

    private suspend fun runSubmit(values: Map<String, String>, id: String?, toolbar: Boolean) {
        val merged = withContext(Dispatchers.IO) {
            runCatching { session.prepareSubmit(values) }.getOrNull()
        }
        if (merged == null) {
            activity?.toastOnUi(R.string.login_ui_v2_save_error)
            id?.let { deliver(it, false, "save_failed") }
            return
        }
        callbacks.onExternalLoginData(merged)
        if (loginJs.isNullOrBlank()) {
            deliver(id, false, "login_url_missing")
            activity?.toastOnUi(R.string.login_ui_web_invalid)
            return
        }
        reloadTracker.consumeAndReset()
        try {
            val callJs = if (toolbar) LoginUiUseWeb.TOOLBAR_LOGIN_JS else LoginUiUseWeb.SUBMIT_LOGIN_JS
            val resultJson = executeScriptSafely(callJs, merged)
            val reloadRequested = reloadTracker.consumeAndReset()
            when {
                // 脚本请求刷新（如样本源作者解锁分支返回 true + reLoginView）：回包后刷新页面，不关弹窗
                reloadRequested -> {
                    id?.let { deliver(it, true, resultJson) }
                    scheduleReload()
                }

                LoginUiUseWeb.isScriptRejected(resultJson) -> {
                    // login() 明确返回布尔 false：保留页面供用户修正
                    id?.let { deliver(it, true, "false") }
                }

                else -> {
                    id?.let { deliver(it, true, resultJson) }
                    callbacks.onLoginSuccessDismiss()
                }
            }
        } catch (e: CancellationException) {
            if (!hostJob.isActive) throw e
            AppLog.put("登录页 useweb 登录脚本执行超时")
            activity?.toastOnUi(
                activity.getString(R.string.login_ui_v2_action_error, "timeout"),
            )
            id?.let { deliver(it, false, "login_timeout") }
        } catch (e: Throwable) {
            if (e.isLoginUiScriptCancellation()) {
                throw CancellationException("submit cancelled").also { it.initCause(e) }
            }
            AppLog.put("登录页 useweb submit 执行失败: ${e.localizedMessage}", e)
            activity?.toastOnUi(
                activity.getString(R.string.login_ui_v2_action_error, e.localizedMessage ?: e.toString()),
            )
            id?.let { deliver(it, false, "login_error") }
        }
    }

    /** 自定义 action 中调用了 `reLoginView` 时，在 Promise 回包投递后延迟刷新页面 */
    private fun maybeReloadAfterScript() {
        if (reloadTracker.consumeAndReset()) {
            scheduleReload()
        }
    }

    private fun scheduleReload() {
        if (destroyed) return
        val view = webView ?: return
        view.postDelayed({
            if (!destroyed) callbacks.onRequestUseWebReload()
        }, RELOAD_DELAY_MS)
    }

    private suspend fun executeScriptSafely(
        callJs: String,
        values: Map<String, String>,
    ): String? = withContext(Dispatchers.IO) {
        withTimeout(ACTION_TIMEOUT_MS) {
            val callContext: CoroutineContext = coroutineContext
            runScriptWithContext(callContext) {
                scriptEngine.eval(callJs, values, callContext) {
                    put("java", scriptJsExtensions)
                }?.toString()
            }
        }
    }

    /** 非挂起投递：脚本超时被取消后也能把 reject 回包发回 WebView，避免页面 Promise 永久挂起 */
    private fun deliver(id: String?, success: Boolean, jsonPayload: String?) {
        if (id == null || destroyed) return
        val js = LoginUiUseWeb.buildDeliveryScript(callbackName, id, success, jsonPayload)
        webView?.post {
            if (!destroyed) {
                webView?.evaluateJavascript(js, null)
            }
        }
    }

    private fun readStoredLoginInfo(): MutableMap<String, String> {
        return source.getLoginInfo()
            ?.let { GSON.fromJsonObject<Map<String, String>>(it).getOrNull() }
            .orEmpty()
            .toMutableMap()
    }

    private fun parseJsonStringMapResult(evalResult: String?): Map<String, String> {
        if (evalResult.isNullOrBlank() || evalResult == "null") return emptyMap()
        return runCatching {
            val inner = GSON.fromJsonObject<String>(evalResult).getOrNull()
            GSON.fromJsonObject<Map<String, String>>(inner).getOrNull()
        }.getOrNull().orEmpty()
    }

    companion object {
        private const val ACTION_TIMEOUT_MS = 180_000L
        private const val DOM_COLLECT_TIMEOUT_MS = 1_500L
        private const val RELOAD_DELAY_MS = 180L

        fun resolveBaseUrl(key: String): String {
            val clean = key.substringBefore(",").trim()
            return if (clean.startsWith("http://") || clean.startsWith("https://")) {
                clean
            } else {
                "https://localhost/"
            }
        }
    }
}
