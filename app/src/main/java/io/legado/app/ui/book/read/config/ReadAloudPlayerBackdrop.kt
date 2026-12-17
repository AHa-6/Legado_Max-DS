package io.legado.app.ui.book.read.config

import android.graphics.drawable.Drawable
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.help.glide.BlurTransformation
import io.legado.app.help.glide.ImageLoader
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCoverArtwork
import io.legado.app.ui.widget.components.AppBookCoverRequest
import io.legado.app.ui.widget.components.rememberAppBookCoverArtwork
import io.legado.app.ui.widget.components.rememberAppBookCoverPainter
import io.legado.app.ui.widget.components.snapshotAppBookCover

@Immutable
internal data class ReadAloudCoverRequest(
    val coverPath: String?,
    val sourceOrigin: String?,
    val name: String = "",
    val author: String = "",
    val galleryIdentity: String = "",
)

/** 保持宿主既有接口，资源与回退语义由统一 AppBookCover 封装持有。 */
internal typealias ReadAloudCoverArtwork = AppBookCoverArtwork

internal val LocalReadAloudCoverArtwork = staticCompositionLocalOf {
    AppBookCoverArtwork(null, null, false)
}

/** 播放器按封面比例有界解码，并从同一展示结果采样；不再自行解析图集/HTML/失败回退。 */
@Composable
internal fun rememberReadAloudCoverArtwork(request: ReadAloudCoverRequest): State<ReadAloudCoverArtwork> {
    val width = AppDimens.PLAYER_BACKDROP_DECODE_WIDTH
    return rememberAppBookCoverArtwork(
        request = AppBookCoverRequest(
            coverPath = request.coverPath,
            sourceOrigin = request.sourceOrigin,
            name = request.name,
            author = request.author,
            galleryIdentity = request.galleryIdentity,
        ),
        requestSize = IntSize(width, (width / AppDimens.PLAYER_COVER_ASPECT).toInt()),
        samplePixels = true,
        boundedDecode = true,
    )
}

/** 背景使用共享封面的一次静态副本；API 23 同样可通过既有库模糊。 */
@Composable
internal fun ReadAloudPlayerBackdrop(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
) {
    val colors = LocalReadAloudImmersiveColors.current
    val cover = LocalReadAloudCoverArtwork.current.drawable
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(colors.background)) {
        val artwork by rememberPlayerBackdrop(cover, Size(constraints.maxWidth, constraints.maxHeight))
        val painter = rememberAppBookCoverPainter(artwork)
        if (painter == null) {
            NoCoverPlayerBackground()
        } else {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = AppDimens.PLAYER_BACKDROP_SCALE
                    scaleY = AppDimens.PLAYER_BACKDROP_SCALE
                    alpha = AppDimens.PLAYER_BACKDROP_ARTWORK_ALPHA
                },
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to colors.background.copy(alpha = 0.20f),
            0.42f to colors.background.copy(alpha = 0.30f),
            0.68f to colors.background.copy(alpha = 0.72f),
            1f to colors.background.copy(alpha = 0.92f),
        )))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(
            colors.background.copy(alpha = 0.22f), Color.Transparent,
            colors.background.copy(alpha = 0.22f),
        ))))
    }
}

@Composable
private fun NoCoverPlayerBackground() {
    val colors = LocalReadAloudImmersiveColors.current
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(colors.glowPrimary.copy(alpha = 0.20f),
            radius = size.width * 0.72f, center = Offset(size.width * 0.50f, size.height * 0.18f))
        drawCircle(colors.glowSecondary.copy(alpha = 0.12f),
            radius = size.width * 0.64f, center = Offset(size.width * 0.14f, size.height * 0.48f))
    }
}

/** 模糊副本有独立 target；成功后继续持有，离开/换图时 clear。 */
@Composable
private fun rememberPlayerBackdrop(cover: Drawable?, backdropSize: Size): State<Drawable?> {
    val context = LocalContext.current
    val sourceBitmap = remember(cover, context) {
        val limit = AppDimens.PLAYER_BACKDROP_DECODE_WIDTH
        cover?.snapshotAppBookCover(context, IntSize(limit, limit * 2))?.bitmap
    }
    val artwork = remember(sourceBitmap, backdropSize) { mutableStateOf<Drawable?>(null) }
    DisposableEffect(context, sourceBitmap, backdropSize) {
        val requestManager = Glide.with(context)
        var active = true
        val target = object : CustomTarget<Drawable>() {
            override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                if (!active) return
                artwork.value = resource
            }
            override fun onLoadFailed(errorDrawable: Drawable?) {
                if (active) artwork.value = null
            }
            override fun onLoadCleared(placeholder: Drawable?) {
                if (active) artwork.value = null
            }
        }
        if (sourceBitmap != null && backdropSize.width > 0 && backdropSize.height > 0) {
            val width = AppDimens.PLAYER_BACKDROP_DECODE_WIDTH
            val height = (width.toFloat() * backdropSize.height / backdropSize.width)
                .toInt().coerceIn(1, width * 2)
            runCatching {
                ImageLoader.load(context, sourceBitmap)
                    .apply(RequestOptions().disallowHardwareConfig())
                    .override(width, height)
                    .transform(CenterCrop(), BlurTransformation(AppDimens.PLAYER_BACKDROP_BLUR_RADIUS))
                    .into(target)
            }.onFailure { artwork.value = null }
        }
        onDispose {
            active = false
            requestManager.clear(target)
        }
    }
    return artwork
}
