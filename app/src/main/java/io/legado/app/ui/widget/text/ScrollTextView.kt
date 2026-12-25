package io.legado.app.ui.widget.text

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Path
import android.graphics.Region
import android.text.Spannable
import android.text.Spanned
import android.text.method.ArrowKeyMovementMethod
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.Interpolator
import android.widget.OverScroller
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.ViewCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min


/**
 * 嵌套惯性滚动 TextView
 */
class ScrollTextView(context: Context, attrs: AttributeSet?) :
    AppCompatTextView(context, attrs) {

    //是否到顶或者到底的标志
    private var disallowIntercept = true

    private val scrollStateIdle = 0
    private val scrollStateDragging = 1
    val scrollStateSettling = 2

    private val mViewFling: ViewFling by lazy { ViewFling() }
    private val velocityTracker: VelocityTracker by lazy { VelocityTracker.obtain() }
    private var mScrollState = scrollStateIdle
    private var mLastTouchY: Int = 0
    private var mTouchSlop: Int = 0
    private var mMinFlingVelocity: Int = 0
    private var mMaxFlingVelocity: Int = 0

    //滑动距离的最大边界
    private var mOffsetHeight: Int = 0

    //f(x) = (x-1)^5 + 1
    private val sQuinticInterpolator = Interpolator {
        var t = it
        t -= 1.0f
        t * t * t * t * t + 1.0f
    }

    // 滑动事件监听器
    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {

            override fun onDown(e: MotionEvent): Boolean {
                disallowIntercept = true
                return super.onDown(e)
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                val y = scrollY + distanceY
                if (y < 0 || y > mOffsetHeight) {
                    disallowIntercept = false
                    //这里触发父布局或祖父布局的滑动事件
                    parent.requestDisallowInterceptTouchEvent(false)
                } else {
                    disallowIntercept = true
                }
                return true
            }

        })

    init {
        val vc = ViewConfiguration.get(context)
        mTouchSlop = vc.scaledTouchSlop
        mMinFlingVelocity = vc.scaledMinimumFlingVelocity
        mMaxFlingVelocity = vc.scaledMaximumFlingVelocity
        // LinkMovementMethod 会在普通文字按下时移除选区，早于系统收起手柄。
        movementMethod = if (isTextSelectable) {
            ArrowKeyMovementMethod.getInstance()
        } else {
            LinkMovementMethod.getInstance()
        }
    }

    private class ImageAction(val onLongClick: () -> Unit, val onClick: (() -> Unit)?)
    private data class SpanTarget(val link: ClickableSpan?, val image: ImageAction?)

    private var pressedTarget: SpanTarget? = null
    private var pressX = 0f
    private var pressY = 0f
    private var lastImageClick = 0L

    /** 把图片动作绑定到当前正文，换文档后不再沿用旧图的位置和回调。 */
    internal fun bindImageAction(
        position: Pair<Int, Int>,
        onLongClick: () -> Unit,
        onClick: (() -> Unit)? = null,
    ) {
        val buffer = text as? Spannable ?: return
        val (start, end) = position
        if (start < 0 || start >= end || end > buffer.length) return
        buffer.setSpan(ImageAction(onLongClick, onClick), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun targetAt(event: MotionEvent): SpanTarget? {
        val lines = layout ?: return null
        val buffer = lines.text as? Spanned ?: return null
        val x = event.x + scrollX - totalPaddingLeft
        val y = event.y + scrollY - totalPaddingTop
        if (y < 0 || y >= lines.height) return null
        val line = lines.getLineForVertical(y.toInt())
        if (x < lines.getLineLeft(line) || x >= lines.getLineRight(line)) return null
        val offset = lines.getOffsetForHorizontal(line, x)
        if (offset !in 0..buffer.length) return null

        // 最近的光标可能落在两个 span 的交界处，只认实际点中的文字或图片。
        fun hit(span: Any): Boolean {
            val start = buffer.getSpanStart(span)
            val end = buffer.getSpanEnd(span)
            if (start < 0 || start >= end || end > buffer.length) return false
            val path = Path()
            lines.getSelectionPath(start, end, path)
            val px = x.toInt()
            val py = y.toInt()
            return Region().setPath(path, Region(px, py, px + 1, py + 1))
        }

        val link = buffer.getSpans(offset, offset, ClickableSpan::class.java).firstOrNull(::hit)
        val image = buffer.getSpans(offset, offset, ImageAction::class.java).firstOrNull(::hit)
        return if (link == null && image == null) null else SpanTarget(link, image)
    }

    /** 只旁听短按，不截断系统选字、手柄和滚动所需的触摸序列。 */
    private fun trackSpanTap(event: MotionEvent): SpanTarget? {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pressX = event.x
            pressY = event.y
            pressedTarget = if (isEnabled && selectionStart == selectionEnd) targetAt(event) else null
            return null
        }
        val target = pressedTarget ?: return null
        val moved = abs(event.x - pressX) >= mTouchSlop || abs(event.y - pressY) >= mTouchSlop
        if (event.actionMasked == MotionEvent.ACTION_MOVE && !moved && !hasSelection()) return null
        pressedTarget = null
        if (event.actionMasked != MotionEvent.ACTION_UP || moved || hasSelection() || !isEnabled) {
            return null
        }
        if (event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) return null
        return target.takeIf { it == targetAt(event) }
    }

    override fun performLongClick(): Boolean {
        val image = pressedTarget?.image
        pressedTarget = null
        if (image == null || hasSelection()) return super.performLongClick()
        image.onLongClick()
        return true
    }

    // 初始化滑动距离的最大边界
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        initOffsetHeight()
    }

    override fun onTextChanged(
        text: CharSequence,
        start: Int,
        lengthBefore: Int,
        lengthAfter: Int
    ) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        pressedTarget = null
        initOffsetHeight()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (lineCount > maxLines) {
            gestureDetector.onTouchEvent(event)
        }
        velocityTracker.addMovement(event)
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                setScrollState(scrollStateIdle)
                mLastTouchY = (event.y + 0.5f).toInt()
            }
            MotionEvent.ACTION_MOVE -> {
                val y = (event.y + 0.5f).toInt()
                var dy = mLastTouchY - y
                if (mScrollState != scrollStateDragging) {
                    var startScroll = false

                    if (abs(dy) > mTouchSlop) {
                        if (dy > 0) {
                            dy -= mTouchSlop
                        } else {
                            dy += mTouchSlop
                        }
                        startScroll = true
                    }
                    if (startScroll) {
                        setScrollState(scrollStateDragging)
                    }
                }
                if (mScrollState == scrollStateDragging) {
                    mLastTouchY = y
                }
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker.computeCurrentVelocity(1000, mMaxFlingVelocity.toFloat())
                val yVelocity = velocityTracker.yVelocity
                if (abs(yVelocity) > mMinFlingVelocity) {
                    mViewFling.fling(-yVelocity.toInt())
                } else {
                    setScrollState(scrollStateIdle)
                }
                resetTouch()
            }
            MotionEvent.ACTION_CANCEL -> {
                resetTouch()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 在系统处理按下事件前记录选区状态，避免取消选区的这一击同时打开链接。
        val tap = if (isTextSelectable) trackSpanTap(event) else null
        val result = super.onTouchEvent(event)
        if (tap != null && !hasSelection()) {
            val imageClick = tap.image?.onClick
            if (imageClick == null) {
                tap.link?.onClick(this)
            } else if (event.eventTime - lastImageClick > 200L) {
                lastImageClick = event.eventTime
                imageClick()
            }
        }
        //如果是需要拦截，则再拦截，这个方法会在onScrollChanged方法之后再调用一次
        if (disallowIntercept && lineCount > maxLines) {
            parent.requestDisallowInterceptTouchEvent(true)
        }

        return result
    }

    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(x, min(y, mOffsetHeight))
    }
    
    /**
     * 检查是否可以滚动
     * 
     * @return true 如果内容高度超过视图高度，可以滚动
     */
    fun canScroll(): Boolean {
        return mOffsetHeight > 0
    }
    
    /**
     * 获取可滚动的最大距离
     * 
     * @return 可滚动的最大距离（像素）
     */
    fun getMaxScrollOffset(): Int {
        return mOffsetHeight
    }

    private fun initOffsetHeight() {
        val mLayoutHeight: Int

        //获得内容面板
        val mLayout = layout ?: return
        //获得内容面板的高度
        mLayoutHeight = mLayout.height
        //获取上内边距
        val paddingTop: Int = totalPaddingTop
        //获取下内边距
        val paddingBottom: Int = totalPaddingBottom

        //获得控件的实际高度
        val mHeight: Int = measuredHeight

        //计算滑动距离的边界
        mOffsetHeight = mLayoutHeight + paddingTop + paddingBottom - mHeight
        if (mOffsetHeight <= 0) {
            scrollTo(0, 0)
        }
    }

    private fun resetTouch() {
        velocityTracker.clear()
    }

    private fun setScrollState(state: Int) {
        if (state == mScrollState) {
            return
        }
        mScrollState = state
        if (state != scrollStateSettling) {
            mViewFling.stop()
        }
    }

    /**
     * 惯性滚动
     */
    private inner class ViewFling : Runnable {

        private var mLastFlingY = 0
        private val mScroller: OverScroller = OverScroller(context, sQuinticInterpolator)
        private var mEatRunOnAnimationRequest = false
        private var mReSchedulePostAnimationCallback = false

        override fun run() {
            disableRunOnAnimationRequests()
            val scroller = mScroller
            if (scroller.computeScrollOffset()) {
                val y = scroller.currY
                val dy = y - mLastFlingY
                mLastFlingY = y
                if (dy < 0 && scrollY > 0) {
                    scrollBy(0, max(dy, -scrollY))
                } else if (dy > 0 && scrollY < mOffsetHeight) {
                    scrollBy(0, min(dy, mOffsetHeight - scrollY))
                }
                postOnAnimation()
            }
            enableRunOnAnimationRequests()
        }

        fun fling(velocityY: Int) {
            mLastFlingY = 0
            setScrollState(scrollStateSettling)
            mScroller.fling(
                0,
                0,
                0,
                velocityY,
                Integer.MIN_VALUE,
                Integer.MAX_VALUE,
                Integer.MIN_VALUE,
                Integer.MAX_VALUE
            )
            postOnAnimation()
        }

        fun stop() {
            removeCallbacks(this)
            mScroller.abortAnimation()
        }

        private fun disableRunOnAnimationRequests() {
            mReSchedulePostAnimationCallback = false
            mEatRunOnAnimationRequest = true
        }

        private fun enableRunOnAnimationRequests() {
            mEatRunOnAnimationRequest = false
            if (mReSchedulePostAnimationCallback) {
                postOnAnimation()
            }
        }

        @Suppress("DEPRECATION")
        fun postOnAnimation() {
            if (mEatRunOnAnimationRequest) {
                mReSchedulePostAnimationCallback = true
            } else {
                removeCallbacks(this)
                ViewCompat.postOnAnimation(this@ScrollTextView, this)
            }
        }
    }

}