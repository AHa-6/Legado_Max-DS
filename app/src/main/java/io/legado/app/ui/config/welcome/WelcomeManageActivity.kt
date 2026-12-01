package io.legado.app.ui.config.welcome

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 开屏管理容器 Activity（Compose 重写版）。
 *
 * 只负责图片选择器（ActivityResult）桥接；数据与状态在 [WelcomeManageViewModel]，
 * 界面在 [WelcomeManageScreen]。选图后先复制到临时目录（保留 .9.png 后缀，
 * 点九图拉伸语义不能丢），保存时再由 ViewModel 复制进开屏包目录。
 */
class WelcomeManageActivity : BaseComposeActivity() {

    private val viewModel: WelcomeManageViewModel by viewModels()

    private val selectImage = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let(::onImagePicked)
    }

    @Composable
    override fun ComposeContent() {
        WelcomeManageScreen(
            viewModel = viewModel,
            actions = WelcomeManageActions(
                onBackClick = { finish() },
                onToast = { toastOnUi(it) },
                onToastMsg = { toastOnUi(it) },
                onPickImage = {
                    selectImage.launch {
                        mode = HandleFileContract.IMAGE
                        title = getString(R.string.select_image)
                    }
                },
            ),
        )
    }

    private fun onImagePicked(uri: Uri) {
        lifecycleScope.launch {
            val file = runCatching { withContext(Dispatchers.IO) { copyToTemp(uri) } }.getOrNull()
            if (file != null) {
                viewModel.setImagePicked(file)
            } else {
                toastOnUi(R.string.select_image_failed)
            }
        }
    }

    /** 复制到 welcomeTemp 临时目录；后缀按显示名判断，.9.png 整体保留 */
    private fun copyToTemp(uri: Uri): File {
        val displayName = contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()
        val suffix = when {
            displayName.endsWith(".9.png", true) -> "9.png"
            displayName.contains('.') -> displayName.substringAfterLast('.')
            else -> "jpg"
        }
        val dir = externalFiles.getFile("welcomeTemp").apply { mkdirs() }
        val file = dir.getFile("pick_${System.currentTimeMillis()}.$suffix")
        contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { input.copyTo(it) }
        } ?: throw IllegalArgumentException(getString(R.string.file_not_exist))
        return file
    }
}