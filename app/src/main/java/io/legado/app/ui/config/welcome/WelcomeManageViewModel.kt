package io.legado.app.ui.config.welcome

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.help.config.WelcomePackageConfig
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import splitties.init.appCtx
import java.io.File

/**
 * 开屏管理的数据层。
 *
 * 结构与 [io.legado.app.ui.config.navigationbar.NavigationBarManageViewModel] 一致：
 * 只负责读盘/落盘与一次性事件，UI 状态（Tab、编辑弹窗可见性）由 `ConfigManageState`
 * 与 Screen 持有。日/夜两组条目一次性返回，由 UI 按 Tab 过滤，避免切换时闪空列表。
 *
 * 编辑草稿沿用旧版语义：保存失败（如重名）只发 Toast 事件、草稿不清空，
 * 编辑框保持打开，已填内容和已选图片保留。
 */
class WelcomeManageViewModel(application: Application) : BaseViewModel(application) {

    private val _items = MutableStateFlow<List<WelcomePackageConfig.Entry>>(emptyList())
    val items: StateFlow<List<WelcomePackageConfig.Entry>> = _items.asStateFlow()

    /** 日/夜各自当前应用的目录名（key = isNightMode） */
    private val _activeDirs = MutableStateFlow<Map<Boolean, String>>(emptyMap())
    val activeDirs: StateFlow<Map<Boolean, String>> = _activeDirs.asStateFlow()

    /** 编辑草稿；非空即显示编辑弹窗 */
    private val _draft = MutableStateFlow<WelcomePackageConfig.Config?>(null)
    val draft: StateFlow<WelcomePackageConfig.Config?> = _draft.asStateFlow()

    /** 草稿是「编辑已有条目」还是「新建」，决定弹窗标题 */
    private val _isEditing = MutableStateFlow(false)
    val isEditing: StateFlow<Boolean> = _isEditing.asStateFlow()

    /** 编辑中新选的图片（临时文件），保存时复制进开屏目录 */
    private val _pendingImage = MutableStateFlow<File?>(null)
    val pendingImage: StateFlow<File?> = _pendingImage.asStateFlow()

    private val _events = Channel<WelcomeEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()

    private var editingEntry: WelcomePackageConfig.Entry? = null
    private var isNight = false

    fun load(isNight: Boolean) {
        this.isNight = isNight
        reload()
    }

    fun startCreate() {
        discardPendingImage()
        editingEntry = null
        _isEditing.value = false
        _draft.value = WelcomePackageConfig.Config(
            name = nextName(),
            isNightMode = isNight,
        )
    }

    fun startEdit(entry: WelcomePackageConfig.Entry) {
        if (entry.isBuiltin) {
            _events.trySend(WelcomeEvent.Toast(R.string.navigation_bar_default_readonly))
            return
        }
        discardPendingImage()
        editingEntry = entry
        _isEditing.value = true
        _draft.value = entry.config.copy()
    }

    fun cancelDraft() {
        discardPendingImage()
        editingEntry = null
        _draft.value = null
        _isEditing.value = false
    }

    fun updateDraft(transform: (WelcomePackageConfig.Config) -> WelcomePackageConfig.Config) {
        _draft.value = _draft.value?.let(transform)
    }

    /** 选图后先记为临时文件，保存时才复制进开屏目录（保留 .9.png 后缀） */
    fun setImagePicked(file: File) {
        _pendingImage.value?.takeIf { it != file }?.delete()
        _pendingImage.value = file
        updateDraft { it.copy(imagePath = file.absolutePath) }
    }

    fun clearImage() {
        discardPendingImage()
        updateDraft { it.copy(imagePath = null) }
    }

    /** 保存草稿；失败（如重名）只提示，草稿与弹窗保留 */
    fun saveDraft() {
        val config = _draft.value ?: return
        val name = config.name.trim()
        if (name.isBlank()) {
            _events.trySend(WelcomeEvent.Toast(R.string.input_is_empty))
            return
        }
        val oldEntry = editingEntry
        val image = _pendingImage.value
        execute {
            WelcomePackageConfig.addOrUpdate(config.copy(name = name), oldEntry, image)
        }.onSuccess {
            // 只有保存成功才删除临时图片（addOrUpdate 已把它复制进包目录）
            image?.delete()
            if (_pendingImage.value == image) _pendingImage.value = null
            editingEntry = null
            _draft.value = null
            _isEditing.value = false
            reload()
            _events.trySend(WelcomeEvent.Toast(R.string.success))
        }.onError {
            _events.trySend(WelcomeEvent.ToastMsg(it.localizedMessage.orEmpty()))
        }
    }

    fun apply(entry: WelcomePackageConfig.Entry) {
        execute {
            WelcomePackageConfig.apply(entry)
            reload()
            _events.trySend(
                WelcomeEvent.ToastMsg(
                    "${appCtx.getString(R.string.applied)}：${entry.config.name}",
                ),
            )
        }
    }

    fun delete(entry: WelcomePackageConfig.Entry) {
        if (entry.isBuiltin) return
        execute {
            WelcomePackageConfig.deleteLocal(entry)
            reload()
        }
    }

    private fun reload() {
        execute {
            _items.value = WelcomePackageConfig.loadEntries(false) +
                WelcomePackageConfig.loadEntries(true)
            _activeDirs.value = mapOf(
                false to WelcomePackageConfig.activeDirName(false),
                true to WelcomePackageConfig.activeDirName(true),
            )
        }
    }

    private fun discardPendingImage() {
        _pendingImage.value?.delete()
        _pendingImage.value = null
    }

    private fun nextName(): String {
        val base = appCtx.getString(R.string.welcome_manage)
        val used = _items.value
            .filter { it.config.isNightMode == isNight }
            .map { it.config.name }
            .toSet()
        for (index in 1..999) {
            val name = "$base $index"
            if (name !in used) return name
        }
        return "$base ${System.currentTimeMillis()}"
    }
}

/** 开屏管理的一次性事件。 */
sealed interface WelcomeEvent {
    data class Toast(val resId: Int) : WelcomeEvent
    data class ToastMsg(val msg: String) : WelcomeEvent
}
