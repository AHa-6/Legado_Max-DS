package io.legado.app.ui.config.detailpage

import android.util.Log
import android.app.Application
import java.io.File
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * 详情页模板管理的数据层。
 *
 * 数据操作全部经 [DetailPageTemplateConfig]（单例文件配置），本类只负责把结果
 * 暴露为 StateFlow、把一次性事件（Toast）经 Channel 抛给界面层；
 * 实时生效由 Config 写盘后的 [io.legado.app.constant.EventBus.DETAIL_PAGE_TEMPLATE_CHANGED]
 * 事件驱动，不经过本类。
 */
class DetailPageManageViewModel(application: Application) : BaseViewModel(application) {

    private val _items = MutableStateFlow<List<DetailPageTemplate>>(emptyList())
    val items: StateFlow<List<DetailPageTemplate>> = _items.asStateFlow()

    private val _activeId = MutableStateFlow(DetailPageTemplateConfig.BUILTIN_DEFAULT_ID)
    val activeId: StateFlow<String> = _activeId.asStateFlow()

    private val _events = Channel<DetailPageEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()

    fun load() {
        execute {
            _items.value = DetailPageTemplateConfig.loadTemplates()
            _activeId.value = DetailPageTemplateConfig.activeId()
        }
    }

    /** 复制模板（内置或用户模板均可）为新的用户模板，不改变激活状态 */
    fun duplicate(template: DetailPageTemplate, newName: String) {
        // 先做重名预检，给出本地化提示，不依赖底层英文异常消息
        if (DetailPageTemplateConfig.isNameTaken(newName)) {
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_name_taken))
            return
        }
        execute {
            runCatching {
                DetailPageTemplateConfig.duplicate(template, newName)
            }.onSuccess {
                reload()
                _events.trySend(DetailPageEvent.Toast(R.string.success))
            }.onFailure {
                _events.trySend(DetailPageEvent.ToastMsg(it.localizedMessage.orEmpty()))
            }
        }
    }

    /** 应用模板；详情页经事件总线实时刷新 */
    fun applyTemplate(template: DetailPageTemplate) {
        execute {
            if (DetailPageTemplateConfig.applyTemplate(template.id)) {
                _events.trySend(DetailPageEvent.Toast(R.string.success))
            }
            reload()
        }
    }

    /** 删除选中的用户模板和内置 HTML 风格，保留内置原生布局。 */
    fun deleteTemplates(templates: List<DetailPageTemplate>) {
        val removable = templates.filter { it.canDelete }.map { it.id }.toSet()
        if (removable.isEmpty()) {
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_delete_builtin_only))
            _events.trySend(DetailPageEvent.ExitMultiSelect)
            return
        }
        executeLazy {
            DetailPageTemplateConfig.deleteTemplates(removable)
            reload()
        }.onError {
            _events.trySend(DetailPageEvent.ToastMsg(it.localizedMessage.orEmpty()))
        }.start()
    }

    private val _restoreState = MutableStateFlow(DetailBuiltinRestoreState())
    val restoreState = _restoreState.asStateFlow()

    fun showBuiltinRestore() {
        if (_restoreState.value.busy) return
        _restoreState.value = DetailBuiltinRestoreState(visible = true, busy = true)
        executeLazy { DetailPageTemplateConfig.deletedBuiltinHtmlTemplates() }
            .onSuccess { _restoreState.value = DetailBuiltinRestoreState(visible = true, templates = it) }
            .onError {
                Log.e("AppTag.DetailPageManage", "Load restorable detail styles failed", it)
                _restoreState.value = DetailBuiltinRestoreState()
                _events.trySend(DetailPageEvent.Toast(R.string.detail_builtin_restore_failed))
            }.start()
    }

    fun dismissBuiltinRestore() {
        if (!_restoreState.value.busy) _restoreState.value = DetailBuiltinRestoreState()
    }

    fun restoreBuiltin(template: DetailPageTemplate) {
        if (_restoreState.value.busy || template !in _restoreState.value.templates) return
        _restoreState.value = _restoreState.value.copy(busy = true)
        executeLazy {
            DetailPageTemplateConfig.restoreBuiltinHtml(template.id)
            DetailPageTemplateConfig.deletedBuiltinHtmlTemplates()
        }.onSuccess {
            reload()
            _restoreState.value = DetailBuiltinRestoreState(visible = true, templates = it)
            _events.trySend(DetailPageEvent.Toast(R.string.success))
        }.onError {
            Log.e("AppTag.DetailPageManage", "Restore detail style failed", it)
            _restoreState.value = _restoreState.value.copy(busy = false)
            _events.trySend(DetailPageEvent.Toast(R.string.detail_builtin_restore_failed))
        }.start()
    }

    private val _transferBusy = MutableStateFlow(false)
    val transferBusy = _transferBusy.asStateFlow()

    /** reader 由 Activity 提供并在 IO 执行，避免将 URI 或大 JSON 放入导航事件。 */
    fun importTemplate(reader: () -> String) {
        if (_transferBusy.value) return
        _transferBusy.value = true
        executeLazy {
            DetailPageTemplateConfig.importSingleTemplate(reader())
        }.onSuccess {
            reload()
            _events.trySend(DetailPageEvent.Toast(R.string.success))
        }.onError {
            Log.e("AppTag.DetailPageManage", "Import detail template failed", it)
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_import_failed))
        }.onFinally { _transferBusy.value = false }.start()
    }

    /** 固定缓存文件随一次文件选择器会话保留，返回或取消后才允许下一次导出。 */
    fun exportTemplate(id: String) {
        if (_transferBusy.value) return
        _transferBusy.value = true
        executeLazy {
            val json = DetailPageTemplateConfig.exportSingleTemplate(id)
            File(getApplication<Application>().cacheDir, "detail-page-template.json").apply { writeText(json) }
        }.onSuccess {
            _events.trySend(DetailPageEvent.ExportFile(it))
        }.onError {
            Log.e("AppTag.DetailPageManage", "Export detail template failed", it)
            _transferBusy.value = false
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_export_failed))
        }.start()
    }

    fun finishExport() { _transferBusy.value = false }

    private fun reload() {
        _items.value = DetailPageTemplateConfig.templates()
        _activeId.value = DetailPageTemplateConfig.activeId()
    }
}

/** 详情页模板管理的一次性事件。 */
sealed interface DetailPageEvent {
    data class Toast(val resId: Int) : DetailPageEvent
    data class ToastMsg(val msg: String) : DetailPageEvent
    data class ExportFile(val file: File) : DetailPageEvent

    /** 请求界面退出多选模式（如所选模板均不可删除时） */
    data object ExitMultiSelect : DetailPageEvent
}

/** 恢复入口只展示当前构建确实携带且被删除的风格。 */
data class DetailBuiltinRestoreState(
    val visible: Boolean = false,
    val busy: Boolean = false,
    val templates: List<DetailPageTemplate> = emptyList(),
)
