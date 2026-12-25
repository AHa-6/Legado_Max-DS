package io.legado.app.model.login

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 登录页 useweb（`<useweb>` HTML + `window.loginUI` 异步桥）协议。
 *
 * 样本来源：辞晨版书源在 `loginUi` 写 `<useweb>…</useweb>` 或 `@js:生成usewebHTML()`，
 * `loginUrl` 写普通登录脚本（`login()` 与自定义动作函数）。页面只注入 `loginUI` 桥，
 * 不注入发现页 useweb 的原生 `java` 接口、`source` / `cache` 对象或 `jsLib`。
 */
object LoginUiUseWeb {

    const val OPEN_TAG = "<useweb>"
    private const val CLOSE_TAG = "</useweb>"

    private val ACTION_NAME_REGEX = Regex("""[A-Za-z_$][A-Za-z0-9_$]*""")

    enum class SourceKind {
        INLINE_HTML,
        SCRIPT,
        NATIVE_JSON,
    }

    enum class Op {
        GET_DATA,
        SET_DATA,
        ACTION,
        SUBMIT,
        CLOSE,
    }

    data class Request(
        val op: Op?,
        val keys: List<String> = emptyList(),
        val name: String? = null,
        val values: Map<String, String> = emptyMap(),
        val error: String? = null,
    )

    fun classifySource(loginUi: String?): SourceKind {
        val text = loginUi?.trim().orEmpty()
        return when {
            text.startsWith(OPEN_TAG) -> SourceKind.INLINE_HTML
            scriptBody(loginUi) != null -> SourceKind.SCRIPT
            else -> SourceKind.NATIVE_JSON
        }
    }

    /** `loginUi` 是否需要按 RowUi JSON 解析默认表单值：内联 `<useweb>` HTML 不需要；脚本仍保留原解析以兼容 RowUi 默认值 */
    fun shouldParseRowUiDefaults(loginUi: String?): Boolean {
        val text = loginUi?.trim().orEmpty()
        return text.isNotEmpty() && !text.startsWith(OPEN_TAG)
    }

    /** 提取 `@js:` 或 `<js>…</js>` 脚本体；非脚本包装返回 null */
    fun scriptBody(loginUi: String?): String? {
        val text = loginUi?.trim() ?: return null
        return when {
            text.startsWith("@js:") -> text.substring(4).trim().takeIf { it.isNotEmpty() }
            text.startsWith("<js>", ignoreCase = true) -> {
                val end = text.lastIndexOf("</js>", ignoreCase = true)
                if (end < 4) null else text.substring(4, end).trim().takeIf { it.isNotEmpty() }
            }
            else -> null
        }
    }

    /** 从完整求值结果中取出 `<useweb>` 与最后一个 `</useweb>` 之间的 HTML */
    fun unwrapHtml(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (!text.startsWith(OPEN_TAG)) return null
        val end = text.lastIndexOf(CLOSE_TAG)
        if (end <= OPEN_TAG.length) return null
        val html = text.substring(OPEN_TAG.length, end).trim()
        return html.takeIf { it.isNotEmpty() }
    }

    /** 解析桥请求参数；错误码使用稳定英文标识，面向用户的提示由宿主通过 strings.xml 展示 */
    fun parseRequest(method: String, payloadJson: String?): Request {
        val root = if (payloadJson.isNullOrBlank()) {
            JsonObject()
        } else {
            GSON.fromJsonObject<JsonObject>(payloadJson).getOrNull()
                ?: return Request(null, error = "invalid_json")
        }
        return when (method) {
            "getData" -> {
                val keysEl = root.get("keys")
                val keys = when {
                    keysEl != null && keysEl.isJsonArray -> keysEl.asJsonArray.mapNotNull { el ->
                        el.takeIf { it.isJsonPrimitive }?.asString
                    }
                    keysEl != null && keysEl.isJsonPrimitive -> listOf(keysEl.asString)
                    else -> return Request(null, error = "missing_keys")
                }
                Request(Op.GET_DATA, keys = keys)
            }

            "setData" -> {
                val values = parseValues(root.get("values"))
                    ?: return Request(null, error = "missing_values")
                Request(Op.SET_DATA, values = values)
            }

            "action" -> {
                val name = root.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                if (name.isNullOrEmpty() || !ACTION_NAME_REGEX.matches(name)) {
                    return Request(null, error = "invalid_action_name")
                }
                val values = parseValues(root.get("values"))
                    ?: return Request(null, error = "missing_values")
                Request(Op.ACTION, name = name, values = values)
            }

            "submit" -> {
                val values = root.get("values")?.let { el ->
                    if (el.isJsonObject) parseValues(el) else emptyMap()
                } ?: emptyMap()
                Request(Op.SUBMIT, values = values)
            }

            "close" -> Request(Op.CLOSE)
            else -> Request(null, error = "unknown_method")
        }
    }

