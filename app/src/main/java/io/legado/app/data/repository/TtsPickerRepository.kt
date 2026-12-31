package io.legado.app.data.repository

import android.speech.tts.TextToSpeech
import androidx.room.RoomDatabase
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.gateway.TtsPickerGateway
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerAnalysisResult
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.domain.model.TtsPickerEngineSnapshot
import io.legado.app.domain.model.TtsPickerLocalAnalysis
import io.legado.app.domain.model.TtsPickerLocalAnalysisResult
import io.legado.app.domain.model.TtsPickerSpeaker
import io.legado.app.domain.model.TtsPickerSpeakerMergeProfile
import io.legado.app.domain.model.TtsPickerSpeakerMergeUndo
import io.legado.app.domain.model.TtsPickerSpeakerKind
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.domain.model.TtsPickerVoiceUndo
import io.legado.app.domain.model.TtsPickerVoiceUndoTarget
import io.legado.app.domain.model.TtsBookVoicePolicy
import io.legado.app.domain.model.TtsPickerEngineDecision
import io.legado.app.domain.model.TtsPickerVoiceAllocator
import io.legado.app.domain.model.immutableStrings
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.castAiPermissions
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.ai.TtsCastSpeakerMergeUndo
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.ai.TtsCastVoiceSnapshot
import io.legado.app.help.ai.TtsLocalCastAnalyzer
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsChapterUnits
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsVoice
import io.legado.app.help.tts.TtsVoiceCatalogueResolver
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadBook
import io.legado.app.utils.GSON
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import splitties.init.appCtx
import kotlin.coroutines.CoroutineContext

