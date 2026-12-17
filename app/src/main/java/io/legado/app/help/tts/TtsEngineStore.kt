package io.legado.app.help.tts

import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import splitties.init.appCtx

/**
 * 脚本引擎与音色的持久化边界。内置脚本从 assets 读取，用户脚本沿用原 pref 数组；
 * 引擎 UUID 写入脚本头，更新和复制后仍能稳定解析书籍引用。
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

    // 目录只维护这一份缓存；声音页、人物校验、播放与预缓存读取相同代次。
    private val voiceCatalogues = TtsVoiceCatalogueCache { engine, context ->
        context[Job]?.ensureActive()
        if (engine.script.isBlank()) emptyList() else TtsVoiceCatalogueResolver.parseVoices(
            engine.evalJS(
                TtsVoiceCatalogueResolver.catalogueScript(engine.script),
                context,
            )?.toString(),
        )
    }

    internal val catalogueGeneration: Long get() = voiceCatalogues.generation

    /** 只清内存；调用方可以在短锁内使用，脚本随后在锁外加载。 */
    internal fun invalidateVoiceCatalogue(engineId: String) {
        voiceCatalogues.invalidate(engineId)
    }

    /** 按捕获的完整定义读取；强制刷新对全部目录消费者可见，异常交还各自错误出口。 */
    internal fun catalogueForEngine(
        engine: TtsEngineSetting,
        forceReload: Boolean = false,
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
    ): List<TtsVoice> = voiceCatalogues.voices(engine, forceReload, context)

    /** 活动请求使用当前协程 Job 运行目录脚本，取消时在 Rhino 指令点中断并向调用方还原取消。 */
    internal suspend fun catalogueForEngineCancellable(engine: TtsEngineSetting): List<TtsVoice> =
        catalogueForEngine(engine, context = currentCoroutineContext())

    fun voices(forceReload: Boolean = false): List<TtsVoice> =
        catalogueForEngine(builtinEngine(), forceReload)

    /** 当前选中的音色对象；没选过时取列表第一个，列表为空时返回 null。 */
    fun selectedVoice(): TtsVoice? {
        val list = voices()
        if (list.isEmpty()) return null
        val id = selectedVoiceId()
        return list.firstOrNull { it.id == id } ?: list.first()
    }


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

    /** 按脚本 UUID 导入；覆盖保留既有引用，副本将新 UUID 一同写回脚本。 */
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
            val saved = when {
                existing == null && parsed.id == MICROSOFT_TRANSLATOR_ID -> {
                    // 内置脚本副本不能复用内置音色 pref 身份。
                    val id = uniqueImportedId(parsed.id, current)
                    parsed.copy(id = id, script = withScriptId(parsed.script, id))
                }
                existing == null -> parsed.copy(script = withScriptId(parsed.script, parsed.id))
                conflict == ImportConflict.OVERWRITE -> parsed.copy(id = existing.id,
                    script = withScriptId(parsed.script, existing.id))
                else -> {
                    val id = uniqueImportedId(parsed.id, current)
                    parsed.copy(id = id, script = withScriptId(parsed.script, id))
                }
            }
            val next = if (existing != null && conflict == ImportConflict.OVERWRITE) {
                current.map { if (it.id == existing.id) saved else it }
            } else current + saved
            writeImported(next)
            invalidateVoiceCatalogue(saved.id)
            return Result.success(saved)
        }
    }

    private fun withScriptId(script: String, id: String): String {
        val header = Regex("(?m)^\\s*//\\s*@uuid[^\\r\\n]*")
        val match = header.find(script)
        return if (match != null) script.replaceRange(match.range, "// @uuid $id")
        else "// @uuid $id\n$script"
    }

    /** 统一 UI 选择键到可执行脚本；系统和 HTTP 不伪装为内置脚本。 */
    fun engineForKey(key: String): TtsEngineSetting? = when {
        key == "builtin" -> builtinEngine()
        key.startsWith("script:") -> importedEngines().firstOrNull {
            it.id == key.removePrefix("script:")
        }?.let(::toEngine)
        else -> null
    }

    fun voicesForKey(key: String, forceReload: Boolean = false): List<TtsVoice> =
        engineForKey(key)?.let { engine ->
            if (key == "builtin") voices(forceReload) else importedVoices(engine, forceReload)
        }.orEmpty()

    fun selectedVoiceForKey(key: String): String = if (key == "builtin") selectedVoiceId()
        else importedSelectedVoiceId(key.removePrefix("script:"))

    fun replaceScript(id: String, script: String): Result<ImportedEngine> {
        val parsed = parseImported(script.trim())
            ?: return Result.failure(IllegalArgumentException("脚本缺少 @name"))
        synchronized(this) {
            val current = importedEngines()
            require(current.any { it.id == id }) { "引擎已不存在" }
            val updated = parsed.copy(id = id, script = withScriptId(parsed.script, id))
            writeImported(current.map { if (it.id == id) updated else it })
            invalidateVoiceCatalogue(id)
            return Result.success(updated)
        }
    }

    fun setScriptEnabled(id: String, enabled: Boolean) {
        val current = importedEngines().firstOrNull { it.id == id } ?: return
        val header = Regex("(?m)^\\s*//\\s*@enabled[^\\r\\n]*")
        val match = header.find(current.script)
        val script = if (match != null) {
            current.script.replaceRange(match.range, "// @enabled $enabled")
        } else "// @enabled $enabled\n${current.script}"
        replaceScript(id, script).getOrThrow()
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
        invalidateVoiceCatalogue(id)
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
    }

    /** 导入引擎沿用统一目录入口，完整脚本定义隔离覆盖前后，同定义强刷也能失效。 */
    fun importedVoices(engine: TtsEngineSetting, forceReload: Boolean = false): List<TtsVoice> =
        catalogueForEngine(engine, forceReload)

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