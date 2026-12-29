package io.legado.app.model.jsSource

import androidx.annotation.Keep
import com.google.gson.JsonPrimitive
import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoClassShutter
import io.legado.app.exception.NoStackTraceException
import org.htmlunit.corejs.javascript.ScriptRuntime
import org.htmlunit.corejs.javascript.Wrapper
import java.math.BigInteger
import kotlin.coroutines.CoroutineContext

/**
 * 单文件 JS 源的纯 JS 执行沙箱,对应 `java.getQuickJsSandbox().evalString(...)` 这套写法。
 *
 * 典型用法是把签名核心函数 `toString()` 之后连同参数拼成脚本丢进来执行,这类代码只依赖标准 JS。
 * 名字沿用外部书源的叫法,实际用的是和主脚本同一个 Rhino:
 * - 每次调用都是全新空作用域,不注入 java / source / cookie / cache 等宿主对象,
 *   Rhino 自带的 Java 入口(Packages、java.lang… 等)也一并拿掉,里面只剩标准 JS;
 * - 读不到也改不了主脚本的全局变量和内建原型;
 * - 结果一律按字符串返回:字符串原样,数字/布尔按 JS 的字符串形式,对象转 JSON,没有值返回 "null"。
 *
 * 这是作用域隔离,不是安全边界:脚本仍在本进程内执行,没有进程级超时(跟随调用方协程取消);
 * 脚本体积与返回值都有上限,避免一次调用吃掉内存。
 */
@Keep
@Suppress("unused")
class JsSourceSandbox(
    private val coroutineContext: CoroutineContext? = null,
    private val sourceLabel: String? = null,
) {

    /** 执行一段脚本,返回最后一个表达式的字符串结果 */
    fun evalString(script: String): String = eval(script)

    /**
     * 带数据入口:[script] 作为函数体执行(用 return 交回结果),[data] 以字符串形参 `__data` 传入,
     * 不经过字符串拼接,任意内容都不会破坏脚本。
     */
    fun evalStringWithData(script: String, data: String): String =
        eval("(function(__data){$script\n})(" + JsonPrimitive(data).toString() + ")")

    private fun eval(script: String): String {
        if (script.isBlank()) throw NoStackTraceException("沙箱脚本为空")
        if (script.length > MAX_SCRIPT_CHARS) throw NoStackTraceException("沙箱脚本超过 $MAX_SCRIPT_CHARS 字符上限")
        // 自建一套标准对象并拿掉 Java 入口,再把空作用域挂上去(等价于 getRuntimeScope, 多一步删除)
        val standard = RhinoScriptEngine.newStandardTopLevel()
        javaEntryNames.forEach { standard.globalThis.delete(it) }
        val scope = ScriptBindings().apply { chainTo(standard) }
        // 一次性脚本,不进编译缓存
        val result = RhinoClassShutter.withBookSourceClassPolicy(
            enabled = true,
            sourceLabel = sourceLabel ?: "JS书源沙箱",
        ) {
            RhinoScriptEngine.compile(script).eval(scope, coroutineContext)
        }
        val text = stringify(result)
        if (text.length > MAX_OUTPUT_CHARS) throw NoStackTraceException("沙箱返回值超过 $MAX_OUTPUT_CHARS 字符上限")
        return text
    }

    private fun stringify(result: Any?): String {
        val value = if (result is Wrapper) result.unwrap() else result
        return when (value) {
            // 3 而不是 3.0, 与 JS 侧 String(value) 一致
            is Number, is Boolean, is BigInteger -> ScriptRuntime.toString(value)
            else -> JsSourceEngine.normalizeJsResult(value, coroutineContext) ?: "null"
        }
    }

    companion object {
        /** 单次送入沙箱的脚本上限(字符) */
        internal const val MAX_SCRIPT_CHARS = 1_000_000

        /** 沙箱返回值上限(字符) */
        internal const val MAX_OUTPUT_CHARS = 4_000_000

        /** Rhino 标准对象里通往 Java 类的全局入口 */
        private val javaEntryNames = listOf(
            "Packages", "java", "javax", "org", "com", "edu", "net",
            "getClass", "JavaAdapter", "JavaImporter",
        )
    }
}
