package io.legado.app.help.tts

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.domain.model.TtsBookVoicePolicy
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.ai.TtsCastVoiceSnapshot
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.utils.GSON
import io.legado.app.utils.StringUtils
import io.legado.app.utils.fromJsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * 朗读引擎参数解析。
 *
 * 批量预缓存与实时朗读**必须共用同一份解析**，否则缓存 key 与真实合成参数对不上，
 * 批量缓存的几个 G 文件永远不会被播放命中。这是 legadoC 用注释反复强调的点
 * （`TtsCacheParams` 的 KDoc 原话：「两处消费共享同一判定顺序，禁止漂移」）。
 *
 * 引擎类型和是否启用内置脚本分别检查；否则数字 id 为 HTTP，其他配置为系统 TTS。
 */
object TtsCacheParams {

    /** 引擎种类。 */
    enum class Kind { SYSTEM, HTTP, BUILTIN, SCRIPT }

    /**
     * 引擎选择值原串（书级优先，回落全局）。
     *
     * 与 [io.legado.app.model.ReadAloud.ttsEngine] 完全同源：
     * 那边是 `ReadBook.book?.getTtsEngine() ?: AppConfig.ttsEngine`。
     */
    fun engineSelection(book: Book?): String? {
        val raw = book?.getTtsEngine() ?: AppConfig.ttsEngine
        return raw?.takeIf { it.isNotBlank() }
    }

    /**
     * 书名/引擎选择串的前缀：用户导入的脚本引擎。
     *
     * 不能直接写引擎 id，否则 [kind] 会把它当成系统 TTS 的 JSON（判不出数字就走 SYSTEM），
     * 而 [StringUtils.isNumeric] 也会把纯数字引擎 id 误判成 HTTP 规则的 id。
     * 用一个不可能与 HTTP 数字 id / JSON 冲突的前缀，路由判定才没有歧义。
     */
    const val SCRIPT_ENGINE_PREFIX = "script:"

    /** 把导入引擎 id 编成可持久化的选择串。 */
    fun scriptSelection(engineId: String): String = SCRIPT_ENGINE_PREFIX + engineId

    /** 选择串对应的导入引擎 id；不是脚本引擎时返回 null。 */
    fun scriptEngineId(selection: String?): String? =
        selection?.takeIf { it.startsWith(SCRIPT_ENGINE_PREFIX) }
            ?.removePrefix(SCRIPT_ENGINE_PREFIX)
            ?.takeIf { it.isNotBlank() }

    fun kind(book: Book?): Kind {
        val bookSelection = book?.getTtsEngine()
        if (bookSelection == TtsEngineStore.BOOK_ENGINE_SELECTION) return Kind.BUILTIN
        // 脚本引擎必须先判：它的选择串带前缀，既非数字也不是系统 TTS 的 JSON
        if (scriptEngineId(bookSelection) != null) return Kind.SCRIPT
        if (bookSelection == null && TtsEngineStore.isBuiltinEnabled()) return Kind.BUILTIN
        val selected = engineSelection(book) ?: return Kind.SYSTEM
        if (scriptEngineId(selected) != null) return Kind.SCRIPT
        return if (StringUtils.isNumeric(selected)) Kind.HTTP else Kind.SYSTEM
    }

    /** 实际选择键用于书级 map/命令；与带版本的音频缓存 engineKey 不混用。 */
    fun selectionKey(book: Book?): String = when (kind(book)) {
        Kind.BUILTIN -> "builtin"
        Kind.SCRIPT -> scriptSelection(scriptEngineId(engineSelection(book)).orEmpty())
        Kind.HTTP -> "http:${engineSelection(book)}"
        Kind.SYSTEM -> engineValue(book)?.takeIf { it.isNotBlank() }?.let { "system:$it" } ?: "system"
    }

    /** 只解析书声音这一层；角色/类型兜底由调用方作为 voiceId 先处理。 */
    internal fun resolveBookVoice(config: TtsCastConfig, selectionKey: String,
        voices: List<TtsVoice>, engineDefault: TtsVoice?): TtsVoice? {
        if (!TtsBookVoicePolicy.supportsEngine(selectionKey)) return engineDefault
        val requested = config.singleVoiceId(selectionKey).takeIf { it.isNotBlank() } ?: return engineDefault
        val effectiveId = TtsBookVoicePolicy.effectiveId(requested, engineDefault?.id)
        return voices.firstOrNull { it.id == effectiveId } ?: TtsVoice(id = effectiveId, name = effectiveId)
    }

