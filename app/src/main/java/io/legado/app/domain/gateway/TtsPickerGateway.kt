package io.legado.app.domain.gateway

import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineSnapshot
import io.legado.app.domain.model.TtsPickerLocalAnalysis
import kotlinx.coroutines.flow.Flow

/** 冷流每次订阅读取当前路由和音色，并持续观察 HTTP 引擎；所有方法均须主线程安全。 */
interface TtsPickerGateway {
    fun observeEngines(bookUrl: String?): Flow<TtsPickerEngineSnapshot>
    fun observeVoices(engineKey: String): Flow<io.legado.app.domain.model.TtsPickerVoiceSnapshot> =
        kotlinx.coroutines.flow.flowOf(io.legado.app.domain.model.TtsPickerVoiceSnapshot(engineKey))

    /** engine 为 null 时只清除本书覆盖；global 沿用旧页面的全局及本书覆盖清除语义。 */
    suspend fun saveEngine(bookUrl: String?, engine: TtsPickerEngine?, global: Boolean, voiceId: String)
}

/** Store 尚无订阅 API：冷流重订阅或显式刷新时读取，写操作返回最新配置。 */
interface TtsPickerCastGateway {
    fun observeCast(bookUrl: String): Flow<TtsPickerCastSnapshot>
    /**
     * 换声成功的返回值携带 cast.voiceUndo；撤销只接受该成功凭据，不回写旧 cast。
     * MergeSpeaker 的成功返回值携带 cast.speakerMergeUndo；后续书级修改会使凭据失效，
     * UndoSpeakerMerge 只恢复合并前的两个角色与列表顺序，不覆盖任何后续改动。
     * 换声或合并凭据过期时抛 IllegalStateException，不覆盖新值；凭据不属于 bookUrl 时抛 IllegalArgumentException；取消继续透传。
     * AI 识别触发的补配音色和启用多人必须附原授权；普通人工编辑不依赖 AI。
     */
    suspend fun changeCast(
        bookUrl: String, change: TtsPickerCastChange, permission: TtsCastAiPermission? = null,
    ): TtsPickerCast

    /** 按展示过的目标保存授权，不读取角色、引擎或音色目录。 */
    suspend fun setCastAiMode(
        bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission,
    ): TtsCastAiPermission
    suspend fun useBuiltin(bookUrl: String): TtsPickerCast

    /** 仅显式手动操作；按展示时的授权复核。force 只能忽略旧归属，不能放宽权限。 */
    suspend fun analyzeChapter(
        bookUrl: String, chapterIndex: Int, force: Boolean, permission: TtsCastAiPermission,
    ): TtsPickerAnalysis?

    /**
     * 只用当前章节的朗读单元执行本地规则识别；不依赖 AI 模型，也不标记章节已完成 AI 分析。
     * 无书、无章节正文或排版不可用时返回 null，取消必须向调用方透传。
     */
    suspend fun discoverLocalChapter(bookUrl: String, chapterIndex: Int): TtsPickerLocalAnalysis? = null
}
