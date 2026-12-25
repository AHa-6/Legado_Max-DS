package io.legado.app.help.source

import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import com.script.ScriptBindings
import io.legado.app.help.CacheManager

/** 发现规则和内联网页共用源变量的命名空间；不改变旧书源使用的全局 cache。 */
@Keep
@Suppress("unused")
class ExploreSourceCache(private val sourceKey: String) {
    private fun scoped(key: String) = "v_${sourceKey}_${key}"

    @JavascriptInterface
    @JvmOverloads
    fun put(key: String, value: String, saveTime: Int = 0): String {
        CacheManager.put(scoped(key), value, saveTime)
        return value
    }

    @JavascriptInterface
    @JvmOverloads
    fun get(key: String, onlyDisk: Boolean = false): String? = CacheManager.get(scoped(key), onlyDisk)

    @JavascriptInterface
    fun delete(key: String) = CacheManager.delete(scoped(key))

    @JavascriptInterface
    fun putMemory(key: String, value: String) = CacheManager.putMemory(scoped(key), value)

    @JavascriptInterface
    fun getFromMemory(key: String): String? = CacheManager.getFromMemory(scoped(key))?.toString()

    @JavascriptInterface
    fun deleteMemory(key: String) = CacheManager.deleteMemory(scoped(key))

    @JavascriptInterface
    @JvmOverloads
    fun putFile(key: String, value: String, saveTime: Int = 0) = CacheManager.putFile(scoped(key), value, saveTime)

    @JavascriptInterface
    fun getFile(key: String): String? = CacheManager.getFile(scoped(key))
}

/** 仅在发现分类及对应地址脚本中提供这两个名字，不向登录等其它页面注入。 */
internal fun ScriptBindings.bindExploreCaches(sourceKey: String) {
    put("globalCache", CacheManager)
    put("sourceCache", ExploreSourceCache(sourceKey))
}
