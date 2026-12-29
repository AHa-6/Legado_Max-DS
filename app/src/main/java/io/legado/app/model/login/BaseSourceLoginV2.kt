package io.legado.app.model.login

import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.model.jsSource.JsSourceEngine
import io.legado.app.model.jsSource.isJsSource
import io.legado.app.utils.isAbsUrl

/**
 * 传统源与 AutoTask 虚拟源的函数式 v2 登录，由 loginUrl 承载。
 * 单文件 JS 源使用 GEd520 版 RowUi + login()，不自动检测或执行另一套协议。
 */
fun BaseSource.isLoginUiV2(): Boolean =
    (this !is BookSource || !isJsSource()) && LoginUiV2.isV2(loginUi)

/** 只有可执行的登录 JS 才能渲染 v2，纯网址仍留给 WebView。 */
fun BaseSource.canRenderLoginUiV2(): Boolean = loginUiV2HostJs() != null

private fun BaseSource.loginUiV2HostJs(): String? {
    if (!isLoginUiV2()) return null
    return getLoginJs()?.takeIf { it.isNotBlank() && !it.isAbsUrl() }
}

/** 渲染一帧：返回值由 LoginUiV2.parseRender 校验。 */
fun BaseSource.evalLoginUiV2(stateJson: String): String? {
    val hostJs = loginUiV2HostJs() ?: return null
    val result = evalJS("$hostJs\nloginUi(JSON.parse(String(__loginState)))") {
        put("__loginState", stateJson)
    }
    return JsSourceEngine.normalizeJsResult(result)
}

/** 执行按钮或开关动作，保留原 state/form 数据协议。 */
fun BaseSource.evalLoginActionV2(
    action: String,
    stateJson: String,
    formJson: String,
): String? {
    val hostJs = loginUiV2HostJs() ?: return null
    val result = evalJS(
        "$hostJs\nloginAction(String(__loginAction), JSON.parse(__loginState), JSON.parse(__loginForm))",
    ) {
        put("__loginAction", action)
        put("__loginState", stateJson)
        put("__loginForm", formJson)
    }
    return JsSourceEngine.normalizeJsResult(result)
}
