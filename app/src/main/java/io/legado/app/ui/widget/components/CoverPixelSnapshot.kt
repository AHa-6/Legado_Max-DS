package io.legado.app.ui.widget.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.Log

private const val COVER_PALETTE_SAMPLE_SIZE = 64
private const val TAG = "AppTag.BookCover"

/** 已显示封面的独立快照，按实际采样宽度逐行排列；像素交付后只读。 */
class CoverPixelSnapshot internal constructor(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
)

/**
 * 在主线程对已显示的 Drawable 取一次小快照，保留缩放取整后的真实宽高。
 * 调用方须请求软件解码；不回收源图，不改变动图播放，也不把书名叠层纳入采样，避免主题反馈。
 */
internal fun Drawable.snapshotCoverPixels(): CoverPixelSnapshot? {
    val width = intrinsicWidth.takeIf { it > 0 } ?: COVER_PALETTE_SAMPLE_SIZE
    val height = intrinsicHeight.takeIf { it > 0 } ?: COVER_PALETTE_SAMPLE_SIZE
    val scale = minOf(1f, COVER_PALETTE_SAMPLE_SIZE.toFloat() / width,
        COVER_PALETTE_SAMPLE_SIZE.toFloat() / height)
    val sampleWidth = (width * scale).toInt().coerceAtLeast(1)
    val sampleHeight = (height * scale).toInt().coerceAtLeast(1)
    val snapshot = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888)
    val previousBounds = Rect(bounds)
    return try {
        setBounds(0, 0, sampleWidth, sampleHeight)
        draw(Canvas(snapshot))
        val pixels = IntArray(sampleWidth * sampleHeight)
        snapshot.getPixels(pixels, 0, sampleWidth, 0, 0, sampleWidth, sampleHeight)
        CoverPixelSnapshot(sampleWidth, sampleHeight, pixels)
    } catch (error: Exception) {
        Log.w(TAG, "Displayed cover snapshot failed: ${error.javaClass.simpleName}")
        null
    } finally {
        setBounds(previousBounds)
        snapshot.recycle()
    }
}
