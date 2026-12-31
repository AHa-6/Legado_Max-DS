package io.legado.app.ui.config.detailpage

import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import io.legado.app.help.config.DetailTemplatePreview
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.utils.startActivity
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.HelpDocManager
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.readText
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.lib.dialogs.SelectItem
import android.util.Log
import java.io.File

/**
 * 详情页模板管理容器 Activity。
 *
 * 只负责宿主职责（返回、Toast、帮助文档桥接）；数据与状态在
 * [DetailPageManageViewModel]，界面在 [DetailPageManageScreen]。
 */
class DetailPageManageActivity : BaseComposeActivity() {

    private val viewModel: DetailPageManageViewModel by viewModels()
    private val editor: DetailTemplateEditViewModel by viewModels()

    private val importTemplateFile = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            viewModel.importTemplate { uri.readText(this@DetailPageManageActivity) }
        }
    }

    private val exportTemplateFile = registerForActivityResult(HandleFileContract()) { result ->
        viewModel.finishExport()
        if (result.uri != null) toastOnUi(R.string.export_success)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                editor.events.collect { event ->
                    when (event) {
                        is DetailTemplateEditEvent.Toast -> toastOnUi(event.resId)
                        DetailTemplateEditEvent.Closed -> viewModel.load()
                        is DetailTemplateEditEvent.Preview -> try {
                            startActivity<BookInfoActivity> {
                                putExtra(BookInfoActivity.EXTRA_PREVIEW_DRAFT_KEY, event.key)
                            }
                        } catch (_: Exception) {
                            DetailTemplatePreview.remove(event.key)
                            toastOnUi(R.string.detail_draft_preview_missing)
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        editor.flushDraft()
        super.onStop()
    }


    @Composable
    override fun ComposeContent() {
        DetailPageManageScreen(
            viewModel = viewModel,
            editor = editor,
            actions = DetailPageManageActions(
                onBackClick = { finish() },
                onToast = { toastOnUi(it) },
                onToastMsg = { toastOnUi(it) },
                onHelp = ::showHelp,
                onPickImportFile = {
                    importTemplateFile.launch {
                        mode = HandleFileContract.FILE
                        title = getString(R.string.detail_template_import_file)
                        allowExtensions = arrayOf("json")
                    }
                },
                onExportFile = ::launchTemplateExport,
            ),
        )
    }

    private fun launchTemplateExport(file: File) {
        try {
            exportTemplateFile.launch {
                mode = HandleFileContract.EXPORT
                title = getString(R.string.detail_template_export_file)
                fileData = HandleFileContract.FileData("detail-page-template.json", file, "application/json")
                onlyOtherActions = true
                otherActions = arrayListOf(
                    SelectItem(getString(R.string.sys_folder_picker), HandleFileContract.DIR),
                    SelectItem(getString(R.string.app_folder_picker), 10),
                    SelectItem(getString(R.string.manual_input), 112),
                )
            }
        } catch (e: Exception) {
            Log.e("AppTag.DetailPageManage", "Open template export picker failed", e)
            viewModel.finishExport()
            toastOnUi(R.string.detail_template_export_failed)
        }
    }

    private fun showHelp() {
        val content = HelpDocManager.loadDoc(assets, "detailPageHelp")
        showDialogFragment(
            TextDialog(
                title = getString(R.string.detail_page_manage),
                content = content,
                mode = TextDialog.Mode.MD,
                helpDocName = "detailPageHelp",
            ),
        )
    }
}
