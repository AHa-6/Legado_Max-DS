package io.legado.app.help.ai

import androidx.core.content.edit
import io.legado.app.utils.defaultSharedPreferences
import splitties.init.appCtx

/** Android 存储适配；只有 suspend read/write 可触发偏好访问，规划器不读存储。 */
object TtsCastAttributionStore {
    private val cache by lazy {
        TtsCastAttributionCache(object : TtsCastAttributionPreferences {
            override fun read(key: String): String? = appCtx.defaultSharedPreferences.getString(key, null)
            override fun write(changes: Map<String, String?>) {
                appCtx.defaultSharedPreferences.edit {
                    changes.forEach { (key, value) ->
                        if (value == null) remove(key) else putString(key, value)
                    }
                }
            }
        })
    }
    /** 计算通知是否属于当前章，不初始化缓存或执行偏好 IO。 */
    fun isRecordKey(key: String?, identity: TtsCastChapterIdentity): Boolean =
        key == TtsCastAttributionCache.preferenceKey(identity)

    suspend fun read(identity: TtsCastChapterIdentity): TtsCastChapterAttribution? = cache.read(identity)
    suspend fun write(attribution: TtsCastChapterAttribution): Boolean = cache.write(attribution)
}