    private fun parseValues(el: JsonElement?): Map<String, String>? {
        if (el == null || el.isJsonNull || !el.isJsonObject) return null
        val result = LinkedHashMap<String, String>()
        el.asJsonObject.entrySet().forEach { (k, v) ->
            result[k] = when {
                v == null || v.isJsonNull -> ""
                v.isJsonPrimitive -> v.asString
                else -> v.toString()
            }
        }
        return result
    }

    /** 自定义动作调用：values 放在 `result`，同时作为首参传给目标函数 */
    fun buildActionJs(functionName: String): String? {
        if (!ACTION_NAME_REGEX.matches(functionName)) return null
        return "(function() { if (typeof $functionName === 'function') { " +
            "var __r = $functionName(result); return __r === undefined ? 'true' : JSON.stringify(__r); " +
            "} else { throw new Error('Login action not found: $functionName'); } })();"
    }

    /**
     * 页面 `loginUI.submit(values)`：传入 `login(result)`（`b !== undefined` 分支）。
     * 缺少 `login` 函数时抛错保留页面（对齐原生弹窗），返回值 `false` 表示拒绝关闭。
     */
    const val SUBMIT_LOGIN_JS =
        "(function() { if (typeof login !== 'function') { throw new Error('Function login not implemented'); } " +
            "var __r = login(result); return __r === undefined ? 'true' : JSON.stringify(__r); })();"

    /**
     * 原生工具栏 ✓：对齐原生 `SourceLoginDialog.login()` 的无参 `login.apply(this)`（`b === undefined`），
     * 脚本内部通过全局 `result` 读取表单（与原生弹窗一致），使源作者解锁分支与登录分支都可达。
     */
    const val TOOLBAR_LOGIN_JS =
        "(function() { if (typeof login !== 'function') { throw new Error('Function login not implemented'); } " +
            "var __r = login(); return __r === undefined ? 'true' : JSON.stringify(__r); })();"

    /** 脚本 JSON 字符串结果是否为布尔 false（字符串 `'false'` 序列化为 `"\"false\""`，不算拒绝） */
    fun isScriptRejected(jsonResult: String?): Boolean {
        return jsonResult?.trim().equals("false", ignoreCase = true)
    }

    /**
     * 计算 getData 结果：外部推送 overlay 优先于落盘 loginInfo，其次会话初始快照；
     * 仍然缺失的键**不放进结果**（JSON 序列化后该键为 undefined），
     * 以便页面使用 `v['源作者'] != null ? v['源作者'] : INIT.author` 回退到 HTML 内嵌初始值。
     */
    fun resolveGetData(
        keys: List<String>,
        stored: Map<String, String>,
        session: Map<String, String>,
        overlay: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        keys.forEach { key ->
            val value = overlay[key] ?: stored[key] ?: session[key]
            if (value != null) result[key] = value
        }
        return result
    }

