package io.legado.app.help.ai

import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.domain.model.TtsCastAiPermission
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

/**
 * 一次分析固定一本书和一次授权。写入统一先锁授权/模型、再锁角色；网络与缓存准备均在锁外。
 * 两把锁内复核可防止「已解析、等待保存时撤权」仍修改名册、归属索引或章节完成标记。
 */
internal class StoredTtsCastAnalysisAccess(
    private val provider: AiProviderConfig,
    private val model: AiModelConfig,
    private val bookUrl: String,
    private val permission: TtsCastAiPermission,
    private val automatic: Boolean,
    private val context: CoroutineContext,
) : TtsCastAnalysisAccess {
    private val ref = AiModelRef(provider.id, model.id)
    private val initial = TtsCastStore.analysisSnapshot(bookUrl)

    override fun snapshot(bookUrl: String) = initial

    override fun isCurrent(bookUrl: String, revision: Long) = bookUrl == this.bookUrl &&
        revision == initial.revision && castAiPermissions.isCurrent(bookUrl, permission) &&
        TtsCastStore.isAnalysisCurrent(bookUrl, revision)

    override fun isModelCurrent(ref: AiModelRef, fingerprint: String) =
        ref == this.ref && AiConfigStore.castingModel() == ref && TtsCastAnalyzer.modelFingerprint(ref) == fingerprint

    private inline fun <T> ifCurrent(block: () -> T): T? = synchronized(AiConfigStore) {
        synchronized(TtsCastStore) {
            context.ensureActive()
            if (isCurrent(bookUrl, initial.revision) && permission.allows(automatic, initial.config.enabled) &&
                AiConfigStore.castingModel() == ref && AiConfigStore.model(ref) == model
            ) block() else null
        }
    }

    override fun mergeSpeakers(bookUrl: String, revision: Long, speakers: List<TtsCastSpeaker>) =
        ifCurrent { TtsCastStore.mergeAnalysisSpeakers(bookUrl, revision, speakers) }

    override suspend fun read(identity: TtsCastChapterIdentity) = TtsCastAttributionStore.read(identity)

    override suspend fun write(attribution: TtsCastChapterAttribution) =
        TtsCastAttributionStore.write(attribution) { commit -> ifCurrent { commit(); true } ?: false }

    override fun markComplete(bookUrl: String, revision: Long, chapterIndex: Int) =
        ifCurrent { TtsCastStore.markAnalysisComplete(bookUrl, revision, chapterIndex) }

    override suspend fun generate(ref: AiModelRef, messages: List<AiMessage>): AiResult {
        currentCoroutineContext().ensureActive()
        check(ref == this.ref && ifCurrent { true } == true)
        return AiChatService.generateText(provider, model, messages)
    }
}
