package io.legado.app.service

import android.graphics.BitmapFactory
import androidx.core.net.toUri
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.Target
import io.legado.app.data.entities.Book
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.model.BookCover
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isDataUrl
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/** 只读取本地原图/Glide 原始数据缓存，不使用界面缩略图，也不为导出下载封面。 */
internal object AudioExportCover {
    private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024

    fun load(book: Book): Mp3CoverArt.Cover? {
        val path = BookCover.getDisplayCover(book)?.takeIf { it.isNotBlank() } ?: return null
        val manager = Glide.with(appCtx)
        val model: Any = when {
            path.isContentScheme() || path.startsWith("file://", true) -> path.toUri()
            path.isAbsUrl() || path.isDataUrl() -> path
            else -> File(path)
        }
        val target = manager.asFile().load(model)
            .set(OkHttpModelLoader.sourceOriginOption, book.origin)
            .diskCacheStrategy(DiskCacheStrategy.DATA)
            .onlyRetrieveFromCache(path.isAbsUrl())
            .submit(Target.SIZE_ORIGINAL, Target.SIZE_ORIGINAL)
        return try {
            val file = target.get(10, TimeUnit.SECONDS)
            if (file.length() !in 1..MAX_IMAGE_BYTES.toLong()) return null
            val bytes = file.inputStream().use { input ->
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (data.size() + count > MAX_IMAGE_BYTES) return null
                    data.write(buffer, 0, count)
                }
                data.toByteArray()
            }
            val options = bounds(bytes)
            val mime = options.outMimeType ?: return null
            if (options.outWidth <= 0 || options.outHeight <= 0 ||
                (mime != "image/jpeg" && mime != "image/png")
            ) return null
            Mp3CoverArt.Cover(bytes, mime, options.outWidth, options.outHeight)
        } finally {
            manager.clear(target)
        }
    }

    fun imageSize(bytes: ByteArray): Pair<Int, Int>? {
        val options = bounds(bytes)
        return if (options.outWidth > 0 && options.outHeight > 0) {
            options.outWidth to options.outHeight
        } else null
    }

    private fun bounds(bytes: ByteArray): BitmapFactory.Options =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
        }
}