    private data class SynthesisState(
        val stored: TtsCastVoiceSnapshot,
        val kind: Kind,
        val selectionKey: String,
        val cacheEngineKey: String,
        val engine: TtsEngineSetting?,
        val selectedVoiceId: String,
        val speechRate: Int,
        val cacheSpeed: String?,
        val cacheVoiceEnabled: Boolean,
    )

    private val voiceCatalogues = TtsVoiceCatalogueResolver(
        generation = { TtsEngineStore.catalogueGeneration },
        parseVoicesWithContext = { engine, context ->
            TtsEngineStore.catalogueForEngine(engine, context = context)
        },
    ) { TtsEngineStore.catalogueForEngine(it) }

    /**
     * 在 IO 调用；只在 Store 短锁内捕获、重验配置，脚本目录在锁外按捕获的定义解析。
     * 显式 config 属于预缓存同批角色计划，过期时拒绝，避免计划和声音拼接成两份快照。
     */
    internal fun freezeSynthesis(
        book: Book,
        config: TtsCastConfig? = null,
        context: CoroutineContext = EmptyCoroutineContext,
    ): TtsSynthesisSnapshot {
        val loaded = voiceCatalogues.resolve(TtsCastStore, capture = {
            val stored = TtsCastStore.voiceSnapshot(book.bookUrl)
            check(config == null || config == stored.config) { "听书配置已更新，请重试缓存" }
            val kind = kind(book)
            val selectionKey = selectionKey(book)
            val engine = TtsEngineStore.engineForKey(selectionKey)?.let { it.copy(capabilities = it.capabilities.toList()) }
            val selectedId = if (TtsBookVoicePolicy.supportsEngine(selectionKey)) {
                TtsEngineStore.selectedVoiceForKey(selectionKey)
            } else ""
            val speechRate = AppConfig.speechRatePlay + 5
            val cacheSpeed = if (AppConfig.ttsCacheKeySpeed || kind == Kind.BUILTIN) {
                when (kind) {
                    Kind.BUILTIN -> builtinSynthesisParams(speechRate).speed.toString()
                    Kind.SCRIPT -> scriptSynthesisParams(speechRate).speed.toString()
                    Kind.SYSTEM -> if (AppConfig.ttsFlowSys) TtsCacheStore.FOLLOW_SYS_SPEED_KEY else (speechRate - 5).toString()
                    else -> (speechRate - 5).toString()
                }
            } else null
            val cacheEngineKey = when (kind) {
                Kind.BUILTIN -> builtinEngineKey()
                Kind.SCRIPT -> "$selectionKey:${engine?.version?.ifBlank { "0" } ?: "0"}"
                else -> engineKey(book)
            }
            SynthesisState(stored, kind, selectionKey, cacheEngineKey, engine, selectedId, speechRate,
                cacheSpeed, AppConfig.ttsCacheKeyVoice || kind == Kind.BUILTIN ||
                    stored.config.singleVoiceId(selectionKey).isNotBlank())
        }, engine = { it.engine }, context = context, accept = { state, voices -> state to voices })
        val (state, voices) = loaded
        val defaultVoice = resolveBookVoice(state.stored.config, state.selectionKey, voices,
            TtsVoiceCatalogueResolver.defaultVoice(voices, state.selectedVoiceId))
        return TtsSynthesisSnapshot(state.cacheEngineKey, state.kind, state.engine, voices, defaultVoice,
            state.speechRate, state.cacheSpeed, state.cacheVoiceEnabled)
    }

    /** 当前生效的脚本引擎设置；不是脚本引擎时为 null。 */
    fun scriptEngine(book: Book?): TtsEngineSetting? {
        // 按选择串取 id，不能走 engineKey：那是缓存键（带版本后缀），这里要的是当前选择
        val id = scriptEngineId(engineSelection(book)) ?: return null
        return TtsEngineStore.importedEngines()
            .firstOrNull { it.id == id }
            ?.let { TtsEngineStore.toEngine(it) }
    }

