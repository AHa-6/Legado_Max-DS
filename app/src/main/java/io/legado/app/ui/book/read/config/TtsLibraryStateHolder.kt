package io.legado.app.ui.book.read.config

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.resource.*
import kotlinx.coroutines.*

internal data class TtsLibraryState(
    val loading: Boolean = true,
    val catalog: TtsResourceCatalog? = null,
    val installed: Map<String, String> = emptyMap(),
    val updatable: Set<String> = emptySet(),
    val downloading: String? = null,
    val progress: Float? = null,
    val error: String? = null,
    val installGeneration: Long = 0L,
)

/** 窗口级状态：配置、刷新和下载互斥；关闭窗口取消请求，旧进度不能覆盖新请求。 */
internal class TtsLibraryStateHolder(private val scope: CoroutineScope) {
    var state by mutableStateOf(TtsLibraryState())
        private set
    private var request: Job? = null
    private var generation = 0L

    fun reload() {
        if (state.downloading != null) return
        request?.cancel()
        val token = ++generation
        state = state.copy(loading = true, error = null)
        request = scope.launch {
            try { loadCatalog(token) }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (token == generation) fail(error) }
        }
    }

    fun configure(repository: String, branch: String, mirror: String) {
        if (state.downloading != null) return
        request?.cancel()
        val token = ++generation
        state = state.copy(loading = true, error = null)
        request = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    AppConfig.ttsResourceRepository = repository
                    AppConfig.ttsResourceCatalogBranch = branch
                    AppConfig.ttsResourceMirror = mirror
                }
                loadCatalog(token)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (token == generation) fail(error) }
        }
    }

    private suspend fun loadCatalog(token: Long) {
        val catalog = TtsResourceRepository.fetchCatalog()
        val installed = installed(catalog)
        val updatable = updates(catalog)
        currentCoroutineContext().ensureActive()
        if (token == generation) state = state.copy(loading = false, catalog = catalog,
            installed = installed, updatable = updatable)
    }

    fun install(entry: TtsResourceEntry) {
        val catalog = state.catalog ?: return
        if (state.loading || state.downloading != null || !entry.installable) return
        request?.cancel()
        val token = ++generation
        state = state.copy(downloading = entry.id, progress = null, error = null)
        request = scope.launch {
            try {
                TtsResourceInstaller.install(entry, catalog.sourceCommit, entry.id in state.installed,
                    catalog.repository, onProgress = { value ->
                        scope.launch(Dispatchers.Main) {
                            if (token == generation && state.downloading == entry.id) {
                                state = state.copy(progress = value)
                            }
                        }
                    })
                val installed = installed(catalog)
                val updatable = updates(catalog)
                currentCoroutineContext().ensureActive()
                if (token == generation) state = state.copy(downloading = null, progress = null,
                    installed = installed, updatable = updatable, installGeneration = state.installGeneration + 1)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (token == generation) fail(error) }
        }
    }

    private suspend fun installed(catalog: TtsResourceCatalog): Map<String, String> = withContext(Dispatchers.IO) {
        catalog.resources.mapNotNull { entry -> TtsResourceInstaller.installedKey(entry)?.let { entry.id to it } }.toMap()
    }
    private suspend fun updates(catalog: TtsResourceCatalog): Set<String> = withContext(Dispatchers.IO) {
        catalog.resources.filter { TtsResourceInstaller.hasUpdate(it) }.mapTo(mutableSetOf()) { it.id }
    }
    private fun fail(error: Exception) {
        AppLog.put("AppTag.TtsEngineLibrary", error)
        state = state.copy(loading = false, downloading = null, progress = null,
            error = error.localizedMessage ?: error.javaClass.simpleName)
    }
}
