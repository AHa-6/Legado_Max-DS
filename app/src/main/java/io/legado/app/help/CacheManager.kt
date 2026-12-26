package io.legado.app.help

import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import androidx.collection.LruCache
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.appDb
import io.legado.app.data.entities.Cache
import io.legado.app.model.analyzeRule.QueryTTF
import io.legado.app.utils.ACache
import io.legado.app.utils.memorySize
import kotlinx.coroutines.CancellationException
import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.NativeJSON
import org.htmlunit.corejs.javascript.Scriptable
import org.htmlunit.corejs.javascript.ScriptableObject
import org.htmlunit.corejs.javascript.TopLevel
import org.htmlunit.corejs.javascript.Wrapper
import org.htmlunit.corejs.javascript.json.JsonParser

/** saveTime 单位为秒，超过约 25 天时毫秒数已超出 Int。 */
internal fun cacheDeadline(now: Long, saveTime: Int): Long =
    if (saveTime == 0) 0L else now + saveTime * 1000L

private val queryTTFMap = LruCache<String, QueryTTF>(4)

/** 持久缓存回填 50 MB 内存 LRU 时沿用原截止时间，0 表示永久。 */
internal data class MemoryCacheValue(val value: Any, val deadline: Long) {
    fun isExpired(now: Long): Boolean = deadline != 0L && deadline <= now
}

private val memoryLruCache = object : LruCache<String, MemoryCacheValue>(1024 * 1024 * 50) {

    override fun sizeOf(key: String, value: MemoryCacheValue): Int {
        return value.value.toString().memorySize()
    }

}

/**
 * 专门承载内存缓存中 JS 对象的干净标准作用域：只含 Rhino 内建对象，
 * 不挂入 java/source/cache 等书源脚本绑定，避免缓存值经 parentScope 反向持有脚本运行时。
 */
private val memoryCacheJsScope: TopLevel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    RhinoScriptEngine.newStandardTopLevel()
}

/**
 * Rhino 的 NativeObject/NativeArray 会把 parentScope 指向执行书源脚本的 ScriptBindings，
 * 作用域上的 java/source 等绑定持有 AnalyzeUrl.coroutineContext；直接放进全局 LruCache 会
 * 把未结束的搜索协程、回调与 ViewModel 一并钉在内存中。
 * 存入前把脚本对象深拷贝到干净作用域；无法 JSON 序列化的（函数、循环引用）和包装了 Java 对象的
 * Wrapper 退化为字符串，保证缓存值不携带脚本作用域或 Java 实例引用。Kotlin 内部对象原样保留。
 */
private fun sanitizeMemoryCacheValue(value: Any): Any {
    return when (value) {
        is CharSequence -> value.toString()
        is Wrapper -> {
            val unwrapped = value.unwrap()
            if (unwrapped is String || unwrapped is Number || unwrapped is Boolean) {
                unwrapped
            } else {
                value.toString()
            }
        }

        is Scriptable -> detachScriptableForMemory(value)
        else -> value
    }
}