    /**
     * 按缓存键里的引擎键取脚本引擎。
     *
     * 键形如 `script:<engineId>:<version>`。预缓存按 key 反查引擎而不是按 book 反查：
     * 一个单元从排队到合成之间，用户可能已经把这本书切成别的引擎，
     * 那时仍要按**当初生成这个 key 的引擎**去合成，否则缓存内容与键不符。
     */
    fun scriptEngineFor(engineKey: String?): TtsEngineSetting? {
        if (engineKey.isNullOrBlank() || !engineKey.startsWith("script:")) return null
        val id = engineKey.removePrefix("script:").substringBefore(':')
        if (id.isBlank()) return null
        return TtsEngineStore.importedEngines()
            .firstOrNull { it.id == id }
            ?.let { TtsEngineStore.toEngine(it) }
    }

    /** 按已解析出的引擎取音色（预缓存按 key 反查引擎后使用）。 */
    fun scriptVoiceFor(engine: TtsEngineSetting, voiceName: String? = null): TtsVoice? {
        val requested = voiceName?.takeIf { it.isNotBlank() }
        val list = TtsEngineStore.importedVoices(engine)
        if (requested != null) {
            return list.firstOrNull { it.id == requested } ?: TtsVoice(id = requested, name = requested)
        }
        val selectedId = TtsEngineStore.importedSelectedVoiceId(engine.id)
        return list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
    }

    /** 系统 TTS 的引擎包名；null 表示用系统默认引擎。 */
    fun engineValue(book: Book?): String? {
        val raw = engineSelection(book) ?: return null
        return GSON.fromJsonObject<SelectItem<String>>(raw).getOrNull()?.value
    }

    /**
     * 缓存 key 的引擎维度。
     *
     * - HTTP：数字 id 原串（换 TTS 服务必须重新合成）
     * - 脚本引擎：`script:<id>:<version>`，脚本升级后旧音频不再命中
     * - 系统：引擎包名，未指定时用 [TtsCacheStore.DEFAULT_ENGINE_KEY]
     */
    fun engineKey(book: Book?): String {
        when (kind(book)) {
            Kind.BUILTIN -> return builtinEngineKey()
            Kind.SCRIPT -> {
                val id = scriptEngineId(engineSelection(book)).orEmpty()
                // 带上版本：用户覆盖导入同 id 的新脚本后，旧缓存必须失效，
                // 否则会拿旧脚本合成的音频去配新脚本的音色。
                val version = TtsEngineStore.importedEngines()
                    .firstOrNull { it.id == id }
                    ?.let { TtsEngineStore.parseVersion(it.script) }
                    .orEmpty()
                return "script:$id:${version.ifBlank { "0" }}"
            }

            Kind.HTTP, Kind.SYSTEM -> Unit
        }
        val selected = engineSelection(book) ?: return TtsCacheStore.DEFAULT_ENGINE_KEY
        if (kind(book) != Kind.SYSTEM) return selected
        return engineValue(book)?.takeIf { it.isNotBlank() } ?: TtsCacheStore.DEFAULT_ENGINE_KEY
    }

    /** 内置音频独立升级 key；即使用户关闭语速维度，也不复用旧量纲的错误音频。 */
    fun builtinEngineKey(): String = "builtin:${TtsEngineStore.MICROSOFT_TRANSLATOR_ID}:rate-v2"

    /**
     * 将应用的十分之一倍速（10 = 1×，原 pref 档位 + 5）转换为微软脚本的 0~100。
     *
     * 脚本 0/50/100 分别是 0.5×/1×/2×，两侧斜率不同；超过 2× 的部分由
     * [builtinPlaybackSpeed] 在播放器补足。播放与预缓存都必须使用这份参数。
     */
    fun builtinSynthesisParams(speakSpeed: Int = AppConfig.speechRatePlay + 5): TtsSynthesisParams {
        val speed = speakSpeed.coerceIn(5, 20)
        return TtsSynthesisParams(speed = if (speed <= 10) (speed - 5) * 10 else speed * 5)
    }

    /** 脚本最高合成 2×；只在内置引擎播放时补足应用提供的 2~5× 档位。 */
    fun builtinPlaybackSpeed(speakSpeed: Int = AppConfig.speechRatePlay + 5): Float =
        (speakSpeed.coerceIn(5, 50) / 20f).coerceAtLeast(1f)

