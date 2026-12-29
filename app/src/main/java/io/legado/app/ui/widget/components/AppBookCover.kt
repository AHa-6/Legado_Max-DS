package io.legado.app.ui.widget.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.AppConfig
import io.legado.app.model.BookCover
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.textHeight
import io.legado.app.utils.toStringArray

private const val COVER_DISPLAY_SNAPSHOT_MAX_DIMENSION = 1024

/**
 * 统一书籍/分组封面：图集、HTML、强制默认、真实图片及失败回退均由共享加载入口处理。
 *
 * @param name 书名/分组名，用于默认封面叠字和 HTML 模板
 * @param author 作者，用于默认封面叠字和 HTML 模板
 * @param coverPath 已解析的展示封面路径，可为空
 * @param galleryIdentity 图集身份，书籍传 bookUrl、分组传 bookGroup:{分组id}
 * @param contentDescription 无障碍描述，一般传书名
 * @param sourceOrigin 书源来源标识，影响网络请求头
 * @param cornerRadius 封面圆角
 * @param loadOnlyWifi 是否只允许 WiFi 下加载网络封面
 * @param onImageAspectRatio 仅真实图片成功时回报原图宽高比，默认/HTML/失败均不回报
 * @param onCoverPixelsChange 最终展示图的像素及实际采样宽高，null 表示重置或无法采样
 */
@Composable
fun AppBookCover(
    modifier: Modifier = Modifier,
    name: String?,
    author: String?,
    coverPath: String?,
    galleryIdentity: String?,
    contentDescription: String?,
    sourceOrigin: String? = null,
    cornerRadius: Dp = AppDimens.bookCoverCornerRadius,
    loadOnlyWifi: Boolean = false,
    onImageAspectRatio: ((Float) -> Unit)? = null,
    onCoverPixelsChange: ((CoverPixelSnapshot?) -> Unit)? = null,
) {
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val request = AppBookCoverRequest(coverPath, sourceOrigin, name, author, galleryIdentity, loadOnlyWifi)
    val artwork by rememberAppBookCoverArtwork(request, bounds, samplePixels = onCoverPixelsChange != null)
    val reportPixels by rememberUpdatedState(onCoverPixelsChange)
    val reportRatio by rememberUpdatedState(onImageAspectRatio)
    LaunchedEffect(artwork, onCoverPixelsChange != null) {
        reportPixels?.invoke(artwork.snapshot)
        artwork.imageAspectRatio?.let { reportRatio?.invoke(it) }
    }
    AppBookCover(
        modifier = modifier.onSizeChanged { bounds = it },
        artwork = artwork,
        name = name,
        author = author,
        contentDescription = contentDescription,
        cornerRadius = cornerRadius,
    )
}

/**
 * 展示统一加载入口已取得的资源；多处封面消费同一结果，不重新解析来源或发网络请求。
 * 每处显示各自持有 Drawable callback，默认封面的叠字和动画清理也在此统一维护。
 *
 * @param artwork 由 rememberAppBookCoverArtwork 持有的来源资源及回退状态
 * @param name 默认封面上的书名
 * @param author 默认封面上的作者
 * @param contentDescription 无障碍描述，小封面可传 null
 */
@Composable
internal fun AppBookCover(
    modifier: Modifier = Modifier,
    artwork: AppBookCoverArtwork,
    name: String?,
    author: String?,
    contentDescription: String?,
    cornerRadius: Dp = AppDimens.bookCoverCornerRadius,
) {
    val context = LocalContext.current
    val shown = remember(artwork.drawable, context) {
        artwork.drawable?.copyForAppBookCoverDisplay(context)
    }
    val painter = rememberAppBookCoverPainter(shown, animate = true)
    Box(
        modifier = modifier.clip(RoundedCornerShape(cornerRadius)).background(
            if (AppConfig.bookCoverShadow) MaterialTheme.colorScheme.background else Color.Transparent,
        ),
    ) {
        if (painter != null) Image(
            painter = painter,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        if (artwork.drawTextOverlay && BookCover.drawBookName && !name.isNullOrBlank()) {
            BookCoverTextOverlay(name, author.orEmpty(), BookCover.drawBookAuthor, Modifier.fillMaxSize())
        }
    }
}

/** 独立 callback/定时器的统一 Painter；电子墨水模式只画静态帧。 */
@Composable
internal fun rememberAppBookCoverPainter(
    drawable: Drawable?,
    animate: Boolean = false,
): AppDrawablePainter? {
    val painter = remember(drawable) { drawable?.let { AppDrawablePainter(it) } }
    val invalidationCallback = remember(painter) { drawable?.callback }
    val animationEnabled = animate && !AppConfig.isEInkMode
    DisposableEffect(drawable, painter, animationEnabled) {
        val handler = Handler(Looper.getMainLooper())
        if (drawable != null) {
            drawable.callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) {
                    invalidationCallback?.invalidateDrawable(who)
                }
                override fun scheduleDrawable(who: Drawable, what: Runnable, when_: Long) {
                    handler.postAtTime(what, drawable, when_)
                }
                override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                    handler.removeCallbacks(what, drawable)
                }
            }
            drawable.setVisible(true, false)
            if (animationEnabled) startIfAnimatable(drawable)
        }
        onDispose {
            (drawable as? Animatable)?.stop()
            drawable?.setVisible(false, false)
            if (drawable != null) handler.removeCallbacksAndMessages(drawable)
            drawable?.callback = null
        }
    }
    return painter
}

