package io.legado.app.help.glide

import android.graphics.Bitmap
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import io.legado.app.utils.stackBlur
import java.security.MessageDigest

/** 详情页的模糊缓存包含换算后的半径，屏宽变化不会命中旧强度。 */
class BookInfoBackdropBlurTransformation(private val radius: Int) : BitmapTransformation() {
    init { require(radius in 1..25) }

    override fun transform(
        pool: BitmapPool,
        toTransform: Bitmap,
        outWidth: Int,
        outHeight: Int,
    ): Bitmap = toTransform.stackBlur(radius)

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update("BookInfoBackdropBlur:v1:$radius".toByteArray(Charsets.UTF_8))
    }

    override fun equals(other: Any?): Boolean =
        other is BookInfoBackdropBlurTransformation && radius == other.radius

    override fun hashCode(): Int = 31 * javaClass.name.hashCode() + radius
}