    /**
     * 生成注入到页面 `<head>` 最前的桥接脚本。
     * 不使用 `eval` / `new Function`；先把原生接口句柄读进闭包变量再 `delete` 全局属性。
     * 尺寸通过闭包内的 `bridge.reportLayout` 上报，不给 `window.loginUI` 增加页面可调用的方法。
     */
    fun buildBridgeScript(bridgeName: String, callbackName: String): String {
        val bridgeJs = GSON.toJson(bridgeName)
        val callbackJs = GSON.toJson(callbackName)
        return """
(function() {
    if (window.loginUI) return;
    var bridge = window[$bridgeJs];
    try { delete window[$bridgeJs]; } catch (e) {}
    if (window[$bridgeJs]) { try { window[$bridgeJs] = undefined; } catch (e2) {} }
    var pending = {};
    var seq = 0;
    function nextId() {
        seq += 1;
        return 'lui_' + Date.now() + '_' + seq + '_' + Math.floor(Math.random() * 1000000);
    }
    window[$callbackJs] = function(id, ok, payloadText) {
        var entry = pending[id];
        if (!entry) return;
        delete pending[id];
        var value = payloadText;
        try {
            if (payloadText !== null && payloadText !== undefined && payloadText !== '') {
                value = JSON.parse(payloadText);
            } else {
                value = ok ? true : null;
            }
        } catch (e) {}
        if (ok) {
            entry.resolve(value);
        } else {
            entry.reject(value instanceof Error ? value : new Error(String(value)));
        }
    };
    function invoke(method, argsObj) {
        return new Promise(function(resolve, reject) {
            if (!bridge) {
                reject(new Error('loginUI bridge unavailable'));
                return;
            }
            var id = nextId();
            pending[id] = { resolve: resolve, reject: reject };
            try {
                bridge.request(method, JSON.stringify(argsObj || {}), id);
            } catch (e) {
                delete pending[id];
                reject(e);
            }
        });
    }
    function unwrapValues(arg) {
        if (arg && !Array.isArray(arg) && typeof arg === 'object' &&
            Object.keys(arg).length === 1 && Object.prototype.hasOwnProperty.call(arg, 'values') &&
            arg.values && !Array.isArray(arg.values) && typeof arg.values === 'object') {
            return arg.values;
        }
        return arg;
    }
    window.loginUI = {
        getData: function(arg) {
            var keys = (arg && !Array.isArray(arg) && typeof arg === 'object' && 'keys' in arg) ? arg.keys : arg;
            return invoke('getData', { keys: keys });
        },
        setData: function(values) {
            return invoke('setData', { values: unwrapValues(values) || {} });
        },
        action: function(name, values) {
            return invoke('action', { name: name, values: unwrapValues(values) || {} });
        },
        submit: function(values) {
            return invoke('submit', { values: unwrapValues(values) || {} });
        },
        close: function() {
            return invoke('close', {});
        }
    };
    $LOGIN_USE_WEB_LAYOUT_JS
})();
""".trimIndent()
    }

    /** 保留 CSS 尺寸，窗口或键盘改变布局后按 WebView 实测宽度重新换算，不缓存裁剪后的高度。 */
    internal class ContentSize(private val height: Double, private val width: Double) {
        val isValid = height.isFinite() && height in 1.0..1_000_000.0 && width.isFinite() && width > 0

        fun heightPx(viewWidth: Int): Int? {
            if (!isValid || viewWidth <= 0) return null
            return kotlin.math.ceil(height * viewWidth / width).toInt().coerceAtLeast(1)
        }
    }

    /** 只提供登录页默认样式；后面的书源 CSS 和行内配色仍可覆盖。 */
    private fun buildThemeCss(palette: LoginUseWebPalette): String = with(palette) {
        """
            :root{--login-bg:$bg;--login-text:$text;--login-muted:$muted;--login-accent:$accent;
                --login-on-accent:$onAccent;--login-field-bg:$fieldBg;--login-border:$border}
            html{color-scheme:$scheme;background:var(--login-bg);color:var(--login-text)}
            body{margin:0;padding:12px 24px 24px;box-sizing:border-box;font:16px/1.5 sans-serif;overflow-wrap:anywhere}
        """.trimIndent()
    }

    /**
     * 原生请求完成后回调页面 Promise。
     * 传给 `evaluateJavascript` 的 JS 表达式不经过 HTML 解析，但仍把 `<`/`>`/`&` 与 U+2028/2029
     * 转义为 `\uXXXX` 形式（既杜绝 `</script>` 字面量，又完整保留原字符，不改写成空格）。
     */
    fun buildDeliveryScript(
        callbackName: String,
        requestId: String,
        success: Boolean,
        jsonPayload: String?,
    ): String {
        val callbackJs = GSON.toJson(callbackName).escapeJsUnicodeSeparators()
        val idJs = GSON.toJson(requestId).escapeJsUnicodeSeparators()
        val payloadJs = GSON.toJson(jsonPayload).escapeJsUnicodeSeparators()
        return "window[$callbackJs] && window[$callbackJs]($idJs, $success, $payloadJs);"
    }