    /**
     * 缓存 key 的语速维度。
     *
     * 系统语速内部按包名配置决定时退化成 [TtsCacheStore.FOLLOW_SYS_SPEED_KEY]；
     * 内置脚本与导入脚本记录真实合成的 speed（超过 2× 由播放器补足），其余保留应用语速档位。
     */
    fun speedKey(book: Book?): String {
        val kind = kind(book)
        if (kind == Kind.BUILTIN) return builtinSynthesisParams().speed.toString()
        if (kind == Kind.SCRIPT) return scriptSynthesisParams().speed.toString()
        if (kind == Kind.SYSTEM && AppConfig.ttsFlowSys) return TtsCacheStore.FOLLOW_SYS_SPEED_KEY
        return AppConfig.speechRatePlay.toString()
    }

    /**
     * 导入脚本的合成参数。
     *
     * 与内置脚本同一套档位换算：脚本普遍按 0/50/100 = 0.5×/1×/2× 解释 speed，
     * 各脚本作者不必再自己实现「应用档位 → 服务语速」的映射，
     * 也保证换引擎后语速手感一致。
     */
    fun scriptSynthesisParams(speakSpeed: Int = AppConfig.speechRatePlay + 5): TtsSynthesisParams =
        builtinSynthesisParams(speakSpeed)

    /**
     * 缓存 key 的音色维度。
     *
     * - HTTP 引擎（[voiceName] 为空）：无音色概念，记默认值
     * - HTTP 引擎 + 多角色：拿说话人对应的音色 id
     * - 系统引擎：拿传入的 voice name
     *
     * 多角色是这里唯一会传入非空 [voiceName] 的场景，
     * 所以「同一句文本被不同角色说出来」会自然分裂成不同的缓存文件。
     */
    fun voiceKey(book: Book, voiceName: String?): String = when (kind(book)) {
        Kind.BUILTIN, Kind.SCRIPT -> freezeSynthesis(book).voice(voiceName)?.id ?: TtsCacheStore.DEFAULT_VOICE_KEY
        else -> voiceName?.takeIf { it.isNotBlank() } ?: TtsCacheStore.DEFAULT_VOICE_KEY
    }

    /** 内置默认音色与多角色覆盖共用解析，合成参数和缓存 key 不各猜一次。 */
    fun builtinVoice(voiceName: String? = null): TtsVoice? {
        val requested = voiceName?.takeIf { it.isNotBlank() } ?: return TtsEngineStore.selectedVoice()
        return TtsEngineStore.voices().firstOrNull { it.id == requested }
            ?: TtsVoice(id = requested, name = requested)
    }

    /**
     * 导入脚本的音色解析。
     *
     * 脚本引擎的音色由各脚本自己的 `voices()` 决定，不能复用内置引擎的目录；
     * 取不到目录时按「音色 id 即名字」兜底，脚本仍能按 id 拼请求。
     */
    fun scriptVoice(book: Book?, voiceName: String? = null): TtsVoice? {
        val engine = scriptEngine(book) ?: return voiceName?.takeIf { it.isNotBlank() }
            ?.let { TtsVoice(id = it, name = it) }
        val requested = voiceName?.takeIf { it.isNotBlank() }
        val list = TtsEngineStore.importedVoices(engine)
        if (requested != null) {
            return list.firstOrNull { it.id == requested } ?: TtsVoice(id = requested, name = requested)
        }
        // 本书覆盖不写引擎全局默认；两个实际脚本引擎的同名 id 也不共享覆盖。
        val selectedId = TtsEngineStore.importedSelectedVoiceId(engine.id)
        val engineDefault = list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
        return if (book == null) engineDefault else resolveBookVoice(TtsCastStore.get(book.bookUrl),
            scriptSelection(engine.id), list, engineDefault)
    }

    /** 播放端消费入口：与批量缓存同源的单元 key。 */
    fun playbackUnitKey(
        book: Book,
        chapter: io.legado.app.data.entities.BookChapter,
        text: String,
        voiceName: String? = null,
    ): TtsCacheStore.UnitKey = if (kind(book) == Kind.BUILTIN || kind(book) == Kind.SCRIPT) {
        freezeSynthesis(book).unitKey(chapter, text, voiceName)
    } else TtsCacheStore.buildUnitKey(book, chapter, text, voiceName)

    /**
     * 批量缓存不可用的原因；null = 可用。
     *
     * 蝶书没有音频书/插件引擎，所以只需要拦一种情况：
     * 系统 TTS 走的是 `TextToSpeech.synthesizeToFile`，可以缓存，但需要单独实现；
     * 这里先允许，由执行器按引擎类型分派。
     */
    fun unavailableReason(): Int? = null
}