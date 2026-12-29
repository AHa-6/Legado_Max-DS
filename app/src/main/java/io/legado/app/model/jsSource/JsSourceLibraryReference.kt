package io.legado.app.model.jsSource

import io.legado.app.exception.NoStackTraceException
import java.security.MessageDigest

/**
 * 主脚本里对「库内已存 jsLib」的引用:`legado.js.library.ref/1:<sha256>`。
 *
 * 大体积 jsLib 随 JSON 书源导入后存在库里,主脚本的 config.jsLib 只写这一行引用,
 * 不必把同一份库再内嵌一遍。在编辑器里重新保存时用库内那份还原,并核对哈希;
 * 哈希对不上或库里没有就拒绝保存,不会把引用串当成脚本存进去。
 */
internal object JsSourceLibraryReference {

    /** 提取 config 时注入的能力标记,脚本可据此判断宿主是否认识引用写法 */
    const val SUPPORT_BINDING = "__legadoJsLibraryReferenceVersion"
    const val VERSION = 1
    private const val FAMILY = "legado.js.library.ref/"
    private const val PREFIX = "legado.js.library.ref/1:"
    private val digestPattern = Regex("[0-9a-f]{64}")

    fun isReference(value: String?): Boolean = value?.startsWith(FAMILY) == true

    /**
     * @param value config.jsLib 的值;不是引用写法时原样返回
     * @param externalJsLib 库内同一书源已存的 jsLib
     */
    fun resolve(value: String, externalJsLib: String?): String {
        if (!value.startsWith(FAMILY)) return value
        val expected = value.removePrefix(PREFIX)
        if (!value.startsWith(PREFIX) || !digestPattern.matches(expected)) {
            throw NoStackTraceException("jsLib 引用格式不对,应为 legado.js.library.ref/1:<64位小写sha256>")
        }
        if (externalJsLib.isNullOrBlank()) {
            throw NoStackTraceException("脚本引用了外置 jsLib,但库里没有这份库:请先导入带 jsLib 的完整书源(JSON)")
        }
        if (sha256(externalJsLib) != expected) {
            throw NoStackTraceException("脚本引用的 jsLib 与库里已存的不是同一份(sha256 不一致)")
        }
        return externalJsLib
    }

    fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
