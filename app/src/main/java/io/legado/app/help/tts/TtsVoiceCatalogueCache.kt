package io.legado.app.help.tts

import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * 所有目录消费者共用的内存缓存，以完整引擎定义隔离同 id/版本的脚本替换。
 *
 * 脚本在内部锁外执行；刷新先失效并推进代次，较早开始的解析不能回填新代次。
 * 异常不转为空目录、不缓存；确实没有 voices() 的空目录仍是有效结果。
 */
internal class TtsVoiceCatalogueCache(
    private val load: (TtsEngineSetting, CoroutineContext) -> List<TtsVoice>,
) {
    private val monitor = Any()
    private val entries = LinkedHashMap<TtsEngineSetting, List<TtsVoice>>()

    @Volatile
    var generation: Long = 0L
        private set

    /** 只失效内存条目，不执行脚本；在引擎替换、移除及显式刷新时调用。 */
    fun invalidate(engineId: String) {
        synchronized(monitor) {
            entries.keys.removeAll { it.id == engineId }
            generation++
        }
    }

    /** 返回独立声音副本；代次失效时重试前先核验调用方 Job。 */
    fun voices(
        engine: TtsEngineSetting,
        forceReload: Boolean = false,
        context: CoroutineContext = EmptyCoroutineContext,
    ): List<TtsVoice> {
        checkActive(context)
        val definition = engine.copy(capabilities = engine.capabilities.toList())
        if (forceReload) invalidate(definition.id)
        repeat(3) {
            checkActive(context)
            val before = synchronized(monitor) {
                checkActive(context)
                entries[definition]?.let { return copyVoices(it) }
                generation
            }
            val parsed = copyVoices(load(
                definition.copy(capabilities = definition.capabilities.toList()), context,
            ))
            checkActive(context)
            val accepted = synchronized(monitor) {
                checkActive(context)
                if (generation != before) null else {
                    val current = entries[definition] ?: parsed.also {
                        if (entries.size >= 8) entries.remove(entries.keys.first())
                        entries[definition] = it
                    }
                    copyVoices(current)
                }
            }
            if (accepted != null) return accepted
        }
        checkActive(context)
        error("声音目录持续更新，请重试")
    }

    private fun checkActive(context: CoroutineContext) {
        context[Job]?.ensureActive()
    }

    private fun copyVoices(voices: List<TtsVoice>): List<TtsVoice> = voices.map {
        it.copy(tags = it.tags.orEmpty().toList(), extra = it.extra?.deepCopy())
    }
}
