package io.legado.app.ui.config.ai

import android.os.Bundle
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.toastOnUi

/**
 * AI 设置页的宿主。
 *
 * 与 [io.legado.app.ui.config.SettingsMenuFragment] 同一套做法：
 * Fragment 只负责设标题、挂 ComposeView，具体内容全在 [AiConfigScreen]。
 */
class AiConfigFragment : BaseFragment(R.layout.fragment_settings_menu) {

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        activity?.setTitle(R.string.ai_setting)
        view.findViewById<ComposeView>(R.id.compose_view).apply {
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
            )
            setContent {
                LegadoTheme {
                    AiConfigScreen(
                        onToast = { message -> activity?.toastOnUi(message) },
                    )
                }
            }
        }
    }
}