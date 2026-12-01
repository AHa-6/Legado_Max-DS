package io.legado.app.ui.config

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.EventBus
import io.legado.app.databinding.ActivityConfigBinding
import io.legado.app.ui.config.ai.AiConfigFragment
import io.legado.app.ui.config.theme.legacy.ThemeConfigFragment
import io.legado.app.utils.observeEvent
import io.legado.app.utils.viewbindingdelegate.viewBinding

class ConfigActivity : VMBaseActivity<ActivityConfigBinding, ConfigViewModel>() {

    override val binding by viewBinding(ActivityConfigBinding::inflate)
    override val viewModel by viewModels<ConfigViewModel>()

    /** 后台收到 RECREATE 时置位，回到前台 onResume 再重建，避免与前台页面并发重建窗口 */
    private var recreateOnResume = false

    override fun onResume() {
        super.onResume()
        if (recreateOnResume) {
            recreateOnResume = false
            recreate()
        }
    }

    /** 当前展示的 configTag：返回栈判定要用（见 [registerSettingsBackHandler]） */
    private var currentTag: String? = null

    /**
     * 这次会话是否经由设置菜单进入。
     *
     * 写一份到 intent 里：主题/顶栏变更会触发 [recreate]，字段会随 Activity 重建丢失，
     * 只有 intent 能带过来。不记这一笔，重建后的返回键会直接关掉整页而不是回菜单。
     */
    private var fromSettingsMenu = false

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        val entryTag = intent.getStringExtra("configTag")
        currentTag = entryTag
        fromSettingsMenu = intent.getBooleanExtra(EXTRA_FROM_SETTINGS_MENU, false) ||
            entryTag == ConfigTag.SETTINGS_CONFIG
        // 标题栏返回改走返回键分发：Toolbar 的 home 默认直接 supportFinishAfterTransition，
        // 从菜单进入的二级页就没机会退回菜单。
        binding.titleBar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        when (entryTag) {
            ConfigTag.SETTINGS_CONFIG -> replaceFragment<SettingsMenuFragment>(ConfigTag.SETTINGS_CONFIG)
            ConfigTag.INTERFACE_CONFIG -> replaceFragment<InterfaceConfigFragment>(entryTag)
            ConfigTag.GENERAL_CONFIG -> replaceFragment<GeneralConfigFragment>(entryTag)
            ConfigTag.PRECISE_MANAGE -> replaceFragment<PreciseManageFragment>(entryTag)
            ConfigTag.OTHER_CONFIG -> replaceFragment<OtherConfigFragment>(entryTag)
            ConfigTag.THEME_CONFIG -> replaceFragment<ThemeConfigFragment>(entryTag)
            ConfigTag.BACKUP_CONFIG -> replaceFragment<BackupConfigFragment>(entryTag)
            ConfigTag.COVER_CONFIG -> replaceFragment<CoverConfigFragment>(entryTag)
            ConfigTag.AI_CONFIG -> replaceFragment<AiConfigFragment>(entryTag)
            else -> finish()
        }
        if (fromSettingsMenu) {
            registerSettingsBackHandler()
        }
    }

    /**
     * 设置菜单的返回栈：二级页 → 菜单页 → 关闭页面。
     *
     * 这个 callback 在 onActivityCreated 里注册，子页若自己 addCallback 会晚于这里；
     * OnBackPressedDispatcher 后进先出，所以子页内部的返回逻辑仍然优先。
     */
    private fun registerSettingsBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTag != ConfigTag.SETTINGS_CONFIG) {
                    showSettingsMenu()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    /**
     * 设置菜单里的二级页入口。
     *
     * 只在这里维护 [currentTag] 与 intent 标记：菜单页本身不感知 Fragment 映射。
     * 未知 tag 直接返回，避免把空 Fragment 塞进容器。
     */
    fun openSettingsChild(configTag: String) {
        when (configTag) {
            ConfigTag.THEME_CONFIG -> replaceFragment<ThemeConfigFragment>(configTag)
            ConfigTag.INTERFACE_CONFIG -> replaceFragment<InterfaceConfigFragment>(configTag)
            ConfigTag.GENERAL_CONFIG -> replaceFragment<GeneralConfigFragment>(configTag)
            ConfigTag.COVER_CONFIG -> replaceFragment<CoverConfigFragment>(configTag)
            ConfigTag.OTHER_CONFIG -> replaceFragment<OtherConfigFragment>(configTag)
            ConfigTag.BACKUP_CONFIG -> replaceFragment<BackupConfigFragment>(configTag)
            ConfigTag.PRECISE_MANAGE -> replaceFragment<PreciseManageFragment>(configTag)
            ConfigTag.AI_CONFIG -> replaceFragment<AiConfigFragment>(configTag)
            else -> return
        }
        currentTag = configTag
        fromSettingsMenu = true
        intent.putExtra(EXTRA_FROM_SETTINGS_MENU, true)
    }

    private fun showSettingsMenu() {
        currentTag = ConfigTag.SETTINGS_CONFIG
        replaceFragment<SettingsMenuFragment>(ConfigTag.SETTINGS_CONFIG)
    }

    override fun setTitle(resId: Int) {
        super.setTitle(resId)
        binding.titleBar.setTitle(resId)
    }

    inline fun <reified T : Fragment> replaceFragment(configTag: String) {
        intent.putExtra("configTag", configTag)
        @Suppress("DEPRECATION")
        val configFragment = supportFragmentManager.findFragmentByTag(configTag)
            ?: T::class.java.newInstance()
        supportFragmentManager.beginTransaction()
            .replace(R.id.configFrameLayout, configFragment, configTag)
            .commit()
    }

    private companion object {
        /** 与 `configTag` 一起写进 intent，标志本次会话会经过设置菜单（重建后仍可读） */
        const val EXTRA_FROM_SETTINGS_MENU = "fromSettingsMenu"
    }

    override fun observeLiveBus() {
        super.observeLiveBus()
        observeEvent<String>(EventBus.RECREATE) {
            if (lifecycle.currentState == Lifecycle.State.RESUMED) {
                recreate()
            } else {
                recreateOnResume = true
            }
        }
    }
}
