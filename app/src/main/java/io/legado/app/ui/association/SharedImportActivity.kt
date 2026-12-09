package io.legado.app.ui.association

import android.os.Bundle
import androidx.activity.viewModels
import androidx.fragment.app.DialogFragment
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.databinding.ActivityTranslucenceBinding
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.config.backup.RestoreFileSelectorDialogFragment
import io.legado.app.utils.gone
import io.legado.app.utils.viewbindingdelegate.viewBinding

/** Keeps the share grant until bytes have been copied and hosts the existing import/restore UI. */
class SharedImportActivity : VMBaseActivity<ActivityTranslucenceBinding, SharedImportViewModel>() {
    override val binding by viewBinding(ActivityTranslucenceBinding::inflate)
    override val viewModel by viewModels<SharedImportViewModel>()
    private var pendingPreview: SharedImportPreview? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.rotateLoading.gone()
        val fragments = supportFragmentManager
        fragments.setFragmentResultListener(RestoreFileSelectorDialogFragment.RELEASE_REQUEST, this) { _, result ->
            result.getString(RestoreFileSelectorDialogFragment.RELEASE_PATH)?.let(viewModel::releasePrepared)
        }
        viewModel.preview.observe(this) {
            pendingPreview = it
            showPendingPreview()
        }
        viewModel.finished.observe(this) { if (it) finish() }
        viewModel.errorLive.observe(this) {
            (fragments.findFragmentByTag(LOADING_TAG) as? DialogFragment)?.dismissAllowingStateLoss()
            alert(getString(R.string.error), it) {
                okButton()
                onDismiss { finish() }
            }
        }
        // Restored fragments already carry their own preview path, selection and execution state.
        if (fragments.findFragmentByTag(PREVIEW_TAG) == null) {
            if (fragments.findFragmentByTag(LOADING_TAG) == null) {
                SharedImportLoadingDialogFragment().showNow(fragments, LOADING_TAG)
            }
            viewModel.importShared(intent)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        showPendingPreview()
    }

    override fun onDestroy() {
        // Configuration changes must keep the cache for restored dialogs/state; a real finish
        // releases the copied source bytes and any extracted single-rule temporary file.
        if (isFinishing && !isChangingConfigurations) viewModel.releaseCachedInput()
        super.onDestroy()
    }

    private fun showPendingPreview() {
        val preview = pendingPreview ?: return
        if (isFinishing || supportFragmentManager.isStateSaved) return
        pendingPreview = null
        val fragments = supportFragmentManager
        (fragments.findFragmentByTag(LOADING_TAG) as? DialogFragment)?.dismiss()
        if (fragments.findFragmentByTag(PREVIEW_TAG) != null) return
        val dialog: DialogFragment = when (preview.type) {
            SharedImportType.BOOK_SOURCE -> ImportBookSourceDialog(preview.source, true)
            SharedImportType.RSS_SOURCE -> ImportRssSourceDialog(preview.source, true)
            SharedImportType.REPLACE_RULE -> ImportReplaceRuleDialog(preview.source, true)
            SharedImportType.THEME -> ImportThemeDialog(preview.source, true)
            SharedImportType.DICT_RULE -> ImportDictRuleDialog(preview.source, true)
            SharedImportType.TXT_TOC_RULE -> ImportTxtTocRuleDialog(preview.source, true)
            SharedImportType.HTTP_TTS -> ImportHttpTtsDialog(preview.source, true)
            SharedImportType.BACKUP -> RestoreFileSelectorDialogFragment.newInstance(preview.source, viewModel.restorePolicy)
            else -> SharedImportPackageDialogFragment.newInstance(preview)
        }
        // Commit before another LiveData delivery/onPostResume can enqueue a second preview.
        dialog.showNow(fragments, PREVIEW_TAG)
    }

    private companion object {
        const val PREVIEW_TAG = "shared_import_preview"
        const val LOADING_TAG = "shared_import_loading"
    }
}
