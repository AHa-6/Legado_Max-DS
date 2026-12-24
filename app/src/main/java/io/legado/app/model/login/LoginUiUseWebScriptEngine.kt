package io.legado.app.model.login

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.model.SharedJsScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext

/**
 * `<useweb>` 登录会话专属的 Rhino 脚本作用域。
 *
 * 为什么不用 `BaseSource.evalJS` 直接执行：
 * `BaseSource.evalJS` 每次新建 `ScriptBindings` 并通过 `chainTo(sharedScope)` 只把 `sharedScope`
 * 设为 `globalThis.prototype`（`parentScope` 仍为 null），而 `jsLib` 函数的词法作用域是
 * `sharedScope` —— 在 jsLib 内裸读 `source` / `java` / `result` 时会找不到本次注入的绑定。
 *
 * 本类为一次登录会话只建一个独立 `ScriptBindings`，把 CryptoJS、jsLib、loginUrl 与后续所有
 * 调用语句都放在**同一个词法作用域**中执行：
 * - jsLib / loginUrl 内函数读 `source`、`java` 时能解析到本会话绑定；
 * - 不会把当前用户/书源的绑定写进全局共享 `sharedScope`（避免并发互相污染）；
 * - 多次 `eval` 通过 [Mutex] 串行，且每次覆盖最新的 `result`。
 */
class LoginUiUseWebScriptEngine(
    private val jsLib: String?,
    private val loginJs: String?,
    private val configureBindings: ScriptBindings.() -> Unit,
) {
    private val mutex = Mutex()
    private val scope: ScriptBindings = RhinoScriptEngine.getRuntimeScope(ScriptBindings())

    @Volatile
    private var initialized = false

    @Volatile
    private var closed = false

    suspend fun eval(
        callJs: String,
        values: Map<String, String>,
        coroutineContext: CoroutineContext,
        extraBindings: (ScriptBindings.() -> Unit)? = null,
    ): Any? = mutex.withLock {
        if (closed) throw CancellationException("useweb script engine is closed")
        ensureInitializedLocked(coroutineContext)
        scope.configureBindings()
        scope["result"] = LinkedHashMap(values)
        if (extraBindings != null) {
            scope.extraBindings()
        }
        RhinoScriptEngine.eval(callJs, scope, coroutineContext)
    }

    private fun ensureInitializedLocked(coroutineContext: CoroutineContext) {
        if (initialized) return
        // 纯 JVM 单测无 Android assets/appCtx 时允许跳过内置 CryptoJS；真机环境正常安装
        runCatching { SharedJsScope.installCryptoJs(scope, coroutineContext) }
        val libText = SharedJsScope.getJsLibString(jsLib)
        if (!libText.isNullOrBlank()) {
            RhinoScriptEngine.eval(libText, scope, coroutineContext)
        }
        if (!loginJs.isNullOrBlank()) {
            RhinoScriptEngine.eval(loginJs, scope, coroutineContext)
        }
        scope["result"] = LinkedHashMap<String, String>()
        scope.configureBindings()
        // 注意：这里不能调用 scope.globalThis.preventExtensions()，后续还要注入 result 与运行时变量
        initialized = true
    }

    fun close() {
        closed = true
    }
}
