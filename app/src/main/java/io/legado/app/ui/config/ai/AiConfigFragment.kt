package io.legado.app.ui.config.ai

import android.os.Bundle
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.constant.AppLog
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.toastOnUi

/**
 * AI 设置页的宿主。
 *
 * 与 [io.legado.app.ui.config.SettingsMenuFragment] 同一套做法：
 * Fragment 只负责设标题、挂 ComposeView，具体内容全在 [AiConfigScreen]。
 */
class AiConfigFragment : BaseFragment(R.layout.fragment_settings_menu) {

    // 沿用本模块手动 Factory；本轮不改依赖或全局 DI 配置。
    private val viewModel by viewModels<AiConfigViewModel> {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(AiConfigViewModel::class.java))
                return AiConfigViewModel(createAiConfigGateway()) { operation, error ->
                    AppLog.put("AppTag.AiConfig $operation", error)
                } as T
            }
        }
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        activity?.setTitle(R.string.ai_setting)
        view.findViewById<ComposeView>(R.id.compose_view).apply {
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
            )
            setContent {
                LegadoTheme {
                    AiConfigScreen(
                        viewModel = viewModel,
                        onToast = { message -> activity?.toastOnUi(message) },
                    )
                }
            }
        }
    }
}
