package io.legado.app.help.ai

import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker

/** Android 偏好与网络仅由分析器的 IO 调度边界访问。 */
internal class StoredTtsCastAnalysisAccess(
    private val provider: AiProviderConfig,
    private val model: AiModelConfig,
) : TtsCastAnalysisAccess {
    override fun snapshot(bookUrl: String) = TtsCastStore.analysisSnapshot(bookUrl)
    override fun isCurrent(bookUrl: String, revision: Long) = TtsCastStore.isAnalysisCurrent(bookUrl, revision)
    override fun isModelCurrent(ref: AiModelRef, fingerprint: String) =
        TtsCastAnalyzer.modelFingerprint(ref) == fingerprint
    override fun mergeSpeakers(bookUrl: String, revision: Long, speakers: List<TtsCastSpeaker>) =
        TtsCastStore.mergeAnalysisSpeakers(bookUrl, revision, speakers)
    override suspend fun read(identity: TtsCastChapterIdentity) = TtsCastAttributionStore.read(identity)
    override suspend fun write(attribution: TtsCastChapterAttribution) = TtsCastAttributionStore.write(attribution)
    override fun markComplete(bookUrl: String, revision: Long, chapterIndex: Int) =
        TtsCastStore.markAnalysisComplete(bookUrl, revision, chapterIndex)
    override suspend fun generate(ref: AiModelRef, messages: List<AiMessage>) =
        AiChatService.generateText(provider, model, messages)
}