    /** 在桥闭包内合并同一帧的变化。body 已含内边距，只有内容边界才需要另加底部留白。 */
    private const val LOGIN_USE_WEB_LAYOUT_JS = """
    if (typeof document === 'undefined' || !bridge || typeof bridge.reportLayout !== 'function') return;
    var layoutQueued = false, lastHeight = -1, lastWidth = -1;
    function scheduleLayout() {
        if (layoutQueued) return;
        layoutQueued = true;
        window.requestAnimationFrame(function() {
            layoutQueued = false;
            var body = document.body;
            if (!body) return;
            var box = body.getBoundingClientRect();
            var height = box.height;
            try {
                var range = document.createRange();
                range.selectNodeContents(body);
                var padding = parseFloat(window.getComputedStyle(body).paddingBottom) || 0;
                height = Math.max(height, range.getBoundingClientRect().bottom - box.top + padding);
            } catch (e) {}
            height = Math.ceil(height);
            var width = window.innerWidth;
            if (!(height > 0) || !(width > 0) || (height === lastHeight && width === lastWidth)) return;
            try {
                bridge.reportLayout(height, width);
                lastHeight = height;
                lastWidth = width;
            } catch (e) {}
        });
    }
    function bindLayoutWatchers() {
        if (!document.body) return;
        if (window.ResizeObserver) new window.ResizeObserver(scheduleLayout).observe(document.body);
        if (window.MutationObserver) {
            new window.MutationObserver(scheduleLayout).observe(document.body, {
                subtree: true, childList: true, characterData: true, attributes: true
            });
        }
        scheduleLayout();
        if (document.fonts && document.fonts.ready) document.fonts.ready.then(scheduleLayout);
        window.setTimeout(scheduleLayout, 120);
        window.setTimeout(scheduleLayout, 400);
        window.setTimeout(scheduleLayout, 1000);
    }
    if (document.readyState === 'loading') {
        window.addEventListener('DOMContentLoaded', bindLayoutWatchers);
    } else {
        bindLayoutWatchers();
    }
    window.addEventListener('resize', scheduleLayout);
    window.addEventListener('load', scheduleLayout);
"""

    /** 桥和主题放在书源的样式、脚本之前；页面明确指定的 data-theme 不改写。 */
    fun injectBridgeIntoHtml(html: String, bridgeScript: String, palette: LoginUseWebPalette): String {
        val tag = "<script>\n${bridgeScript.escapeForInlineHtmlScript()}\n" +
            "if (typeof document !== 'undefined' && !document.documentElement.hasAttribute('data-theme')) {" +
            "document.documentElement.setAttribute('data-theme','${palette.scheme}');}\n" +
            "</script>\n<style>${buildThemeCss(palette)}</style>\n"
        val headMatch = Regex("""<head\b[^>]*>""", RegexOption.IGNORE_CASE).find(html)
        if (headMatch != null) {
            val insertAt = headMatch.range.last + 1
            return html.substring(0, insertAt) + tag + html.substring(insertAt)
        }
        val htmlMatch = Regex("""<html\b[^>]*>""", RegexOption.IGNORE_CASE).find(html)
        if (htmlMatch != null) {
            val insertAt = htmlMatch.range.last + 1
            return html.substring(0, insertAt) + tag + html.substring(insertAt)
        }
        return tag + html
    }

    private fun String.escapeJsUnicodeSeparators(): String =
        replace("<", "\\u003c")
            .replace(">", "\\u003e")
            .replace("&", "\\u0026")
            .let { text ->
                buildString(text.length) {
                    for (ch in text) {
                        when (ch) {
                            '\u2028' -> append("\\u2028")
                            '\u2029' -> append("\\u2029")
                            else -> append(ch)
                        }
                    }
                }
            }

    private fun String.escapeForInlineHtmlScript(): String =
        replace("</script", "<\\/script", ignoreCase = true)
            .let { text ->
                buildString(text.length) {
                    for (ch in text) {
                        when (ch) {
                            '\u2028' -> append("\\u2028")
                            '\u2029' -> append("\\u2029")
                            else -> append(ch)
                        }
                    }
                }
            }
}

