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
    /** Automatic and manual records share the observer boundary but not storage keys or lifetimes. */
    fun isRecordKey(key: String?, identity: TtsCastChapterIdentity): Boolean =
        key == TtsCastAttributionCache.preferenceKey(identity) ||
            key == TtsCastAttributionCache.manualPreferenceKey(identity)

    suspend fun read(identity: TtsCastChapterIdentity): TtsCastChapterAttribution? = cache.read(identity)
    suspend fun readManual(identity: TtsCastManualChapterIdentity): TtsCastManualChapterAttribution? =
        cache.readManual(identity)

    internal suspend fun updateManual(
        identity: TtsCastManualChapterIdentity,
        key: TtsCastSegmentKey,
        override: TtsCastManualOverride?,
    ): TtsCastManualAttributionUndo? = cache.updateManual(identity, key, override)

    internal suspend fun undoManual(undo: TtsCastManualAttributionUndo): Boolean = cache.undoManual(undo)

    /** 写入前在授权与角色修订的同一临界区内提交，序列化不占用配置锁。 */
    internal suspend fun write(attribution: TtsCastChapterAttribution, commit: (() -> Unit) -> Boolean): Boolean =
        cache.write(attribution, commit)
}