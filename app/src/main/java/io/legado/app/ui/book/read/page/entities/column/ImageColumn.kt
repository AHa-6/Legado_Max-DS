package io.legado.app.ui.book.read.page.entities.column

import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.annotation.Keep
import com.bumptech.glide.load.resource.gif.GifDrawable
import io.legado.app.help.book.BookHelp
import io.legado.app.model.ImageProvider
import io.legado.app.model.ParagraphBubbleRenderer
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.emptyTextLine
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 图片列
 *
 * [reviewKey] 非空即表示这一列是段评气泡入口。
 *
 * 为什么不另立一个列类型：气泡的**渲染**必须继续走
 * [io.legado.app.model.ParagraphBubbleRenderer] 那套皮肤体系——[src] 是
 * `bubble://paragraph?...` 时由 [io.legado.app.model.ImageProvider] 转成位图，
 * 支持皮肤包、夜间配色、尺寸缩放。另立类型就得把那一整套原样再复制一遍。
 * 两者真正的差别只有**点击语义**：普通图片按用户配置决定预览还是打开链接，
 * 段评气泡则要先看有没有离线快照。
 */
@Keep
data class ImageColumn(
    override var start: Float,
    override var end: Float,
    var src: String,
    var click: String? = null,
    var isAnimated: Boolean = false,
    /**
     * 段评气泡的**身份**，同时是快照主键的一半（`buttonSrc`）。
     *
     * 取值是书源给的 click 脚本原文（如 `showcmt("book","item","12","...")`），
     * 不是 [src]。这个选择是被逼出来的：
     *
     * - [src] 被气泡协议改写后只剩「几条评论」这点信息
     *   （`bubble://paragraph?num=3&status=normal`），**同一章里两段都只有 3 条评论时
     *   会生成完全相同的 URL**，拿它当主键会把 A 段的评论渲染到 B 段；
     * - click 脚本带着 `para`（正文行号）与书籍/条目 id，天然一段一份，不会撞。
     *
     * 这也正好与「没有快照时退回书源 click」复用同一个字符串，不必再存两份。
     */
    var reviewKey: String? = null,
) : BaseColumn {

    companion object {
        private val animationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 每列的下载重试和动图解码分别限次，最后一次重试成功时仍可播放动图。 */
        private const val MAX_LOAD_ATTEMPTS = 3
    }

    override var textLine: TextLine = emptyTextLine
    @Volatile
    private var animatedDrawable: Drawable? = null
    @Volatile
    private var drawableLoadStarted = false
    private val drawableAttempts = AtomicInteger(0)
    private val retryAttempts = AtomicInteger(0)
    private val retryScheduled = AtomicBoolean(false)
    private var attachedViewRef: WeakReference<ContentTextView>? = null
    private val drawableCallback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            textLine.invalidateSelf()
            attachedViewRef?.get()?.postInvalidateOnAnimation()
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            val view = attachedViewRef?.get() ?: return
            val delay = (`when` - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
            view.postDelayed(what, delay)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            attachedViewRef?.get()?.removeCallbacks(what)
        }
    }

    override fun draw(view: ContentTextView, canvas: Canvas) {
        val book = ReadBook.book ?: return

        val height = textLine.height
        val width = (end - start).toInt().coerceAtLeast(1)

        if (isAnimated) {
            view.registerAnimatedColumn(this)
            ensureAnimatedDrawable(view, width, height.toInt().coerceAtLeast(1))
        }

        val drawable = animatedDrawable
        val bitmap = if (isAnimated && drawable != null) {
            null
        } else {
            ImageProvider.getImage(
                book,
                src,
                width,
                height.toInt()
            )
        }

        //失败占位：立即调度延迟重试并自愈，坏图不再一坏到底。
        //不能依赖"后续帧重绘"触发——静态页被 canvasRecorder 缓存后 draw 不会再执行
        if (ImageProvider.isErrorBitmap(bitmap) && !ParagraphBubbleRenderer.isBubbleSrc(src)) {
            scheduleRetryLoad(view)
        }

        val rectF = if (textLine.isImage) {
            RectF(start, 0f, end, height)
        } else {
            /*以宽度为基准保持图片的原始比例叠加，当div为负数时，允许高度比字符更高*/
            val imageWidth = drawable?.intrinsicWidth ?: bitmap!!.width
            val imageHeight = drawable?.intrinsicHeight ?: bitmap!!.height
            val h = (end - start) / imageWidth * imageHeight
            val div = (height - h) / 2
            RectF(start, div, end, height - div)
        }
        kotlin.runCatching {
            if (isAnimated && drawable != null) {
                drawable.bounds = Rect(
                    rectF.left.toInt(),
                    rectF.top.toInt(),
                    rectF.right.toInt(),
                    rectF.bottom.toInt()
                )
                drawable.draw(canvas)
            } else {
                canvas.drawBitmap(bitmap!!, null, rectF, view.imagePaint)
            }
        }.onFailure { e ->
            appCtx.toastOnUi(e.localizedMessage)
        }
    }

    override fun isTouch(x: Float): Boolean {
        return x > start && x < end + 20.dpToPx()
    }

    fun attachAnimatedView(view: ContentTextView) {
        if (!isAnimated) return
        attachedViewRef = WeakReference(view)
        animatedDrawable?.let { drawable ->
            if (drawable.callback !== drawableCallback) {
                drawable.callback = drawableCallback
            }
            startAnimated(drawable)
        }
    }

    fun detachAnimatedView() {
        if (!isAnimated) return
        attachedViewRef?.clear()
        attachedViewRef = null
        animatedDrawable?.let { drawable ->
            stopAnimated(drawable)
            if (drawable.callback === drawableCallback) {
                drawable.callback = null
            }
        }
    }

    /** AnimatedImageDrawable 仅 API 28+ 存在：类型判断必须放在 SDK 分支之后，否则低版本验证/执行会找不到类 */
    private fun startAnimated(drawable: Drawable) {
        if (drawable is GifDrawable) {
            if (!drawable.isRunning) drawable.start()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
            if (!drawable.isRunning) drawable.start()
        }
    }

    private fun stopAnimated(drawable: Drawable) {
        if (drawable is GifDrawable) {
            drawable.stop()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
            drawable.stop()
        }
    }

    private fun ensureAnimatedDrawable(view: ContentTextView, width: Int, height: Int) {
        if (!isAnimated || animatedDrawable != null || drawableLoadStarted) return
        if (drawableAttempts.get() >= MAX_LOAD_ATTEMPTS) return
        val book = ReadBook.book ?: return
        drawableLoadStarted = true
        drawableAttempts.incrementAndGet()
        val bookSource = ReadBook.bookSource
        val viewRef = WeakReference(view)
        animationScope.launch {
            val drawable = ImageProvider.getAnimatedDrawable(
                book = book,
                src = src,
                width = width,
                height = height,
                bookSource = bookSource
            )
            if (drawable == null) {
                //API<28 的动画 WebP / 解码失败：置回未启动让后续帧用掉剩余预算
                drawableLoadStarted = false
                return@launch
            }
            if (ReadBook.book !== book) {
                drawableLoadStarted = false
                return@launch
            }
            animatedDrawable = drawable
            viewRef.get()?.post {
                if (ReadBook.book !== book) return@post
                val attached = attachedViewRef?.get() ?: return@post
                attachAnimatedView(attached)
                textLine.invalidateSelf()
                attached.postInvalidateOnAnimation()
            }
        }
    }

    /**
     * 失败占位的延迟重试：等待重试间隔到期后重下，成功则刷新画布。
     * retryScheduled 防止每帧重复调度；切书后不拿新书的源重试旧书的图。
     */
    private fun scheduleRetryLoad(view: ContentTextView) {
        val book = ReadBook.book ?: return
        if (retryAttempts.get() >= MAX_LOAD_ATTEMPTS) return
        if (!retryScheduled.compareAndSet(false, true)) return
        retryAttempts.incrementAndGet()
        val bookSource = ReadBook.bookSource
        val viewRef = WeakReference(view)
        animationScope.launch {
            val loaded = try {
                // 多等 200ms，避免刚好落在失败限频窗口内。
                delay(ImageProvider.RETRY_INTERVAL_MS + 200)
                if (ReadBook.book !== book || animatedDrawable != null) return@launch
                ImageProvider.retryLoad(book, src, bookSource)
            } finally {
                retryScheduled.set(false)
            }
            if (ReadBook.book !== book) return@launch
            if (loaded) {
                // 首次排版时可能还没有文件。重试后在 IO 线程读头，在主线程更新行和页的绘制方式。
                val animated = ImageProvider.isAnimatedFile(BookHelp.getImage(book, src))
                viewRef.get()?.let { v ->
                    v.post {
                        if (ReadBook.book !== book) return@post
                        if (animated) {
                            isAnimated = true
                            textLine.hasAnimatedColumn = true
                            textLine.textPage.hasAnimatedContent = true
                        }
                        textLine.invalidate()
                        v.postInvalidateOnAnimation()
                    }
                }
            } else if (retryAttempts.get() < MAX_LOAD_ATTEMPTS) {
                // 静态页的画布被缓存后未必再触发 draw，不能依赖重绘来发起下一次重试。
                viewRef.get()?.let { scheduleRetryLoad(it) }
            }
        }
    }

}
