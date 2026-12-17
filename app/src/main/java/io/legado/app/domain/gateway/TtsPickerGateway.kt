package io.legado.app.domain.gateway

import io.legado.app.domain.model.TtsPickerAnalysis
import io.legado.app.domain.model.TtsPickerCast
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerCastSnapshot
import io.legado.app.domain.model.TtsPickerEngine
import io.legado.app.domain.model.TtsPickerEngineSnapshot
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
     * 后续同书修改或换引擎使凭据过期时抛 IllegalStateException，不覆盖新值。
     * 凭据不属于 bookUrl 时抛 IllegalArgumentException；取消继续向调用方透传。
     */
    suspend fun changeCast(bookUrl: String, change: TtsPickerCastChange): TtsPickerCast
    suspend fun useBuiltin(bookUrl: String): TtsPickerCast

    /** 无正文/布局不可用时返回 null，取消必须向调用方透传。 */
    suspend fun analyzeChapter(bookUrl: String, chapterIndex: Int, force: Boolean): TtsPickerAnalysis?
}
