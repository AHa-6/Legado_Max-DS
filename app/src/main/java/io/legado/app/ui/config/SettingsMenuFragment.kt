package io.legado.app.ui.config

import android.os.Bundle
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.book.storage.StorageManageActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.startActivity

/**
 * 设置菜单宿主（三级结构的中间层）。
 *
 * 只做三件事：设置标题、把 Compose 内容挂上来、把两个动作落到具体页面。
 * 具体跳到哪一页由 [SettingsMenuScreen] 的点击回调描述，这样这一层不感知
 * [ConfigTag] 与 Activity 的对应关系（映射仍在 [ConfigActivity]）。
 *
 * 选择「Fragment + ComposeView」而不是单独开 ComposeActivity，是因为
 * [ConfigActivity] 的标题栏、返回栈、主题重建（`EventBus.RECREATE`）都已经在
 * View 侧调好；换宿主会让这些能力重复实现一遍。
 */
class SettingsMenuFragment : BaseFragment(R.layout.fragment_settings_menu) {

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        activity?.setTitle(R.string.setting)
        view.findViewById<ComposeView>(R.id.compose_view).apply {
            // 跟随视图树的生命周期销毁 Composition，避免 Fragment 被 replace 后
            // 旧组合残留（与 ExploreFragment 等处一致）
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
            )
            setContent {
                LegadoTheme {
                    SettingsMenuScreen(
                        onOpenConfig = { tag ->
                            (activity as? ConfigActivity)?.openSettingsChild(tag)
                        },
                        onOpenActivity = { action ->
                            when (action) {
                                SettingsMenuAction.STORAGE -> startActivity<StorageManageActivity>()
                                SettingsMenuAction.ABOUT -> startActivity<AboutActivity>()
                            }
                        },
                    )
                }
            }
        }
    }
}