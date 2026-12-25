package io.legado.app.utils

import androidx.annotation.Keep
import io.legado.app.help.CacheManager
import java.util.Collections

/**
 * 发现按钮信息
 */
@Keep
class InfoMap(val sourceUrl: String): MutableMap<String, String> {
    @Volatile
    private var actualMap: MutableMap<String, String>
    var needSave = false
    private var saveTime = 0
    var hasPersisted: Boolean
        private set

    init {
        val cache = CacheManager.get("infoMap_${sourceUrl}")
        val restored = GSON.fromJsonObject<MutableMap<String, String>>(cache).getOrNull()
        hasPersisted = restored != null
        actualMap = Collections.synchronizedMap(restored ?: mutableMapOf())
    }

    /**
     * time 保存时间 单位为秒
     */
    @JvmOverloads
    fun save(time: Int = 0, need: Boolean = true) {
        needSave = need
        saveTime = time
    }

    /** 后台签名和持久化只遍历副本，避免与 UI 筛选、分类脚本的写入交错。 */
    internal fun snapshot(): Map<String, String> {
        val map = actualMap
        return synchronized(map) { map.toMap() }
    }

    fun saveNow() {
        val json = GSON.toJson(snapshot())
        CacheManager.put("infoMap_${sourceUrl}", json, saveTime)
        hasPersisted = true
        needSave = false
    }

    fun get(): MutableMap<String, String> {
        return actualMap
    }

    fun set(value: Map<String, String>) {
        actualMap = Collections.synchronizedMap(value.toMutableMap())
    }

    override fun get(key: String) = actualMap[key]
    override fun put(key: String, value: String) = actualMap.put(key, value)
    override fun remove(key: String) = actualMap.remove(key)
    override fun putAll(from: Map<out String, String>) = actualMap.putAll(from)
    override fun containsKey(key: String) = actualMap.containsKey(key)
    override fun containsValue(value: String) = actualMap.containsValue(value)
    override val size get() = actualMap.size
    override val entries get() = actualMap.entries
    override val keys get() = actualMap.keys
    override val values get() = actualMap.values
    override fun isEmpty() = actualMap.isEmpty()
    override fun clear() = actualMap.clear()
}