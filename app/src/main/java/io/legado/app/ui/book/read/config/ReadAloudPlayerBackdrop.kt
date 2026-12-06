package io.legado.app.ui.book.read.config

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import io.legado.app.help.glide.BlurTransformation
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppDrawablePainter
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 听书播放器配色。
 *
 * 播放器是**沉浸层**：背景永远是「封面模糊图 + 黑色渐变压暗」，因此内容色固定为白色系，
 * 不跟随 `MaterialTheme.colorScheme.onSurface`——日间主题的 onSurface 是深灰，
 * 压在暗背景上不可读；而把背景换成浅色又会失去 NG 那种唱片封套的观感。
 * 墨水屏由根节点的 `eInkGrayscale()` 统一转灰阶，这里不需要另设一套。
 */
internal object ReadAloudPlayerColors {
    /** 主文本 / 图标 */
    val onSurface: Color = Color.White

    /** 次级文本（章节名、快捷操作标签） */
    val onSurfaceMuted: Color = Color.White.copy(alpha = 0.74f)

    /** 正文页里非当前段落 */
    val onSurfaceSubtle: Color = Color.White.copy(alpha = 0.36f)

    /** 进度条未播完部分 */
    val track: Color = Color.White.copy(alpha = 0.22f)

    /** 进度条已播放部分与拇指内芯 */
    val accent: Color = Color.White

    /** 无封面时的光晕：暖褐两团，与 NG `NoCoverPlayerBackground` 同色系 */
    val glowPrimary: Color = Color(0xFF8D6848)
    val glowSecondary: Color = Color(0xFF5A4635)
}

/**
 * 播放器背景：模糊封面铺满 + 多层黑色渐变压暗。
 *
 * 模糊走 **位图**（[BookCover.loadBlur] 的 md3 分支），不用 `Modifier.blur`：
 * 后者依赖 `RenderEffect`，本仓库 minSdk 23，API 30 以下会静默不生效，
 * 那些设备上背景会变回一张清晰封面，正文直接不可读。
 */
@Composable
internal fun ReadAloudPlayerBackdrop(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color.Black)) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight
        val artwork = rememberPlayerBackdrop(
            path = playerState.coverPath,
            sourceOrigin = playerState.sourceOrigin,
            backdropSize = Size(widthPx, heightPx),
        )
        if (artwork == null) {
            NoCoverPlayerBackground()
        } else {
            Image(
                painter = remember(artwork) { AppDrawablePainter(artwork) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 轻微放大后模糊，边缘不会露出画布底色
                        scaleX = AppDimens.PLAYER_BACKDROP_SCALE
                        scaleY = AppDimens.PLAYER_BACKDROP_SCALE
                        alpha = AppDimens.PLAYER_BACKDROP_ARTWORK_ALPHA
                    },
            )
        }
        // 竖向压暗：顶部轻、底部重，保证控制坞与正文都压在足够暗的底上
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.18f),
                        0.42f to Color.Black.copy(alpha = 0.36f),
                        0.68f to Color.Black.copy(alpha = 0.76f),
                        1.00f to Color.Black.copy(alpha = 0.90f),
                    )
                ),
        )
        // 横向压暗：两侧收边，中央留给封面
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.20f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.18f),
                        )
                    )
                ),
        )
    }
}

/** 无封面兜底：纯黑底 + 两团暖色光晕，避免整屏死黑（对齐 NG 同组件）。 */
@Composable
private fun NoCoverPlayerBackground() {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF070706))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = ReadAloudPlayerColors.glowPrimary.copy(alpha = 0.20f),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.50f, size.height * 0.18f),
            )
            drawCircle(
                color = ReadAloudPlayerColors.glowSecondary.copy(alpha = 0.12f),
                radius = size.width * 0.64f,
                center = Offset(size.width * 0.14f, size.height * 0.48f),
            )
        }
    }
}

/**
 * 按显示尺寸取模糊封面。
 *
 * 尺寸变化（转屏 / 分屏）会重新请求：`loadBlur` 的缓存键包含换算后的模糊半径，
 * 屏宽变了命中不了旧图，必须交给它按新尺寸重算，否则会出现"转屏后模糊变淡"。
 */
@Composable
private fun rememberPlayerBackdrop(
    path: String?,
    sourceOrigin: String?,
    backdropSize: Size,
): Drawable? {
    val context = LocalContext.current
    // 空路径意味着这本书没有真实封面：交给光晕兜底，不去请求默认封面的模糊图
    val usable = !path.isNullOrBlank() && backdropSize.width > 0 && backdropSize.height > 0
    var artwork by remember(path, sourceOrigin, backdropSize) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(path, sourceOrigin, backdropSize) {
        artwork = if (usable) {
            loadPlayerBackdrop(context, path.orEmpty(), sourceOrigin, backdropSize)
        } else {
            null
        }
    }
    return artwork
}

/** 单次模糊封面请求；组合离开即取消，避免转屏时堆积在途解码。 */
private suspend fun loadPlayerBackdrop(
    context: Context,
    path: String,
    sourceOrigin: String?,
    backdropSize: Size,
): Drawable? = suspendCancellableCoroutine { cont ->
    // 先在协程存活时取到 RequestManager：取消回调里 Activity 可能已 destroy
    val requestManager = Glide.with(context)
    val resumed = AtomicBoolean(false)
    val target = object : CustomTarget<Drawable>() {
        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
            if (resumed.compareAndSet(false, true) && cont.isActive) {
                cont.resume(resource)
            }
        }

        override fun onLoadCleared(placeholder: Drawable?) = Unit

        override fun onLoadFailed(errorDrawable: Drawable?) {
            if (resumed.compareAndSet(false, true) && cont.isActive) {
                cont.resume(null)
            }
        }
    }
    cont.invokeOnCancellation {
        runCatching { requestManager.clear(target) }
    }
    runCatching {
        // 先降采样到固定宽度再模糊：小图模糊后放大，等效半径远大于 Toolkit 的 25px 上限，
        // API 23 的堆栈模糊也只需处理 480 宽的位图，转屏重算不会卡住主线程。
        val decodeWidth = AppDimens.PLAYER_BACKDROP_DECODE_WIDTH
        val decodeHeight = (decodeWidth.toFloat() * backdropSize.height / backdropSize.width)
            .toInt().coerceAtLeast(1)
        var options = RequestOptions()
            .set(OkHttpModelLoader.loadOnlyWifiOption, false)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        ImageLoader.load(context, path)
            .apply(options)
            .override(decodeWidth, decodeHeight)
            .transform(CenterCrop(), BlurTransformation(AppDimens.PLAYER_BACKDROP_BLUR_RADIUS))
            .into(target)
    }.onFailure {
        if (resumed.compareAndSet(false, true) && cont.isActive) {
            cont.resume(null)
        }
    }
}
