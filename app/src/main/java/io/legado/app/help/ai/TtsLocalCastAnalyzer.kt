package io.legado.app.help.ai

import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker

/**
 * 本地角色识别器。
 *
 * 只使用章节朗读单元和 [TtsDialogueSplitter] 的确定性规则，不访问网络、不读取 AI 配置，
 * 结果仅包含明确归因的说话人，无法由规则确认的对白留给 AI 识别。
 */
object TtsLocalCastAnalyzer {

    data class Result(
        val speakers: List<TtsCastSpeaker>,
        val dialogueCount: Int,
        val attributedDialogueCount: Int,
    )

    fun analyzeChapter(paragraphs: List<String>, config: TtsCastConfig): Result {
        val discovery = TtsDialogueSplitter.discoverChapter(paragraphs, config)
        return Result(
            speakers = discovery.speakers,
            dialogueCount = discovery.dialogueCount,
            attributedDialogueCount = discovery.attributedDialogueCount,
        )
    }
}
