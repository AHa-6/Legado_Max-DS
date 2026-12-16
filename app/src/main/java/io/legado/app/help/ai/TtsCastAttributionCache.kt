package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface TtsCastAttributionPreferences {
    fun read(key: String): String?
    fun write(changes: Map<String, String?>)
}

/** 有界缓存只存指纹与角色名。损坏记录回退本地归因，写入与索引淘汰在同一锁内完成。 */
internal class TtsCastAttributionCache(private val preferences: TtsCastAttributionPreferences) {
    private val mutex = Mutex()
    private val gson = Gson()
    private fun key(identity: TtsCastChapterIdentity) = preferenceKey(identity)
    private fun bytes(text: String?): Long = text?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0
    private fun index(): List<String> = try {
        gson.fromJson<List<String>>(preferences.read(INDEX), object : TypeToken<List<String>>() {}.type)
            ?.filter { it.startsWith("ttsCastAttribution_") }?.distinct()?.take(MAX_CHAPTERS).orEmpty()
    } catch (cancel: CancellationException) { throw cancel
    } catch (_: Exception) { emptyList() }

    suspend fun read(identity: TtsCastChapterIdentity): TtsCastChapterAttribution? = withContext(Dispatchers.IO) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            try {
                val json = preferences.read(key(identity)) ?: return@withLock null
                if (bytes(json) > MAX_CHAPTER_BYTES) return@withLock null
                gson.fromJson(json, TtsCastChapterAttribution::class.java)?.takeIf {
                    it.matches(identity) && it.assignments.size <= MAX_KEYS && it.reviewed.size <= MAX_KEYS &&
                        it.assignments.all { line -> line.speakerName.length in 1..80 &&
                            line.speakerName.none(Char::isISOControl) && validKey(line.key) } &&
                        it.reviewed.all(::validKey)
                }
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { null }
        }
    }

    suspend fun write(attribution: TtsCastChapterAttribution): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (attribution.assignments.size > MAX_KEYS || attribution.reviewed.size > MAX_KEYS) return@withLock false
            val json = gson.toJson(attribution)
            if (bytes(json) > MAX_CHAPTER_BYTES) return@withLock false
            val key = key(attribution.identity)
            val previous = index()
            val next = (listOf(key) + previous.filterNot { it == key }).toMutableList()
            var total = bytes(json) + next.drop(1).sumOf { bytes(preferences.read(it)) }
            val changes = mutableMapOf<String, String?>(key to json)
            while (next.size > MAX_CHAPTERS || total > MAX_TOTAL_BYTES) {
                val removed = next.removeAt(next.lastIndex)
                total -= bytes(preferences.read(removed))
                changes[removed] = null
            }
            changes[INDEX] = gson.toJson(next)
            currentCoroutineContext().ensureActive()
            preferences.write(changes)
            true
        }
    }

    private fun validKey(key: TtsCastSegmentKey): Boolean = key.paragraphIndex >= 0 &&
        key.dialogueIndex >= 0 && key.charStart >= 0 && key.textFingerprint.matches(Regex("[a-f0-9]{64}"))

    companion object {
        /** 仅计算键，不读取偏好；供播放服务过滤当前章的归属更新。 */
        fun preferenceKey(identity: TtsCastChapterIdentity): String =
            "ttsCastAttribution_${identity.bookFingerprint}_${identity.chapterIndex}"

        const val MAX_CHAPTERS = 48
        const val MAX_KEYS = 4096
        private const val MAX_CHAPTER_BYTES = 2 * 1024 * 1024L
        private const val MAX_TOTAL_BYTES = 8 * 1024 * 1024L
        private const val INDEX = "ttsCastAttributionIndex_v1"
    }
}
