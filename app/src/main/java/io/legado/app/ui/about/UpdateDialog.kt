package io.legado.app.ui.about

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.os.BundleCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.help.update.AppUpdate
import io.legado.app.help.update.AppUpdate.UpdateInfo
import io.legado.app.ui.about.UpdateDialogUiState.Details
import io.legado.app.ui.about.UpdateDialogUiState.Loading
import io.legado.app.ui.about.UpdateDialogUiState.Packages
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.setLayout
import io.legado.app.utils.toastOnUi

/**
 * 详情入口沿用旧版参数，手动检查可以携带同一次请求的附件。没有更新时只打开选包窗口。
 * Fragment 负责恢复列表与处理网络请求，Compose 只按当前状态显示窗口。
 */
class UpdateDialog() : BaseComposeDialogFragment() {

    constructor(updateInfo: UpdateInfo, variants: List<UpdateInfo> = emptyList()) : this() {
        arguments = Bundle().apply {
            putString("newVersion", updateInfo.tagName)
            putString("updateBody", updateInfo.updateLog)
            putString("url", updateInfo.downloadUrl)
            putString("name", updateInfo.fileName)
            if (variants.isNotEmpty()) putParcelableArrayList(VARIANTS, ArrayList(variants))
        }
    }

    constructor(variants: List<UpdateInfo>) : this() {
        arguments = Bundle().apply {
            putBoolean("packagesOnly", true)
            putParcelableArrayList(VARIANTS, ArrayList(variants))
        }
    }

    private var uiState by mutableStateOf<UpdateDialogUiState>(Details())
    private val packagesOnly get() = arguments?.getBoolean("packagesOnly") == true
    private val updateBody get() = arguments?.getString("updateBody")

    override fun onCreate(savedInstanceState: Bundle?) {
        // 旧 Android 版本可能在首次读取任意键时解包整个 Bundle，须提前指定应用类加载器。
        arguments?.classLoader = UpdateInfo::class.java.classLoader
        savedInstanceState?.classLoader = UpdateInfo::class.java.classLoader
        super.onCreate(savedInstanceState)
        val variants = arguments?.readVariants().orEmpty().ifEmpty {
            savedInstanceState?.readVariants().orEmpty()
        }
        uiState = UpdateDialogUiState.restore(
            variants = variants,
            listWasOpen = packagesOnly || savedInstanceState?.getBoolean(LIST_OPEN) == true,
        )
    }

    private fun Bundle.readVariants(): List<UpdateInfo> =
        BundleCompat.getParcelableArrayList(this, VARIANTS, UpdateInfo::class.java).orEmpty()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = uiState
        outState.putBoolean(LIST_OPEN, state is Packages)
        // 手动检查的列表已经随 arguments 保存，只补存按需获取的列表，不重复保存发布说明。
        if (state.variants.isNotEmpty() && arguments?.containsKey(VARIANTS) != true) {
            outState.putParcelableArrayList(VARIANTS, ArrayList(state.variants))
        }
    }

    override fun onStart() {
        super.onStart()
        setLayout(0.9f, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        super.onFragmentCreated(view, savedInstanceState)
        if ((packagesOnly && uiState.variants.isEmpty()) || (!packagesOnly && updateBody == null)) {
            toastOnUi(R.string.update_apk_none)
            dismiss()
        }
    }

    private fun openPackages() {
        val details = uiState as? Details ?: return
        uiState = details.openPackages()
        if (uiState !== Loading) return
        AppUpdate.gitHubUpdate.getAllVariants(viewLifecycleOwner.lifecycleScope)
            .onSuccess { variants ->
                uiState = Loading.complete(variants)
                if (variants.isEmpty()) toastOnUi(R.string.update_apk_none)
            }
            .onError {
                uiState = details
                val message = it.localizedMessage ?: getString(R.string.update_apk_error)
                toastOnUi("${getString(R.string.check_update)}\n$message")
            }
    }

    override fun onDestroyView() {
        // 同一 Fragment 重建视图时，旧 viewLifecycleOwner 的请求已经取消。
        if (uiState === Loading) uiState = Details()
        super.onDestroyView()
    }

    @Composable
    override fun DialogContent() {
        val state = uiState
        if (!packagesOnly) {
            val notes = updateBody ?: return
            UpdateDialogContent(
                title = arguments?.getString("newVersion").orEmpty(),
                updateLog = if (notes.isBlank()) stringResource(R.string.update_apk_notes_empty) else notes,
                downloadUrl = arguments?.getString("url"),
                fileName = arguments?.getString("name"),
                loading = state === Loading,
                onShowPackages = ::openPackages,
                onDismiss = { dismiss() },
            )
        }
        // 先创建详情，再叠加列表。关闭上层时保留正文滚动位置和附件缓存。
        when (state) {
            is Packages -> UpdatePackagesDialog(variants = state.variants) {
                if (packagesOnly) dismiss() else uiState = state.backToDetails()
            }
            is Details, Loading -> Unit
        }
    }

    private companion object {
        const val VARIANTS = "variants"
        const val LIST_OPEN = "updatePackagesOpen"
    }
}
