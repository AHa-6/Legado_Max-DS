package io.legado.app.service

import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.ai.TtsCastAttributionStore
import io.legado.app.help.ai.TtsCastChapterAttribution
import io.legado.app.help.ai.TtsCastChapterIdentity
import io.legado.app.help.ai.TtsCastManualChapterAttribution
import io.legado.app.help.ai.TtsCastManualChapterIdentity
import io.legado.app.help.ai.TtsCastPlayPlan
import io.legado.app.help.ai.TtsCastPlayUnit
import io.legado.app.help.ai.TtsCastPlaybackPlanner
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsCacheStore
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsVoice
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Captured on Main before IO; paragraphs keep the complete chapter in original coordinates. */
internal data class HttpReadAloudCastRequest(
    val book: Book,
    val chapter: TextChapter,
    val paragraphs: List<String>,
    val sourceIdentity: String,
    val httpTts: HttpTTS?,
    val readAloudByPage: Boolean,
    val nextChapter: TextChapter?,
    val traceSession: Long = 0L,
)

/**
 * The HTTP player only consumes prepared settings. Preference reads, attribution IO and chapter
 * planning run behind this IO boundary; starting audio never waits for a model request.
 */
internal data class HttpReadAloudCastPreparation(
    val request: HttpReadAloudCastRequest,
    val modelRef: AiModelRef,
    val identity: TtsCastChapterIdentity,
    val manualIdentity: TtsCastManualChapterIdentity,
    val config: TtsCastConfig,
    val manualRevision: Long,
    val attribution: TtsCastChapterAttribution?,
    val manualAttribution: TtsCastManualChapterAttribution?,
    val plan: TtsCastPlayPlan,
    val engineKey: String,
    val engineKind: TtsCacheParams.Kind,
    val engine: TtsEngineSetting?,
    val voices: List<TtsVoice>,
    val defaultVoice: TtsVoice?,
    val speechRate: Int,
    val playbackSpeed: Float,
    val streamAudio: Boolean,
    val cacheEngineKey: String,
    val cacheSpeedKey: String?,
    val cacheVoiceEnabled: Boolean,
    /** 音频准备不携带授权；仅正式播放当前章时在 IO 读取、交给分析副本。 */
    val aiPermission: TtsCastAiPermission = TtsCastAiPermission(),
) {
    val analysisReady: Boolean get() = aiPermission.allows(automatic = true, enabled = config.enabled)
    val unitsById: Map<String, TtsCastPlayUnit> = plan.units.associateBy { it.mediaId }
    val paragraphLengths: List<Int> = request.paragraphs.map { it.length }

    /** Compare prepared inputs without requiring multi-voice mode (also used when disabling it). */
    fun hasSameInputs(other: HttpReadAloudCastPreparation): Boolean =
        identity == other.identity && manualIdentity == other.manualIdentity &&
            manualAttribution == other.manualAttribution && manualRevision == other.manualRevision &&
            engineKey == other.engineKey && speechRate == other.speechRate &&
            streamAudio == other.streamAudio && cacheEngineKey == other.cacheEngineKey &&
            cacheSpeedKey == other.cacheSpeedKey && cacheVoiceEnabled == other.cacheVoiceEnabled &&
            config.enabled == other.config.enabled

    /** Roster merges and playback settings do not alter the model's chapter analysis inputs. */
    fun isAnalysisCompatible(other: HttpReadAloudCastPreparation): Boolean =
        identity == other.identity && manualRevision == other.manualRevision &&
            analysisReady && other.analysisReady && aiPermission == other.aiPermission

    fun voice(voiceId: String?): TtsVoice? = voiceId?.takeIf { it.isNotBlank() }?.let { id ->
        voices.firstOrNull { it.id == id } ?: TtsVoice(id = id, name = id)
    } ?: defaultVoice

    /** Same key dimensions as batch caching, resolved from this queue's settings only. */
    fun cacheUnitKey(chapter: BookChapter, text: String, voiceId: String?): TtsCacheStore.UnitKey {
        val effective = voiceId?.takeIf { it.isNotBlank() }
            ?: defaultVoice?.id?.takeIf { engineKind == TtsCacheParams.Kind.BUILTIN }
        val voiceKey = if (!effective.isNullOrBlank() || cacheVoiceEnabled) {
            when (engineKind) {
                TtsCacheParams.Kind.BUILTIN, TtsCacheParams.Kind.SCRIPT -> voice(effective)?.id
                else -> effective
            } ?: TtsCacheStore.DEFAULT_VOICE_KEY
        } else null
        return TtsCacheStore.UnitKey(
            cacheEngineKey, TtsCacheStore.chapterKey(chapter), text, cacheSpeedKey, voiceKey,
        )
    }

    companion object {
        /** Local storage/configuration only. AI network work has a separately owned task. */
        suspend fun loadCastSnapshot(
            request: HttpReadAloudCastRequest,
            cursor: HttpReadAloudCastCursor,
        ): HttpReadAloudCastPreparation = withContext(IO) {
            currentCoroutineContext().ensureActive()
            val stored = TtsCastStore.analysisSnapshot(request.book.bookUrl)
            val config = stored.config
            val modelRef = localOr(AiModelRef.NONE) { AiConfigStore.castingModel() }
            val modelFingerprint = localOr("") { TtsCastAnalyzer.modelFingerprint(modelRef) }
            val identity = TtsCastChapterIdentity.create(
                bookUrl = request.book.bookUrl,
                chapterIndex = request.chapter.chapter.index,
                paragraphs = request.paragraphs,
                sourceIdentity = request.sourceIdentity,
                modelFingerprint = modelFingerprint,
                castRevision = config.attributionRevision,
            )
            val manualIdentity = TtsCastManualChapterIdentity.create(
                bookUrl = request.book.bookUrl,
                chapterIndex = request.chapter.chapter.index,
                paragraphs = request.paragraphs,
                sourceIdentity = request.sourceIdentity,
            )
            val attribution = if (config.enabled) try {
                TtsCastAttributionStore.read(identity)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            } else null
            val manualAttribution = if (config.enabled) try {
                TtsCastAttributionStore.readManual(manualIdentity)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            } else null
            val engineKind = TtsCacheParams.kind(request.book)
            val engine = when (engineKind) {
                TtsCacheParams.Kind.BUILTIN -> TtsEngineStore.builtinEngine()
                TtsCacheParams.Kind.SCRIPT -> TtsCacheParams.scriptEngine(request.book)
                else -> null
            }
            val voices: List<TtsVoice> = localOr(emptyList()) {
                when (engineKind) {
                    TtsCacheParams.Kind.BUILTIN -> TtsEngineStore.catalogueForEngineCancellable(
                        TtsEngineStore.builtinEngine(),
                    )
                    TtsCacheParams.Kind.SCRIPT -> engine?.let {
                        TtsEngineStore.catalogueForEngineCancellable(it)
                    }.orEmpty()
                    else -> emptyList()
                }
            }
            val selectedVoiceId = when (engineKind) {
                TtsCacheParams.Kind.BUILTIN -> TtsEngineStore.selectedVoiceId()
                TtsCacheParams.Kind.SCRIPT -> engine?.let { TtsEngineStore.importedSelectedVoiceId(it.id) }
                else -> null
            }
            val defaultVoice = voices.firstOrNull { it.id == selectedVoiceId } ?: voices.firstOrNull()
                ?: selectedVoiceId?.takeIf { it.isNotBlank() }?.let { TtsVoice(id = it, name = it) }
            val speechRate = AppConfig.speechRatePlay + 5
            val cacheEngineKey = TtsCacheParams.engineKey(request.book)
            // Only fingerprints enter signatures; HTTP rules and scripts may contain credentials.
            val engineKey = MD5Utils.md5Encode(listOf(
                cacheEngineKey,
                // Same default normalization as TtsCacheParams.voiceKey, without re-reading voices.
                defaultVoice?.id ?: TtsCacheStore.DEFAULT_VOICE_KEY,
                engine?.toString(), request.httpTts?.toString(), voices.toString(),
            ).joinToString("|"))
            val plan = TtsCastPlaybackPlanner.plan(
                paragraphs = request.paragraphs,
                config = config,
                startParagraph = cursor.paragraphIndex,
                startOffset = cursor.characterOffset,
                attribution = attribution,
                identity = identity,
                manualAttribution = manualAttribution,
                manualIdentity = manualIdentity,
                speakFilter = { it.replace(AppPattern.notReadAloudRegex, "") },
            )
            val cacheSpeedKey = if (AppConfig.ttsCacheKeySpeed || engineKind == TtsCacheParams.Kind.BUILTIN) {
                when (engineKind) {
                    TtsCacheParams.Kind.BUILTIN -> TtsCacheParams.builtinSynthesisParams(speechRate).speed.toString()
                    TtsCacheParams.Kind.SCRIPT -> TtsCacheParams.scriptSynthesisParams(speechRate).speed.toString()
                    else -> (speechRate - 5).toString()
                }
            } else null
            currentCoroutineContext().ensureActive()
            HttpReadAloudCastPreparation(
                request, modelRef, identity, manualIdentity, config, stored.revision,
                attribution, manualAttribution, plan, engineKey, engineKind, engine, voices,
                defaultVoice, speechRate,
                if (engineKind == TtsCacheParams.Kind.BUILTIN) {
                    TtsCacheParams.builtinPlaybackSpeed(speechRate)
                } else 1f,
                AppConfig.streamReadAloudAudio,
                cacheEngineKey, cacheSpeedKey,
                AppConfig.ttsCacheKeyVoice || engineKind == TtsCacheParams.Kind.BUILTIN,
            )
        }

        private inline fun <T> localOr(fallback: T, block: () -> T): T = try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            fallback
        }
    }
}

/** Namespaced media identities keep callbacks from a replaced queue from binding to new units. */
internal data class HttpReadAloudCastQueue(
    val token: HttpReadAloudCastState.Token,
    val generation: Long,
    val snapshot: HttpReadAloudCastPreparation,
    val cursor: HttpReadAloudCastCursor,
) {
    private val namespace = HttpReadAloudMediaNamespace(token.session, generation)
    fun mediaId(original: String): String = namespace.mediaId(original)
    fun originalId(mediaId: String?): String? = namespace.originalId(mediaId)
    fun unit(mediaId: String?): TtsCastPlayUnit? = originalId(mediaId)?.let(snapshot.unitsById::get)
    fun paragraph(mediaId: String?): Int? = unit(mediaId)?.paragraphIndex
        ?: originalId(mediaId)?.takeIf { it.startsWith("paragraph:") }
            ?.removePrefix("paragraph:")?.toIntOrNull()
    fun cursorFor(mediaId: String?): HttpReadAloudCastCursor? {
        val index = paragraph(mediaId) ?: return null
        val offset = unit(mediaId)?.charStartInParagraph
            ?: if (index == cursor.paragraphIndex) cursor.characterOffset else 0
        return HttpReadAloudCastCursor(index, offset)
    }
}
