package io.legado.app.ui.book.info

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import io.legado.app.help.glide.BookInfoBackdropBlurTransformation
import io.legado.app.model.BookCover
import kotlin.math.roundToInt

// 用户要求放大背景后仍可辨认书名作者：6dp 是蝶书本轮的轻模糊选择，非 MD3 默认值。
private const val BOOK_INFO_BACKDROP_BLUR_DP = 6f
private const val BOOK_INFO_BACKDROP_MAX_DECODE_EDGE = 1024f
private const val BOOK_INFO_BACKDROP_CROSSFADE_MILLIS = 800
private const val BOOK_INFO_BACKDROP_MAX_BITMAP_RADIUS = 25

/**
 * 按实测比例请求背景，避免固定 384×384 请求再放大的二次损失。
 * API 31+ 只在显示层模糊；旧系统先裁切再按显示比例换算位图半径，两条路径不叠加。
 * 缩放只由 ImageView 的 centerCrop 执行，不再额外放大；页级色雾与渐变由原宿主管理。
 */
internal fun loadBookInfoBackdrop(
    context: Context,
    view: ImageView,
    path: String?,
    sourceOrigin: String,
) {
    if (view.width <= 0 || view.height <= 0) return
    val sampleScale = minOf(1f, BOOK_INFO_BACKDROP_MAX_DECODE_EDGE / maxOf(view.width, view.height))
    val decodeWidth = (view.width * sampleScale).roundToInt().coerceAtLeast(1)
    val decodeHeight = (view.height * sampleScale).roundToInt().coerceAtLeast(1)
    val displayRadius = BOOK_INFO_BACKDROP_BLUR_DP * context.resources.displayMetrics.density
    val displayBlur = applyBookInfoDisplayBlur(view, displayRadius)
    val decodeRadius = (displayRadius * decodeWidth / view.width).roundToInt()
        .coerceIn(1, BOOK_INFO_BACKDROP_MAX_BITMAP_RADIUS)
    fun request(coverPath: String?): RequestBuilder<Drawable> {
        val request = BookCover.load(
            context = context,
            path = coverPath,
            loadOnlyWifi = false,
            sourceOrigin = sourceOrigin,
        ).override(decodeWidth, decodeHeight)
        return if (displayBlur) request.dontTransform() else request.transform(
            CenterCrop(), BookInfoBackdropBlurTransformation(decodeRadius),
        )
    }
    val fallback = request(null).load(BookCover.defaultDrawable)
    request(path)
        .thumbnail(fallback)
        .error(fallback)
        .transition(DrawableTransitionOptions.withCrossFade(BOOK_INFO_BACKDROP_CROSSFADE_MILLIS))
        .into(view)
}

private fun applyBookInfoDisplayBlur(view: ImageView, radius: Float): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    return runCatching {
        view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        true
    }.getOrElse {
        // 显示模糊失败时彻底清理旧效果，再回退位图路径，防止双重模糊。
        view.setRenderEffect(null)
        false
    }
}
