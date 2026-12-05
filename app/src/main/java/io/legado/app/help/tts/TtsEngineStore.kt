package io.legado.app.help.tts

import io.legado.app.constant.AppLog
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

/**
 * TTS 引擎存储（移植自 NG 的 `TtsEngineStore`，保留「内置引擎 + 用户自建」两层）。
 *
 * ## 为什么内置引擎不落库
 *
 * 内置的微软翻译引擎是 App 自带的资产（`assets/defaultData/tts/microsoft_translator.js`）。
 * 把它当成「用户数据」存进数据库会有两个问题：
 * 1. 升级时无法更新 —— 用户在旧版本里已经有这条记录，新版本不会覆盖它，
 *    脚本的 bug 修复永远发不出去；
 * 2. 用户误改后无法恢复 —— 没有「改回默认」的语义。
 *
 * 因此这里的策略是：**内置引擎永远从 assets 现读**（脚本内容随版本走），
 * 只把「启用状态 / 选中音色」这类用户偏好存在 SharedPreferences 里。
 * 用户自建的脚本引擎才存 SharedPreferences 全文。
 *
 * ## 与 NG 的差异
 *
 * NG 把引擎、音色都做成 Room 实体（`TtsEngineRuntimeEntity` / `TtsVoiceEntity`），
 * 因为它的引擎列表要支持导入导出与跨设备同步。蝶书现阶段只需要「内置引擎可用」，
 * 引入两张表要连带改数据库版本与迁移，收益不匹配风险。
 * 将来要支持用户自建引擎市场时再升级成表，那时 [TtsEngineSetting] 已经是干净的数据类，迁移成本可控。
 */
object TtsEngineStore {

    /** 内置微软翻译引擎的固定 id，与脚本头部的 `@uuid` 必须一致。 */
    const val MICROSOFT_TRANSLATOR_ID = "builtin_microsoft_translator"
    const val BOOK_ENGINE_SELECTION = "builtin_microsoft_translator"

    private const val ASSET_PATH = "defaultData/tts/microsoft_translator.js"
    private const val PREF_ENABLED = "ttsEngineEnabled"
    private const val PREF_SELECTED_VOICE = "ttsEngineSelectedVoice"

    @Volatile
    private var builtinCache: TtsEngineSetting? = null

    /**
     * 读出内置引擎。
     *
     * 读 assets 是一次 IO，缓存在内存里，进程内只做一次。
     */
    fun builtinEngine(): TtsEngineSetting {
        builtinCache?.let { return it }
        synchronized(this) {
            builtinCache?.let { return it }
            val script = runCatching {
                appCtx.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
            }.getOrElse {
                AppLog.put("内置 TTS 引擎脚本读取失败", it)
                ""
            }
            val meta = parseScriptHeader(script)
            val engine = TtsEngineSetting(
                id = MICROSOFT_TRANSLATOR_ID,
                name = meta["name"] ?: "微软翻译",
                type = TtsEngineType.SCRIPT,
                script = script,
                enabled = appCtx.getPrefString("${PREF_ENABLED}_$MICROSOFT_TRANSLATOR_ID") != "false",
                audioType = meta["audioType"] ?: "audio/mpeg",
                capabilities = (meta["capabilities"] ?: "")
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() },
                defaultSpeed = meta["defaultSpeed"]?.toIntOrNull() ?: 50,
                defaultVolume = meta["defaultVolume"]?.toIntOrNull() ?: 50,
                defaultPitch = meta["defaultPitch"]?.toIntOrNull() ?: 50,
                description = meta["description"],
                version = meta["version"],
                maxConcurrency = meta["maxConcurrency"]?.toIntOrNull() ?: 1,
                concurrentRate = (meta["maxConcurrency"] ?: "1"),
                enabledCookieJar = meta["cookieJar"] == "true",
            )
            builtinCache = engine
            return engine
        }
    }

    /** 该内置引擎是否被用户启用。 */
    fun isBuiltinEnabled(): Boolean = builtinEngine().enabled

    fun setBuiltinEnabled(enabled: Boolean) {
        appCtx.putPrefString("${PREF_ENABLED}_$MICROSOFT_TRANSLATOR_ID", enabled.toString())
        builtinCache = null
    }

    /** 用户为内置引擎选中的音色 id；空表示用引擎默认（脚本自己决定）。 */
    fun selectedVoiceId(): String =
        appCtx.getPrefString("${PREF_SELECTED_VOICE}_$MICROSOFT_TRANSLATOR_ID").orEmpty()

    fun setSelectedVoiceId(voiceId: String) {
        appCtx.putPrefString("${PREF_SELECTED_VOICE}_$MICROSOFT_TRANSLATOR_ID", voiceId)
    }

    /**
     * 解析脚本头部的元数据。
     *
     * 脚本用 `// @key value` 的注释声明元信息（与书源 / 订阅源的脚本头同款约定）。
     * 之所以不把元数据另存一份 JSON：多一份数据就多一处会与脚本不同步的地方，
     * 而脚本头部本来就是这类信息的天然位置。
     */
    private fun parseScriptHeader(script: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        script.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (!trimmed.startsWith("//")) return@forEach
            val body = trimmed.removePrefix("//").trim()
            if (!body.startsWith("@")) return@forEach
            val content = body.removePrefix("@")
            val space = content.indexOf(' ')
            if (space <= 0) return@forEach
            val key = content.substring(0, space)
            val value = content.substring(space + 1).trim()
            map[key] = value
        }
        return map
    }

    /** 音色列表（带内存缓存，脚本内目录是常量，不必每次重算）。 */
    @Volatile
    private var voicesCache: List<TtsVoice>? = null

    fun voices(forceReload: Boolean = false): List<TtsVoice> {
        if (!forceReload) voicesCache?.let { return it }
        val list = TtsScriptEngineClient.fetchVoices(builtinEngine())
        voicesCache = list
        return list
    }

    /** 当前选中的音色对象；没选过时取列表第一个，列表为空时返回 null。 */
    fun selectedVoice(): TtsVoice? {
        val list = voices()
        if (list.isEmpty()) return null
        val id = selectedVoiceId()
        return list.firstOrNull { it.id == id } ?: list.first()
    }
}