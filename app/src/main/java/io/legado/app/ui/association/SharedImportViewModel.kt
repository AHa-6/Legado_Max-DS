package io.legado.app.ui.association

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.utils.externalCache
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.util.Locale

/** 系统分享的输入适配；文件读取/网络下载在 IO，始终先交给已有导入预览。 */
class SharedImportViewModel(application: Application) : BaseViewModel(application) {
    internal val preview = MutableLiveData<SharedImportPreview>()
    val errorLive = MutableLiveData<String>()
    private var started = false

    fun importShared(intent: Intent) {
        if (started) return
        started = true
        // 先装回调再启动，避免本地小文件立即完成而错过项目协程包装的回调。
        executeLazy {
            if (intent.action != Intent.ACTION_SEND) unsupported()
            val clip = intent.clipData
            val clipUris = (0 until (clip?.itemCount ?: 0)).mapNotNull {
                clip?.getItemAt(it)?.uri
            }.distinct()
            if (clipUris.size > 1) unsupported()
            val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: clipUris.firstOrNull() ?: intent.data
            // 文件和附带说明同时存在时，以文件为准；content URI 授权由当前宿主持有。
            if (stream != null) return@executeLazy fromUri(stream)
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString()
                ?: throw NoStackTraceException(context.getString(R.string.shared_import_no_content))
            fromText(text)
        }.onSuccess {
            preview.value = it
        }.onError {
            errorLive.value = context.getString(R.string.shared_import_failed,
                it.localizedMessage ?: context.getString(R.string.wrong_format))
        }.start()
    }

    private suspend fun fromText(raw: String): SharedImportPreview {
        val text = raw.trim().trimStart('\uFEFF').trimStart()
        if (text.isEmpty()) throw NoStackTraceException(context.getString(R.string.shared_import_no_content))
        // 正文先于 URI 解析，防止脚本内的 URL 被误当分享链接。
        if (text.startsWith('[') || text.startsWith('{')) {
            return cacheAndIdentify(text.byteInputStream())
        }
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
                SharedImportPreview(type, source)
            }
            else -> cacheAndIdentify(text.byteInputStream())
        }
    }

    private suspend fun fromUri(uri: Uri): SharedImportPreview =
        when (uri.scheme?.lowercase(Locale.ROOT)) {
            "content", "file" -> {
                val type = uri.inputStream(context).getOrThrow().bufferedReader().use {
                    readSharedImportType(it)
                } ?: unsupported()
                SharedImportPreview(type, uri.toString())
            }
            "http", "https" -> download(uri.toString())
            else -> unsupported()
        }

    private suspend fun download(url: String): SharedImportPreview {
        val response = okHttpClient.newCallResponseBody {
            if (url.endsWith("#requestWithoutUA")) {
                url(url.substringBeforeLast("#requestWithoutUA"))
                header(AppConst.UA_NAME, "null")
            } else url(url)
        }.decompressed()
        return response.use { cacheAndIdentify(it.byteStream()) }
    }

    /** 每次分享独立缓存，避免两个导入窗口互相覆盖；只缓存文本/网络，不复制分享原文件。 */
    private suspend fun cacheAndIdentify(input: InputStream): SharedImportPreview {
        val directory = File(context.externalCache, "sharedImports")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw NoStackTraceException(context.getString(R.string.shared_import_cache_failed))
        }
        val cache = File.createTempFile("source-", ".txt", directory)
        input.use { source ->
            cache.outputStream().use { target ->
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count == -1) break
                    target.write(buffer, 0, count)
                }
            }
        }
        return fromUri(Uri.fromFile(cache))
    }

    private fun unsupported(): Nothing =
        throw NoStackTraceException(context.getString(R.string.shared_import_unsupported))
}
