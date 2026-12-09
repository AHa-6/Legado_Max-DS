package io.legado.app.ui.association

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.storage.Restore
import io.legado.app.help.storage.RestorePolicy
import io.legado.app.utils.externalCache
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.UUID

/** Owns one ACTION_SEND input and its private copy; archive bytes never pass through a text reader. */
class SharedImportViewModel(application: Application, private val state: SavedStateHandle) : BaseViewModel(application) {
    internal val preview = MutableLiveData<SharedImportPreview>()
    val errorLive = MutableLiveData<String>()
    val progress = MutableLiveData<String>()
    val finished = MutableLiveData<Boolean>()
    private var started = false
    private val cacheMutex = Mutex()
    @Volatile private var cachedInputDirectory: File? =
        state.get<String>("sharedInputCacheDirectory")?.let(::File)

    init {
        // Enter the lifecycle-bound wait immediately so ViewModel clearing always runs finally.
        executeLazy(
            context = Dispatchers.Main.immediate,
            executeContext = Dispatchers.Main.immediate,
        ) {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    cacheMutex.withLock { cachedInputDirectory?.deleteRecursively() }
                }
            }
        }.start()
    }
    private var inputTask: Coroutine<Unit>? = null
    internal val restorePolicy: RestorePolicy
        get() = RestorePolicy.fromKey(state.get<String>("restorePolicy") ?: AppConfig.restorePolicyKey)

    fun importShared(intent: Intent) {
        if (started) return
        started = true
        restorePreview()?.let {
            preview.value = it
            return
        }
        inputTask = executeLazy {
            withCachedInput {
                var prepared: String? = null
                var delivered = false
                try {
                    if (intent.action != Intent.ACTION_SEND) unsupported()
                    val clip = intent.clipData
                    val clipUris = (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri }.distinct()
                    if (clipUris.size > 1) unsupported()
                    val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?: clipUris.firstOrNull() ?: intent.data
                    val detected = if (stream != null) fromUri(stream) else {
                        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                            ?: clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString()
                            ?: throw NoStackTraceException(context.getString(R.string.shared_import_no_content))
                        fromText(text)
                    }
                    val result = if (detected.type == SharedImportType.BACKUP) {
                        // Keep the original archive unchanged: Restore retains ignore items, encryption,
                        // sensitive-field metadata, progress, snapshots and the selected policy.
                        prepared = Restore.prepareUriSelection(context, Uri.parse(detected.source)) { update ->
                            progress.postValue(update.stage)
                        }
                        validateSharedPreparedBackup(File(prepared!!))
                        detected.copy(source = prepared!!)
                    } else detected
                    withContext(Dispatchers.Main) {
                        state["restorePolicy"] = AppConfig.restorePolicyKey
                        savePreview(result)
                        preview.value = result
                        delivered = true
                    }
                } finally {
                    if (!delivered && prepared != null) {
                        withContext(NonCancellable + Dispatchers.IO) { Restore.releasePreparedSelection(prepared!!) }
                    }
                }
            }
        }.onError {
            errorLive.value = sharedImportError(context, it)
        }
        inputTask?.start()
    }

    fun cancelInput() {
        inputTask?.cancel()
        // Wait for copy/unpack and its finally cleanup before finishing the host.
        inputTask?.invokeOnCompletion { finished.postValue(true) } ?: finished.postValue(true)
    }

    /** Called by the release result on the very FragmentManager hosting Restore's selector. */
    fun releasePrepared(path: String) {
        executeLazy {
            withContext(NonCancellable + Dispatchers.IO) { Restore.releasePreparedSelection(path) }
        }.onSuccess {
            state.remove<String>("previewType")
            finished.value = true
        }.onError {
            errorLive.value = sharedImportError(context, it)
        }.start()
    }

    private suspend fun fromText(raw: String): SharedImportPreview {
        val text = raw.trim().trimStart('\uFEFF').trimStart()
        if (text.isEmpty()) throw NoStackTraceException(context.getString(R.string.shared_import_no_content))
        if (text.startsWith('[') || text.startsWith('{')) return cacheAndIdentify(text.byteInputStream(), "shared-source.json")
        if (text.isAbsUrl()) return download(text)
        val uri = Uri.parse(text)
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "content", "file" -> fromUri(uri)
            "legado", "yuedu" -> {
                val source = uri.getQueryParameter("src")?.takeIf { it.isNotBlank() } ?: unsupported()
                val type = when (uri.path) {
                    "/bookSource" -> SharedImportType.BOOK_SOURCE
                    "/rssSource" -> SharedImportType.RSS_SOURCE
                    "/replaceRule" -> SharedImportType.REPLACE_RULE
                    "/theme" -> SharedImportType.THEME
                    "/dictRule" -> SharedImportType.DICT_RULE
                    "/textTocRule" -> SharedImportType.TXT_TOC_RULE
                    "/httpTTS" -> SharedImportType.HTTP_TTS
                    else -> unsupported()
                }
                val detected = if (source.isAbsUrl()) download(source) else {
                    val sourceUri = Uri.parse(source)
                    if (sourceUri.scheme in setOf("file", "content")) fromUri(sourceUri)
                    else cacheAndIdentify(source.byteInputStream(), "shared-source.txt")
                }
                if (detected.type != type) unsupported()
                detected
            }
            else -> cacheAndIdentify(text.byteInputStream(), "shared-source.js")
        }
    }

    private suspend fun fromUri(uri: Uri): SharedImportPreview = when (uri.scheme?.lowercase(Locale.ROOT)) {
        "content", "file" -> cacheAndIdentify(uri.inputStream(context).getOrThrow(), displayName(uri))
        "http", "https" -> download(uri.toString())
        else -> unsupported()
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "shared-import"
    }

    private suspend fun download(url: String): SharedImportPreview {
        val response = okHttpClient.newCallResponseBody {
            if (url.endsWith("#requestWithoutUA")) {
                url(url.substringBeforeLast("#requestWithoutUA"))
                header(AppConst.UA_NAME, "null")
            } else url(url)
        }
        return response.use {
            cacheAndIdentify(it.byteStream(), Uri.parse(url).lastPathSegment ?: "shared-import")
        }
    }

    /** Keeps copied input alive until both identification and a confirmed import stop reading it. */
    internal suspend fun <T> withCachedInput(block: suspend () -> T): T = cacheMutex.withLock { block() }

    /** Cancels unconfirmed preparation; the lifecycle finalizer waits for readers and removes bytes. */
    fun releaseCachedInput() {
        inputTask?.cancel()
    }

    /** Preserve the provider's display name inside a unique directory, including .zip.bak names. */
    private suspend fun cacheAndIdentify(input: InputStream, displayName: String): SharedImportPreview = input.use { source ->
        val directory = File(context.externalCache, "sharedImports/${UUID.randomUUID()}")
        if (!directory.mkdirs()) throw NoStackTraceException(context.getString(R.string.shared_import_cache_failed))
        cachedInputDirectory = directory
        val safeName = displayName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\p{Cntrl}:]"), "_").take(160).takeUnless { it.isBlank() || it == "." || it == ".." }
            ?: "shared-import"
        val cache = File(directory, safeName)
        try {
            withContext(Dispatchers.Main.immediate) {
                state["sharedInputCacheDirectory"] = directory.absolutePath
            }
            cache.outputStream().use { target ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    target.write(buffer, 0, count)
                }
            }
            progress.postValue(context.getString(R.string.shared_package_checking))
            readSharedImportFile(cache, displayName)
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw error
        }
    }

    private fun savePreview(value: SharedImportPreview) {
        state["previewType"] = value.type.name
        state["previewSource"] = value.source
        state["previewName"] = value.displayName
        state["previewCount"] = value.itemCount
        state["previewSummary"] = value.summary
    }

    private fun restorePreview(): SharedImportPreview? {
        val type = state.get<String>("previewType")?.let { SharedImportType.valueOf(it) } ?: return null
        val source = state.get<String>("previewSource") ?: return null
        return SharedImportPreview(type, source, state["previewName"] ?: "", state["previewCount"] ?: 1, state["previewSummary"] ?: "")
    }

    private fun unsupported(): Nothing = throw NoStackTraceException(context.getString(R.string.shared_import_unsupported))
}
