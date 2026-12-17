package io.legado.app.ui.ai.chat

// 当前工程采用调用方构造服务和手动 Factory，不引入单独的 Hilt 入口。
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.AbstractSavedStateViewModelFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.savedstate.SavedStateRegistryOwner
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.AppLog
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag

/** AI 对话与划词提问共用宿主；平台导航和复制在这里执行。 */
class AiChatActivity : BaseComposeActivity() {
    private val viewModelDelegate = viewModels<AiChatViewModel> {
        AiChatViewModelFactory(this, intent.extras)
    }
    private val viewModel by viewModelDelegate

    override fun onResume() {
        super.onResume()
        viewModel.refreshConfiguration()
    }

    override fun recreate() {
        if (viewModelDelegate.isInitialized()) {
            val state = viewModel.uiState.value
            intent.putExtra(AiChatViewModel.SESSION_ID, viewModel.sessionIdForRecreation())
            intent.putExtra(AiChatViewModel.DRAFT, state.draft)
            intent.putExtra(EXTRA_CONTEXT, state.context)
            intent.putExtra(AiChatViewModel.INCLUDE_CONTEXT, state.includeContext)
            intent.putExtra(AiChatViewModel.PROVIDER, state.model.providerId)
            intent.putExtra(AiChatViewModel.MODEL, state.model.modelId)
            intent.putExtra(AiChatViewModel.PICKER, state.showModelPicker)
            intent.putExtra(AiChatViewModel.HISTORY, state.showHistory)
        }
        super.recreate()
    }

    @Composable
    override fun ComposeContent() {
        AiChatScreen(
            viewModel = viewModel,
            onBackClick = { finish() },
            onOpenSettings = {
                startActivity(Intent(this, ConfigActivity::class.java)
                    .putExtra("configTag", ConfigTag.AI_CONFIG))
            },
        )
    }

    companion object {
        private const val EXTRA_CONTEXT = AiChatViewModel.CONTEXT
        private const val MAX_CONTEXT_CHARS = 24000

        /** 限制 Intent 载荷；更细的模型窗口裁剪在生成前完成。 */
        fun start(context: Context, presetContext: String? = null) {
            val intent = Intent(context, AiChatActivity::class.java)
            if (!presetContext.isNullOrBlank()) {
                val bounded = if (presetContext.length > MAX_CONTEXT_CHARS) {
                    context.getString(io.legado.app.R.string.ai_chat_context_truncated) + "\n" +
                        presetContext.take(MAX_CONTEXT_CHARS)
                } else presetContext
                intent.putExtra(EXTRA_CONTEXT, bounded)
            }
            context.startActivity(intent)
        }
    }
}

private class AiChatViewModelFactory(
    owner: SavedStateRegistryOwner,
    defaultArgs: Bundle?,
) : AbstractSavedStateViewModelFactory(owner, defaultArgs) {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(key: String, modelClass: Class<T>, handle: SavedStateHandle): T {
        require(modelClass == AiChatViewModel::class.java)
        return AiChatViewModel(createAiChatGateway(), handle,
            { operation, error -> AppLog.put("AppTag.AiChat $operation", error) }) as T
    }
}