private fun Drawable.copyForAppBookCoverDisplay(context: Context): Drawable? =
    runCatching { constantState?.newDrawable(context.resources)?.mutate() }.getOrNull()
        ?.takeUnless { it === this } ?: snapshotAppBookCover(
            context, IntSize(COVER_DISPLAY_SNAPSHOT_MAX_DIMENSION, COVER_DISPLAY_SNAPSHOT_MAX_DIMENSION),
        )

/**
 * 不可克隆封面和模糊背景使用有界静态副本。仅 blit，不解码、不回收源位图；恢复原 bounds。
 * @param maxSize 静态副本的宽高上限，未知固有尺寸时也作为绘制尺寸
 */
internal fun Drawable.snapshotAppBookCover(context: Context, maxSize: IntSize): BitmapDrawable? {
    if (maxSize.width <= 0 || maxSize.height <= 0) return null
    val sourceWidth = intrinsicWidth.takeIf { it > 0 } ?: maxSize.width
    val sourceHeight = intrinsicHeight.takeIf { it > 0 } ?: maxSize.height
    val scale = minOf(1f, maxSize.width.toFloat() / sourceWidth, maxSize.height.toFloat() / sourceHeight)
    val width = (sourceWidth * scale).toInt().coerceAtLeast(1)
    val height = (sourceHeight * scale).toInt().coerceAtLeast(1)
    val snapshot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val previousBounds = Rect(bounds)
    return try {
        setBounds(0, 0, width, height)
        draw(AndroidCanvas(snapshot))
        BitmapDrawable(context.resources, snapshot)
    } catch (_: Exception) {
        snapshot.recycle()
        null
    } finally {
        setBounds(previousBounds)
    }
}

/**
 * 封面上的竖排书名 / 作者叠层。
 *
 * 书名从左上 20% 位置竖排、作者从右下 95% 位置向上竖排，均带主题背景色描边；
 * 与 View 版 `CoverImageView.generateCoverBitmap` 的绘制参数保持一致。
 */
@Composable
internal fun BookCoverTextOverlay(
    name: String,
    author: String,
    drawAuthor: Boolean,
    modifier: Modifier = Modifier,
) {
    // 描边取主题背景色、文字取强调色，与 View 版 generateCoverBitmap 的取色一致
    val bgColor = MaterialTheme.colorScheme.background.toArgb()
    val accentColor = MaterialTheme.colorScheme.primary.toArgb()

    Canvas(modifier = modifier) {
        val viewWidth = size.width
        val viewHeight = size.height
        val canvas = drawContext.canvas.nativeCanvas

        val namePaint = TextPaint().apply {
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            textSize = viewWidth / 7f
            strokeWidth = textSize / 6f
        }

        val nameChars = name.toStringArray()
        var startX = viewWidth * 0.2f
        var startY = viewHeight * 0.2f
        var line = 0
        nameChars.forEachIndexed { index, char ->
            namePaint.color = bgColor
            namePaint.style = Paint.Style.STROKE
            canvas.drawText(char, startX, startY, namePaint)
            namePaint.color = accentColor
            namePaint.style = Paint.Style.FILL
            canvas.drawText(char, startX, startY, namePaint)
            startY += namePaint.textHeight
            if (startY > viewHeight * 0.9f) {
                if ((nameChars.size - index - 1) == 1) {
                    startY -= namePaint.textHeight / 5f
                    namePaint.textSize = viewWidth / 9f
                    return@forEachIndexed
                }
                startX += namePaint.textSize
                line++
                namePaint.textSize = viewWidth / 10f
                startY = viewHeight * 0.2f + namePaint.textHeight * line
            } else if (startY > viewHeight * 0.8f && (nameChars.size - index - 1) > 2) {
                startX += namePaint.textSize
                line++
                namePaint.textSize = viewWidth / 10f
                startY = viewHeight * 0.2f + namePaint.textHeight * line
            }
        }

        if (drawAuthor && author.isNotBlank()) {
            val authorPaint = TextPaint(namePaint).apply {
                typeface = Typeface.DEFAULT
                textSize = viewWidth / 10f
                strokeWidth = textSize / 5f
            }
            val authorChars = author.toStringArray()
            startX = viewWidth * 0.8f
            startY = viewHeight * 0.95f - authorChars.size * authorPaint.textHeight
            startY = maxOf(startY, viewHeight * 0.3f)
            authorChars.forEach {
                authorPaint.color = bgColor
                authorPaint.style = Paint.Style.STROKE
                canvas.drawText(it, startX, startY, authorPaint)
                authorPaint.color = accentColor
                authorPaint.style = Paint.Style.FILL
                canvas.drawText(it, startX, startY, authorPaint)
                startY += authorPaint.textHeight
                if (startY > viewHeight * 0.95f) return@forEach
            }
        }
    }
}

// ── 预览（navigation-preview.md §10.1 强制）────────────────────────────────

@Preview(name = "无封面（叠加书名）")
@Composable
private fun AppBookCoverPreview() {
    LegadoTheme {
        AppBookCover(
            modifier = Modifier.size(width = 66.dp, height = 88.dp),
            name = "剑来",
            author = "烽火戏诸侯",
            coverPath = null,
            galleryIdentity = null,
            contentDescription = null,
        )
    }
}

@Preview(name = "有封面", showBackground = true)
@Composable
private fun AppBookCoverWithPathPreview() {
    LegadoTheme {
        AppBookCover(
            modifier = Modifier.size(width = 66.dp, height = 88.dp),
            name = "剑来",
            author = "烽火戏诸侯",
            coverPath = "file:///android_asset/preview_cover.jpg",
            galleryIdentity = "preview",
            contentDescription = null,
        )
    }
}
