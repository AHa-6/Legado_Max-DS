package io.legado.app.help.webView

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.webkit.WebSettings
import android.webkit.WebView
import io.legado.app.constant.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx

/** 辞晨版发现页的按需启动门：折叠一行只取消该行的等待，不取消其它行共用的初始化。 */
internal class WebViewStartupGate(
    private val timeoutMillis: Long = 15_000L,
    private val start: ((Boolean) -> Unit) -> Unit,
) {
    private val completion by lazy {
        CompletableDeferred<Boolean>().also { signal ->
            try {
                start { signal.complete(it) }
            } catch (_: Throwable) {
                signal.complete(false)
            }
        }
    }

    suspend fun awaitReady(): Boolean {
        currentCoroutineContext().ensureActive()
        val signal = completion
        return withTimeoutOrNull(timeoutMillis) { signal.await() } ?: run {
            // 系统未回调时退回普通创建路径，后续行不再反复等待。
            signal.complete(false)
            false
        }
    }
}

/** 只在展开网页分类时准备 WebView；实例的创建、附着和加载仍在主线程。 */
internal object ExploreWebViewStartup {
    private val gate = WebViewStartupGate { ready ->
        Dispatchers.IO.asExecutor().execute {
            // 触发系统加载 provider，不设置或覆盖书源的 UA。
            val result = runCatching { WebSettings.getDefaultUserAgent(appCtx) }
            result.exceptionOrNull()?.let { AppLog.put("发现网页预热失败，改用普通加载", it) }
            ready(result.isSuccess)
        }
    }

    suspend fun awaitReady() {
        gate.awaitReady()
    }

    /** 新建实例让出一帧，遍历结束后再加载；窗口退后台也不会无限等候。 */
    suspend fun awaitLoadFrame() {
        val choreographer = Choreographer.getInstance()
        val handler = Handler(Looper.getMainLooper())
        val signal = CompletableDeferred<Unit>()
        val finish = Runnable { signal.complete(Unit) }
        val frame = Choreographer.FrameCallback { handler.post(finish) }
        choreographer.postFrameCallback(frame)
        try {
            withTimeoutOrNull(100L) { signal.await() }
        } finally {
            choreographer.removeFrameCallback(frame)
            handler.removeCallbacks(finish)
        }
    }

    /** 首帧提交后再开始高度过渡。旧系统、软件渲染或未附着的窗口直接开始。 */
    suspend fun awaitFirstDraw(view: WebView) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !view.isHardwareAccelerated || !view.isAttachedToWindow) return
        val observer = view.viewTreeObserver
        if (!observer.isAlive) return
        val signal = CompletableDeferred<Unit>()
        val commit = Runnable { signal.complete(Unit) }
        observer.registerFrameCommitCallback(commit)
        try {
            view.invalidate()
            withTimeoutOrNull(250L) { signal.await() }
        } finally {
            if (observer.isAlive) observer.unregisterFrameCommitCallback(commit)
        }
    }
}
