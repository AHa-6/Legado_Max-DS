package io.legado.app.ui.association

import android.os.Bundle
import androidx.activity.viewModels
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.databinding.ActivityTranslucenceBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.utils.gone
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible

/** 与搜索并列的系统分享入口；当前 Activity 留在前台持有临时文件读取授权。 */
class SharedImportActivity : VMBaseActivity<ActivityTranslucenceBinding, SharedImportViewModel>() {
    override val binding by viewBinding(ActivityTranslucenceBinding::inflate)
    override val viewModel by viewModels<SharedImportViewModel>()
    private var pendingPreview: SharedImportPreview? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.rotateLoading.visible()
        viewModel.preview.observe(this) {
            pendingPreview = it
            showPendingPreview()
        }
        viewModel.errorLive.observe(this) {
            binding.rotateLoading.gone()
            alert(getString(R.string.error), it) {
                okButton()
                onDismiss { finish() }
            }
        }
        // 恢复中的预览已带有 source 参数，避免进程恢复后重复读取/下载及叠加窗口。
        if (supportFragmentManager.findFragmentByTag(PREVIEW_TAG) != null) {
            binding.rotateLoading.gone()
        } else viewModel.importShared(intent)
    }

    override fun onPostResume() {
        super.onPostResume()
        showPendingPreview()
    }

    private fun showPendingPreview() {
        val preview = pendingPreview ?: return
        if (isFinishing || supportFragmentManager.isStateSaved) return
        pendingPreview = null
        binding.rotateLoading.gone()
        if (supportFragmentManager.findFragmentByTag(PREVIEW_TAG) != null) return
        val dialog = when (preview.type) {
            SharedImportType.BOOK_SOURCE -> ImportBookSourceDialog(preview.source, true)
            SharedImportType.RSS_SOURCE -> ImportRssSourceDialog(preview.source, true)
            SharedImportType.REPLACE_RULE -> ImportReplaceRuleDialog(preview.source, true)
            SharedImportType.THEME -> ImportThemeDialog(preview.source, true)
            SharedImportType.DICT_RULE -> ImportDictRuleDialog(preview.source, true)
            SharedImportType.TXT_TOC_RULE -> ImportTxtTocRuleDialog(preview.source, true)
            SharedImportType.HTTP_TTS -> ImportHttpTtsDialog(preview.source, true)
        }
        dialog.show(supportFragmentManager, PREVIEW_TAG)
    }

    private companion object {
        const val PREVIEW_TAG = "shared_import_preview"
    }
}