/**
 * 适配现有引擎选择串、书级 readConfig 与角色 Store；书声音只扩展可缺省 JSON 字段。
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
    private val loadVoiceCatalogue: ((TtsEngineSetting) -> List<TtsVoice>)? = null,
    private val loadVoiceCatalogueWithContext: ((TtsEngineSetting, CoroutineContext) -> List<TtsVoice>)? = null,
) : TtsPickerGateway, TtsPickerCastGateway {

    private data class CastVoiceState(
        val stored: TtsCastVoiceSnapshot,
        val engineKey: String,
        val kind: TtsCacheParams.Kind,
        val engine: TtsEngineSetting?,
        val selectedVoiceId: String,
    )

    private val voiceCatalogues = TtsVoiceCatalogueResolver(
        generation = { TtsEngineStore.catalogueGeneration },
        parseVoicesWithContext = { engine, context ->
            loadVoiceCatalogueWithContext?.invoke(engine, context)
                ?: if (loadVoiceCatalogue == null) TtsEngineStore.catalogueForEngine(engine, context = context)
                else loadVoiceCatalogue.invoke(engine)
        },
        parseVoices = { engine -> loadVoiceCatalogue?.invoke(engine) ?: TtsEngineStore.catalogueForEngine(engine) },
    )

    /** capture/accept 只在短锁内处理值；脚本由 resolver 在锁外解析。 */
    private suspend fun <R : Any> withCastVoiceCatalogue(
        bookUrl: String,
        expectedEngineKey: String? = null,
        accept: (CastVoiceState, List<TtsVoice>) -> R,
    ): R {
        val context = currentCoroutineContext()
        return voiceCatalogues.resolve(TtsCastStore, capture = {
            val book = bookFor(bookUrl)
            val engineKey = selectedKey(book)
            check(expectedEngineKey == null || engineKey == expectedEngineKey) { "引擎已更新，请刷新后重试" }
            CastVoiceState(
                stored = TtsCastStore.voiceSnapshot(bookUrl),
                engineKey = engineKey,
                kind = TtsCacheParams.kind(book),
                engine = TtsEngineStore.engineForKey(engineKey)?.let { it.copy(capabilities = it.capabilities.toList()) },
                selectedVoiceId = if (TtsBookVoicePolicy.supportsEngine(engineKey)) {
                    TtsEngineStore.selectedVoiceForKey(engineKey)
                } else "",
            )
        }, engine = { it.engine }, checkActive = { context.ensureActive() }, context = context, accept = accept)
    }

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
        // 冷流重新订阅即刷新当前引擎；不依赖只观察 HTTP 表的热通知。
        TtsEngineStore.engineForKey(selectedKey(bookFor(bookUrl)))?.let {
            TtsEngineStore.invalidateVoiceCatalogue(it.id)
        }
        val loaded = withCastVoiceCatalogue(bookUrl) { state, catalogue -> state to catalogue }
        val (state, catalogue) = loaded
        val voices = catalogue.map { it.toPickerVoice() }
        val defaultId = TtsCacheParams.resolveBookVoice(state.stored.config, state.engineKey,
            catalogue, TtsVoiceCatalogueResolver.defaultVoice(catalogue, state.selectedVoiceId))?.id.orEmpty()
        // 展示与授权来自同一快照，不显示服务路径、查询参数、自定义头或凭据。
        val (permission, recipient) = synchronized(AiConfigStore) {
            val permission = castAiPermissions.snapshot(bookUrl)
            val ref = AiConfigStore.castingModel()
            val provider = AiConfigStore.provider(ref.providerId)
            val endpoint = provider?.baseUrl?.trim()?.toHttpUrlOrNull()
            val model = provider?.model(ref.modelId)
            val label = if (permission.targetId.isNotBlank() && endpoint != null && model != null) {
                "${endpoint.scheme}://${endpoint.host}:${endpoint.port} · ${model.modelId}"
            } else ""
            permission to label
        }
        emit(TtsPickerCastSnapshot(
            cast = state.stored.toPickerCast(state.engineKey),
            kind = state.kind.toPickerKind(),
            voices = voices,
            modelConfigured = recipient.isNotBlank(),
            modelName = recipient,
            aiPermission = permission,
            engineKey = state.engineKey,
            singleVoiceId = state.stored.config.singleVoiceId(state.engineKey),
            effectiveSingleVoiceId = defaultId,
            singleVoiceSupported = TtsBookVoicePolicy.supportsEngine(state.engineKey) && voices.any { it.id.isNotBlank() },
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

    override suspend fun setCastAiMode(
        bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission,
    ): TtsCastAiPermission = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        synchronized(AiConfigStore) {
            context.ensureActive()
            castAiPermissions.select(bookUrl, mode, shown)
        }
    }

    /** 只有 AI 结果触发的写入要求原授权，取消后不再补声或开启多人。目录解析在锁外。 */
    private suspend fun <T> applyCastChange(
        bookUrl: String, permission: TtsCastAiPermission?, write: () -> T,
    ): T {
        val context = currentCoroutineContext()
        if (permission == null) {
            context.ensureActive()
            return write()
        }
        return synchronized(AiConfigStore) {
            context.ensureActive()
            if (!castAiPermissions.isCurrent(bookUrl, permission)) throw CancellationException("Cast permission changed")
            write()
        }
    }

    override suspend fun changeCast(
        bookUrl: String, change: TtsPickerCastChange, permission: TtsCastAiPermission?,
    ): TtsPickerCast =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            when (change) {
                is TtsPickerCastChange.EditSpeaker -> TtsCastStore.editSpeaker(bookUrl,
                    change.oldName, change.name, change.aliases)
                is TtsPickerCastChange.MergeSpeaker -> return@withContext mergeSpeaker(
                    bookUrl, change.sourceName, change.targetName)
                is TtsPickerCastChange.UndoSpeakerMerge -> return@withContext undoSpeakerMerge(
                    bookUrl, change.receipt)
                is TtsPickerCastChange.Enabled -> applyCastChange(bookUrl, permission) {
                    TtsCastStore.setEnabled(bookUrl, change.value)
                }
                is TtsPickerCastChange.SpeakerVoice -> return@withContext changeVoice(
                    bookUrl, change.name, null, change.voiceId)
                is TtsPickerCastChange.FallbackVoice -> return@withContext changeVoice(
                    bookUrl, null, change.kind, change.voiceId)
                is TtsPickerCastChange.SingleVoice -> return@withContext changeSingleVoice(bookUrl, change)
                is TtsPickerCastChange.UndoVoice -> return@withContext undoVoice(bookUrl, change.receipt)
                is TtsPickerCastChange.SpeakerKind -> TtsCastStore.setSpeakerKind(bookUrl, change.name, change.kind.toStoreKind())
                is TtsPickerCastChange.RemoveSpeaker -> TtsCastStore.removeSpeaker(bookUrl, change.name)
                TtsPickerCastChange.Clear -> TtsCastStore.clear(bookUrl)
                TtsPickerCastChange.AssignVoices -> assignMissingVoices(bookUrl, permission)
            }
            val result = currentCast(bookUrl)
            if (permission != null && !castAiPermissions.isCurrent(bookUrl, permission)) {
                throw CancellationException("Cast permission changed")
            }
            result
        }

    private fun mergeSpeaker(bookUrl: String, sourceName: String, targetName: String): TtsPickerCast {
        val changed = TtsCastStore.mergeSpeakerWithUndo(bookUrl, sourceName, targetName)
        return TtsCastVoiceSnapshot(changed.config, changed.undo.expectedRevision)
            .toPickerCast(selectedKey(bookFor(bookUrl)))
            .copy(speakerMergeUndo = changed.undo.toPickerUndo(bookUrl))
    }

    private fun undoSpeakerMerge(bookUrl: String, receipt: TtsPickerSpeakerMergeUndo): TtsPickerCast {
        require(receipt.bookUrl == bookUrl) { "撤销记录不属于当前书籍" }
        val restored = TtsCastStore.restoreSpeakerMergeIfCurrent(bookUrl, receipt.toStoreUndo())
        checkNotNull(restored) { "角色配置已更新，无法撤销这次合并" }
        return currentCast(bookUrl)
    }

    private fun TtsCastSpeakerMergeUndo.toPickerUndo(bookUrl: String) = TtsPickerSpeakerMergeUndo(
        bookUrl = bookUrl,
        expectedRevision = expectedRevision,
        source = source.toPickerMergeProfile(),
        targetBefore = targetBefore.toPickerMergeProfile(),
        mergedTarget = mergedTarget.toPickerMergeProfile(),
        sourceIndex = sourceIndex,
        targetIndex = targetIndex,
    )

    private fun TtsPickerSpeakerMergeUndo.toStoreUndo() = TtsCastSpeakerMergeUndo(
        expectedRevision = expectedRevision,
        source = source.toStoreSpeaker(),
        targetBefore = targetBefore.toStoreSpeaker(),
        mergedTarget = mergedTarget.toStoreSpeaker(),
        sourceIndex = sourceIndex,
        targetIndex = targetIndex,
    )

    private fun TtsCastSpeaker.toPickerMergeProfile() = TtsPickerSpeakerMergeProfile(
        name = name,
        aliases = immutableStrings(aliases),
        kind = kind.toPickerKind(),
        voiceId = voiceId,
        occurrenceCount = occurrenceCount,
        kindManuallySet = kindManuallySet,
    )

    private fun TtsPickerSpeakerMergeProfile.toStoreSpeaker() = TtsCastSpeaker(
        name = name,
        aliases = aliases.toList(),
        kind = kind.toStoreKind(),
        voiceId = voiceId,
        occurrenceCount = occurrenceCount,
        kindManuallySet = kindManuallySet,
    )

    private fun currentCast(bookUrl: String): TtsPickerCast = synchronized(TtsCastStore) {
        TtsCastStore.voiceSnapshot(bookUrl).toPickerCast(selectedKey(bookFor(bookUrl)))
    }

    private suspend fun changeSingleVoice(bookUrl: String, change: TtsPickerCastChange.SingleVoice): TtsPickerCast {
        val changed = withCastVoiceCatalogue(bookUrl, change.engineKey) { _, catalogue ->
            TtsCastStore.changeSingleVoiceWithUndo(bookUrl, change.engineKey, change.voiceId,
                currentEngineKey = { selectedKey(bookFor(bookUrl)) },
                validateVoice = { engineKey, voiceId ->
                    // accept 已在同一 monitor 内重验路由、修订与脚本，这里只校验内存目录。
                    TtsBookVoicePolicy.requireAvailable(engineKey, voiceId, catalogue.map { it.id })
                },
            )
        }
        return changed.snapshot.toPickerCast(changed.engineKey, TtsPickerVoiceUndo(
            bookUrl = bookUrl,
            expectedRevision = changed.snapshot.revision,
            expectedEngineKey = changed.engineKey,
            expectedVoiceId = change.voiceId,
            previousVoiceId = changed.previousVoiceId,
            target = TtsPickerVoiceUndoTarget.SINGLE,
        ))
    }

    private fun changeVoice(bookUrl: String, speakerName: String?, kind: TtsPickerSpeakerKind?,
        voiceId: String): TtsPickerCast {
        val changed = TtsCastStore.changeVoiceWithUndo(bookUrl, speakerName, kind?.toStoreKind(), voiceId) {
            selectedKey(bookFor(bookUrl))
        }
        return changed.snapshot.toPickerCast(changed.engineKey, TtsPickerVoiceUndo(
            bookUrl = bookUrl,
            expectedRevision = changed.snapshot.revision,
            expectedEngineKey = changed.engineKey,
            expectedVoiceId = voiceId,
            previousVoiceId = changed.previousVoiceId,
            speakerName = speakerName,
            kind = kind,
        ))
    }

    private fun undoVoice(bookUrl: String, receipt: TtsPickerVoiceUndo): TtsPickerCast {
        require(receipt.bookUrl == bookUrl) { "撤销记录不属于当前书籍" }
        val restored = if (receipt.target == TtsPickerVoiceUndoTarget.SINGLE) {
            TtsCastStore.restoreSingleVoiceIfCurrent(bookUrl, receipt.expectedRevision,
                receipt.expectedEngineKey, receipt.expectedVoiceId, receipt.previousVoiceId) {
                selectedKey(bookFor(bookUrl))
            }
        } else TtsCastStore.restoreVoiceIfCurrent(
            bookUrl = bookUrl,
            expectedRevision = receipt.expectedRevision,
            expectedEngineKey = receipt.expectedEngineKey,
            expectedVoiceId = receipt.expectedVoiceId,
            previousVoiceId = receipt.previousVoiceId,
            speakerName = receipt.speakerName,
            kind = receipt.kind?.toStoreKind(),
            // 路由必须在 Store 的同步锁内读取，不能在 Repository 先比较再写入。
            currentEngineKey = { selectedKey(bookFor(bookUrl)) },
        )
        return checkNotNull(restored) { "配置或引擎已更新，无法撤销这次换声" }
            .toPickerCast(receipt.expectedEngineKey)
    }

    override suspend fun useBuiltin(bookUrl: String): TtsPickerCast = withContext(Dispatchers.IO) {
        persistEngine(bookUrl, TtsEngineStore.BOOK_ENGINE_SELECTION, builtin = true, global = false)
        synchronized(TtsCastStore) {
            TtsCastStore.setEnabled(bookUrl, true)
            currentCast(bookUrl)
        }
    }

    override suspend fun discoverLocalChapter(bookUrl: String, chapterIndex: Int): TtsPickerLocalAnalysis? =
        withContext(Dispatchers.IO) {
            val book = bookFor(bookUrl) ?: return@withContext null
            val chapter = chapterDao.getChapter(bookUrl, chapterIndex) ?: return@withContext null
            val units = when (val result = TtsChapterUnits.of(book, chapter, CoroutineScope(coroutineContext))) {
                is TtsChapterUnits.Result.Ok -> result.units
                TtsChapterUnits.Result.ContentUnavailable,
                TtsChapterUnits.Result.LayoutFailed -> return@withContext null
            }
            val config = TtsCastStore.get(bookUrl)
            val discovery = withContext(Dispatchers.Default) {
                TtsLocalCastAnalyzer.analyzeChapter(units, config)
            }
            // 在落盘前核对取消；合并始终基于 Store 最新名册，保留并发人工修改。
            val context = currentCoroutineContext()
            synchronized(TtsCastStore) {
                context.ensureActive()
                val previous = TtsCastStore.get(bookUrl)
                val merged = TtsCastStore.mergeLocalSpeakers(bookUrl, discovery.speakers)
                TtsPickerLocalAnalysis(
                    cast = currentCast(bookUrl),
                    result = TtsPickerLocalAnalysisResult(
                        recognizedSpeakers = discovery.speakers.size,
                        addedSpeakers = merged.speakers.size - previous.speakers.size,
                        dialogueCount = discovery.dialogueCount,
                        attributedDialogueCount = discovery.attributedDialogueCount,
                    ),
                )
            }
        }

    override suspend fun analyzeChapter(
        bookUrl: String, chapterIndex: Int, force: Boolean, permission: TtsCastAiPermission,
    ): TtsPickerAnalysis? =
        withContext(Dispatchers.IO) {
            if (!castAiPermissions.isCurrent(bookUrl, permission)) return@withContext null
            val ref = AiConfigStore.castingModel()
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
                bookUrl, units, chapterIndex, chapter.title, ref, permission,
                automatic = false, force = force, sourceIdentity = book.origin,
            )
            currentCoroutineContext().ensureActive()
            if (!castAiPermissions.isCurrent(bookUrl, permission)) return@withContext null
            TtsPickerAnalysis(
                cast = currentCast(bookUrl),
                result = result?.let {
                    TtsPickerAnalysisResult(
                        addedSpeakers = it.addedSpeakers,
                        resolvedLines = it.resolvedLines,
                        failedChunks = it.failedChunks,
                        complete = it.complete,
                        remainingLines = it.remainingLines,
                        superseded = it.superseded,
                        assignedLines = it.assignedLines,
                        unknownLines = it.unknownLines,
                        fromCache = it.fromCache,
                    )
                },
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

    private fun selectedKey(book: Book?): String = TtsCacheParams.selectionKey(book)

    private suspend fun persistEngine(bookUrl: String?, selection: String?, builtin: Boolean, global: Boolean) {
        currentCoroutineContext().ensureActive()
        // 决策抽到纯函数，测试直接断言它；这里只做落库。
        val decision = TtsPickerEngineDecision.of(selection, builtin, global)
        // 与撤销共用 Store monitor，避免路由检查后引擎被并发切换。
        synchronized(TtsCastStore) {
            // 先失效也覆盖切换部分失败；无论 A→B→A，旧撤销都不能重新生效。
            TtsCastStore.invalidateVoiceUndo(if (decision.writeGlobal) null else bookUrl)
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
    }

    /** 只补未分配的音色；中文优先、性别匹配、尽量不重复，保留用户已选音色。 */
    private suspend fun assignMissingVoices(bookUrl: String, permission: TtsCastAiPermission?) {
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
                    current = applyCastChange(bookUrl, permission) {
                        TtsCastStore.setFallbackVoice(bookUrl, kind, voice)
                    }
                }
            }
        }
        current.speakers.filter { it.usesFallbackVoice }.forEach { speaker ->
            currentCoroutineContext().ensureActive()
            nextVoice(speaker.kind)?.let { voice ->
                applyCastChange(bookUrl, permission) {
                    TtsCastStore.setSpeakerVoice(bookUrl, speaker.name, voice)
                }
            }
        }
    }

    private fun TtsVoice.toPickerVoice() = TtsPickerVoice(id, name, language, gender,
        immutableStrings(tags), style, sampleText, extra?.toString())

    private suspend fun voicesForBook(bookUrl: String): List<TtsPickerVoice> =
        withCastVoiceCatalogue(bookUrl) { _, catalogue -> catalogue.map { it.toPickerVoice() } }

    override fun observeVoices(engineKey: String): Flow<io.legado.app.domain.model.TtsPickerVoiceSnapshot> = flow {
        TtsEngineStore.engineForKey(engineKey)?.let { TtsEngineStore.invalidateVoiceCatalogue(it.id) }
        val context = currentCoroutineContext()
        val (selection, catalogue) = voiceCatalogues.resolve(TtsCastStore, capture = {
            TtsEngineStore.engineForKey(engineKey) to TtsEngineStore.selectedVoiceForKey(engineKey)
        }, engine = { it.first }, checkActive = { context.ensureActive() }, context = context,
            accept = { state, voices -> state to voices })
        emit(io.legado.app.domain.model.TtsPickerVoiceSnapshot(engineKey,
            catalogue.map { it.toPickerVoice() }, selection.second))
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

    private fun TtsCastVoiceSnapshot.toPickerCast(engineKey: String, voiceUndo: TtsPickerVoiceUndo? = null) = TtsPickerCast(
        enabled = config.enabled,
        speakers = config.speakers.map {
            TtsPickerSpeaker(
                name = it.name,
                aliases = immutableStrings(it.aliases),
                kind = it.kind.toPickerKind(),
                voiceId = it.voiceId,
                kindManuallySet = it.kindManuallySet,
            )
        },
        narratorVoiceId = config.narratorVoiceId,
        maleVoiceId = config.maleVoiceId,
        femaleVoiceId = config.femaleVoiceId,
        unknownVoiceId = config.unknownVoiceId,
        analyzedChapters = config.analyzedChapters.toList(),
        revision = revision,
        voiceUndo = voiceUndo,
        singleVoiceId = config.singleVoiceId(engineKey),
    )
}
