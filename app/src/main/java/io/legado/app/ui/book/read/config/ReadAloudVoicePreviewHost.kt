package io.legado.app.ui.book.read.config

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.legado.app.domain.model.TtsPickerVoice
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsVoice
import kotlinx.coroutines.CoroutineScope

/**
 * 音色试听的组合层宿主。
 *
 * 把 [TtsVoicePreviewController] 的生命周期绑进 Composition：
 * 离开组合（Dialog 关闭 / 页面销毁）自动 `release()`，试听立刻停、临时文件被删。
 * 调用方只需要拿 `status` 画按钮、用 `preview` 触发，不必自己管 MediaPlayer。
 *
 * Controller 放在 `remember` 而不是 `rememberSaveable`：它持有一个 MediaPlayer
 * 与临时文件，跨配置变更"恢复"一个播放器没有意义（转屏后音频已经停了），
 * 重建后从 IDLE 重新点即可。
 */
internal class ReadAloudVoicePreviewHost(
    val status: VoicePreviewStatus?,
    val preview: (TtsEngineSetting, TtsVoice?, String?) -> Unit,
)

/**
 * 创建试听宿主。
 *
 * 引擎固定取内置脚本引擎：蝶书当前只有脚本引擎实现 `synthesize`，
 * HTTP 规则的试听要走 AnalyzeUrl 那条完全不同的链路，不在本次范围内。
 * 内置引擎对象本身有进程内缓存（[TtsEngineStore.builtinEngine]），
 * 但读 assets 是同步 IO，所以只在组合首次建立时取一次，不放进默认参数。
 */
@Composable
internal fun rememberVoicePreviewHost(): ReadAloudVoicePreviewHost {
    val context = LocalContext.current
    val scope: CoroutineScope = rememberCoroutineScope()
    val engine = remember { TtsEngineStore.builtinEngine() }
    var status by remember(engine.id) { mutableStateOf<VoicePreviewStatus?>(null) }
    val controller = remember(engine.id) {
        TtsVoicePreviewController(context, scope) { next -> status = next }
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return remember(controller, status, engine) {
        ReadAloudVoicePreviewHost(status = status) { target, voice, text ->
            controller.preview(engine = target, voice = voice, text = text)
        }
    }
}

/**
 * 把面板里的 domain 模型换成试听控制器要的脚本契约模型。
 *
 * `tags` 一并带过去：微软脚本用 `extra.azure_styles` 决定可选风格，
 * 虽然 `tags` 本身不参与合成，但保留它让后续接风格选择时不必再改这层映射。
 */
internal fun TtsPickerVoice.toTtsVoice(): TtsVoice = TtsVoice(
    id = id,
    name = name,
    language = language,
    gender = gender,
    tags = tags,
)

/** 试听身份键：与 [TtsVoicePreviewController.keyOf] 同源，面板用它判断哪一行在响。 */
internal fun previewKeyOf(engine: TtsEngineSetting, voice: TtsPickerVoice): String =
    TtsVoicePreviewController.keyOf(engine, voice.toTtsVoice())