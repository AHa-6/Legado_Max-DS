package io.legado.app.data.repository

import android.speech.tts.TextToSpeech
import androidx.room.RoomDatabase
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.gateway.TtsPickerGateway
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerAnalysisResult
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerEngineSnapshot
import io.legado.app.domain.model.TtsPickerSpeaker
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.domain.model.TtsPickerEngineDecision
import io.legado.app.domain.model.TtsPickerVoiceAllocator
import io.legado.app.domain.model.immutableStrings
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsChapterUnits
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsVoice
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadBook
import io.legado.app.utils.GSON
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 适配现有引擎选择串、书级 readConfig 与角色 Store，不新增持久化格式。
 *
 * DAO 在 Fragment 组装时注入；fallbackBook 只兼容未入书架的旧 Parcelable 入口，不能透出给 VM。
 * 数据库仅用于保护「读最新记录 → 单次更新 readConfig」的原子性；没有跨表/批量写事务。
 */
class TtsPickerRepository(
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
    private val httpTtsDao: HttpTTSDao,
    private val database: RoomDatabase,
    private val fallbackBook: Book? = null,
) : TtsPickerGateway, TtsPickerCastGateway {

    override fun observeEngines(bookUrl: String?): Flow<TtsPickerEngineSnapshot> = flow {
        val system = systemEngines()
        // 未启用的脚本仍可编辑与试听，只有保存为播放引擎时检查启用状态。
        val scripts = TtsEngineStore.importedEngines()
            .map {
                TtsPickerEngine(
                    key = TtsCacheParams.scriptSelection(it.id),
                    name = it.name,
                    detail = TtsEngineStore.parseVersion(it.script),
                    kind = TtsPickerEngineKind.SCRIPT,
                    value = it.id,
                    enabled = TtsEngineStore.parseScriptEnabled(it.script),
                )
            }
        httpTtsDao.flowAll().collect { engines ->
            val book = bookUrl?.let { bookFor(it) }
            emit(TtsPickerEngineSnapshot(
                entries = system + scripts + engines.map {
                    TtsPickerEngine(
                        key = "http:${it.id}",
                        name = it.name,
                        detail = "",
                        kind = TtsPickerEngineKind.HTTP,
                        value = it.id.toString(),
                        loginId = it.id.takeIf { _ -> !it.loginUrl.isNullOrBlank() },
                    )
                },
                selectedKey = selectedKey(book),
                bookOverride = book?.getTtsEngine() != null,
                voices = emptyList(),
                voiceId = TtsEngineStore.selectedVoiceForKey(selectedKey(book)),
            ))
        }
    }.flowOn(Dispatchers.IO)

    override fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot> = flow {
        val ref = AiConfigStore.castingModel()
        emit(TtsPickerCastSnapshot(
            cast = TtsCastStore.get(bookUrl).toPickerCast(),
            kind = TtsCacheParams.kind(bookFor(bookUrl)).toPickerKind(),
            voices = try { voicesForBook(bookUrl) }
                catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (error: Exception) {
                    io.legado.app.constant.AppLog.put("AppTag.TtsCast: voice catalogue failed", error)
                    emptyList()
                },
            modelConfigured = ref.isConfigured,
            modelName = ref.modelId,
            engineKey = selectedKey(bookFor(bookUrl)),
        ))
    }.flowOn(Dispatchers.IO)

    override suspend fun saveEngine(
        bookUrl: String?,
        engine: TtsPickerEngine?,
        global: Boolean,
        voiceId: String,
    ): Unit = withContext(Dispatchers.IO) {
        require(engine != null || (bookUrl != null && !global))
        require(engine?.enabled != false) { "请先启用并配置脚本引擎" }
        val builtin = engine?.kind == TtsPickerEngineKind.BUILTIN
        val selection = engine?.let { selected ->
            when (selected.kind) {
                TtsPickerEngineKind.BUILTIN -> TtsEngineStore.BOOK_ENGINE_SELECTION
                // 导入脚本写 `script:<engineId>`：kind() 靠前缀识别，
                // 不会与 HTTP 的数字 id、系统 TTS 的 JSON 混淆
                TtsPickerEngineKind.SCRIPT -> TtsCacheParams.scriptSelection(
                    requireNotNull(selected.value)
                )
                TtsPickerEngineKind.HTTP -> requireNotNull(selected.value)
                TtsPickerEngineKind.SYSTEM -> GSON.toJson(SelectItem(selected.name, selected.value.orEmpty()))
            }
        }
        persistEngine(bookUrl, selection, builtin, global)
        when (engine?.kind) {
            TtsPickerEngineKind.BUILTIN -> TtsEngineStore.setSelectedVoiceId(voiceId)
            // 脚本引擎的音色是按引擎存的：同名音色 id 在不同脚本里是两套请求
            TtsPickerEngineKind.SCRIPT -> engine.value?.let {
                TtsEngineStore.setImportedSelectedVoiceId(it, voiceId)
            }
            else -> Unit
        }
    }

    /** 旧引擎管理页仍持有原选择串；在数据层保留该入口，避免调用方重复解析路由。 */
    suspend fun saveLegacySelection(bookUrl: String?, selection: String?, builtin: Boolean, global: Boolean) =
        withContext(Dispatchers.IO) {
            persistEngine(bookUrl, if (builtin) TtsEngineStore.BOOK_ENGINE_SELECTION else selection, builtin, global)
        }

    override suspend fun changeCast(bookUrl: String, change: TtsPickerCastChange): TtsPickerCast =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            when (change) {
                is TtsPickerCastChange.EditSpeaker -> TtsCastStore.editSpeaker(bookUrl,
                    change.oldName, change.name, change.aliases)
                is TtsPickerCastChange.Enabled -> TtsCastStore.setEnabled(bookUrl, change.value)
                is TtsPickerCastChange.SpeakerVoice -> TtsCastStore.setSpeakerVoice(bookUrl, change.name, change.voiceId)
                is TtsPickerCastChange.FallbackVoice -> TtsCastStore.setFallbackVoice(bookUrl, change.kind.toStoreKind(), change.voiceId)
                is TtsPickerCastChange.SpeakerKind -> TtsCastStore.setSpeakerKind(bookUrl, change.name, change.kind.toStoreKind())
                is TtsPickerCastChange.RemoveSpeaker -> TtsCastStore.removeSpeaker(bookUrl, change.name)
                TtsPickerCastChange.Clear -> TtsCastStore.clear(bookUrl)
                TtsPickerCastChange.AssignVoices -> assignMissingVoices(bookUrl)
            }
            TtsCastStore.get(bookUrl).toPickerCast()
        }

    override suspend fun useBuiltin(bookUrl: String): TtsPickerCast = withContext(Dispatchers.IO) {
        persistEngine(bookUrl, TtsEngineStore.BOOK_ENGINE_SELECTION, builtin = true, global = false)
        TtsCastStore.setEnabled(bookUrl, true).toPickerCast()
    }

    override suspend fun analyzeChapter(bookUrl: String, chapterIndex: Int, force: Boolean): TtsPickerAnalysis? =
        withContext(Dispatchers.IO) {
            val book = bookFor(bookUrl) ?: return@withContext null
            val chapter = chapterDao.getChapter(bookUrl, chapterIndex) ?: return@withContext null
            val units = when (val result = TtsChapterUnits.of(book, chapter, CoroutineScope(coroutineContext))) {
                is TtsChapterUnits.Result.Ok -> result.units
                TtsChapterUnits.Result.ContentUnavailable,
                TtsChapterUnits.Result.LayoutFailed -> return@withContext null
            }
            if (units.isEmpty()) return@withContext null
            currentCoroutineContext().ensureActive()
            val result = TtsCastAnalyzer.analyzeChapter(
                bookUrl, units, chapterIndex, chapter.title, AiConfigStore.castingModel(), force,
            )
            currentCoroutineContext().ensureActive()
            TtsPickerAnalysis(
                cast = TtsCastStore.get(bookUrl).toPickerCast(),
                result = result?.let { TtsPickerAnalysisResult(it.addedSpeakers, it.resolvedLines, it.failedChunks) },
            )
        }

    suspend fun exportEngines(engine: TtsPickerEngine?): String = withContext(Dispatchers.IO) {
        when (engine?.kind) {
            TtsPickerEngineKind.BUILTIN -> TtsEngineStore.builtinEngine().script
            TtsPickerEngineKind.SCRIPT -> requireNotNull(TtsEngineStore.engineForKey(engine.key)).script
            TtsPickerEngineKind.HTTP -> GSON.toJson(httpTtsDao.get(requireNotNull(engine.value).toLong()))
            else -> GSON.toJson(mapOf("scripts" to TtsEngineStore.importedEngines().map { it.script },
                "http" to httpTtsDao.all))
        }
    }

    /** 标准 HTTP JSON 继续交给支持逐项预览的导入器，混合备份由本仓库处理。 */
    suspend fun isHttpImport(text: String): Boolean = withContext(Dispatchers.IO) {
        val trimmed = text.trim().removePrefix("\uFEFF")
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return@withContext false
        val json = GSON.fromJson(trimmed, com.google.gson.JsonElement::class.java)
        json.isJsonArray || (json.isJsonObject && !json.asJsonObject.has("scripts"))
    }

    suspend fun importEngines(text: String, overwrite: Boolean = false): Unit = withContext(Dispatchers.IO) {
        val conflict = if (overwrite) TtsEngineStore.ImportConflict.OVERWRITE else TtsEngineStore.ImportConflict.KEEP_BOTH
        require(text.length <= 2 * 1024 * 1024) { "导入内容超过 2 MB" }
        val trimmed = text.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("{" ) || trimmed.startsWith("[")) {
            val json = GSON.fromJson(trimmed, com.google.gson.JsonElement::class.java)
            if (json.isJsonObject && json.asJsonObject.has("scripts")) {
                val obj = json.asJsonObject
                val scripts = obj.getAsJsonArray("scripts").map { it.asString }
                val http = obj.getAsJsonArray("http")?.map {
                    GSON.fromJson(it, io.legado.app.data.entities.HttpTTS::class.java)
                }.orEmpty()
                require(http.all { it.name.isNotBlank() && it.url.isNotBlank() }) { "HTTP 引擎缺少名称或地址" }
                scripts.forEach { script ->
                    currentCoroutineContext().ensureActive()
                    TtsEngineStore.importScript(script, conflict).getOrThrow()
                }
                if (http.isNotEmpty()) httpTtsDao.insert(*http.toTypedArray())
            } else {
                val rows = if (json.isJsonArray) json.asJsonArray.toList() else listOf(json)
                val engines = rows.map { GSON.fromJson(it, io.legado.app.data.entities.HttpTTS::class.java) }
                require(engines.all { it.name.isNotBlank() && it.url.isNotBlank() }) { "HTTP 引擎缺少名称或地址" }
                httpTtsDao.insert(*engines.toTypedArray())
            }
        } else TtsEngineStore.importScript(trimmed, conflict).getOrThrow()
    }

    suspend fun updateScript(key: String, script: String): Unit = withContext(Dispatchers.IO) {
        require(key.startsWith("script:")) { "内置脚本随应用更新，请导入副本后编辑" }
        TtsEngineStore.replaceScript(key.removePrefix("script:"), script).getOrThrow()
    }

    suspend fun removeEngine(engine: TtsPickerEngine): Unit = withContext(Dispatchers.IO) {
        when (engine.kind) {
            TtsPickerEngineKind.SCRIPT -> TtsEngineStore.removeImportedEngine(requireNotNull(engine.value))
            TtsPickerEngineKind.HTTP -> httpTtsDao.get(requireNotNull(engine.value).toLong())?.let {
                io.legado.app.help.source.SourceRecycleBinHelp.recycleHttpTtsRules(listOf(it))
                httpTtsDao.delete(it)
            }
            else -> Unit
        }
    }

    suspend fun setScriptEnabled(engine: TtsPickerEngine): Unit = withContext(Dispatchers.IO) {
        TtsEngineStore.setScriptEnabled(requireNotNull(engine.value), !engine.enabled)
    }

    suspend fun clearAudioCache(): Unit = withContext(Dispatchers.IO) {
        // 仅应用缓存目录；沿用旧管理页清理 HTTP 音频的行为。
        val folder = java.io.File(appCtx.cacheDir, "httpTTS")
        io.legado.app.utils.FileUtils.listDirsAndFiles(folder.absolutePath)?.forEach {
            io.legado.app.utils.FileUtils.delete(it.absolutePath)
        }
    }

    suspend fun importDefaults(): Unit = withContext(Dispatchers.IO) {
        io.legado.app.help.DefaultData.importDefaultHttpTTS()
    }

    private fun bookFor(bookUrl: String): Book? = bookDao.getBook(bookUrl)
        ?: ReadBook.book?.takeIf { it.bookUrl == bookUrl }
        ?: fallbackBook?.takeIf { it.bookUrl == bookUrl }

    private fun systemEngines(): List<TtsPickerEngine> {
        val tts = TextToSpeech(appCtx, null)
        return try {
            tts.engines.map {
                TtsPickerEngine("system:${it.name}", it.label, it.name, TtsPickerEngineKind.SYSTEM, it.name)
            }
        } finally {
            tts.shutdown()
        }
    }

    private fun selectedKey(book: Book?): String = when (TtsCacheParams.kind(book)) {
        TtsCacheParams.Kind.BUILTIN -> "builtin"
        // 导入脚本的条目 key 与引擎列表里拼的一致：`script:<engineId>`
        TtsCacheParams.Kind.SCRIPT -> "script:${TtsCacheParams.scriptEngineId(
            TtsCacheParams.engineSelection(book)
        ).orEmpty()}"
        TtsCacheParams.Kind.HTTP -> "http:${TtsCacheParams.engineSelection(book)}"
        TtsCacheParams.Kind.SYSTEM -> TtsCacheParams.engineValue(book)
            ?.takeIf { it.isNotBlank() }?.let { "system:$it" } ?: "system"
    }

    private suspend fun persistEngine(bookUrl: String?, selection: String?, builtin: Boolean, global: Boolean) {
        currentCoroutineContext().ensureActive()
        // 决策抽到纯函数，测试直接断言它；这里只做落库。
        val decision = TtsPickerEngineDecision.of(selection, builtin, global)
        val bookSelection = decision.bookSelection
        if (bookUrl != null) {
            database.runInTransaction {
                bookDao.getBook(bookUrl)?.let { latest ->
                    latest.setTtsEngine(bookSelection)
                    bookDao.update(latest)
                }
            }
        }
        if (decision.writeGlobal) {
            TtsEngineStore.setBuiltinEnabled(decision.globalBuiltin)
            decision.globalSelection?.let { AppConfig.ttsEngine = it }
        }
        fallbackBook?.takeIf { it.bookUrl == bookUrl }?.setTtsEngine(bookSelection)
        ReadBook.book?.takeIf { it.bookUrl == bookUrl }?.setTtsEngine(bookSelection)
    }

    /** 只补未分配的音色；中文优先、性别匹配、尽量不重复，保留用户已选音色。 */
    private suspend fun assignMissingVoices(bookUrl: String) {
        val preferred = TtsPickerVoiceAllocator.preferred(
            voicesForBook(bookUrl),
        )
        if (preferred.isEmpty()) return
        val used = mutableSetOf<String>()
        fun nextVoice(kind: TtsSpeakerKind): String? =
            TtsPickerVoiceAllocator.next(preferred, kind.toPickerKind(), used)
        var current = TtsCastStore.get(bookUrl)
        used.addAll(current.speakers.map { it.voiceId }.filter { it.isNotBlank() })
        used.addAll(TtsSpeakerKind.entries.map { current.fallbackVoice(it) }.filter { it.isNotBlank() })
        TtsSpeakerKind.entries.forEach { kind ->
            currentCoroutineContext().ensureActive()
            if (current.fallbackVoice(kind).isBlank()) {
                nextVoice(kind)?.let { voice ->
                    current = TtsCastStore.setFallbackVoice(bookUrl, kind, voice)
                }
            }
        }
        current.speakers.filter { it.usesFallbackVoice }.forEach { speaker ->
            currentCoroutineContext().ensureActive()
            nextVoice(speaker.kind)?.let { voice ->
                TtsCastStore.setSpeakerVoice(bookUrl, speaker.name, voice)
            }
        }
    }

    private fun TtsVoice.toPickerVoice() = TtsPickerVoice(id, name, language, gender,
        immutableStrings(tags), style, sampleText, extra?.toString())

    private fun voicesForBook(bookUrl: String): List<TtsPickerVoice> =
        TtsEngineStore.voicesForKey(selectedKey(bookFor(bookUrl))).map { it.toPickerVoice() }

    override fun observeVoices(engineKey: String): Flow<io.legado.app.domain.model.TtsPickerVoiceSnapshot> = flow {
        emit(io.legado.app.domain.model.TtsPickerVoiceSnapshot(engineKey,
            TtsEngineStore.voicesForKey(engineKey, forceReload = true).map { it.toPickerVoice() },
            TtsEngineStore.selectedVoiceForKey(engineKey)))
    }.flowOn(Dispatchers.IO)

    private fun TtsCacheParams.Kind.toPickerKind(): TtsPickerEngineKind = when (this) {
        TtsCacheParams.Kind.SYSTEM -> TtsPickerEngineKind.SYSTEM
        TtsCacheParams.Kind.HTTP -> TtsPickerEngineKind.HTTP
        TtsCacheParams.Kind.BUILTIN -> TtsPickerEngineKind.BUILTIN
        // 脚本引擎在 UI 上按「内置同类的脚本引擎」处理：它同样有音色目录、同样支持多角色
        TtsCacheParams.Kind.SCRIPT -> TtsPickerEngineKind.SCRIPT
    }

    private fun TtsSpeakerKind.toPickerKind(): TtsPickerSpeakerKind = when (this) {
        TtsSpeakerKind.NARRATOR -> TtsPickerSpeakerKind.NARRATOR
        TtsSpeakerKind.MALE -> TtsPickerSpeakerKind.MALE
        TtsSpeakerKind.FEMALE -> TtsPickerSpeakerKind.FEMALE
        TtsSpeakerKind.UNKNOWN -> TtsPickerSpeakerKind.UNKNOWN
    }

    private fun TtsPickerSpeakerKind.toStoreKind(): TtsSpeakerKind = when (this) {
        TtsPickerSpeakerKind.NARRATOR -> TtsSpeakerKind.NARRATOR
        TtsPickerSpeakerKind.MALE -> TtsSpeakerKind.MALE
        TtsPickerSpeakerKind.FEMALE -> TtsSpeakerKind.FEMALE
        TtsPickerSpeakerKind.UNKNOWN -> TtsSpeakerKind.UNKNOWN
    }

    private fun TtsCastConfig.toPickerCast() = TtsPickerCast(
        enabled = enabled,
        speakers = speakers.map { TtsPickerSpeaker(it.name, immutableStrings(it.aliases), it.kind.toPickerKind(), it.voiceId) },
        narratorVoiceId = narratorVoiceId,
        maleVoiceId = maleVoiceId,
        femaleVoiceId = femaleVoiceId,
        unknownVoiceId = unknownVoiceId,
        analyzedChapters = analyzedChapters.toList(),
    )
}
