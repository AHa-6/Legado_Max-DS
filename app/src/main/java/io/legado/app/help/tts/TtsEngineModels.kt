package io.legado.app.help.tts

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import io.legado.app.data.entities.BaseSource

/**
 * TTS 引擎类型。
 *
 * 蝶书原本只有一种「HTTP TTS」（[io.legado.app.data.entities.HttpTTS]）：一个 URL 模板，
 * 由 `AnalyzeUrl` 填词后直接取音频。NG 多出来的这第二种是**脚本引擎**：
 * 引擎本身就是一段 JS，脚本里导出若干函数，由 Kotlin 侧按约定调用，
 * 返回「该怎么发请求」的描述，再由客户端真正发出。
 *
 * 为什么要引入第二种而不是继续用 URL 模板：微软翻译这类接口需要先换 token、
 * 再带 `X-Microsoft-OutputFormat` 等一整套头，还要按音色拼 SSML。这些逻辑写成 JS
 * 才能在换接口时不重新发版；用 URL 模板表达不了「先请求 A 拿 token 再请求 B」。
 */
enum class TtsEngineType {
    /** 系统 / 传统 HTTP TTS（蝶书原有路径） */
    @SerializedName("system")
    SYSTEM,

    /** JS 脚本引擎（内置微软翻译走这条） */
    @SerializedName("script")
    SCRIPT,
}

/** 引擎提供的能力位。UI 据此决定显示哪些调节项，避免给不支持的引擎显示无效滑杆。 */
object TtsCapability {
    const val STYLE_TAGS = "style_tags"
    const val EMOTION = "emotion"
    const val SYNTHESIS_SPEED = "synthesis_speed"
    const val SYNTHESIS_VOLUME = "synthesis_volume"
    const val SYNTHESIS_PITCH = "synthesis_pitch"
}

/**
 * 一个音色。
 *
 * 字段与 NG 的 `TtsVoice` 逐项对齐（含 `@SerializedName`），因为内置脚本会直接
 * `JSON.parse` 这些键名。改名会让脚本读不到数据，而且不会有任何编译期提示。
 */
data class TtsVoice(
    @SerializedName("id")
    val id: String,
    @SerializedName("name")
    val name: String,
    @SerializedName("language")
    val language: String? = null,
    @SerializedName("gender")
    val gender: String? = null,
    @SerializedName("style")
    val style: String? = null,
    @SerializedName("tags")
    val tags: List<String> = emptyList(),
    @SerializedName("sample_text")
    val sampleText: String? = null,
    @SerializedName("extra")
    val extra: JsonObject? = null,
)

/** 合成参数（0~100 的相对值，50 表示默认速度/音量/音调，由脚本换算为引擎协议）。 */
data class TtsSynthesisParams(
    val speed: Int = 50,
    val volume: Int = 50,
    val pitch: Int = 50,
) {
    fun normalized(): TtsSynthesisParams = copy(
        speed = speed.coerceIn(0, 100),
        volume = volume.coerceIn(0, 100),
        pitch = pitch.coerceIn(0, 100),
    )
}

/**
 * 一批音频的冻结合成输入。播放与预缓存用同一 voice() 规则，key 与请求不再各读默认。
 * 外部目录、默认声音或语速随后改变，不会把旧请求音频写进新参数的缓存键。
 */
internal data class TtsSynthesisSnapshot(
    val engineKey: String,
    val kind: TtsCacheParams.Kind,
    val engine: TtsEngineSetting?,
    val voices: List<TtsVoice>,
    val defaultVoice: TtsVoice?,
    val speechRate: Int,
    val cacheSpeedKey: String?,
    val cacheVoiceEnabled: Boolean,
) {
    fun voice(voiceId: String?): TtsVoice? = voiceId?.takeIf { it.isNotBlank() }?.let { id ->
        voices.firstOrNull { it.id == id } ?: TtsVoice(id = id, name = id)
    } ?: defaultVoice

    fun unitKey(chapter: io.legado.app.data.entities.BookChapter, text: String,
        voiceId: String?): TtsCacheStore.UnitKey {
        val effectiveId = voice(voiceId)?.id?.takeIf { it.isNotBlank() }
        return TtsCacheStore.UnitKey(engineKey, TtsCacheStore.chapterKey(chapter), text, cacheSpeedKey,
            if (!voiceId.isNullOrBlank() || cacheVoiceEnabled || kind == TtsCacheParams.Kind.BUILTIN) {
                effectiveId ?: TtsCacheStore.DEFAULT_VOICE_KEY
            } else null)
    }
}

/**
 * 脚本引擎的一条设置。
 *
 * 继承 [BaseSource] 是为了白拿 `evalJS`（它已经处理好 Rhino 作用域、绑定与共享作用域）。
 * 不用自己再搭一套脚本运行时 —— 那正是蝶书与 NG 最容易分叉的地方。
 *
 * @param id 引擎唯一 id。内置引擎用固定常量，用户自建引擎用 uuid
 * @param script 引擎脚本全文
 * @param audioType 返回音频的 MIME，用于校验响应体是不是音频
 */
data class TtsEngineSetting(
    val name: String = "",
    override var concurrentRate: String? = "1",
    override var loginUrl: String? = null,
    override var loginUi: String? = null,
    override var header: String? = null,
    override var jsLib: String? = null,
    override var enabledCookieJar: Boolean? = false,
    val id: String = "",
    val type: TtsEngineType = TtsEngineType.SCRIPT,
    val script: String = "",
    val enabled: Boolean = true,
    val audioType: String? = null,
    val capabilities: List<String> = emptyList(),
    val defaultSpeed: Int = 50,
    val defaultVolume: Int = 50,
    val defaultPitch: Int = 50,
    val description: String? = null,
    val version: String? = null,
    val maxConcurrency: Int = 1,
) : BaseSource {

    override fun getTag(): String = name

    override fun getKey(): String = "ttsEngine:$id"

    /** 该引擎是否声明支持某项能力。 */
    fun supports(capability: String): Boolean = capability in capabilities
}

/**
 * 脚本返回的「合成请求描述」。
 *
 * 这就是整套脚本引擎的契约：脚本不自己发网络请求，只描述「用什么方法、打到哪个地址、
 * 带什么头、什么 body」，由 [TtsScriptEngineClient] 统一发出。
 * 这样做的好处是网络、超时、重试、Cookie、日志全部集中在 Kotlin 侧，
 * 脚本里出现死循环或错误请求也不会绕开这些保护。
 */
data class TtsScriptRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    /** 从响应 JSON 里取音频的路径（如 `audioContent`），为空表示响应体本身就是音频 */
    val audioPath: String? = null,
    val contentType: String? = null,
    /** 请求体 MIME，与返回音频的 [contentType] 分开。 */
    val requestContentType: String? = null,
)