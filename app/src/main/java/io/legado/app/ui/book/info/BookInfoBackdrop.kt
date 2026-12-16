package io.legado.app.ui.book.info

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import io.legado.app.model.BookCover

// 与固定 MD3 e4e2580 一致：请求约束不把原图预裁成正方形。
private const val BOOK_INFO_BACKDROP_DECODE_SIZE = 384
private const val BOOK_INFO_BACKDROP_BLUR_DP = 24f
private const val BOOK_INFO_BACKDROP_CROSSFADE_MILLIS = 800

/**
 * 保留封面原始比例，最终由 480dp 高的 ImageView.centerCrop 裁切。
 * 按 MD3 的 Compose blur 平台语义，仅 API 31+ 应用一次 24dp 显示模糊；
 * 旧系统直接显示封面，避免额外位图模糊使 Android 11 比参考图更糊。
 * 默认图、书源请求参数、实际展示封面及页级取色渐变由原链路提供。
 */
internal fun loadBookInfoBackdrop(
    context: Context,
    view: ImageView,
    path: String?,
    sourceOrigin: String,
) {
    if (view.width <= 0 || view.height <= 0) return
    applyBookInfoDisplayBlur(view, BOOK_INFO_BACKDROP_BLUR_DP * context.resources.displayMetrics.density)
    fun request(coverPath: String?): RequestBuilder<Drawable> = BookCover.load(
        context = context,
        path = coverPath,
        loadOnlyWifi = false,
        sourceOrigin = sourceOrigin,
    ).override(BOOK_INFO_BACKDROP_DECODE_SIZE, BOOK_INFO_BACKDROP_DECODE_SIZE)
        .dontTransform()

    val fallback = request(null).load(BookCover.defaultDrawable)
    request(path)
        .thumbnail(fallback)
        .error(fallback)
        .transition(DrawableTransitionOptions.withCrossFade(BOOK_INFO_BACKDROP_CROSSFADE_MILLIS))
        .into(view)
}

private fun applyBookInfoDisplayBlur(view: ImageView, radius: Float) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    runCatching {
        view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
    }.onFailure {
        // GPU 不支持时保留清晰封面，同时清除可能残留的显示效果。
        view.setRenderEffect(null)
    }
}
