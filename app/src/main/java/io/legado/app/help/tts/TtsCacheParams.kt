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
 * 蝶书的引擎判定比 legadoC 简单：只有「数字 id = HTTP TTS」和「其他/空 = 系统 TTS」两种。
 */
object TtsCacheParams {

    /** 引擎种类。 */
    enum class Kind { SYSTEM, HTTP }

    /**
     * 引擎选择值原串（书级优先，回落全局）。
     *
     * 与 [io.legado.app.model.ReadAloud.ttsEngine] 完全同源：
     * 那边是 `ReadBook.book?.getTtsEngine() ?: AppConfig.ttsEngine`。
     */
    fun engineSelection(book: Book): String? {
        val raw = book.getTtsEngine() ?: AppConfig.ttsEngine
        return raw?.takeIf { it.isNotBlank() }
    }

    fun kind(book: Book): Kind {
        val selected = engineSelection(book) ?: return Kind.SYSTEM
        return if (StringUtils.isNumeric(selected)) Kind.HTTP else Kind.SYSTEM
    }

    /** 系统 TTS 的引擎包名；null 表示用系统默认引擎。 */
    fun engineValue(book: Book): String? {
        val raw = engineSelection(book) ?: return null
        return GSON.fromJsonObject<SelectItem<String>>(raw).getOrNull()?.value
    }

    /**
     * 缓存 key 的引擎维度。
     *
     * - HTTP：数字 id 原串（换 TTS 服务必须重新合成）
     * - 系统：引擎包名，未指定时用 [TtsCacheStore.DEFAULT_ENGINE_KEY]
     */
    fun engineKey(book: Book): String {
        val selected = engineSelection(book) ?: return TtsCacheStore.DEFAULT_ENGINE_KEY
        if (kind(book) != Kind.SYSTEM) return selected
        return engineValue(book)?.takeIf { it.isNotBlank() } ?: TtsCacheStore.DEFAULT_ENGINE_KEY
    }

    /**
     * 缓存 key 的语速维度。
     *
     * 跟随系统语速时拿不到真实值（语速由系统 TTS 内部按包名配置决定），
     * 退化成 [TtsCacheStore.FOLLOW_SYS_SPEED_KEY]；否则用应用内的语速档位。
     */
    fun speedKey(): String {
        if (AppConfig.ttsFlowSys) return TtsCacheStore.FOLLOW_SYS_SPEED_KEY
        return AppConfig.ttsSpeechRate.toString()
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
    fun voiceKey(voiceName: String?): String =
        voiceName?.takeIf { it.isNotBlank() } ?: TtsCacheStore.DEFAULT_VOICE_KEY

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