package io.legado.app.help

import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import com.script.ScriptBindings
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.model.debug.VariableOperation
import io.legado.app.model.debug.VariableOperationType
import io.legado.app.model.debug.VariableStorage

/** 普通规则的 cache 只在读取未命中时查源变量；写入和删除绝不跨命名空间。 */
internal fun ScriptBindings.bindRuleCaches(source: BaseSource?) {
    this["globalCache"] = CacheManager
    if (source == null || source.getKey().isBlank()) {
        this["cache"] = CacheManager
        return
    }
    this["cache"] = JsCacheManager(source, sourceScoped = false)
    this["sourceCache"] = JsCacheManager(source, sourceScoped = true)
}

/** Rhino 缓存桥，沿用 source.put 的源变量键及原缓存对象的字节、文件和内存接口。 */
@Keep
@Suppress("unused")
class JsCacheManager(
    private val source: BaseSource? = null,
    private val sourceScoped: Boolean = false
) {
    private val sourceKey = source?.getKey()
    private val storage = if (sourceScoped) VariableStorage.SOURCE else VariableStorage.UNKNOWN

    private fun storageKey(key: String): String =
        if (sourceScoped) requireNotNull(SourceCacheKey.scoped(sourceKey, key)) else key

    private inline fun <T : Any> read(key: String, lookup: (String) -> T?): T? {
        val value = lookup(storageKey(key))
        if (value != null || sourceScoped) return value
        return SourceCacheKey.scoped(sourceKey, key)?.let(lookup)
    }

    /** saveTime 为秒；ByteArray 直接交给文件缓存，不能先转成字符串。 */
    @JvmOverloads
    @JavascriptInterface
    fun put(key: String, value: Any, saveTime: Int = 0) {
        val target = storageKey(key)
        val debug = FlowLogRecorder.isEnabled && value !is ByteArray
        val oldValue = if (debug) CacheManager.get(target) else null
        CacheManager.put(target, value, saveTime)
        if (debug) FlowLogRecorder.logVariableWrite(source, key, value.toString(), oldValue, storage)
    }

    @JvmOverloads
    @JavascriptInterface
    fun get(key: String, onlyDisk: Boolean = false): String? {
        val value = read(key) { CacheManager.get(it, onlyDisk) }
        if (value != null && FlowLogRecorder.isEnabled) {
            FlowLogRecorder.logVariableRead(source, key, value, storage)
        }
        return value
    }

    @JavascriptInterface
    fun delete(key: String) {
        val target = storageKey(key)
        val oldValue = if (FlowLogRecorder.isEnabled) CacheManager.get(target) else null
        CacheManager.delete(target)
        if (oldValue != null) {
            FlowLogRecorder.logVariable(
                source = source,
                operations = listOf(
                    VariableOperation(VariableOperationType.DELETE, key, oldValue = oldValue, storage = storage)
                ),
                message = "删除缓存 $key"
            )
        }
    }

    @JavascriptInterface
    fun putMemory(key: String, value: Any) = CacheManager.putMemory(storageKey(key), value)

    @JavascriptInterface
    fun getFromMemory(key: String): Any? = read(key, CacheManager::getFromMemory)

    @JavascriptInterface
    fun deleteMemory(key: String) = CacheManager.deleteMemory(storageKey(key))

    // 先查全局的内存和磁盘，再查源级，避免全局缓存被淘汰后数值读取顺序反转。
    private fun numberValue(key: String): Any? = read(key) {
        when (val cached = CacheManager.getFromMemory(it)) {
            is Number, is String -> cached
            else -> CacheManager.get(it, true)
        }
    }

    @JavascriptInterface
    fun getInt(key: String): Int? = when (val value = numberValue(key)) {
        is Number -> value.toInt()
        else -> (value as? String)?.toIntOrNull()
    }

    @JavascriptInterface
    fun getLong(key: String): Long? = when (val value = numberValue(key)) {
        is Number -> value.toLong()
        else -> (value as? String)?.toLongOrNull()
    }

    @JavascriptInterface
    fun getDouble(key: String): Double? = when (val value = numberValue(key)) {
        is Number -> value.toDouble()
        else -> (value as? String)?.toDoubleOrNull()
    }

    @JavascriptInterface
    fun getFloat(key: String): Float? = when (val value = numberValue(key)) {
        is Number -> value.toFloat()
        else -> (value as? String)?.toFloatOrNull()
    }

    @JvmOverloads
    @JavascriptInterface
    fun putFile(key: String, value: String, saveTime: Int = 0) =
        CacheManager.putFile(storageKey(key), value, saveTime)

    @JavascriptInterface
    fun getFile(key: String): String? = read(key, CacheManager::getFile)

    @JavascriptInterface
    fun getByteArray(key: String): ByteArray? = read(key, CacheManager::getByteArray)
}
