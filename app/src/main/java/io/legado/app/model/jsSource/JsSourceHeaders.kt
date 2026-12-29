package io.legado.app.model.jsSource

import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import org.htmlunit.corejs.javascript.Scriptable
import org.htmlunit.corejs.javascript.Undefined
import org.htmlunit.corejs.javascript.Wrapper

/**
 * 解析 JS 传入的请求头: 支持 JS 对象(Rhino 转 Map)或 JSON 字符串
 */
internal fun parseJsRequestHeaders(headers: Any?): Map<String, String> {
    val rawHeaders = when (headers) {
        null -> return emptyMap()
        is String -> GSON.fromJsonObject<Map<String, Any?>>(headers).getOrElse {
            throw IllegalArgumentException("Invalid request header JSON", it)
        }
        is Map<*, *> -> headers
        // JS对象字面量在Any?形参下以NativeObject到达(引擎仅在形参为Map时才自动转换),
        // 手动遍历属性转Map, 兼容旧签名时代 java.get(url, {"User-Agent": ua}) 写法
        is Scriptable -> headers.toHeaderMap()
        else -> throw IllegalArgumentException(
            "Request headers must be a map or JSON string, got ${headers.javaClass.name}"
        )
    }
    return buildMap(rawHeaders.size) {
        rawHeaders.forEach { (name, value) ->
            require(name != null && value != null) { "Request header names and values cannot be null" }
            put(name.toString(), value.toString())
        }
    }
}

/**
 * 将 JS 对象字面量(NativeObject)的自身属性转为请求头 Map。
 * null/undefined 值的属性跳过(不中断请求), 包装值解包后取字符串。
 */
private fun Scriptable.toHeaderMap(): Map<String, String> {
    return buildMap(ids.size) {
        ids.forEach { id ->
            val value = when (id) {
                is String -> this@toHeaderMap.get(id, this@toHeaderMap)
                is Int -> this@toHeaderMap.get(id, this@toHeaderMap)
                else -> return@forEach
            }
            val unwrapped = if (value is Wrapper) value.unwrap() else value
            if (unwrapped != null && unwrapped !is Undefined) {
                put(id.toString(), unwrapped.toString())
            }
        }
    }
}

