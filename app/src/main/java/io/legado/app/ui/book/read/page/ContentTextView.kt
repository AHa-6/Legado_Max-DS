package io.legado.app.ui.book.read.page

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import io.legado.app.R
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.association.OpenUrlConfirmActivity
import io.legado.app.ui.book.read.page.delegate.PageDelegate
import io.legado.app.ui.book.read.page.delegate.ScrollPageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.TextPos
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.ButtonColumn
import io.legado.app.ui.book.read.page.entities.column.TextHtmlColumn
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.ReviewColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.entities.column.textLengthInChapter
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.TextPageFactory
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.activity
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getCompatColor
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * 阅读内容视图
 */
class ContentTextView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var selectAble = AppConfig.textSelectAble
    val selectedPaint by lazy {
        Paint().apply {
            color = context.getCompatColor(R.color.btn_bg_press_2)
            style = Paint.Style.FILL
        }
    }
    private var callBack: CallBack
    private val visibleRect = ChapterProvider.visibleRect
    val selectStart = TextPos(0, -1, -1)
    private val selectEnd = TextPos(0, -1, -1)
    var textPage: TextPage = TextPage()
        private set
    var isMainView = false
    var longScreenshot = false
    var reverseStartCursor = false
    var reverseEndCursor = false
    /** 跨页选择时记下的手指位置与拖动端，滚动中继续用它更新选择 */
    private var lastSelectTouchX = 0f
    private var lastSelectTouchY = 0f
    private var lastSelectDragStartPoint = false
    /** 滚动模式下端点停在边缘外的连续自动滚动：是否在跑、方向、速度（px/秒）、余量、上次时间 */
    private var selectAutoScrollRunning = false
    private var selectAutoScrollForward = true
    private var selectAutoScrollSpeed = 0f
    private var selectAutoScrollOffset = 0f
    private var selectAutoScrollLastTime = 0L

    //滚动参数
    private val pageFactory get() = callBack.pageFactory
    private val pageDelegate get() = callBack.pageDelegate
    var pageOffset = 0
        private set
    private var autoPager: AutoPager? = null
    private var isScroll = false
    private val renderRunnable by lazy { Runnable { preRenderPage() } }
    private var lastClickTime = 0L
    private var doubleClick = false
    private val activeAnimatedColumns = Collections.newSetFromMap(IdentityHashMap<ImageColumn, Boolean>())
    private val drawingAnimatedColumns = Collections.newSetFromMap(IdentityHashMap<ImageColumn, Boolean>())

    //绘制图片的paint
    val imagePaint by lazy {
        Paint().apply {
            isAntiAlias = AppConfig.useAntiAlias
        }
    }

    init {
        callBack = activity as CallBack
    }

    /**
     * 设置内容
     */
    fun setContent(textPage: TextPage) {
        this.textPage = textPage
        // 非滑动翻页动画需要同步重绘，不然翻页可能会出现闪烁
        if (isScroll) {
            postInvalidate()
        } else {
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!isMainView) return
        ChapterProvider.upViewSize(w, h)
        textPage.format()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawingAnimatedColumns.clear()
        autoPager?.onDraw(canvas)
        if (longScreenshot) {
            canvas.translate(0f, scrollY.toFloat())
        }
        check(!visibleRect.isEmpty) { "visibleRect 为空" }
        canvas.clipRect(visibleRect)
        drawPage(canvas)
        syncAnimatedColumns()
    }

    /**
     * 放大镜取景专用：直接走 [drawPage]，不经过 `View.draw()` 的显示列表。
     *
     * 放大镜画在另一个 View（SelectionMagnifierView）的 canvas 上，而 `View.draw()` 在
     * 硬件加速下播放的是上一帧录制好的 RenderNode。滚动模式里被 invalidate 的通常是外层
     * ReadView，ContentTextView 自己的显示列表可能还没重建，于是气泡里显示的是旧内容
     * （用户实测：「放大镜在手指附近，里面的字却不是手指附近的；翻完一页后才刷新」）。
     * 这里把绘制入口暴露出来，保证每次取景都按当前 pageOffset 现画。
     */
    fun drawPageForMagnifier(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(visibleRect)
        drawPage(canvas)
        canvas.restore()
    }

    private fun drawPage(canvas: Canvas) {
        var relativeOffset = relativeOffset(0)
        textPage.draw(this, canvas, relativeOffset)
        if (!callBack.isScroll) return
        //滚动翻页
        if (!pageFactory.hasNext()) return
        val textPage1 = relativePage(1)
        relativeOffset += textPage.height
        textPage1.draw(this, canvas, relativeOffset)
        if (!pageFactory.hasNextPlus()) return
        relativeOffset += textPage1.height
        if (relativeOffset < ChapterProvider.visibleHeight) {
            val textPage2 = relativePage(2)
            textPage2.draw(this, canvas, relativeOffset)
        }
    }

    override fun computeScroll() {
        pageDelegate?.computeScroll()
        autoPager?.computeOffset()
    }

    /**
     * 滚动事件
     * pageOffset 向上滚动 减小 向下滚动 增大
     * pageOffset 范围 0 ~ -textPage.height 大于0为上一页，小于-textPage.height为下一页
     * 以内容显示区域顶端为界，pageOffset的绝对值为textPage上方的高度
     * pageOffset + textPage.height 为 textPage 下方的高度
     */
    fun scroll(mOffset: Int) {
        pageOffset += mOffset
        if (longScreenshot) {
            scrollY += -mOffset
        }
        if (!pageFactory.hasPrev() && pageOffset > 0) {
            pageOffset = 0
            pageDelegate?.abortAnim()
        } else if (!pageFactory.hasNext()
            && pageOffset < 0
            && pageOffset + textPage.height < ChapterProvider.visibleHeight
        ) {
            val offset = (ChapterProvider.visibleHeight - textPage.height).toInt()
            pageOffset = min(0, offset)
            pageDelegate?.abortAnim()
        } else if (pageOffset > 0) {
            if (pageFactory.moveToPrev(true)) {
                pageOffset -= textPage.height.toInt()
                // 页窗口向后翻，跨页选择的选区随之平移
                shiftSelectPage(1)
            } else {
                pageOffset = 0
                pageDelegate?.abortAnim()
            }
        } else if (pageOffset < -textPage.height) {
            val height = textPage.height
            if (pageFactory.moveToNext(upContent = true)) {
                pageOffset += height.toInt()
                // 页窗口向前翻，跨页选择的选区随之平移
                shiftSelectPage(-1)
            } else {
                pageOffset = -height.toInt()
                pageDelegate?.abortAnim()
            }
        }
        postInvalidate()
    }

    fun submitRenderTask() {
        renderThread.submit(renderRunnable)
    }

    private fun preRenderPage() {
        val view = this
        var invalidate = false
        pageFactory.run {
            if (hasPrev() && prevPage.render(view)) {
                invalidate = true
            }
            if (curPage.render(view)) {
                invalidate = true
            }
            if (hasNext() && nextPage.render(view) && callBack.isScroll) {
                invalidate = true
            }
            if (hasNextPlus() && nextPlusPage.render(view) && callBack.isScroll
                && relativeOffset(2) < ChapterProvider.visibleHeight
            ) {
                invalidate = true
            }
            if (invalidate) {
                postInvalidate()
                pageDelegate?.postInvalidate()
            }
        }
    }

    /**
     * 重置滚动位置
     */
    fun resetPageOffset() {
        pageOffset = 0
    }

    internal fun registerAnimatedColumn(column: ImageColumn) {
        drawingAnimatedColumns.add(column)
    }

    private fun syncAnimatedColumns() {
        val iterator = activeAnimatedColumns.iterator()
        while (iterator.hasNext()) {
            val column = iterator.next()
            if (!drawingAnimatedColumns.contains(column)) {
                column.detachAnimatedView()
                iterator.remove()
            }
        }
        drawingAnimatedColumns.forEach { column ->
            if (activeAnimatedColumns.add(column)) {
                column.attachAnimatedView(this)
            }
        }
    }

    override fun onDetachedFromWindow() {
        stopSelectAutoScroll()
        activeAnimatedColumns.forEach { it.detachAnimatedView() }
        activeAnimatedColumns.clear()
        drawingAnimatedColumns.clear()
        super.onDetachedFromWindow()
    }

    /**
     * 长按
     */
    fun longPress(
        x: Float,
        y: Float,
        select: (textPos: TextPos) -> Unit,
    ) {
        touch(x, y) { _, textPos, _, _, column ->
            when (column) {
                is ImageColumn -> callBack.onImageLongPress(x, y, column.src)
                is TextColumn -> {
                    if (!selectAble) return@touch
                    column.selected = true
                    select(textPos)
                }
                is TextHtmlColumn -> {
                    if (!selectAble) return@touch
                    column.selected = true
                    select(textPos)
                }
            }
        }
    }

    /**
     * 单击「带备注」标识。
     *
     * 不复用 [touch]：标识热区（24dp）会超出行盒下沿，而 [TextLine.isTouch] 要求
     * `y < lineBottom`，走 touch 会判不到。这里自己遍历行，用标识自带的行内热区判定。
     *
     * 坐标换算：热区存的是**行内坐标**（y 以行盒顶为 0，见 BookmarkNoteMark 类注释），
     * 而入参 y 是视图坐标，所以要减掉 `lineTop + relativeOffset`；x 两边都是页面绝对坐标，
     * 直接比。分页偏移的处理与 [touch] 一致——滚动模式下当前页之外还有相对页要查。
     *
     * @return true 表示命中并已交给宿主处理，本次点击不该再翻页
     */
    private fun clickNoteMark(x: Float, y: Float): Boolean {
        for (relativePos in 0..2) {
            val relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                // 滚动翻页才有相对页；翻页模式下后面的页不在屏幕上
                if (!callBack.isScroll) return false
                if (relativeOffset >= ChapterProvider.visibleHeight) return false
            }
            val textPage = relativePage(relativePos)
            textPage.lines.forEach { textLine ->
                val mark = textLine.noteMark ?: return@forEach
                if (!mark.isTouch(x, y - textLine.lineTop - relativeOffset)) return@forEach
                // time 是主键，直接从本章已解析的书签里取回整条记录（内存态，不查库）。
                // 取不到说明排版后书签被删了而页面还没重排：按未命中处理，让点击照常翻页
                val bookmark = textPage.getTextChapter().bookmarkHighlights
                    .firstOrNull { it.time == mark.time } ?: return false
                // 还原成视图坐标再交给宿主，口径见 CallBack.onClickBookmark 注释
                callBack.onClickBookmark(
                    bookmark,
                    x + callBack.imgBgPaddingStart,
                    y + callBack.headerHeight,
                )
                return true
            }
        }
        return false
    }

    /**
     * 单击已有划线：命中则唤出该条书签的操作菜单（看/改备注、改样式颜色、删除）。
     *
     * 命中的列换成「章节绝对偏移」再问书签区间是否覆盖——与排版侧
     * [io.legado.app.ui.book.read.page.provider.TextChapterLayout] 的高亮渲染同源，
     * 所以「看得见色块就点得到」不会错位。偏移换算用 [textLengthInChapter]，
     * 行内图片占的那个字符也计入，否则图片之后的划线会点不中。
     *
     * @return 命中的书签，null 表示这一点上没有划线
     */
    private fun highlightAt(
        textPage: TextPage,
        textLine: TextLine,
        column: BaseColumn,
    ): Bookmark? {
        val highlights = textPage.getTextChapter().bookmarkHighlights
        if (highlights.isEmpty()) return null
        val columnIndex = textLine.columns.indexOf(column)
        if (columnIndex < 0) return null
        var offset = 0
        for (index in 0 until columnIndex) {
            offset += textLine.columns[index].textLengthInChapter()
        }
        val position = textLine.chapterPosition + offset
        return highlights.firstOrNull {
            it.containsChapterPosition(textPage.chapterIndex, position)
        }
    }

    /**
     * 单击
     * @return true:已处理, false:未处理
     */
    @Suppress("UNUSED_ANONYMOUS_PARAMETER")
    fun click(x: Float, y: Float): Boolean {
        val currentTime = System.currentTimeMillis()
        val debounceClick = currentTime - lastClickTime < 300L //300毫秒防抖和双击
        lastClickTime = currentTime
        doubleClick = if (debounceClick) {
            !doubleClick
        } else {
            false
        }
        // 标识优先于文字命中：它画在行末字符的右边缘上，两者热区重叠，
        // 先判标识才能保证「点了三角出备注」而不是「点了字翻页」
        if (clickNoteMark(x, y)) return true
        var handled = false
        touch(x, y) { _, textPos, textPage, textLine, column ->
            when (column) {
                is ButtonColumn -> {
                    context.toastOnUi("Button Pressed!")
                    handled = true
                }

                is ReviewColumn -> {
                    // ReviewColumn 是旧版「软件画气泡」方案的产物，当前排版不再生成它
                    // （气泡统一走 ImageColumn + ParagraphBubbleRenderer，见 ImageColumn 注释）。
                    // 保留分支只是为了让旧页面快照不崩，当普通点击消费掉。
                    handled = true
                }

                is ImageColumn -> when {
                    // 段评气泡优先于一切图片点击策略：无论用户把 clickImgWay 配成
                    // 「预览图片」还是「关闭」，点气泡都该是「看评论」。
                    // 先判 reviewKey 再判 clickImgWay，顺序不能反——否则 clickImgWay=3
                    // 的用户点气泡会毫无反应，而气泡本来就是纯入口，没有"原图"可看。
                    column.reviewKey != null -> {
                        if (!debounceClick) {
                            column.reviewKey?.let { callBack.onClickReview(it) }
                            handled = true
                        }
                    }

                    AppConfig.clickImgWay == "1" -> { //预览图片
                        activity?.showDialogFragment(PhotoDialog(column.src, isBook = true))
                        handled = true
                    }

                    AppConfig.clickImgWay == "2" -> { //兼容处理
                        if (!debounceClick && ReadBook.book?.isOnLineTxt == true) {
                            val click = column.click
                            val src = column.src
                            if (!click.isNullOrBlank()) {
                                callBack.clickImg(click, src)
                                handled = true
                            } else {
                                handled = callBack.oldClickImg(src)
                            }
                        }
                    }

                    AppConfig.clickImgWay == "3" -> { //关闭
                        handled = false
                    }

                    AppConfig.clickImgWay == "4" -> { //双击
                        if (doubleClick) {
                            val click = column.click
                            if (!click.isNullOrBlank()) {
                                callBack.clickImg(click, column.src)
                                handled = true
                            }
                        } else {
                            handled = true
                        }
                    }

                    else -> { //默认点击
                        if (!debounceClick) {
                            val click = column.click
                            if (!click.isNullOrBlank()) {
                                callBack.clickImg(click, column.src)
                                handled = true
                            }
                        }
                    }
                }
                is TextHtmlColumn -> {
                    column.linkUrl?.let {
                        activity?.startActivity<OpenUrlConfirmActivity> {
                            putExtra("uri", it)
                        }
                        handled = true
                    }
                    // 没有链接的 HTML 列仍然可能是某条划线的一部分，按划线处理
                    if (!handled) {
                        highlightAt(textPage, textLine, column)?.let {
                            callBack.onClickBookmark(
                                it,
                                x + callBack.imgBgPaddingStart,
                                y + callBack.headerHeight,
                            )
                            handled = true
                        }
                    }
                }

                is TextBaseColumn -> {
                    // 点击已有划线：唤出这条书签的操作菜单（备注、样式颜色、删除）。
                    // 只认文字列——图片/按钮列有各自的点击语义（预览、跳转），
                    // 不该被划线菜单抢走
                    highlightAt(textPage, textLine, column)?.let {
                        callBack.onClickBookmark(
                            it,
                            x + callBack.imgBgPaddingStart,
                            y + callBack.headerHeight,
                        )
                        handled = true
                    }
                }
            }
        }
        return handled
    }

    /**
     * 选择文字
     */
    fun selectText(
        x: Float,
        y: Float,
        select: (textPos: TextPos) -> Unit,
    ) {
        touchRough(x, y) { _, textPos, _, _, column ->
            if (column is TextBaseColumn) {
                column.selected = true
                select(textPos)
            }
        }
    }

    /**
     * 开始选择符移动
     */
    fun selectStartMove(x: Float, y: Float) {
        touchRough(x, y) { _, textPos, _, _, _ ->
            if (selectStart.compare(textPos) == 0) {
                return@touchRough
            }
            if (textPos.compare(selectEnd) <= 0) {
                selectStartMoveIndex(textPos)
            } else {
                touchRough(x - 2 * cursorWidth, y) { _, textPos, _, _, _ ->
                    if (textPos.compare(selectEnd) > 0) {
                        reverseStartCursor = true
                        reverseEndCursor = false
                        selectEnd.columnIndex++
                        selectStartMoveIndex(selectEnd)
                        selectEndMoveIndex(textPos)
                    }
                }
            }
        }
    }

    /**
     * 结束选择符移动
     */
    fun selectEndMove(x: Float, y: Float) {
        touchRough(x, y) { _, textPos, _, _, _ ->
            if (textPos.compare(selectEnd) == 0) {
                return@touchRough
            }
            if (textPos.compare(selectStart) >= 0) {
                selectEndMoveIndex(textPos)
            } else {
                touchRough(x + 2 * cursorWidth, y) { _, textPos, _, _, _ ->
                    if (textPos.compare(selectStart) < 0) {
                        reverseEndCursor = true
                        reverseStartCursor = false
                        selectStart.columnIndex--
                        selectEndMoveIndex(selectStart)
                        selectStartMoveIndex(textPos)
                    }
                }
            }
        }
    }

    /**
     * 选择端点被拖到内容区上下边缘时的自动滚动（**仅滚动模式**）
     *
     * 滚动模式：不整页跳，改为连续自动滚动（微信读书那种手感），内容随手指在边缘的深度
     * 变速滑过去（见 [upSelectAutoScroll]），选区在滑动中自然延伸，滑满一页时由
     * scroll() 内部换页并同步选区。
     *
     * 覆盖 / 滑动 / 仿真 / 无动画这些**翻页模式一律不触发**任何自动翻页：
     * 翻页模式的页面是靠位移动画整屏替换的，没有「内容从手指下连续流过」的中间态，
     * 拖端点时自动整页替换会让选区突然跳到大半屏之外，视觉上像误触（问题 #1）。
     * 要在这几种模式下也做跨页选择，必须另设一套「翻页模式专属」的触发条件
     * （比如显式的翻页手势、独立的延时与停靠点），不能复用滚动模式的边缘判定。
     *
     * @param x 手指位置（内容视图坐标系）
     * @param y 手指位置（内容视图坐标系）
     * @param dragStartPoint 拖动的是选择起点还是终点
     */
    fun checkSelectAutoPage(x: Float, y: Float, dragStartPoint: Boolean) {
        if (!selectStart.isSelected() && !selectEnd.isSelected()) {
            cancelSelectAutoPage()
            return
        }
        lastSelectTouchX = x
        lastSelectTouchY = y
        lastSelectDragStartPoint = dragStartPoint
        if (!callBack.isScroll) {
            // 翻页模式：不自动翻页。同时把可能残留在排队里的翻页任务清掉
            // （从滚动模式切到翻页模式的瞬间，上一次的排队可能还没到点）。
            cancelSelectAutoPage()
            return
        }
        // 二次校验当前 delegate 真的是滚动代理：切换翻页动画时
        // ReadView.isScroll 由 upPageAnim 赋值，而 pageDelegate 是随后才换的，
        // 中间存在「isScroll=true 但 delegate 还是 Cover/NoAnim」的窗口；
        // 且部分入口（小窗、朗读跟随）会单独改 delegate 而不走 upPageAnim。
        if (pageDelegate !is ScrollPageDelegate) {
            cancelSelectAutoPage()
            return
        }
        upSelectAutoScroll(y)
    }

    /**
     * 取消排队中的跨页选择自动滚动（手指移回内容区、抬起或取消选择时调用）
     */
    fun cancelSelectAutoPage() {
        stopSelectAutoScroll()
    }

    /**
     * 手指越过预触发带起点（距正文边缘 [zone] 处）的深度（px）。
     *
     * 带内从 0 起算，越过正文边界后继续累加，所以带内与带外是同一根连续刻度，
     * 速度不会在正文边界上突然跳一档。
     */
    private fun selectEdgeDepth(y: Float, forward: Boolean, zone: Int): Float {
        return if (forward) {
            y - (ChapterProvider.visibleBottom - zone)
        } else {
            (ChapterProvider.paddingTop + zone) - y
        }
    }

    /**
     * 翻页（含翻页动画）导致页窗口位移后，跨页选择的选区两端跟着平移
     */
    fun shiftSelectByPageTurn(direction: PageDirection) {
        if (!selectStart.isSelected() && !selectEnd.isSelected()) return
        when (direction) {
            PageDirection.NEXT -> shiftSelectPage(-1)
            PageDirection.PREV -> shiftSelectPage(1)
            else -> Unit
        }
    }

    /**
     * 端点按手指在边缘的位置落到内容区首/末行
     */
    private fun moveSelectEndpointToEdge(y: Float, forward: Boolean) {
        val selectY = clampSelectY(y, forward)
        if (lastSelectDragStartPoint) {
            selectStartMove(lastSelectTouchX, selectY)
        } else {
            selectEndMove(lastSelectTouchX, selectY)
        }
    }

    /**
     * 端点停在内容区上下边缘外时的连续自动滚动（滚动模式）
     * 越靠外滚得越快、最快约每秒 4 行，手指移回内容区即停
     */
    private fun upSelectAutoScroll(y: Float) {
        val visibleBottom = ChapterProvider.visibleBottom
        val top = ChapterProvider.paddingTop
        val zone = selectAutoScrollEdgeZone
        // 预触发带：手指进到距边缘 zone 以内就开始滚（速度取下限）。
        //
        // 旧实现只在 y >= visibleBottom / y <= paddingTop 时才启动，等于必须把手指推到
        // 系统手势区里才动 —— 这正是第 17 项说的「判定区域太靠近边缘，不好用」。
        //
        // 深度统一从「带的起点」量起（[selectEdgeDepth]）：带内与带外同一根刻度，
        // 每往外推一点速度就涨一点，不会在正文边界上跳一档。
        // 旧版把加速起点放在正文边界、系数 4f，要越界 135px 才到上限 —— visibleBottom
        // 之外到屏幕底根本没那么多距离，实际永远顶不到 700px/s，手感就是匀速（第 19 项）。
        //
        // 现在按平方曲线从 selectAutoScrollMinSpeed 涨到 selectAutoScrollMaxSpeed，
        // 走完 selectAutoAccelSpanRatio 倍带深（≈120dp）到顶：刚进带只微微动，
        // 推到带外后半程才明显加速。
        val forward: Boolean
        val depth: Float
        when {
            y >= visibleBottom - zone -> {
                forward = true
                depth = selectEdgeDepth(y, true, zone)
            }

            y <= top + zone -> {
                forward = false
                depth = selectEdgeDepth(y, false, zone)
            }

            else -> {
                stopSelectAutoScroll()
                return
            }
        }
        selectAutoScrollForward = forward
        // 加速行程必须落在「手指真能推到的地方」里，不能一律取 zone × 2.5。
        //
        // 旧实现固定用 zone * selectAutoAccelSpanRatio（≈120dp）当分母，可是从带起点
        // （visibleBottom - zone）到屏幕底边只有 paddingBottom + zone 这么高（默认边距下
        // ≈58dp）。全屏时手指最多推到屏幕最底，深度永远只有分母的一半，平方曲线只走到
        // (0.48)²≈0.23，速度封顶在 160 + 540×0.23 ≈ 284px/s —— 满速 700px/s 根本摸不到，
        // 手感就是「有加速区但加速不起来」。小窗模式下手指能移出窗口边界（触摸事件仍投递给
        // 接住 DOWN 的那个窗口），rawY 才能超过视图底边、走完整个行程，所以唯独小窗能体验到
        // 加速度（问题 4「加速度区域在屏幕之外」）。
        //
        // 改成按实际可推距离算分母：屏幕内推到最边就满速，还算得下 2.5 倍带深时才用固定值。
        // 下限夹到一倍带深，避免边距极小时分母过小、带内前几像素就冲到满速（变成一碰就飞）。
        val accelSpan = if (forward) {
            val reachable = height - 1f - (visibleBottom - zone)
            reachable.coerceIn(zone.toFloat(), zone * selectAutoAccelSpanRatio)
        } else {
            val reachable = top + zone.toFloat()
            reachable.coerceIn(zone.toFloat(), zone * selectAutoAccelSpanRatio)
        }
        val ratio = (depth / accelSpan).coerceIn(0f, 1f)
        selectAutoScrollSpeed = selectAutoScrollMinSpeed +
            (selectAutoScrollMaxSpeed - selectAutoScrollMinSpeed) * ratio * ratio
        startSelectAutoScroll()
    }

    private fun startSelectAutoScroll() {
        if (selectAutoScrollRunning) return
        selectAutoScrollRunning = true
        selectAutoScrollOffset = 0f
        selectAutoScrollLastTime = SystemClock.uptimeMillis()
        postOnAnimation(selectAutoScrollRunnable)
    }

    private fun stopSelectAutoScroll() {
        if (!selectAutoScrollRunning) return
        selectAutoScrollRunning = false
        removeCallbacks(selectAutoScrollRunnable)
    }

    /**
     * 连续滚动：每帧按速度滚动一点，端点始终吸附在边缘，内容滑过时选区自然延伸
     */
    private val selectAutoScrollRunnable = object : Runnable {
        override fun run() {
            if (!selectAutoScrollRunning) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - selectAutoScrollLastTime).coerceAtMost(64L)
            selectAutoScrollLastTime = now
            selectAutoScrollOffset += selectAutoScrollSpeed * dt / 1000f
            val delta = selectAutoScrollOffset.toInt()
            if (delta > 0) {
                selectAutoScrollOffset -= delta
                // 向下滚动时 pageOffset 变小，跨页由 scroll() 内部换页并平移选区
                scroll(if (selectAutoScrollForward) -delta else delta)
                moveSelectEndpointToEdge(lastSelectTouchY, selectAutoScrollForward)
            }
            postOnAnimation(this)
        }
    }

    /**
     * 选择端点的锚点（本视图坐标）
     * x 取选区边界、y 取端点所在行的中线，和手柄落点一致；
     * 放大镜按这个点取景，气泡里看到的选中状态才能和实际选区严格对上（不能按手指落点取景）
     *
     * @param textPos 端点位置
     * @param startPoint 是否选择起点
     */
    fun getSelectEndpointAnchor(textPos: TextPos, startPoint: Boolean): PointF {
        val page = relativePage(textPos.relativePagePos)
        val line = page.getLine(textPos.lineIndex)
        // 与 selectStart/EndMoveIndex 共用同一套越界语义：
        // 这里若继续用 getColumn(-1)（getOrElse 返回最后一个字符）会同样瞬移到行尾，
        // 而放大镜就会出现「取景在行尾、高亮在行首」的错位。
        val x = columnEdgeX(line, textPos.columnIndex, useEnd = !startPoint)
        val offset = relativeOffset(textPos.relativePagePos)
        return PointF(
            // 空档已含在列坐标里，端点锚点直接用列边界，不必再补 spacerWidth
            x,
            (line.lineTop + line.lineBottom) / 2f + offset,
        )
    }

    /**
     * 页窗口整体位移后同步选区两端的位置，让锚点仍指向原来那段文字
     * @param offset 选区相对位置需要叠加的位移（翻到下一页为 -1，翻到上一页为 1）
     */
    private fun shiftSelectPage(offset: Int) {
        if (offset == 0) return
        if (selectStart.isSelected()) {
            selectStart.relativePagePos += offset
        }
        if (selectEnd.isSelected()) {
            selectEnd.relativePagePos += offset
        }
        callBack.onSelectPageShift(offset)
        upSelectChars()
    }

    /**
     * 手指落在内容区外时，把坐标夹回**可视区的上下边界**，保证端点能解析到文字
     *
     * 这里只能夹到「屏幕上的可视边界」，**不能夹到当前页的首/末行**。
     *
     * 旧实现向下取 `min(y, 当前页最后一行 lineBottom) - 1`：滚动模式下 `pageOffset`
     * 每一帧都在减小，当前页最后一行会从屏幕底部一路往上滑出屏幕，端点就跟着往上跑
     * —— 用户看到的就是「框不跟手，往下拖时框自己往上走，直到整页划出屏幕、换页那一
     * 瞬间才跳回手指边」（问题 3）。换页后 `textPage` 换成新的页，末行又回到屏幕下部，
     * 于是重复同一个循环。
     *
     * 向上分支的 `max(y, 当前页第一行 lineTop)` 是同一处错误的镜像：滚动翻到上一页的
     * 后半程，第一行从屏幕顶部往下走，端点同样会脱手。
     *
     * 端点要跟手，就必须钉在「手指所停的那条可视边界」上，与内容滚到哪里无关。
     * 屏幕底边/顶部之下通常是下一屏或上一屏的内容（`relativePage(1)` / `relativePage(-1)`），
     * [touchRough] 会自己跨页吸附到覆盖该 y 的那一行，因此夹到可视边界不会丢端点。
     */
    private fun clampSelectY(y: Float, forward: Boolean): Float {
        return if (forward) {
            min(y, (ChapterProvider.visibleBottom - 1f).coerceAtLeast(ChapterProvider.paddingTop + 1f))
        } else {
            max(y, (ChapterProvider.paddingTop + 1f).coerceAtMost(ChapterProvider.visibleBottom - 1f))
        }
    }

    /**
     * 触碰位置信息
     * @param touched 回调
     */
    private fun touch(
        x: Float,
        y: Float,
        touched: (
            relativeOffset: Float,
            textPos: TextPos,
            textPage: TextPage,
            textLine: TextLine,
            column: BaseColumn
        ) -> Unit
    ) {
        if (!visibleRect.contains(x, y)) return
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) return
                if (relativeOffset >= ChapterProvider.visibleHeight) return
            }
            val textPage = relativePage(relativePos)
            for ((lineIndex, textLine) in textPage.lines.withIndex()) {
                // 备注气泡的空档已经由排版期让出（列坐标含它），直接用视图 x 命中即可
                if (textLine.isTouch(x, y, relativeOffset)) {
                    for ((charIndex, textColumn) in textLine.columns.withIndex()) {
                        if (textColumn.isTouch(x)) {
                            touched.invoke(
                                relativeOffset,
                                TextPos(relativePos, lineIndex, charIndex),
                                textPage, textLine, textColumn
                            )
                            return
                        }
                    }
                    return
                }
            }
        }
    }

    /**
     * 触碰位置信息
     * 文本选择专用
     *
     * 手指落在行间空隙或内容区上下边缘之外时，就近吸附到 y 上方最近的一行，
     * 保证拖动选择端点时手柄始终跟着手指走（跨页选择顶到边缘也不会丢失端点）。
     * @param touched 回调
     */
    private fun touchRough(
        x: Float,
        y: Float,
        touched: (
            relativeOffset: Float,
            textPos: TextPos,
            textPage: TextPage,
            textLine: TextLine,
            column: BaseColumn
        ) -> Unit
    ) {
        var relativeOffset: Float
        // 手指落在行间空隙里时要吸附到「更近」的那一行。
        //
        // 旧实现只记 y 上方最近的一行（`lineTop <= y` 的最后一个），于是只要手指落在
        // 行距留出的空档里就一律吸到上一行 —— 这正是 #19-2「选中文字的框不跟手、停在
        // 上面」的直接原因（往上挪一像素命中下一行时框又跳下去，观感就是「不跟手」）。
        // 现在上下各留一个候选，最后按距离取近的。
        var prevPos = -1
        var prevLine = -1
        var prevOffset = 0f
        var prevDist = Float.MAX_VALUE
        var nextPos = -1
        var nextLine = -1
        var nextOffset = 0f
        var nextDist = Float.MAX_VALUE
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) break
                if (relativeOffset >= ChapterProvider.visibleHeight) break
            }
            val textPage = relativePage(relativePos)
            for (lineIndex in textPage.lines.indices) {
                val textLine = textPage.getLine(lineIndex)
                if (textLine.isTouchY(y, relativeOffset)) {
                    touchRoughOnLine(
                        x, relativePos, relativeOffset, textPage, lineIndex, textLine, touched
                    )
                    return
                }
                val lineTop = textLine.lineTop + relativeOffset
                val lineBottom = textLine.lineBottom + relativeOffset
                if (lineBottom <= y) {
                    val dist = y - lineBottom
                    if (dist < prevDist) {
                        prevDist = dist
                        prevPos = relativePos
                        prevLine = lineIndex
                        prevOffset = relativeOffset
                    }
                } else if (lineTop >= y) {
                    val dist = lineTop - y
                    if (dist < nextDist) {
                        nextDist = dist
                        nextPos = relativePos
                        nextLine = lineIndex
                        nextOffset = relativeOffset
                    }
                }
            }
        }
        val pickPos: Int
        val pickLine: Int
        val pickOffset: Float
        when {
            prevPos < 0 -> {
                pickPos = nextPos
                pickLine = nextLine
                pickOffset = nextOffset
            }

            nextPos < 0 -> {
                pickPos = prevPos
                pickLine = prevLine
                pickOffset = prevOffset
            }

            prevDist <= nextDist -> {
                pickPos = prevPos
                pickLine = prevLine
                pickOffset = prevOffset
            }

            else -> {
                pickPos = nextPos
                pickLine = nextLine
                pickOffset = nextOffset
            }
        }
        if (pickPos < 0) return
        val pickPage = relativePage(pickPos)
        touchRoughOnLine(
            x,
            pickPos,
            pickOffset,
            pickPage,
            pickLine,
            pickPage.getLine(pickLine),
            touched
        )
    }

    /**
     * 解析行内触摸到的列并回调
     */
    private fun touchRoughOnLine(
        x: Float,
        relativePos: Int,
        relativeOffset: Float,
        textPage: TextPage,
        lineIndex: Int,
        textLine: TextLine,
        touched: (
            relativeOffset: Float,
            textPos: TextPos,
            textPage: TextPage,
            textLine: TextLine,
            column: BaseColumn
        ) -> Unit
    ) {
        if (textPage.doublePage) {
            val halfWidth = width / 2
            if (textLine.isLeftLine && x > halfWidth) {
                return
            }
            if (!textLine.isLeftLine && x < halfWidth) {
                return
            }
        }
        val columns = textLine.columns
        if (columns.isEmpty()) return
        // 备注气泡占用的空档现在是排版产物（列坐标里已经含它），不再需要在命中/取景
        // 两侧做坐标换算。旧实现要在这里把视图 x 减掉 spacerWidth 才点得准，
        // 正是「绘制期让位」留下的后遗症；改到排版期让位后这套换算整体作废。
        for (charIndex in columns.indices) {
            val textColumn = columns[charIndex]
            if (textColumn.isTouch(x)) {
                touched.invoke(
                    relativeOffset,
                    TextPos(relativePos, lineIndex, charIndex),
                    textPage, textLine, textColumn
                )
                return
            }
        }
        val isLast = columns.first().start < x
        val charIndex = if (isLast) columns.lastIndex + 1 else -1
        val textColumn = if (isLast) columns.last() else columns.first()
        touched.invoke(
            relativeOffset,
            TextPos(relativePos, lineIndex, charIndex),
            textPage, textLine, textColumn
        )
    }

    fun getCurVisiblePage(): TextPage {
        val visiblePage = TextPage()
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) break
                if (relativeOffset >= ChapterProvider.visibleHeight) break
            }
            val textPage = relativePage(relativePos)
            val lines = textPage.lines
            for (i in lines.indices) {
                val textLine = lines[i]
                if (textLine.isVisible(relativeOffset)) {
                    val visibleLine = textLine.copy().apply {
                        lineTop += relativeOffset
                        lineBottom += relativeOffset
                    }
                    visiblePage.addLine(visibleLine)
                }
            }
        }
        return visiblePage
    }

    fun getReadAloudPos(): Pair<Int, TextLine>? {
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) break
                if (relativeOffset >= ChapterProvider.visibleHeight) break
            }
            val textPage = relativePage(relativePos)
            val lines = textPage.lines
            for (i in lines.indices) {
                val textLine = lines[i]
                if (textLine.isVisible(relativeOffset)) {
                    val visibleLine = textLine.copy().apply {
                        lineTop += relativeOffset
                        lineBottom += relativeOffset
                    }
                    return textPage.chapterIndex to visibleLine
                }
            }
        }
        return null
    }

    /**
     * 选择开始文字
     */
    fun selectStartMoveIndex(
        relativePagePos: Int,
        lineIndex: Int,
        charIndex: Int,
    ) {
        selectStart.relativePagePos = relativePagePos
        selectStart.lineIndex = lineIndex
        selectStart.columnIndex = max(0, charIndex)
        val textLine = relativePage(relativePagePos).getLine(lineIndex)
        upSelectedStart(
            columnEdgeX(textLine, charIndex, useEnd = false),
            textLine.lineBottom + relativeOffset(relativePagePos),
            textLine.lineTop + relativeOffset(relativePagePos)
        )
        upSelectChars()
    }

    fun selectStartMoveIndex(textPos: TextPos) = textPos.run {
        selectStartMoveIndex(relativePagePos, lineIndex, columnIndex)
    }

    /**
     * 选择结束文字
     */
    fun selectEndMoveIndex(
        relativePage: Int,
        lineIndex: Int,
        charIndex: Int,
    ) {
        selectEnd.relativePagePos = relativePage
        selectEnd.lineIndex = lineIndex
        val textLine = relativePage(relativePage).getLine(lineIndex)
        // 只保留上界，**不设下界**：-1 在这里是合法且必须保留的语义。
        //   · touchRoughOnLine 手指落在行首左侧时回调 -1；
        //   · ReadView.selectText 反向拖动时显式传 initialTextPos.columnIndex - 1。
        // 两者都表示「选区在本行第一个字符之前结束」。upSelectChars 里本行第 0 列的
        // compareEnd 会算成 +1（0 > -1）而不选中，正好是「本行不选」的预期结果；
        // 若夹成 0，则会连带把本行第一个字也选进去，多选一个字符。
        selectEnd.columnIndex = min(charIndex, textLine.columns.lastIndex)
        upSelectedEnd(
            columnEdgeX(textLine, charIndex, useEnd = true),
            textLine.lineBottom + relativeOffset(relativePage),
            textLine.lineTop + relativeOffset(relativePage)
        )
        upSelectChars()
    }

    fun selectEndMoveIndex(textPos: TextPos) = textPos.run {
        selectEndMoveIndex(relativePagePos, lineIndex, columnIndex)
    }

    /**
     * 端点手柄应落到的 x 坐标（页面绝对坐标）。
     *
     * 规则只有一条：**端点永远停在它紧邻的那个字符边界上**，不能因为索引越界就翻到
     * 行首或行尾。
     *
     * 旧实现在两处按 `charIndex` 与 `columns.size` 的关系来回倒：
     * - 起点写 `if (charIndex < size) start else end`；
     * - 终点写 `if (charIndex > -1) end else start`。
     *
     * `touchRoughOnLine` 在手指落到最后一个字符右边时会回调 `charIndex = lastIndex + 1`
     * （表示「选到这里为止」），此时起点分支的 `charIndex < size` 恰好不成立而取到
     * `end`——那是对的；但终点分支 `charIndex > -1` 恒真，也取 `end`，同样对。
     * 真正的坑在反向：手指落到第一个字符左边时回调 `charIndex = -1`，起点分支
     * `-1 < size` 成立，于是取 `getColumn(-1)` 的 `start`；而 `getColumn` 对越界索引
     * 用的是 `getOrElse` → **返回最后一个字符**，于是端点从行首"瞬移"到行尾。
     *
     * 这一跳在往上拖时几乎察觉不到（拖到行首本来就该停住），但往下拖时手指刚离开
     * 上一行、还在行间的空隙里，端点就被 `touchRough` 吸附到下一行的行首，再被
     * `getColumn(-1)` 甩到行尾，观感就是「框不跟手」（问题 #6 向下明显）。
     *
     * 现在越界一律夹到合法范围再取，语义线性、不跳。
     */
    private fun columnEdgeX(textLine: TextLine, charIndex: Int, useEnd: Boolean): Float {
        val columns = textLine.columns
        if (columns.isEmpty()) return textLine.lineStart
        // 右越界（手指在行尾右侧）：端点贴行尾
        if (charIndex > columns.lastIndex) return columns.last().end
        // 左越界（手指在行首左侧）：端点贴行首
        if (charIndex < 0) return columns.first().start
        val column = columns[charIndex]
        return if (useEnd) column.end else column.start
    }

    private fun upSelectChars() {
        if (!selectStart.isSelected() && !selectEnd.isSelected()) {
            return
        }
        val last = if (callBack.isScroll) 2 else 0
        val textPos = TextPos(0, 0, 0)
        for (relativePos in 0..last) {
            textPos.relativePagePos = relativePos
            val textPage = relativePage(relativePos)
            for ((lineIndex, textLine) in textPage.lines.withIndex()) {
                textPos.lineIndex = lineIndex
                for ((charIndex, column) in textLine.columns.withIndex()) {
                    textPos.columnIndex = charIndex
                    if (column is TextBaseColumn) {
                        val compareStart = textPos.compare(selectStart)
                        val compareEnd = textPos.compare(selectEnd)
                        column.selected = compareStart >= 0 && compareEnd <= 0
                        column.isSearchResult =
                            column.selected && callBack.isSelectingSearchResult
                        column.isCurrentSearchResult = column.isSearchResult
                        if (column.isSearchResult) {
                            textPage.searchResult.add(column)
                        }
                    }
                }
            }
        }
        postInvalidate()
    }

    private fun upSelectedStart(x: Float, y: Float, top: Float) {
        callBack.run {
            upSelectedStart(x + imgBgPaddingStart, y + headerHeight, top + headerHeight)
        }
    }

    private fun upSelectedEnd(x: Float, y: Float, top: Float) {
        callBack.run {
            upSelectedEnd(x + imgBgPaddingStart, y + headerHeight, top + headerHeight)
        }
    }

    fun resetReverseCursor() {
        reverseStartCursor = false
        reverseEndCursor = false
    }

    fun cancelSelect(clearSearchResult: Boolean = false) {
        val windowEnd = if (callBack.isScroll) 2 else 0
        // 跨页选择时选区两端可能落在当前页窗口之外，按选区范围清理，避免旧页残留选中态
        val from = if (selectStart.isSelected()) min(selectStart.relativePagePos, 0) else 0
        val to = if (selectEnd.isSelected()) max(selectEnd.relativePagePos, windowEnd) else windowEnd
        for (relativePos in from..to) {
            val textPage = relativePage(relativePos)
            textPage.lines.forEach { textLine ->
                textLine.columns.forEach {
                    if (it is TextBaseColumn) {
                        it.selected = false
                        if (clearSearchResult) {
                            it.isSearchResult = false
                            it.isCurrentSearchResult = false
                            textPage.searchResult.remove(it)
                        }
                    }
                }
            }
        }
        selectStart.reset()
        selectEnd.reset()
        cancelSelectAutoPage()
        postInvalidate()
        callBack.onCancelSelect()
    }

    fun getSelectedText(): String {
        val textPos = TextPos(0, 0, 0)
        val builder = StringBuilder()
        for (relativePos in selectStart.relativePagePos..selectEnd.relativePagePos) {
            val textPage = relativePage(relativePos)
            textPos.relativePagePos = relativePos
            textPage.lines.forEachIndexed { lineIndex, textLine ->
                textPos.lineIndex = lineIndex
                textLine.columns.forEachIndexed { charIndex, column ->
                    textPos.columnIndex = charIndex
                    val compareStart = textPos.compare(selectStart)
                    val compareEnd = textPos.compare(selectEnd)
                    if (column is TextBaseColumn) {
                        when {
                            compareStart == -1 -> if (
                                selectStart.columnIndex == textLine.columns.size
                                && charIndex == textLine.columns.lastIndex
                            ) {
                                builder.append("\n")
                            }

                            compareEnd == 1 -> if (selectEnd.columnIndex == -1 && charIndex == 0) {
                                builder.append("\n")
                            }

                            compareStart >= 0 && compareEnd <= 0 -> {
                                builder.append(column.charData)
                                if (
                                    textLine.isParagraphEnd
                                    && charIndex == textLine.columns.lastIndex
                                    && compareEnd != 0
                                ) {
                                    builder.append("\n")
                                }
                            }
                        }
                    }
                }
            }
        }
        return builder.toString()
    }

    fun createBookmark(): Bookmark? {
        val page = relativePage(selectStart.relativePagePos)
        page.getTextChapter().let { chapter ->
            ReadBook.book?.let { book ->
                return book.createBookMark().apply {
                    chapterIndex = page.chapterIndex
                    chapterPos = chapter.getReadLength(page.index) +
                            page.getPosByLineColumn(selectStart.lineIndex, selectStart.columnIndex)
                    chapterName = chapter.title
                    bookText = getSelectedText()
                    // 选区两端都有效、且终点确实在起点之后，才升级成「文字高亮」。
                    // 否则保持位置书签语义（bookmarkType 默认 0）：脏区间存进去
                    // 排版层会跳过（见 Bookmark.isTextHighlight），但导出 JSON 里会多出无意义字段。
                    val startPos = chapterPosOfTextPos(selectStart, exclusive = false)
                    val endPos = chapterPosOfTextPos(selectEnd, exclusive = true)
                    if (startPos != null && endPos != null && endPos > startPos) {
                        bookmarkType = Bookmark.TYPE_TEXT_HIGHLIGHT
                        chapterPos = startPos
                        // 终点单独取页：跨页选择时终点可能落在别的页，甚至上一章/下一章，
                        // 用它自己那一页的章节与页偏移算才不会串味（渲染侧按章分别裁切）
                        endChapterIndex = relativePage(selectEnd.relativePagePos).chapterIndex
                        endChapterPos = endPos
                        highlightStyle = Bookmark.STYLE_BACKGROUND
                        highlightColor = Bookmark.DEFAULT_HIGHLIGHT_COLOR
                    }
                }
            }
        }
        return null
    }

    /**
     * 把一个选区端点换算成「章节绝对偏移」，与 [TextLine.chapterPosition] 同坐标系。
     *
     * 端点的 `relativePagePos` 是相对当前页的偏移，可以为负（往前跨页选择），
     * 所以要先解析到那一页，再用该页自己的 `getReadLength(index)` 作基准。
     *
     * @param exclusive 结束端点传 true：`selectEnd.columnIndex` 指向的是**最后一个选中列**
     *                  （见 [getSelectedText] 的 `compareEnd <= 0` 判定），左闭右开的右端要 +1。
     * @return 端点无效或页面没有行时返回 null，调用方按位置书签处理
     */
    private fun chapterPosOfTextPos(pos: TextPos, exclusive: Boolean): Int? {
        if (!pos.isSelected()) return null
        val page = relativePage(pos.relativePagePos)
        if (page.lineSize == 0) return null
        val lineIndex = pos.lineIndex.coerceIn(0, page.lineSize - 1)
        val line = page.getLine(lineIndex)
        // getPosByLineColumn 内部是 columns[index] 硬取下标，选到行尾时 +1 会越界，
        // 这里先夹到 columns.size（等于「累加完整行」，语义正好是右端）
        val columnIndex = (if (exclusive) pos.columnIndex + 1 else pos.columnIndex)
            .coerceIn(0, line.columns.size)
        return page.getTextChapter().getReadLength(page.index) +
                page.getPosByLineColumn(lineIndex, columnIndex)
    }

    /**
     * 相对当前页的绘制偏移
     * 支持章节内任意相对页（跨页选择时锚点会落在当前页窗口之外）
     */
    private fun relativeOffset(relativePos: Int): Float {
        return when {
            relativePos == 0 -> pageOffset.toFloat()
            relativePos > 0 -> {
                var offset = pageOffset.toFloat()
                for (pos in 0 until relativePos) {
                    offset += relativePage(pos).height
                }
                offset
            }

            else -> {
                var offset = pageOffset.toFloat()
                for (pos in -1 downTo relativePos) {
                    offset -= relativePage(pos).height
                }
                offset
            }
        }
    }

    /**
     * 获取相对当前页的页面
     * 0/1/2 走页工厂（含跨章兜底），更远的相对页直接取本章对应的页，
     * 取不到时给空页，避免跨页选择时越界崩溃
     */
    fun relativePage(relativePos: Int): TextPage {
        return when (relativePos) {
            0 -> textPage
            1 -> pageFactory.nextPage
            2 -> pageFactory.nextPlusPage
            -1 -> pageFactory.prevPage
            else -> textPage.getTextChapter().getPage(textPage.index + relativePos) ?: emptyPage
        }
    }

    fun setAutoPager(autoPager: AutoPager?) {
        this.autoPager = autoPager
    }

    fun setIsScroll(value: Boolean) {
        isScroll = value
    }

    override fun canScrollVertically(direction: Int): Boolean {
        return callBack.isScroll && pageFactory.hasNext()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                longScreenshot = true
                scrollY = 0
            }

            MotionEvent.ACTION_UP -> {
                longScreenshot = false
                scrollY = 0
            }
        }
        return callBack.onLongScreenshotTouchEvent(event)
    }

    companion object {
        private val renderThread by lazy {
            Executors.newSingleThreadExecutor {
                Thread(it, "TextPageRender")
            }
        }
        private val cursorWidth = 24.dpToPx()

        /**
         * 滚动模式跨页选择的预触发带宽度（px）。
         *
         * 进带即开始滚，没有延迟闸门，手感上「带子多深」直接决定误触率。取 48dp，
         * 约正文两三行高，比系统手势区（16~24dp）深，手指在内侧也能带出来。
         */
        private val selectAutoScrollEdgeZone = 48.dpToPx()

        /**
         * 滚动模式跨页选择的自动滚动速度：带内下限与加速到顶后的上限（px/秒）。
         *
         * 中间按平方曲线过渡，行程见 [selectAutoAccelSpanRatio]。
         */
        private const val selectAutoScrollMinSpeed = 160f
        private const val selectAutoScrollMaxSpeed = 700f

        /**
         * 从「刚进预触发带」到「加速到顶」要走多少倍带深。
         *
         * 2.5 倍 ≈ 120dp：正好是「把带子推穿、再往外顶一掌」的距离，
         * 常态拖动很少顶满，想要快才需要明显外推。
         */
        private const val selectAutoAccelSpanRatio = 2.5f

        /** 相对页越界时的只读占位空页 */
        private val emptyPage = TextPage()
    }

    interface CallBack {
        val headerHeight: Int
        val imgBgPaddingStart: Int
        val pageFactory: TextPageFactory
        val pageDelegate: PageDelegate?
        val isScroll: Boolean
        var isSelectingSearchResult: Boolean
        fun upSelectedStart(x: Float, y: Float, top: Float)
        fun upSelectedEnd(x: Float, y: Float, top: Float)
        fun onSelectPageShift(offset: Int)
        fun onImageLongPress(x: Float, y: Float, src: String)
        fun onCancelSelect()
        fun onLongScreenshotTouchEvent(event: MotionEvent): Boolean
        fun oldClickImg(src: String): Boolean
        fun clickImg(click: String, src: String)

        /**
         * 点击了正文里的段评气泡。
         *
         * 有离线快照时宿主应直接打开快照；没有就退回书源原有的 click 执行链
         * （等价于用户点了一下气泡）。**两条路对用户是一件事**，所以宿主必须在
         * 同一个回调里决定，不能让视图层自己判断有没有快照——视图层拿不到书与章节。
         *
         * @param reviewKey 书源给的 click 脚本原文（如 `showcmt("book","item","12")`），
         * 取自 [ImageColumn.reviewKey]。**不是气泡的 src**：src 被气泡协议改写后只剩
         * 「几条评论」这点信息，同章两段条数相同时会完全相同，无法用作身份。
         * 这个字符串在这里有两个用途——查快照时的 `buttonSrc`，以及查不到时的兜底执行脚本。
         */
        fun onClickReview(reviewKey: String)

        /**
         * 点击了阅读页上的书签（已有划线，或划线末端的备注标识）。
         *
         * 宿主负责弹出该条书签的操作界面。实现方必须保证不触发查库：
         * 传进来的 [bookmark] 是排版期已经解析好的内存对象，
         * 排版后书签被删的情况调用方已过滤过。
         *
         * @param x 点击位置 X（**视图坐标**，未减 imgBgPaddingStart，宿主拿去锚定菜单）
         * @param y 点击位置 Y（**视图坐标**，未减 headerHeight）
         *
         * 坐标刻意在这里就还原成视图坐标：菜单锚点与 [upSelectedStart] 的口径一致
         * （那里也是 `x + imgBgPaddingStart` / `y + headerHeight`），宿主不需要知道
         * 这两个内边距的存在。
         */
        fun onClickBookmark(bookmark: Bookmark, x: Float, y: Float)
    }
}
