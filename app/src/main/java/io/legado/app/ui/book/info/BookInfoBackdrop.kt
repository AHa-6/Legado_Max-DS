package io.legado.app.ui.book.info

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.widget.ImageView
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import io.legado.app.model.BookCover

// 解码约束不预裁成正方形，显示范围由窗口尺寸决定。
private const val BOOK_INFO_BACKDROP_DECODE_SIZE = 384
private const val BOOK_INFO_BACKDROP_BLUR_DP = 24f
private const val BOOK_INFO_BACKDROP_CROSSFADE_MILLIS = 800

/**
 * 保留封面原始比例，最终由最高 480dp 的 ImageView.centerCrop 裁切。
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
    BookCover.load(
        context = context,
        path = path,
        loadOnlyWifi = false,
        sourceOrigin = sourceOrigin,
    ).override(BOOK_INFO_BACKDROP_DECODE_SIZE, BOOK_INFO_BACKDROP_DECODE_SIZE)
        .dontTransform()
        // Glide 淡入会把前后两图放在同一个 TransitionDrawable 中。尺寸较大的默认图
        // 会改变整层的宽高比，进而改变 centerCrop 的取景；仅缺图或失败时才显示它。
        .placeholder(null)
        .error(BookCover.defaultDrawable)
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
