package io.legado.app.help.tts

import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.utils.GSON
import io.legado.app.utils.StringUtils
import io.legado.app.utils.fromJsonObject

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
    enum class Kind { SYSTEM, HTTP, BUILTIN }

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

    fun kind(book: Book?): Kind {
        val bookSelection = book?.getTtsEngine()
        if (bookSelection == TtsEngineStore.BOOK_ENGINE_SELECTION) return Kind.BUILTIN
        if (bookSelection == null && TtsEngineStore.isBuiltinEnabled()) return Kind.BUILTIN
        val selected = engineSelection(book) ?: return Kind.SYSTEM
        return if (StringUtils.isNumeric(selected)) Kind.HTTP else Kind.SYSTEM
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
     * - 系统：引擎包名，未指定时用 [TtsCacheStore.DEFAULT_ENGINE_KEY]
     */
    fun engineKey(book: Book?): String {
        if (kind(book) == Kind.BUILTIN) return builtinEngineKey()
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
     * 内置脚本记录真实合成的 speed（超过 2× 由播放器补足），其余保留应用语速档位。
     */
    fun speedKey(book: Book?): String {
        if (kind(book) == Kind.BUILTIN) return builtinSynthesisParams().speed.toString()
        if (kind(book) == Kind.SYSTEM && AppConfig.ttsFlowSys) return TtsCacheStore.FOLLOW_SYS_SPEED_KEY
        return AppConfig.speechRatePlay.toString()
    }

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
    fun voiceKey(book: Book, voiceName: String?): String = if (kind(book) == Kind.BUILTIN) {
        builtinVoice(voiceName)?.id ?: TtsCacheStore.DEFAULT_VOICE_KEY
    } else voiceName?.takeIf { it.isNotBlank() } ?: TtsCacheStore.DEFAULT_VOICE_KEY

    /** 内置默认音色与多角色覆盖共用解析，合成参数和缓存 key 不各猜一次。 */
    fun builtinVoice(voiceName: String? = null): TtsVoice? {
        val requested = voiceName?.takeIf { it.isNotBlank() } ?: return TtsEngineStore.selectedVoice()
        return TtsEngineStore.voices().firstOrNull { it.id == requested }
            ?: TtsVoice(id = requested, name = requested)
    }

    /** 播放端消费入口：与批量缓存同源的单元 key。 */
    fun playbackUnitKey(
        book: Book,
        chapter: io.legado.app.data.entities.BookChapter,
        text: String,
        voiceName: String? = null,
    ): TtsCacheStore.UnitKey = TtsCacheStore.buildUnitKey(book, chapter, text, voiceName)

    /**
     * 批量缓存不可用的原因；null = 可用。
     *
     * 蝶书没有音频书/插件引擎，所以只需要拦一种情况：
     * 系统 TTS 走的是 `TextToSpeech.synthesizeToFile`，可以缓存，但需要单独实现；
     * 这里先允许，由执行器按引擎类型分派。
     */
    fun unavailableReason(): Int? = null
}