/** 登录卡片的日夜配色。原生标题保留透明度，网页的 `--login-*` 变量使用六位 RGB。 */
data class LoginUseWebPalette(
    val bg: String,
    val text: String,
    val muted: String,
    val accent: String,
    val onAccent: String,
    val fieldBg: String,
    val border: String,
    val isLight: Boolean,
) {
    val scheme: String get() = if (isLight) "light" else "dark"

    companion object {
        private const val DARK_CONTRAST_ARGB = 0xDE000000.toInt()
        private const val WHITE_ARGB = 0xFFFFFFFF.toInt()

        /** [bgArgb] 取登录卡片的 background_card，与工具栏和网页底色一致。 */
        fun fromArgb(bgArgb: Int, textArgb: Int, accentArgb: Int): LoginUseWebPalette {
            return LoginUseWebPalette(
                bg = hex6(bgArgb),
                text = hex6(textArgb),
                muted = hex6(blendArgb(bgArgb, 0.62f, textArgb)),
                accent = hex6(accentArgb),
                onAccent = hex6(contrastOn(accentArgb)),
                fieldBg = hex6(blendArgb(bgArgb, 0.035f, textArgb)),
                border = hex6(blendArgb(bgArgb, 0.2f, textArgb)),
                isLight = relativeLuminance(bgArgb) >= 0.5,
            )
        }

        /** 亮底用半透明黑，暗底用白色。 */
        fun contrastOn(bgArgb: Int): Int =
            if (relativeLuminance(bgArgb) >= 0.5) DARK_CONTRAST_ARGB else WHITE_ARGB

        private fun blendArgb(from: Int, ratio: Float, to: Int): Int {
            val inv = 1f - ratio
            fun ch(shift: Int): Int =
                (((from ushr shift) and 0xFF) * inv + ((to ushr shift) and 0xFF) * ratio)
                    .toInt()
                    .coerceIn(0, 255)
            val a = ch(24)
            val r = ch(16)
            val g = ch(8)
            val b = ch(0)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun relativeLuminance(argb: Int): Double {
            fun lin(shift: Int): Double {
                val c = ((argb ushr shift) and 0xFF) / 255.0
                return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * lin(16) + 0.7152 * lin(8) + 0.0722 * lin(0)
        }

        private fun hex6(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0')
    }
}

/** 工具栏 ✓ 收集页面表单控件的脚本（与主代码分离，便于单测校验选择器与勾选语义） */
object LoginUseWebDomCollectScript {
    val collectJs: String =
        "(function(){var o={};" +
            "var es=document.querySelectorAll('input[name],select[name],textarea[name]');" +
            "for(var i=0;i<es.length;i++){" +
            "var n=es[i].getAttribute('name');if(!n)continue;" +
            "var t=(es[i].type||'').toLowerCase();" +
            "if(t==='button'||t==='submit'||t==='reset')continue;" +
            "if(t==='radio'){if(es[i].checked){o[n]=String(es[i].value||'on');}}" +
            "else if(t==='checkbox'){if(es[i].checked){o[n]=String(es[i].value||'true');}}" +
            "else{o[n]=String(es[i].value==null?'':es[i].value);}" +
            "}return JSON.stringify(o);})();"
}

/** 记录脚本执行期间是否收到 `java.reLoginView()` 刷新请求 */
class LoginUseWebReloadTracker {
    private val requested = AtomicBoolean(false)

    fun markReloadRequested() {
        requested.set(true)
    }

    fun consumeAndReset(): Boolean = requested.getAndSet(false)
}

/** 沿 cause 链识别协程取消（Rhino 中断会把 CancellationException 包进 RhinoInterruptError/ScriptException） */
fun Throwable.isLoginUiScriptCancellation(): Boolean {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 16) {
        if (current is kotlinx.coroutines.CancellationException) return true
        current = current.cause
        depth++
    }
    return false
}

/**
 * `loginUI` 页面表单状态协调器（线程安全，无脚本执行副作用）。
 * - `externalOverlay`：`java.upLoginData` 实时推送的会话覆盖层，优先级高于已落盘 loginInfo，且不随 submit 落盘；
 * - `setData`：页面显式写入表单，落盘成功同时清除同键的外部推送覆盖，以用户输入为准。
 */
class LoginUiUseWebSession(
    initialValues: Map<String, String>,
    private val readStored: () -> MutableMap<String, String>,
    private val writeStored: (Map<String, String>) -> Boolean,
) {
    private val lock = Any()
    private val sessionValues = LinkedHashMap<String, String>().apply { putAll(initialValues) }
    private val externalOverlay = LinkedHashMap<String, String>()

    fun values(): Map<String, String> = synchronized(lock) {
        LinkedHashMap(sessionValues).apply { putAll(externalOverlay) }
    }

    fun getData(keys: List<String>): Map<String, String> {
        val stored = readStored()
        return synchronized(lock) {
            LoginUiUseWeb.resolveGetData(keys, stored, sessionValues, externalOverlay)
        }
    }

    fun setData(values: Map<String, String>): Boolean {
        if (values.isEmpty()) return true
        val merged = readStored().apply { putAll(values) }
        if (!writeStored(merged)) return false
        synchronized(lock) {
            values.forEach { (k, v) ->
                if (k != "_act") {
                    sessionValues[k] = v
                    externalOverlay.remove(k)
                }
            }
        }
        return true
    }

    /** `java.upLoginData` 推送：同步写入 overlay，调用线程立即生效（不绕主线程避免与后续 getData 乱序） */
    fun mergeExternal(values: Map<String, Any?>?) {
        if (values.isNullOrEmpty()) return
        synchronized(lock) {
            values.forEach { (k, v) -> externalOverlay[k] = v?.toString() ?: "" }
        }
    }

    /** 动作脚本执行完毕（含超时/异常）后清理临时 `_act`，不覆盖脚本新写入的存储字段 */
    fun finishAction(values: Map<String, String>) {
        val storedNow = readStored()
        synchronized(lock) {
            values.keys.forEach { k ->
                if (k != "_act") {
                    val storedValue = storedNow[k]
                    if (storedValue != null) sessionValues[k] = storedValue else sessionValues.remove(k)
                }
            }
            sessionValues.remove("_act")
        }
        val cleaned = storedNow
        if (cleaned.remove("_act") != null) {
            writeStored(cleaned)
        }
    }

    /**
     * 关闭前持久化未落盘的 `java.upLoginData` 会话覆盖值。
     * 以磁盘最新 `loginInfo` 为底合并（保留脚本直接 `putLoginInfo` 写入或删除的键），
     * 清理 `_act` 后写回；无差异时不重复写盘。
     */
    fun persistOnClose(): Boolean = synchronized(lock) {
        val stored = readStored()
        val merged = LinkedHashMap(stored).apply {
            remove("_act")
            externalOverlay.forEach { (k, v) -> if (k != "_act") put(k, v) }
        }
        val ok = merged == stored || writeStored(merged)
        if (ok) {
            sessionValues.clear()
            sessionValues.putAll(merged)
            externalOverlay.clear()
        }
        ok
    }

    /**
     * 提交前把表单字段合并落盘（去 `_act`），返回供 `login` 脚本读取的全局 `result`。
     * 落盘只写表单字段（不把 overlay 临时状态刷进 loginInfo）；`result` 合并 stored + session + overlay + 本次输入，
     * 使无参 `login()`（工具栏 ✓）与 `login(result)` 都能读到最新账号、密码、源作者。
     */
    fun prepareSubmit(values: Map<String, String>): Map<String, String>? {
        val cleanValues = values.filterKeys { it != "_act" }
        val merged = readStored().apply {
            putAll(cleanValues)
            remove("_act")
        }
        if (!writeStored(merged)) return null
        return synchronized(lock) {
            cleanValues.forEach { (k, v) ->
                sessionValues[k] = v
                externalOverlay.remove(k)
            }
            sessionValues.remove("_act")
            LinkedHashMap<String, String>().apply {
                putAll(merged)
                sessionValues.forEach { (k, v) -> if (k != "_act") put(k, v) }
                putAll(externalOverlay)
                putAll(cleanValues)
            }
        }
    }
}
