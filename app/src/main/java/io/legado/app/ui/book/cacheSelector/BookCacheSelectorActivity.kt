package io.legado.app.ui.book.cacheSelector

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.HelpDocManager
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.showDialogFragment
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 保存完成后退出；失败留在当前页重试，目录选择取消则保留所有输入。 */
class BookCacheSelectorActivity : BaseComposeActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, BookCacheSelectorActivity::class.java))
        }
    }

    private lateinit var viewModel: BookCacheSelectorViewModel

    private val selectExportDir = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            viewModel.exportSelectedBooks(this, uri)
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        viewModel = ViewModelProvider(this)[BookCacheSelectorViewModel::class.java]
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.selectionSaved.collect { finish() }
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        BookCacheSelectorScreen(
            viewModel = viewModel,
            onBackClick = { finish() },
            onSaveClick = viewModel::saveSelection,
            onExportClick = { selectExportDir.launch { mode = HandleFileContract.DIR } },
            onHelpClick = { showHelp() }
        )
    }

    private fun showHelp() {
        val content = HelpDocManager.loadDoc(assets, "bookCacheHelp")
        showDialogFragment(
            TextDialog(
                title = getString(R.string.bcs_help_title),
                content = content,
                mode = TextDialog.Mode.MD,
                helpDocName = "bookCacheHelp"
            )
        )
    }
}

@Composable
fun BookCacheSelectorContent(
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit,
    onHelpClick: () -> Unit
) {
    BookCacheSelectorScreen(
        onBackClick = onBackClick,
        onSaveClick = onSaveClick,
        onExportClick = onExportClick,
        onHelpClick = onHelpClick
    )
}
