package io.legado.app.ui.book.storage

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.EventBus
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.utils.observeEvent
import io.legado.app.utils.startActivity
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.toastOnUi

/**
 * 缓存管理页（入口：我的 - 精准管理 - 存储管理）
 *
 * 按书缓存、缓存类型统计和质量报告分别由 [CacheManageViewModel]、
 * [StorageManageViewModel] 与 [CacheQualityViewModel] 管理。
 * 沿用缓存管理模块的 Factory 注入方式，Repository 构造注入遵循当前数据层规范。
 */
class StorageManageActivity : BaseComposeActivity() {

    private val viewModel: StorageManageViewModel by viewModels {
        StorageManageViewModel.Factory
    }

    private val cacheViewModel: CacheManageViewModel by viewModels { cacheManageFactory }
    private val qualityViewModel: CacheQualityViewModel by viewModels { cacheQualityFactory }

    /**
     * 缓存任务在后台服务里跑，界面靠事件跟着刷新，否则缓存下完列表还停在"已缓存 0/1"
     */
    override fun observeLiveBus() {
        //两个事件都订阅：进度事件带书地址，状态事件有时不带
        observeEvent<String>(EventBus.UP_DOWNLOAD) {
            if (it.isNotBlank()) cacheViewModel.refreshItem(it)
        }
        observeEvent<String>(EventBus.UP_DOWNLOAD_STATE) {
            if (it.isNotBlank()) cacheViewModel.refreshItem(it)
        }
    }

    @Composable
    override fun ComposeContent() {
        CacheManageScreen(
            cacheViewModel = cacheViewModel,
            qualityViewModel = qualityViewModel,
            storageViewModel = viewModel,
            onBackClick = { finish() },
            onOpenPath = { path ->
                startActivity<FileManageActivity> {
                    putExtra(FileManageActivity.EXTRA_INITIAL_PATH, path)
                }
            },
            onEvent = ::handleEvent
        )
    }

    private fun handleEvent(event: CacheManageEvent) {
        when (event) {
            is CacheManageEvent.Toast -> {
                if (event.args.isEmpty()) {
                    toastOnUi(event.resId)
                } else {
                    toastOnUi(getString(event.resId, *event.args.toTypedArray()))
                }
            }

            is CacheManageEvent.OpenChapter -> startActivityForBook(event.book)
        }
    }
}
