package io.legado.app.ui.association

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.help.config.ApplicationThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** One confirmed write survives rotation; a killed process never replays a possibly completed write. */
class SharedImportPackageViewModel(application: Application, private val saved: SavedStateHandle) : BaseViewModel(application) {
    val phase = saved.getLiveData("phase", "confirm")
    val message = saved.getLiveData("message", "")

    init {
        if (phase.value == "running") {
            message.value = context.getString(R.string.shared_package_interrupted)
            phase.value = "interrupted"
        }
        val defaults = ApplicationThemeManager.getImportOptions(context).let {
            listOf(it.importDayTheme, it.importNightTheme, it.importDayTopBar, it.importNightTopBar,
                it.importDayBottomBar, it.importNightBottomBar, it.importDayCover, it.importNightCover)
        }
        defaults.forEachIndexed { index, selected -> if (!saved.contains("option$index")) saved["option$index"] = selected }
    }

    internal fun selected(index: Int): Boolean = saved["option$index"] ?: true
    internal fun select(index: Int, value: Boolean) { saved["option$index"] = value }
    internal fun hasSelection() = (0..7).any(::selected)

    internal fun confirm(preview: SharedImportPreview, input: SharedImportViewModel) {
        if (phase.value != "confirm" || preview.type == SharedImportType.APPLICATION_THEME && !hasSelection()) return
        phase.value = "running"
        val options = ApplicationThemeManager.ImportOptions(
            selected(0), selected(1), selected(2), selected(3), selected(4), selected(5), selected(6), selected(7),
        )
        executeLazy(context = Dispatchers.Main.immediate) {
            // Existing synchronous importers do not provide transactional cancellation. Once the
            // confirmation starts writing, wait for its real result even if the host is destroyed.
            input.withCachedInput {
                withContext(NonCancellable + Dispatchers.IO) {
                    importSharedPackage(context, preview, options)
                }
            }
        }.onSuccess {
            message.value = it
            phase.value = "done"
        }.onError {
            message.value = sharedImportError(context, it)
            phase.value = "error"
        }.start()
    }
}
