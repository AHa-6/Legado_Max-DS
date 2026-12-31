package io.legado.app.ui.config.detailpage

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.config.DetailTemplatePreview
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch

/** HTML 编辑宿主只收集界面事件；大文档和恢复草稿均不进入 Intent/Bundle。 */
class DetailHtmlEditActivity : BaseComposeActivity() {
    private val editor: DetailTemplateEditViewModel by viewModels()

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        editor.openHtml(intent.getStringExtra(EXTRA_TEMPLATE_ID), intent.getStringExtra(EXTRA_SOURCE_ID))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                editor.events.collect { event ->
                    when (event) {
                        is DetailTemplateEditEvent.Toast -> toastOnUi(event.resId)
                        DetailTemplateEditEvent.Closed -> finish()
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
        val state by editor.uiState.collectAsStateWithLifecycle()
        DetailHtmlEditScreen(
            state = state,
            onDraftChange = editor::updateDraft,
            onSave = editor::save,
            onPreview = editor::preview,
            onBack = editor::requestClose,
            onChoice = editor::choose,
            onOpenAssist = editor::showHtmlAssist,
            onAssistCategoryChange = editor::selectHtmlAssist,
            onDismissAssist = editor::dismissHtmlAssist,
        )
    }

    companion object {
        const val EXTRA_TEMPLATE_ID = "templateId"
        const val EXTRA_SOURCE_ID = "sourceId"
    }
}
