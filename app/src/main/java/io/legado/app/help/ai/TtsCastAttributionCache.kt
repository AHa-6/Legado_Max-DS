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

/** 自动归属缓存有界并可淘汰；人工记录独立索引，容量不足时拒绝新写入，不删除旧纠正。 */
internal class TtsCastAttributionCache(private val preferences: TtsCastAttributionPreferences) {
    private val mutex = Mutex()
    private val gson = Gson()
    private fun key(identity: TtsCastChapterIdentity) = preferenceKey(identity)
    private fun manualKey(identity: TtsCastManualChapterIdentity) = manualPreferenceKey(identity)
    private fun bytes(text: String?): Long = text?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0
    private fun index(): List<String> = try {
        gson.fromJson<List<String>>(preferences.read(INDEX), object : TypeToken<List<String>>() {}.type)
            ?.filter { it.startsWith("ttsCastAttribution_") }?.distinct()?.take(MAX_CHAPTERS).orEmpty()
    } catch (cancel: CancellationException) { throw cancel
    } catch (_: Exception) { emptyList() }

    private fun manualIndex(): List<String> = try {
        gson.fromJson<List<String>>(preferences.read(MANUAL_INDEX), object : TypeToken<List<String>>() {}.type)
            ?.filter { it.startsWith("ttsCastManualAttribution_") }?.distinct()?.take(MAX_MANUAL_RECORDS).orEmpty()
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

    suspend fun readManual(identity: TtsCastManualChapterIdentity): TtsCastManualChapterAttribution? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                try {
                    val json = preferences.read(manualKey(identity)) ?: return@withLock null
                    if (bytes(json) > MAX_CHAPTER_BYTES) return@withLock null
                    gson.fromJson(json, TtsCastManualChapterAttribution::class.java)?.takeIf { record ->
                        record.identity.matches(identity) && record.revision >= 0 &&
                            record.assignments.size <= MAX_KEYS &&
                            record.assignments.map { it.key }.distinct().size == record.assignments.size &&
                            record.assignments.all { validKey(it.key) && validManualOverride(it.override) }
                    }
                } catch (cancel: CancellationException) { throw cancel
                } catch (_: Exception) { null }
            }
        }

    /** Store one line atomically; the receipt can undo only while no later manual edit has landed. */
    suspend fun updateManual(
        identity: TtsCastManualChapterIdentity,
        key: TtsCastSegmentKey,
        override: TtsCastManualOverride?,
    ): TtsCastManualAttributionUndo? = withContext(Dispatchers.IO) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (!validKey(key) || (override != null && !validManualOverride(override))) return@withLock null
            val current = readManualLocked(identity) ?: TtsCastManualChapterAttribution(identity)
            val entries = current.assignments.associateBy { it.key }.toMutableMap()
            val previous = entries[key]?.override
            if (previous == override) return@withLock null
            if (override == null) entries.remove(key)
            else entries[key] = TtsCastManualLineAttribution(key, override)
            val next = current.copy(
                assignments = entries.values.toList(),
                revision = (current.revision + 1L).coerceAtLeast(1L),
            )
            if (!writeManualLocked(next)) throw IllegalStateException("人工纠正记录超出缓存容量")
            TtsCastManualAttributionUndo(identity, key, previous, override, next.revision)
        }
    }

    suspend fun undoManual(undo: TtsCastManualAttributionUndo): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            val current = readManualLocked(undo.identity) ?: return@withLock false
            if (current.revision != undo.expectedRevision) return@withLock false
            val entries = current.assignments.associateBy { it.key }.toMutableMap()
            if (entries[undo.key]?.override != undo.written) return@withLock false
            if (undo.previous == null) entries.remove(undo.key)
            else entries[undo.key] = TtsCastManualLineAttribution(undo.key, undo.previous)
            writeManualLocked(current.copy(
                assignments = entries.values.toList(),
                revision = (current.revision + 1L).coerceAtLeast(1L),
            ))
        }
    }

    private fun readManualLocked(identity: TtsCastManualChapterIdentity): TtsCastManualChapterAttribution? {
        return try {
            val json = preferences.read(manualKey(identity)) ?: return null
            if (bytes(json) > MAX_CHAPTER_BYTES) return null
            gson.fromJson(json, TtsCastManualChapterAttribution::class.java)?.takeIf { record ->
                record.identity.matches(identity) && record.revision >= 0 &&
                    record.assignments.size <= MAX_KEYS &&
                    record.assignments.map { it.key }.distinct().size == record.assignments.size &&
                    record.assignments.all { validKey(it.key) && validManualOverride(it.override) }
            }
        } catch (cancel: CancellationException) { throw cancel
        } catch (_: Exception) { null }
    }

    private fun validManualOverride(override: TtsCastManualOverride): Boolean = when (override.kind) {
        TtsCastManualKind.SPEAKER -> override.speakerName?.let {
            it.length in 1..80 && it.none(Char::isISOControl)
        } == true
        TtsCastManualKind.NARRATOR, TtsCastManualKind.UNKNOWN -> override.speakerName == null
    }

    private fun writeManualLocked(record: TtsCastManualChapterAttribution): Boolean {
        if (record.assignments.size > MAX_KEYS || record.revision < 0 ||
            record.assignments.map { it.key }.distinct().size != record.assignments.size ||
            record.assignments.any { !validKey(it.key) || !validManualOverride(it.override) }
        ) return false
        val json = gson.toJson(record)
        if (bytes(json) > MAX_CHAPTER_BYTES) return false
        val key = manualKey(record.identity)
        val previous = manualIndex()
        val next = (listOf(key) + previous.filterNot { it == key }).toMutableList()
        val total = bytes(json) + next.drop(1).sumOf { bytes(preferences.read(it)) }
        if (next.size > MAX_MANUAL_RECORDS || total > MAX_MANUAL_TOTAL_BYTES) return false
        val changes = mutableMapOf<String, String?>(key to json)
        changes[MANUAL_INDEX] = gson.toJson(next)
        preferences.write(changes)
        return true
    }

    suspend fun write(
        attribution: TtsCastChapterAttribution,
        commit: (() -> Unit) -> Boolean = { write -> write(); true },
    ): Boolean = withContext(Dispatchers.IO) {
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
            val context = currentCoroutineContext()
            commit {
                context.ensureActive()
                preferences.write(changes)
            }
        }
    }

    private fun validKey(key: TtsCastSegmentKey): Boolean = key.paragraphIndex >= 0 &&
        key.dialogueIndex >= 0 && key.charStart >= 0 && key.textFingerprint.matches(Regex("[a-f0-9]{64}"))

    companion object {
        /** 仅计算键，不读取偏好；供播放服务过滤当前章的归属更新。 */
        fun preferenceKey(identity: TtsCastChapterIdentity): String =
            "ttsCastAttribution_${identity.bookFingerprint}_${identity.chapterIndex}"

        /** Manual lines outlive automatic model, prompt and cache revisions, while remaining source/text scoped. */
        fun manualPreferenceKey(identity: TtsCastManualChapterIdentity): String =
            "ttsCastManualAttribution_${identity.bookFingerprint}_${identity.chapterIndex}_${identity.contentFingerprint}_${identity.sourceFingerprint}"

        /** Key-only test for the currently prepared chapter; excludes automatic model/revision fields. */
        fun manualPreferenceKey(identity: TtsCastChapterIdentity): String =
            "ttsCastManualAttribution_${identity.bookFingerprint}_${identity.chapterIndex}_${identity.contentFingerprint}_${identity.sourceFingerprint}"

        const val MAX_CHAPTERS = 48
        const val MAX_KEYS = 4096
        private const val MAX_MANUAL_RECORDS = 4096
        private const val MAX_CHAPTER_BYTES = 2 * 1024 * 1024L
        private const val MAX_TOTAL_BYTES = 8 * 1024 * 1024L
        private const val MAX_MANUAL_TOTAL_BYTES = 8 * 1024 * 1024L
        private const val INDEX = "ttsCastAttributionIndex_v1"
        private const val MANUAL_INDEX = "ttsCastManualAttributionIndex_v1"
    }
}