private fun detachScriptableForMemory(value: Scriptable): Any {
    return try {
        val parentScope = value.parentScope ?: return value.toString()
        val topScope = runCatching { ScriptableObject.getTopLevelScope(parentScope) }.getOrNull()
            ?: return value.toString()
        val cx = Context.enter()
        try {
            val json = NativeJSON.stringify(cx, topScope, value, null, null) as? String
                ?: return value.toString()
            // NativeJSON.parse 的 reviver 不接受 null；JsonParser 走纯 Java 解析，不触发脚本运行闸门
            JsonParser(cx, memoryCacheJsScope).parseValue(json) ?: value.toString()
        } finally {
            Context.exit()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        value.toString()
    }
}

object AppCacheManager {

    fun put(key: String, queryTTF: QueryTTF) {
        queryTTFMap.put(key, queryTTF)
    }

    fun getQueryTTF(key: String): QueryTTF? {
        return queryTTFMap[key]
    }

    /** 仅失效本次确实恢复的缓存类别，避免清空精简备份省略的本地登录与变量。 */
    fun clearSourceVariables(prefixes: List<String>) {
        memoryLruCache.snapshot().keys.forEach { key ->
            if (prefixes.any { key.startsWith(it) }) memoryLruCache.remove(key)
        }
    }

    fun clearSourceVariables() {
        memoryLruCache.snapshot().keys.forEach {
            if (it.startsWith("v_")
                || it.startsWith("userInfo_")
                || it.startsWith("loginHeader_")
                || it.startsWith("sourceVariable_")
            ) {
                memoryLruCache.remove(it)
            }
        }
    }

}


@Keep
@Suppress("unused")
object CacheManager {

    /**
     * saveTime 单位为秒
     */
    @JvmOverloads
    fun put(key: String, value: Any, saveTime: Int = 0) {
        val deadline = cacheDeadline(System.currentTimeMillis(), saveTime)
        when (value) {
            is ByteArray -> ACache.get().put(key, value, saveTime)
            else -> {
                val valueStr = value.toString()
                putMemoryWithDeadline(key, valueStr, deadline)
                val cache = Cache(key, valueStr, deadline)
                appDb.cacheDao.insert(cache)
            }
        }
    }

    fun putMemory(key: String, value: Any) {
        putMemoryWithDeadline(key, value, 0L)
    }

    private fun putMemoryWithDeadline(key: String, value: Any, deadline: Long) {
        val cached = MemoryCacheValue(sanitizeMemoryCacheValue(value), deadline)
        synchronized(memoryLruCache) {
            memoryLruCache.put(key, cached)
        }
    }

    //从内存中获取数据 使用lruCache
    fun getFromMemory(key: String): Any? = synchronized(memoryLruCache) {
        val cached = memoryLruCache[key] ?: return null
        if (cached.isExpired(System.currentTimeMillis())) {
            memoryLruCache.remove(key)
            return null
        }
        cached.value
    }

    fun deleteMemory(key: String) {
        memoryLruCache.remove(key)
    }

    fun get(key: String): String? {
        getFromMemory(key)?.let {
            if (it is String) return it
        }
        val cache = appDb.cacheDao.get(key)
        if (cache != null && (cache.deadline == 0L || cache.deadline > System.currentTimeMillis())) {
            return cache.value?.also {
                putMemoryWithDeadline(key, it, cache.deadline)
            }
        }
        return null
    }

    fun get(key: String, onlyDisk: Boolean): String? {
        if (!onlyDisk) {
            return get(key)
        }
        val cache = appDb.cacheDao.get(key)
        if (cache != null && (cache.deadline == 0L || cache.deadline > System.currentTimeMillis())) {
            return cache.value
        }
        return null
    }

    fun getInt(key: String): Int? {
        getFromMemory(key)?.let {
            if (it is Int) return it
        }
        return get(key, true)?.toIntOrNull()
    }

    fun getLong(key: String): Long? {
        getFromMemory(key)?.let {
            if (it is Long) return it
        }
        return get(key, true)?.toLongOrNull()
    }

    fun getDouble(key: String): Double? {
        getFromMemory(key)?.let {
            if (it is Double) return it
        }
        return get(key, true)?.toDoubleOrNull()
    }

    fun getFloat(key: String): Float? {
        getFromMemory(key)?.let {
            if (it is Float) return it
        }
        return get(key, true)?.toFloatOrNull()
    }

    fun getByteArray(key: String): ByteArray? {
        return ACache.get().getAsBinary(key)
    }

    fun putFile(key: String, value: String, saveTime: Int = 0) {
        ACache.get().put(key, value, saveTime)
    }

    fun getFile(key: String): String? {
        return ACache.get().getAsString(key)
    }

    fun delete(key: String) {
        appDb.cacheDao.delete(key)
        deleteMemory(key)
        ACache.get().remove(key)
    }
}

@Keep
@Suppress("unused")
object WebCacheManager {
    @JvmOverloads
    @JavascriptInterface
    fun put(key: String, value: String, saveTime: Int = 0) {
        CacheManager.put(key, value, saveTime)
    }
    @JavascriptInterface
    fun putMemory(key: String, value: String) {
        CacheManager.putMemory(key, value)
    }
    @JavascriptInterface
    fun getFromMemory(key: String): String? {
        return CacheManager.getFromMemory(key)?.toString()
    }
    @JavascriptInterface
    fun deleteMemory(key: String) {
        CacheManager.deleteMemory(key)
    }
    @JavascriptInterface
    fun get(key: String): String? {
        return CacheManager.get(key)
    }
    @JavascriptInterface
    fun get(key: String, onlyDisk: Boolean): String? {
        return CacheManager.get(key, onlyDisk)
    }
    @JavascriptInterface
    fun putFile(key: String, value: String, saveTime: Int = 0) {
        CacheManager.putFile(key, value, saveTime)
    }
    @JavascriptInterface
    fun getFile(key: String): String? {
        return CacheManager.getFile(key)
    }
    @JavascriptInterface
    fun delete(key: String) {
        CacheManager.delete(key)
    }
}

/** 弹窗网页使用与源变量相同的键空间，只保留源标识，不持有书源或页面。 */
@Keep
@Suppress("unused")
class SourceWebCacheManager(private val sourceKey: String) {
    private fun scopedKey(key: String) = SourceCacheKey.scoped(sourceKey, key) ?: key

    @JavascriptInterface
    @JvmOverloads
    fun put(key: String, value: String, saveTime: Int = 0) =
        WebCacheManager.put(scopedKey(key), value, saveTime)

    @JavascriptInterface
    @JvmOverloads
    fun get(key: String, onlyDisk: Boolean = false) = WebCacheManager.get(scopedKey(key), onlyDisk)

    @JavascriptInterface
    fun delete(key: String) = WebCacheManager.delete(scopedKey(key))

    @JavascriptInterface
    fun putMemory(key: String, value: String) = WebCacheManager.putMemory(scopedKey(key), value)

    @JavascriptInterface
    fun getFromMemory(key: String) = WebCacheManager.getFromMemory(scopedKey(key))

    @JavascriptInterface
    fun deleteMemory(key: String) = WebCacheManager.deleteMemory(scopedKey(key))

    @JavascriptInterface
    @JvmOverloads
    fun putFile(key: String, value: String, saveTime: Int = 0) =
        WebCacheManager.putFile(scopedKey(key), value, saveTime)

    @JavascriptInterface
    fun getFile(key: String) = WebCacheManager.getFile(scopedKey(key))
}
