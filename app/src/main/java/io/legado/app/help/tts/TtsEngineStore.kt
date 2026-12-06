package io.legado.app.help.tts

import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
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

    // ── 用户导入的脚本引擎 ─────────────────────────────────────────────
    //
    // 设计取舍：蝶书没有 engine 表，也没有 engine 列表 UI（第 6 项之前的版本只认内置那一个）。
    // 为了「导入脚本」这件事能真正落地又不引出一次数据库迁移，导入的脚本按原文存在
    // 一个 pref 字符串数组里，读取时现解析脚本头拿 name/id/audioType。
    // 这与 [builtinEngine] 的「每次从 assets 现读」是同一思路：脚本原文是唯一事实来源，
    // 元信息不另存一份，避免脚本改了而元信息没跟上。

    /** 导入冲突的策略。 */
    enum class ImportConflict { OVERWRITE, KEEP_BOTH }

    /** 一条用户导入的脚本引擎。 */
    data class ImportedEngine(
        val id: String,
        val name: String,
        val script: String,
        val audioType: String?,
    )

    /** 读取全部用户导入的脚本引擎（按导入顺序）。 */
    fun importedEngines(): List<ImportedEngine> {
        val raw = appCtx.getPrefString(PreferKey.ttsImportedScripts).orEmpty()
        if (raw.isBlank()) return emptyList()
        val list = runCatching {
            GSON.fromJsonArray<String>(raw).getOrThrow()
        }.getOrElse { return emptyList() }
        return list.mapNotNull { script -> parseImported(script) }
    }

    /**
     * 把一个 [TtsEngineSetting] 当成可导入的脚本。
     *
     * 引擎是否可用于「读」，判定顺序与 [TtsCacheParams.kind] 一致：
     * 用户导入的引擎暂时不参与 TtsCacheParams 的判定（那里只认内置与 HTTP），
     * 所以这里只负责「存下来、能列出来、能试听」，
     * 真正把它设为全书引擎还需要后续把 kind 判定打通，不在本次范围。
     */
    fun importScript(
        script: String,
        conflict: ImportConflict = ImportConflict.KEEP_BOTH,
    ): Result<ImportedEngine> {
        val trimmed = script.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("导入内容为空"))
        }
        val parsed = parseImported(trimmed)
            ?: return Result.failure(IllegalArgumentException("脚本缺少 @name / @uuid 头部声明"))
        synchronized(this) {
            val current = importedEngines()
            val existing = current.firstOrNull { it.id == parsed.id || it.name == parsed.name }
            val next = when {
                existing == null -> current + parsed
                conflict == ImportConflict.OVERWRITE -> current.map { if (it === existing) parsed else it }
                else -> current + parsed.copy(
                    // 保留两者时 id 必须唯一：脚本头的 uuid 相同，加序号后缀区分
                    id = uniqueImportedId(parsed.id, current),
                )
            }
            writeImported(next)
        }
        return Result.success(parsed)
    }

    /** 删除一个用户导入的引擎。内置引擎不在这个列表里，因此不会被删掉。 */
    fun removeImportedEngine(id: String): Boolean {
        synchronized(this) {
            val current = importedEngines()
            val next = current.filterNot { it.id == id }
            if (next.size == current.size) return false
            writeImported(next)
        }
        // 顺带清掉该引擎的音色选择：引擎删了还留着 pref 会在下次同名导入时串音色
        appCtx.putPrefString("${PREF_SELECTED_VOICE}_$id", "")
        return true
    }

    /** 脚本头里的版本号，用于缓存键失效（脚本升级后旧音频不可复用）。 */
    fun parseVersion(script: String): String =
        parseScriptHeader(script)["version"].orEmpty()

    /** 用户为某个导入引擎选中的音色 id；空表示用脚本目录第一项。 */
    fun importedSelectedVoiceId(engineId: String): String =
        appCtx.getPrefString("${PREF_SELECTED_VOICE}_$engineId").orEmpty()

    fun setImportedSelectedVoiceId(engineId: String, voiceId: String) {
        appCtx.putPrefString("${PREF_SELECTED_VOICE}_$engineId", voiceId)
        voicesCache = null
    }

    /** 导入引擎的音色目录（各引擎独立缓存，避免切换引擎时互相覆盖）。 */
    fun importedVoices(engine: TtsEngineSetting, forceReload: Boolean = false): List<TtsVoice> {
        if (!forceReload) importedVoicesCache[engine.id]?.let { return it }
        val list = runCatching { TtsScriptEngineClient.fetchVoices(engine) }.getOrElse { emptyList() }
        importedVoicesCache[engine.id] = list
        return list
    }

    private val importedVoicesCache = mutableMapOf<String, List<TtsVoice>>()

    private fun writeImported(engines: List<ImportedEngine>) {
        appCtx.putPrefString(
            PreferKey.ttsImportedScripts,
            GSON.toJson(engines.map { it.script }),
        )
    }

    private fun uniqueImportedId(base: String, existing: List<ImportedEngine>): String {
        val used = existing.mapTo(mutableSetOf()) { it.id }
        var index = 2
        while (true) {
            val candidate = "$base-$index"
            if (candidate !in used) return candidate
            index++
        }
    }

    /**
     * 解析一份导入的脚本。
     *
     * 只要头里有 `@name` 就认为是一份引擎脚本：`@uuid` 可以由名字派生，
     * 但名字不能凭空来——一个没有名字的引擎在列表里没法选。
     */
    private fun parseImported(script: String): ImportedEngine? {
        val meta = parseScriptHeader(script)
        val name = meta["name"]?.takeIf { it.isNotBlank() } ?: return null
        val id = meta["uuid"]?.takeIf { it.isNotBlank() }
            ?: ("imported_" + Integer.toHexString(name.hashCode()))
        return ImportedEngine(
            id = id,
            name = name,
            script = script,
            audioType = meta["audioType"],
        )
    }

    /**
     * 把导入条目转成可执行引擎。
     *
     * 与 [builtinEngine] 走同一条解析，唯一区别是脚本来自 pref 而不是 assets。
     */
    fun toEngine(setting: ImportedEngine): TtsEngineSetting {
        val meta = parseScriptHeader(setting.script)
        return TtsEngineSetting(
            id = setting.id,
            name = setting.name,
            type = TtsEngineType.SCRIPT,
            script = setting.script,
            // 尊重脚本头里的 @enabled：资源中心里 StepAudio 这类需要自己填 API Key 的引擎
            // 在脚本里标了 false，若强行置 true，列表里会出现一个点了必然报错的引擎。
            // 用户确实要用时在引擎管理里手动启用。
            enabled = parseScriptEnabled(setting.script),
            audioType = setting.audioType ?: meta["audioType"] ?: "audio/mpeg",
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
    }

    /**
     * 脚本头里的 `@enabled`。
     *
     * 缺省视为启用：绝大多数脚本没写这一行，而不写就意味着「装上就能用」。
     * 只有显式写 `false` 时才视为未启用。
     */
    fun parseScriptEnabled(script: String): Boolean =
        parseScriptHeader(script)["enabled"]?.trim()?.equals("false", ignoreCase = true) != true
}