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
import io.legado.app.help.CacheManager
import io.legado.app.help.update.AppUpdate
import io.legado.app.help.update.AppUpdate.UpdateInfo
import io.legado.app.ui.about.UpdateDialogUiState.Details
import io.legado.app.ui.about.UpdateDialogUiState.Loading
import io.legado.app.ui.about.UpdateDialogUiState.Packages
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.setLayout
import io.legado.app.utils.toastOnUi
import java.util.UUID

/** 分别给正文和附件预留空间，两个字段合计不超过 32,000 字符，另留标题和链接的余量。 */
internal object UpdateDialogPayload {
    fun inlineBody(body: String) = body.length <= 16_000

    fun inlineVariants(variants: List<UpdateInfo>): Boolean {
        var remaining = 12_000L
        for (item in variants) {
            remaining -= 128L + item.tagName.length + item.updateLog.length + item.downloadUrl.length +
                item.fileName.length + (item.abi?.length ?: 0) + (item.digest?.length ?: 0)
            if (remaining < 0) return false
        }
        return true
    }
}

/**
 * 详情入口沿用旧版参数，手动检查可以携带同一次请求的附件。没有更新时只打开选包窗口。
 * Fragment 负责恢复列表与处理网络请求，Compose 只按当前状态显示窗口。
 */
class UpdateDialog() : BaseComposeDialogFragment() {

    constructor(updateInfo: UpdateInfo, variants: List<UpdateInfo> = emptyList()) : this() {
        arguments = Bundle().apply {
            putString("newVersion", updateInfo.tagName)
            if (UpdateDialogPayload.inlineBody(updateInfo.updateLog)) {
                putString("updateBody", updateInfo.updateLog)
            } else {
                cache(BODY_KEY, updateInfo.updateLog)
            }
            putString("url", updateInfo.downloadUrl)
            putString("name", updateInfo.fileName)
            putLong("apkSize", updateInfo.size)
            putString("apkDigest", updateInfo.digest)
            if (variants.isNotEmpty()) putVariants(variants)
        }
    }

    constructor(variants: List<UpdateInfo>) : this() {
        arguments = Bundle().apply {
            putBoolean("packagesOnly", true)
            putVariants(variants)
        }
    }

    private var uiState by mutableStateOf<UpdateDialogUiState>(Details())
    private val packagesOnly get() = arguments?.getBoolean("packagesOnly") == true
    private var updateBody: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // 旧 Android 版本可能在首次读取任意键时解包整个 Bundle，须提前指定应用类加载器。
        arguments?.classLoader = UpdateInfo::class.java.classLoader
        savedInstanceState?.classLoader = UpdateInfo::class.java.classLoader
        super.onCreate(savedInstanceState)
        updateBody = arguments?.getString("updateBody") ?: (arguments?.readCache(BODY_KEY) as? String)
        val variants = arguments?.readVariants().orEmpty().ifEmpty {
            savedInstanceState?.readVariants().orEmpty()
        }
        uiState = UpdateDialogUiState.restore(
            variants = variants,
            listWasOpen = packagesOnly || savedInstanceState?.getBoolean(LIST_OPEN) == true,
        )
    }

    private fun Bundle.cache(tag: String, payload: Any) {
        val key = getString(tag) ?: "updateDialog.${UUID.randomUUID()}"
        CacheManager.putMemory(key, payload)
        putString(tag, key)
    }

    private fun Bundle.readCache(tag: String): Any? {
        val key = getString(tag)?.takeIf { it.startsWith("updateDialog.") } ?: return null
        return CacheManager.getFromMemory(key).also { CacheManager.deleteMemory(key) }
    }

    private fun Bundle.putVariants(variants: List<UpdateInfo>) {
        if (UpdateDialogPayload.inlineVariants(variants)) {
            putParcelableArrayList(VARIANTS, ArrayList(variants))
        } else {
            cache(VARIANTS_KEY, ArrayList(variants))
        }
    }

    private fun Bundle.readVariants(): List<UpdateInfo> {
        if (containsKey(VARIANTS_KEY)) {
            return (readCache(VARIANTS_KEY) as? List<*>)?.filterIsInstance<UpdateInfo>().orEmpty()
        }
        return BundleCompat.getParcelableArrayList(this, VARIANTS, UpdateInfo::class.java).orEmpty()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = uiState
        outState.putBoolean(LIST_OPEN, state is Packages)
        // 已消费的缓存按原键补回，支持同进程重建。缓存失效时沿用空列表或无正文的降级路径。
        val args = arguments
        if (args != null && args.containsKey(BODY_KEY)) {
            updateBody?.let { args.cache(BODY_KEY, it) }
        }
        if (state.variants.isNotEmpty() && args?.containsKey(VARIANTS) != true) {
            if (args != null && args.containsKey(VARIANTS_KEY)) {
                args.cache(VARIANTS_KEY, state.variants)
            } else {
                outState.putVariants(state.variants)
            }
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
                apkSize = arguments?.getLong("apkSize") ?: 0L,
                apkDigest = arguments?.getString("apkDigest"),
                loading = state === Loading,
                onShowPackages = ::openPackages,
                onDismiss = { dismiss() },
            )
        }
        // 先创建详情，再叠加列表。关闭上层时保留正文滚动位置和附件缓存。
        when (state) {
            is Packages -> UpdatePackagesDialog(
                variants = state.variants,
                onDownloadRequested = { dismiss() },
                onDismiss = {
                    if (packagesOnly) dismiss() else uiState = state.backToDetails()
                },
            )
            is Details, Loading -> Unit
        }
    }

    private companion object {
        const val BODY_KEY = "updateBodyCacheKey"
        const val VARIANTS_KEY = "updateVariantsCacheKey"
        const val VARIANTS = "variants"
        const val LIST_OPEN = "updatePackagesOpen"
    }
}
