package io.legado.app.ui.config.ai

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.legado.app.R

/** 单一文案映射供页面与宿主事件使用；ViewModel 不依赖资源或 Context。 */
@Composable
internal fun aiConfigFeedbackText(feedback: AiConfigFeedback): String =
    LocalContext.current.aiConfigFeedbackText(feedback)

internal fun aiConfigFeedbackTextResource(kind: AiConfigFeedbackKind): Int = when (kind) {
    AiConfigFeedbackKind.LOAD_FAILED -> R.string.ai_config_load_failed
    AiConfigFeedbackKind.SAVE_FAILED -> R.string.ai_config_save_failed
    AiConfigFeedbackKind.MODELS_LOADED -> R.string.ai_models_loaded
    AiConfigFeedbackKind.MODELS_FAILED -> R.string.ai_models_failed
    AiConfigFeedbackKind.TEST_SUCCESS -> R.string.ai_test_success
    AiConfigFeedbackKind.TEST_FAILED -> R.string.ai_test_failed
    AiConfigFeedbackKind.CANCELLED -> R.string.ai_config_cancelled
}

internal fun Context.aiConfigFeedbackText(feedback: AiConfigFeedback): String {
    feedback.detail?.let { return it }
    val resource = aiConfigFeedbackTextResource(feedback.kind)
    return if (feedback.kind == AiConfigFeedbackKind.MODELS_LOADED) {
        getString(resource, feedback.found, feedback.added)
    } else getString(resource)
}
