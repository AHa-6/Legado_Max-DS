package io.legado.app.ui.ai.chat

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import io.legado.app.base.BaseComposeActivity

/**
 * AI 对话页。
 *
 * 用 [BaseComposeActivity] 而不是 Dialog/Fragment：对话需要全屏高度承载长回答与键盘，
 * 弹窗形态在长文本下会被压得很矮。
 *
 * 支持通过 Intent 注入上下文（[EXTRA_CONTEXT]），供阅读页「划词问 AI」复用：
 * 传入选中原文后，本页会把这段文字作为上下文交给模型，用户不必再复述一遍。
 */
class AiChatActivity : BaseComposeActivity() {

    @Composable
    override fun ComposeContent() {
        AiChatScreen(
            onBackClick = { finish() },
            initialContext = intent.getStringExtra(EXTRA_CONTEXT),
        )
    }

    companion object {
        private const val EXTRA_CONTEXT = "aiChatContext"

        /**
         * 打开对话页。
         *
         * @param context 预置上下文（可为空）。非空时会被当作「当前上下文」送给模型。
         */
        fun start(context: Context, presetContext: String? = null) {
            val intent = Intent(context, AiChatActivity::class.java)
            if (!presetContext.isNullOrBlank()) {
                intent.putExtra(EXTRA_CONTEXT, presetContext)
            }
            context.startActivity(intent)
        }
    }
}
