package io.legado.app.ui.config.ai

import io.legado.app.domain.model.AiConfigModelRef
import io.legado.app.domain.model.AiConfigSnapshot
import io.legado.app.domain.model.AiFeatureBinding

internal enum class AiConfigFeedbackKind {
    LOAD_FAILED, SAVE_FAILED, MODELS_LOADED, MODELS_FAILED, TEST_SUCCESS, TEST_FAILED, CANCELLED,
}

/** detail 只允许来自 AiChatException 的已脱敏安全文案，不能放任意异常 message。 */
internal data class AiConfigFeedback(
    val kind: AiConfigFeedbackKind,
    val detail: String? = null,
    val found: Int = 0,
    val added: Int = 0,
)
internal data class AiModelEditor(val providerId: String, val draft: AiModelDraft)

/** 页面、编辑表单和请求状态的唯一来源；表单生命周期内保留原始输入。 */
internal data class AiConfigUiState(
    val snapshot: AiConfigSnapshot = AiConfigSnapshot(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val loadError: AiConfigFeedback? = null,
    val actionError: AiConfigFeedback? = null,
    val editError: AiConfigFeedback? = null,
    val providerDraft: AiProviderDraft? = null,
    val modelEditor: AiModelEditor? = null,
    val keyVisible: Boolean = false,
    val bindingPicker: AiFeatureBinding? = null,
    val fetching: Set<String> = emptySet(),
    val discoveryResults: Map<String, AiConfigFeedback> = emptyMap(),
    val testingRef: AiConfigModelRef? = null,
    val testResults: Map<AiConfigModelRef, AiConfigFeedback> = emptyMap(),
    val expandedProviders: Set<String> = emptySet(),
)
