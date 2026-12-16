package io.legado.app.help.tts

import com.google.gson.JsonParser
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

/**
 * 目录解析与 Store 的快照校验分离；脚本只能在调用方 monitor 外执行。
 *
 * capture 必须返回独立值快照，包含实际路由、书级修订和完整脚本定义；accept 只做短操作，
 * 允许在重验成功的同一临界区提交。连续变化最多尝试三次，失败交回原有错误出口。
 * 目录由调用方的共用入口加载；本类只在单次重验期间复用，且刷新代次变化立即弃用。
 */
internal class TtsVoiceCatalogueResolver(
    private val generation: () -> Long = { 0L },
    private val parseVoicesWithContext: ((TtsEngineSetting, CoroutineContext) -> List<TtsVoice>)? = null,
    private val parseVoices: (TtsEngineSetting) -> List<TtsVoice>,
) {

    fun <S : Any, R : Any> resolve(
        monitor: Any,
        capture: () -> S,
        engine: (S) -> TtsEngineSetting?,
        checkActive: () -> Unit = {},
        context: CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        accept: (S, List<TtsVoice>) -> R,
    ): R {
        check(!Thread.holdsLock(monitor)) { "目录解析不能从 Store 锁内调用" }
        val attemptCache = LinkedHashMap<TtsEngineSetting, List<TtsVoice>>()
        var cachedGeneration = generation()
        repeat(3) {
            ensureActive(context, checkActive)
            val catalogueGeneration = generation()
            if (cachedGeneration != catalogueGeneration) {
                attemptCache.clear()
                cachedGeneration = catalogueGeneration
            }
            val before = synchronized(monitor) { capture() }
            val definition = engine(before)
            val voices = if (definition == null) emptyList() else attemptCache.getOrPut(definition) {
                val parsed = parseVoicesWithContext?.invoke(definition.copy(), context)
                    ?: parseVoices(definition.copy())
                parsed.map { voice ->
                    voice.copy(tags = voice.tags.orEmpty().toList(), extra = voice.extra?.deepCopy())
                }
            }
            ensureActive(context, checkActive)
            val accepted = synchronized(monitor) {
                ensureActive(context, checkActive)
                if (generation() == catalogueGeneration && capture() == before) accept(before, voices) else null
            }
            if (accepted != null) return accepted
        }
        ensureActive(context, checkActive)
        error("听书配置或引擎已更新，请刷新后重试")
    }

    private fun ensureActive(context: CoroutineContext, checkActive: () -> Unit) {
        context[Job]?.ensureActive()
        checkActive()
    }

    companion object {
        /** 与脚本客户端同一 voices({}, null) 约定，只生成表达式，不执行脚本。 */
        fun catalogueScript(script: String): String = """
            $script
            (function() {
                if (typeof voices !== 'function') return null;
                var value = voices({}, null);
                if (value == null) return null;
                return typeof value === 'string' ? value : JSON.stringify(value);
            })();
        """.trimIndent()

        /** 缺函数/null/空数组表示无目录；脚本执行与坏 JSON 异常由 Repository 传给 VM。 */
        fun parseVoices(raw: String?): List<TtsVoice> {
            if (raw == null || raw.trim() == "null") return emptyList()
            val json = JsonParser.parseString(raw)
            require(json.isJsonArray) { "声音目录必须为数组" }
            require(json.asJsonArray.all { row ->
                row.isJsonObject && listOf("id", "name").all { field ->
                    row.asJsonObject.get(field)?.let { it.isJsonPrimitive && it.asJsonPrimitive.isString } == true
                }
            }) { "声音目录缺少 id/name 或包含空项" }
            return GSON.fromJsonArray<TtsVoice>(raw).getOrThrow()
                .map { it.copy(tags = it.tags.orEmpty()) }
        }

        /** 与旧播放规则一致：已选项、目录首项、仅 id 的兼容声音依次回退。 */
        fun defaultVoice(voices: List<TtsVoice>, selectedId: String): TtsVoice? =
            voices.firstOrNull { it.id == selectedId } ?: voices.firstOrNull()
                ?: selectedId.takeIf { it.isNotBlank() }?.let { TtsVoice(id = it, name = it) }
    }
}
