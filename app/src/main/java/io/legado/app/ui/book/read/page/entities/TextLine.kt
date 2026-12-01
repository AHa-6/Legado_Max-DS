package io.legado.app.ui.book.read.page.entities

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.text.TextPaint
import androidx.annotation.Keep
import androidx.core.graphics.drawable.DrawableCompat
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.PaintPool
import io.legado.app.help.book.isImage
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextPage.Companion.emptyTextPage
import io.legado.app.ui.book.read.config.highlight.HighlightRule
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.canvasrecorder.recordIfNeededThenDraw
import io.legado.app.utils.dpToPx
import splitties.init.appCtx
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 行信息
 */
@Keep
@Suppress("unused", "MemberVisibilityCanBePrivate")
data class TextLine(
    var text: String = "",
    private val textColumns: ArrayList<BaseColumn> = arrayListOf(),
    var lineTop: Float = 0f,
    var lineBase: Float = 0f,
    var lineBottom: Float = 0f,
    var indentWidth: Float = 0f,
    var paragraphNum: Int = 0,
    var chapterPosition: Int = 0,
    var pagePosition: Int = 0,
    val isTitle: Boolean = false,
    var isParagraphEnd: Boolean = false,
    var isImage: Boolean = false,
    var isHtml: Boolean = false,
    var startX: Float = 0f,
    var indentSize: Int = 0,
    var extraLetterSpacing: Float = 0f,
    var extraLetterSpacingOffsetX: Float = 0f,
    var wordSpacing: Float = 0f,
    var exceed: Boolean = false,
    var onlyTextColumn: Boolean = true,
) {

    val columns: List<BaseColumn> get() = textColumns
    val charSize: Int get() = text.length
    val lineStart: Float get() = textColumns.firstOrNull()?.start ?: 0f
    val lineEnd: Float get() = textColumns.lastOrNull()?.end ?: 0f
    val chapterIndices: IntRange get() = chapterPosition..chapterPosition + charSize
    val height: Float inline get() = lineBottom - lineTop
    // 规则下划线和背景外扩允许越出行盒，裁切交给页面视口。
    val canvasRecorder = CanvasRecorderFactory.create(clipToBounds = false)
    var searchResultColumnCount = 0
    var hasAnimatedColumn = false
    var isReadAloud: Boolean = false
        set(value) {
            if (field != value) {
                invalidate()
            }
            if (value) {
                textPage.hasReadAloudSpan = true
            }
            field = value
        }
    var textPage: TextPage = emptyTextPage
    var isLeftLine = true

    /**
     * 本行挂的「划线带备注」标识，没有备注时为 null。
     *
     * 一条高亮只在它**真正结束**的那一行带标识（见 BookmarkNoteMark 的类注释），
     * 因此本字段是单个而不是列表：同一行上多个备注各占一个三角时，
     * 三角会挤在一起谁也点不准，反而更糟；真出现时取最后一个，
     * 备注内容仍可从「所有书签」页访问。
     *
     * 由 TextChapterLayout 在排版期写好；绘制与点击命中共用这一份坐标。
     */
    var noteMark: BookmarkNoteMark? = null

    /**
     * 本行实际使用的文字画笔：宽度/高度/字体度量按它量，绘制也按它画，两者必须同源。
     *
     * 由 setTypeText 在创建行时写入（标题分段后的次行放缩放后的画笔）。
     * 为 null 时按 isTitle 回退到 ChapterProvider 的首行标题/正文共享画笔，
     * 图片行、HTML 行等不经 setTypeText 创建的行不受影响。
     *
     * 曾经的坑：绘制层只按 isTitle 取 ChapterProvider.titlePaint，次行量的是次行字号、
     * 画的是首行字号，表现为「调次行缩放时字号不变、只有行距/字距在动」。
     */
    var lineTextPaint: TextPaint? = null

    /**
     * 是否是「分段后的标题」行：这些行之间用独立的标题行距（不跟随正文行距），
     * 九宫格背景的上下撑开量也要按标题行距算，否则背景会按正文行距撑开、与文字行距不一致。
     */
    var useTitleLineSpacing: Boolean = false

    /**
     * 向行中添加文本列
     */
    fun addColumn(column: BaseColumn) {
        if (column !is TextColumn) {
            onlyTextColumn = false
        }
        if (column is ImageColumn && column.isAnimated) {
            hasAnimatedColumn = true
        }
        column.textLine = this
        textColumns.add(column)
    }

    /**
     * 向行中批量添加文本列
     */
    fun addColumns(columns: Collection<BaseColumn>) {
        onlyTextColumn = false
        columns.forEach { column ->
            if (column is ImageColumn && column.isAnimated) {
                hasAnimatedColumn = true
            }
            column.textLine = this
        }
        textColumns.addAll(columns)
    }

    /**
     * 获取指定位置的文本列，越界时返回最后一个
     * FIXED: 修复了当 textColumns 为空时调用 last() 导致的 NoSuchElementException
     * 同时修正了空列占位对象的构造函数参数，确保编译通过。
     */
    fun getColumn(index: Int): BaseColumn = textColumns.getOrElse(index) {
        textColumns.lastOrNull() ?: TextColumn(0f, 0f, "")
    }

    /**
     * 从后向前获取指定位置的文本列
     */
    fun getColumnReverseAt(index: Int, offset: Int = 0): BaseColumn = textColumns[textColumns.lastIndex - offset - index]

    /**
     * 获取行内文本列数量
     */
    fun getColumnsCount(): Int = textColumns.size

    /**
     * 更新行的顶部、底部和基线位置
     */
    fun upTopBottom(durY: Float, textHeight: Float, fontMetrics: Paint.FontMetrics) {
        lineTop = ChapterProvider.paddingTop + durY
        lineBottom = lineTop + textHeight
        lineBase = lineBottom - fontMetrics.descent
    }

    /**
     * 判断触摸坐标是否在当前行范围内
     */
    fun isTouch(x: Float, y: Float, relativeOffset: Float): Boolean = y > lineTop + relativeOffset &&
        y < lineBottom + relativeOffset &&
        x >= lineStart &&
        x <= lineEnd + 20.dpToPx()

    /**
     * 判断触摸Y坐标是否在当前行范围内
     */
    fun isTouchY(y: Float, relativeOffset: Float): Boolean = y > lineTop + relativeOffset &&
        y < lineBottom + relativeOffset

    /**
     * 判断行是否在可视区域内
     */
    fun isVisible(relativeOffset: Float): Boolean {
        val top = lineTop + relativeOffset
        val bottom = lineBottom + relativeOffset
        val width = bottom - top
        val visibleTop = ChapterProvider.paddingTop
        val visibleBottom = ChapterProvider.visibleBottom
        val visible = when {
            // 完全可视
            top >= visibleTop && bottom <= visibleBottom -> true
            top <= visibleTop && bottom >= visibleBottom -> true
            // 上方第一行部分可视
            top < visibleTop && bottom > visibleTop && bottom < visibleBottom -> {
                if (isImage) {
                    true
                } else {
                    val visibleRate = (bottom - visibleTop) / width
                    visibleRate > 0.6
                }
            }
            // 下方第一行部分可视
            top > visibleTop && top < visibleBottom && bottom > visibleBottom -> {
                if (isImage) {
                    true
                } else {
                    val visibleRate = (visibleBottom - top) / width
                    visibleRate > 0.6
                }
            }
            // 不可视
            else -> false
        }
        return visible
    }

    /** 绘制正文和装饰；备注标识由 TextPage 在正文之后单独叠加。 */
    fun draw(view: ContentTextView, canvas: Canvas) {
        if (AppConfig.optimizeRender && !hasAnimatedColumn) {
            val recordingHeight = if (canvasRecorder.needRecord()) {
                ceil(getRenderBottom() - lineTop).toInt()
            } else canvasRecorder.height
            canvasRecorder.recordIfNeededThenDraw(canvas, view.width, recordingHeight) {
                drawTextLine(view, this)
            }
        } else {
            drawTextLine(view, canvas)
        }
    }

    /**
     * 正文装饰所需的页面底边。规则偏移、线宽及双线/波浪/SVG 都可能越出行盒，
     * 行录制与整页录制使用同一边界，避免末行在任一层缓存被截断。
     */
    fun getRenderBottom(): Float {
        var bottom = height
        if (!isImage) {
            for (column in columns) {
                val textColumn = column as? TextBaseColumn ?: continue
                val width = textColumn.underlineWidth.dpToPx()
                val y = height + textColumn.underlineOffset.dpToPx()
                val ruleBottom = when (textColumn.underlineMode) {
                    1, 2 -> y + width / 2f
                    3 -> y + waveAmplitude + width / 2f
                    4 -> y + doubleLineGap + width * 1.5f
                    5 -> {
                        val path = io.legado.app.ui.book.read.config.SvgPathParser.parse(textColumn.underlineSvgPath)
                        if (path == null) height else {
                            val bounds = RectF()
                            @Suppress("DEPRECATION")
                            path.computeBounds(bounds, false)
                            // drawSvgPath copies contentPaint, then strokes the path after an X-only
                            // canvas scale. A MITER join can extend farther than half the stroke width;
                            // its miter length is bounded by strokeMiter times the half-width. Y is
                            // unscaled, so this remains a conservative local-space vertical bound.
                            val contentPaint = ChapterProvider.contentPaint
                            val miterLimit = if (contentPaint.strokeJoin == Paint.Join.MITER) {
                                maxOf(1f, contentPaint.strokeMiter)
                            } else {
                                1f
                            }
                            y - 50f + bounds.bottom + width * miterLimit / 2f
                        }
                    }
                    8 -> height + 1.dpToPx() + width / 2f
                    else -> height
                }
                bottom = maxOf(bottom, ruleBottom)
                val bookmarkY = height - bookmarkUnderlineInset
                val bookmarkBottom = when (textColumn.bookmarkUnderlineMode) {
                    0 -> height
                    Bookmark.STYLE_WAVY_UNDERLINE -> {
                        val halfStroke = BookmarkWavyStrokeWidth.dpToPx() / 2f
                        val waveY = maxOf(
                            bookmarkY - bookmarkWaveAmplitude - halfStroke,
                            height / 3f + bookmarkWaveAmplitude,
                        )
                        waveY + bookmarkWaveAmplitude + halfStroke
                    }
                    else -> bookmarkY + textColumn.bookmarkUnderlineWidth.dpToPx() / 2f
                }
                bottom = maxOf(bottom, bookmarkBottom)
            }
            if (!isHtml && ReadBook.book?.isImage != true && ReadBookConfig.underlineMode in 1..4) {
                val config = ReadBookConfig.durConfig
                val waveExtra = if (ReadBookConfig.underlineMode == 3) waveAmplitude else 0f
                bottom = maxOf(
                    bottom,
                    height + config.underlineOffset.dpToPx() + config.underlineWidth.dpToPx() / 2f + waveExtra,
                )
            }
        }
        // 为抗锯齿边缘留一个像素，随后统一向上取整。
        return lineTop + bottom + 1f
    }

    /** 备注标识不进入行缓存，编辑备注不会改变正文缓存的裁切范围。 */
    fun drawNoteMarkOverlay(canvas: Canvas) {
        noteMark?.let { drawNoteMark(canvas, it) }
    }

    /**
     * 绘制行内文本和列内容，包含搜索高亮、墨水屏下划线、自定义下划线等
     */
    private fun drawTextLine(view: ContentTextView, canvas: Canvas) {
        drawCurrentSearchResultBackgrounds(canvas)
        // 规则背景在下、书签背景在上：书签是用户后加的，压在自动高亮之上才符合直觉，
        // 也让「规则底色 + 手划色块」这种组合两次都能看见
        drawStyledBackgrounds(canvas)
        drawStyledBackgrounds(canvas, bookmarkPass = true)
        if (checkFastDraw()) {
            fastDrawTextLine(view, canvas)
        } else {
            for (i in columns.indices) {
                columns[i].draw(view, canvas)
            }
        }

        // 墨水屏模式下的朗读和搜索下划线
        if (AppConfig.isEInkMode && (isReadAloud || searchResultColumnCount > 0)) {
            val underlinePaint = PaintPool.obtain()
            underlinePaint.set(ChapterProvider.contentPaint)
            underlinePaint.strokeWidth = einkUnderlineWidth
            val lineY = height - einkUnderlineWidth
            canvas.drawLine(lineStart + indentWidth, lineY, lineEnd, lineY, underlinePaint)
            PaintPool.recycle(underlinePaint)
        }

        // 规则下划线先画，书签线后画。两趟的 y 不同：规则线在行盒下方
        // （height + underlineOffset，默认 2dp），书签线在行盒内部（height - 1dp，
        // 见 drawBookmarkUnderlineSegment），所以「规则波浪线 + 手划波浪线」能同时看见，
        // 不会像旧实现那样两条线画在同一 y 上互相覆盖（任务 #9/#11）
        drawStyledUnderlines(canvas)
        drawStyledUnderlines(canvas, bookmarkPass = true)

        // 备注标识由 TextPage 统一叠加，不进入正文录制。

        val underlineMode = ReadBookConfig.underlineMode
        if (underlineMode == 0) return
        if (!isImage && !isHtml && ReadBook.book?.isImage != true) {
            drawUnderline(canvas, underlineMode)
        }
    }

    /**
     * 绘制行末的备注标识：一个对话气泡图标，落在划线末字符右侧的空档里。
     *
     * 空档由排版期让出（`CharStyle.noteMarkSpacer` +
     * `TextChapterLayout.applyNoteMarkSpacing`，让位量参与断行），所以气泡既不会
     * 压在字上，也不会把后文顶出画布。图标用与 NG 同一张 ic_ai_chat_suggestion：
     * 自绘折角三角在 12dp 尺度下辨识度不足，改成气泡后「这里能点开备注」一目了然。
     *
     * 颜色取正文强调色（`ReadBookConfig.textAccentColor`），与 NG 的
     * `ReadNoteMarkerStyle.color()` 同源，再压到 NOTE_MARK_ALPHA 让气泡不至于比
     * 正文更抢眼；墨水屏取正文色且不压，保持纯色边缘清晰。
     *
     * 旧实现用书签自身的高亮色，理由是「标识必须与它所属的划线同色」，
     * 但位置已经把归属讲清楚了（气泡就落在该条划线末字右侧的让位空档里），
     * 而同色反而把辨识度拉没了：高亮色多是浅黄/浅绿这类低对比色，
     * 12dp 的浅色气泡画在浅色纸底上几乎看不见——用户对旧版的评价正是
     * 「备注标识和没有一样」（主清单第 10 项）。
     */
    private fun drawNoteMark(canvas: Canvas, mark: BookmarkNoteMark) {
        val drawable = BookmarkNoteMark.markerDrawable() ?: return
        val color = if (AppConfig.isEInkMode) {
            ReadBookConfig.textColor
        } else {
            (ReadBookConfig.textAccentColor and 0x00FFFFFF) or (NOTE_MARK_ALPHA shl 24)
        }
        // 坐标必须是有限值：排版期一旦算错，宁可这一帧不画气泡，也不能让 setBounds
        // 收到 NaN/Infinity——那会让 VectorDrawable 张满整块画布，把这一行的高亮底
        // 和正文一起糊住（用户看到的「有备注的那一行高亮没了」）。
        if (!mark.left.isFinite() || !mark.top.isFinite() || !mark.size.isFinite()) return
        DrawableCompat.setTint(drawable, color)
        // 行内坐标系：y 以行盒顶部为 0，与 drawBgColorSegment 的口径一致
        drawable.setBounds(
            mark.left.toInt(),
            mark.top.toInt(),
            (mark.left + mark.size).toInt(),
            (mark.top + mark.size).toInt(),
        )
        // 气泡用的是全进程共享的 drawable 实例，而它画在行缓存之外、直接落在页面 canvas 上。
        // 三件事必须一起做，缺一个都可能把「有备注的那一行」画坏：
        //   1. save/restoreToCount —— drawable 内部若对 clip/matrix 处理不平衡，
        //      残留状态会带进后续行，整片高亮跟着消失；
        //   2. clipRect 到气泡附近 —— 即使坐标算错，也绝不允许它张满整块画布糊住正文；
        //   3. isFinite 检查（见上）—— NaN/Infinity 会让 VectorDrawable 撑满画布。
        val saveCount = canvas.save()
        canvas.clipRect(
            mark.left - mark.size,
            mark.top - mark.size,
            mark.left + mark.size * 2f,
            mark.top + mark.size * 2f,
        )
        drawable.draw(canvas)
        canvas.restoreToCount(saveCount)
    }

    /**
     * 快速绘制纯文本行，适用于优化渲染模式
     */
    @SuppressLint("NewApi")
    private fun fastDrawTextLine(view: ContentTextView, canvas: Canvas) {
        val textPaint = lineTextPaint
            ?: if (isTitle) ChapterProvider.titlePaint else ChapterProvider.contentPaint
        val textColor = if (isReadAloud) {
            ReadBookConfig.textAccentColor
        } else {
            ReadBookConfig.textColor
        }
        if (textPaint.color != textColor) {
            textPaint.color = textColor
        }
        val paint = PaintPool.obtain()
        paint.set(textPaint)
        val letterSpacing = paint.letterSpacing * paint.textSize
        val letterSpacingHalf = letterSpacing * 0.5f
        if (extraLetterSpacing != 0f) {
            paint.letterSpacing += extraLetterSpacing
        }
        if (wordSpacing != 0f) {
            paint.wordSpacing = wordSpacing
        }
        val offsetX = if (atLeastApi35) letterSpacingHalf else extraLetterSpacingOffsetX
        val textX = startX + offsetX
        val baseline = lineBase - lineTop
        canvas.drawText(text, indentSize, text.length, textX, baseline, paint)
        // 变细：用背景均色擦掉字心边缘。快画路径只服务"纯文本行"（checkFastDraw 已排除
        // 带色块/图片/搜索命中的行），字后面就是页面背景，所以不需要列级的局部背景色
        ChapterProvider.drawThinStroke(canvas, paint, isTitle, text, indentSize, text.length, textX, baseline)
        PaintPool.recycle(paint)
        for (i in columns.indices) {
            val column = columns[i] as TextColumn
            if (column.selected && !column.isSearchResult) {
                canvas.drawRect(column.start, 0f, column.end, height, view.selectedPaint)
            }
        }
    }

    /**
     * 绘制全局下划线（朗读标记除外），支持实线/虚线/波浪线/点线
     */
    private fun drawUnderline(canvas: Canvas, underlineMode: Int) {
        val underlineWidth = ReadBookConfig.durConfig.underlineWidth
        val underlineColor = ReadBookConfig.durConfig.curUnderlineColor()
        val paint = PaintPool.obtain()
        paint.set(ChapterProvider.contentPaint)
        paint.color = underlineColor
        paint.strokeWidth = underlineWidth.dpToPx().toFloat()
        paint.style = android.graphics.Paint.Style.STROKE
        paint.isAntiAlias = true
        val underlineOffset = ReadBookConfig.durConfig.underlineOffset
        val lineY = height + underlineOffset.dpToPx()
        val startX = lineStart + indentWidth
        val endX = lineEnd
        when (underlineMode) {
            1 -> canvas.drawLine(startX, lineY, endX, lineY, paint)
            2 -> drawDashedLine(canvas, paint, startX, lineY, endX, underlineWidth)
            3 -> drawWavyLine(canvas, paint, startX, lineY, endX, underlineWidth)
            4 -> drawDottedLine(canvas, paint, startX, lineY, endX, underlineWidth)
        }
        PaintPool.recycle(paint)
    }

    /**
     * 绘制虚线下划线，每段8dp线段+5dp间隔
     */
    private fun drawDashedLine(canvas: Canvas, paint: Paint, startX: Float, y: Float, endX: Float, underlineWidth: Float) {
        paint.strokeWidth = underlineWidth.dpToPx()
        val dashLen = 8.dpToPx().toFloat()
        val gapLen = 5.dpToPx().toFloat()
        var x = startX
        while (x < endX) {
            val x2 = (x + dashLen).coerceAtMost(endX)
            canvas.drawLine(x, y, x2, y, paint)
            x += dashLen + gapLen
        }
    }

    /**
     * 绘制点线下划线，2dp圆点+4dp间隔
     */
    private fun drawDottedLine(canvas: Canvas, paint: Paint, startX: Float, y: Float, endX: Float, underlineWidth: Float) {
        paint.strokeWidth = underlineWidth.dpToPx()
        val dotSize = 2.dpToPx().toFloat()
        val gapLen = 4.dpToPx().toFloat()
        paint.strokeCap = Paint.Cap.ROUND
        var x = startX
        while (x < endX) {
            val x2 = (x + dotSize).coerceAtMost(endX)
            canvas.drawLine(x, y, x2, y, paint)
            x += dotSize + gapLen
        }
    }

    /**
     * 绘制波浪线下划线，使用贝塞尔曲线实现
     */
    private fun drawWavyLine(canvas: Canvas, paint: Paint, startX: Float, y: Float, endX: Float, underlineWidth: Float) {
        paint.strokeWidth = underlineWidth.dpToPx()
        val path = Path()
        val waveAmplitude = 3.dpToPx().toFloat()
        val waveLength = 12.dpToPx().toFloat()
        path.moveTo(startX, y)
        var currentX = startX
        while (currentX < endX) {
            val nextX = (currentX + waveLength).coerceAtMost(endX)
            val midX = (currentX + nextX) / 2
            path.quadTo(midX, y - waveAmplitude, nextX, y)
            currentX = nextX
            if (currentX < endX) {
                val nextX2 = (currentX + waveLength).coerceAtMost(endX)
                val midX2 = (currentX + nextX2) / 2
                path.quadTo(midX2, y + waveAmplitude, nextX2, y)
                currentX = nextX2
            }
        }
        canvas.drawPath(path, paint)
    }

    /**
     * 判断是否满足快速绘制条件
     */
    fun checkFastDraw(): Boolean {
        if (!AppConfig.optimizeRender || exceed || !onlyTextColumn || textPage.isMsgPage) {
            return false
        }
        if (wordSpacing != 0f && (!atLeastApi26 || !wordSpacingWorking)) {
            return false
        }
        if (searchResultColumnCount != 0) {
            return false
        }
        return columns.none {
            it is TextBaseColumn && (
                it.textColor != null ||
                    it.underlineMode != 0 ||
                    it.bgImage.isNotEmpty() ||
                    it.bgColor != null ||
                    it.fontPath.isNotEmpty() ||
                    // 书签的色块/线走的是第二条通道，这些列同样不能走纯文本快画，
                    // 否则手划线在有 optimizeRender 时直接不出现
                    it.bookmarkBgColor != null ||
                    it.bookmarkUnderlineMode != 0
                )
        }
    }

    private fun drawStyledBackgrounds(canvas: Canvas, bookmarkPass: Boolean = false) {
        if (isImage || columns.isEmpty()) return
        // 检查是否有背景颜色或背景图片
        val hasAny = columns.any { column ->
            val c = column as? TextBaseColumn ?: return@any false
            if (bookmarkPass) c.bookmarkBgColor != null
            else c.bgImage.isNotEmpty() || c.bgColor != null
        }
        if (!hasAny) return

        // 绘制背景颜色段
        drawBgColorSegments(canvas, bookmarkPass)

        // 绘制背景图片段（书签没有背景图，跳过）
        if (!bookmarkPass) drawBgImageSegments(canvas)
    }

    private fun drawBgColorSegments(canvas: Canvas, bookmarkPass: Boolean) {
        var rangeStart = 0f
        var rangeEnd = 0f
        var currentBgColor: Int? = null
        var active = false
        columns.forEachIndexed { index, column ->
            val textColumn = column as? TextBaseColumn
            val ruleBg = textColumn?.bgColor
            // 规则底色只有在「本字符没有背景图」时才真正被画出来（见下方 bgImage 判定）
            val rulePainted = if (textColumn?.bgImage.isNullOrEmpty()) ruleBg else null
            val bookmarkBg = textColumn?.bookmarkBgColor
            val bgColor = if (bookmarkPass) {
                bookmarkBg?.let { bookmarkColor ->
                    // 与规则底色重叠的字符：改成**一次**画合成色（问题 #3 的根治做法）。
                    //
                    // 曾经的错法（本函数上一版）：规则通道照常画规则色，书签通道再画一层
                    // 「预混合色」压上去。那等于把两层合成结果又叠在已经画好的规则色之上——
                    // 规则色被算了两次、又被高 alpha 的书签色稀释，视觉上规则高亮直接消失
                    // （用户实测：「在高亮的划线上加书签划线，高亮没了」）。
                    //
                    // 正确做法：重叠字符**只画一次**，颜色是两层半透明色块的真正合成：
                    //   a_out = a_规则 + a_书签 × (1 - a_规则)
                    //   rgb   = (rgb_规则·a_规则 + rgb_书签·a_书签·(1-a_规则)) / a_out
                    // 这保证两种颜色都按自己的不透明度完整参与，谁都不会被谁吃掉。
                    // 与之配套：规则通道必须**跳过**这些字符，否则又变成叠两次。
                    if (rulePainted != null) compositeHighlightColors(rulePainted, bookmarkColor)
                    else bookmarkColor
                }
            } else {
                // 书签通道会负责画「规则 + 书签」的合成色，规则通道就不要重复画了
                if (bookmarkBg != null) null else ruleBg
            }
            // 书签通道只看书签色块，与规则背景图无关
            val bgImage = if (bookmarkPass) "" else textColumn?.bgImage ?: ""
            // 只有在没有背景图片时才绘制背景颜色
            when {
                (bgColor == null || bgImage.isNotEmpty()) && active -> {
                    drawBgColorSegment(canvas, rangeStart, rangeEnd, currentBgColor!!)
                    active = false
                }
                bgColor != null && bgImage.isEmpty() && !active -> {
                    rangeStart = textColumn!!.start
                    rangeEnd = textColumn.end
                    currentBgColor = bgColor
                    active = true
                }
                bgColor != null && bgImage.isEmpty() && bgColor == currentBgColor && active -> {
                    rangeEnd = textColumn!!.end
                }
                bgColor != null && bgImage.isEmpty() && active -> {
                    drawBgColorSegment(canvas, rangeStart, rangeEnd, currentBgColor!!)
                    rangeStart = textColumn!!.start
                    rangeEnd = textColumn.end
                    currentBgColor = bgColor
                }
            }
            if (active && index == columns.lastIndex) {
                drawBgColorSegment(canvas, rangeStart, rangeEnd, currentBgColor!!)
            }
        }
    }

    private fun drawBgColorSegment(canvas: Canvas, startX: Float, endX: Float, bgColor: Int) {
        val paint = PaintPool.obtain()
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = bgColor
        val top = bgPaddingTop
        val bottom = height - bgPaddingBottom
        canvas.drawRect(startX, top, endX, bottom, paint)
        PaintPool.recycle(paint)
    }

    /**
     * 合成「规则高亮底色」与「书签背景色」，供两者重叠的字符使用（问题 #1）。
     *
     * 两种色块都是半透明荧光笔色，若用 SRC_OVER 依次绘制，后画的会把先画的盖掉；
     * 所以重叠字符必须由这里算出一层**真正的合成色**，并且只画一次。调用约定见
     * [drawBgColorSegments]：规则通道跳过带书签底色的字符，书签通道画本函数的返回值。
     *
     * 采用标准 source-over 合成（书签色叠在规则色之上）：
     *   a_out = a_rule + a_book * (1 - a_rule)
     *   rgb   = (rgb_rule * a_rule + rgb_book * a_book * (1 - a_rule)) / a_out
     * 这样规则色仍然可见，被压淡的比例恰好等于书签色的不透明度，不会像旧实现
     * （先铺规则色、再铺一层 pre-blend 色）那样让规则高亮整体消失。
     *
     * @param rule 规则高亮背景色（原值，可能带也可能不带透明度）
     * @param bookmark 书签背景色（已压过 HIGHLIGHT_BG_ALPHA）
     * @return 合成后的颜色，仅用于绘制，不回写任何模型字段
     */
    private fun compositeHighlightColors(rule: Int, bookmark: Int): Int {
        val ruleAlpha = ((rule ushr 24) and 0xFF) / 255f
        val bookAlpha = ((bookmark ushr 24) and 0xFF) / 255f
        // 任一层完全透明时，结果就是另一层本身，无需合成
        if (ruleAlpha <= 0f) return bookmark
        if (bookAlpha <= 0f) return rule
        val bookWeight = bookAlpha * (1f - ruleAlpha)
        val outAlpha = ruleAlpha + bookWeight
        if (outAlpha <= 0f) return bookmark
        val red = (((rule ushr 16) and 0xFF) * ruleAlpha + ((bookmark ushr 16) and 0xFF) * bookWeight) / outAlpha
        val green = (((rule ushr 8) and 0xFF) * ruleAlpha + ((bookmark ushr 8) and 0xFF) * bookWeight) / outAlpha
        val blue = ((rule and 0xFF) * ruleAlpha + (bookmark and 0xFF) * bookWeight) / outAlpha
        val alphaInt = (outAlpha * 255f).roundToInt().coerceIn(0, 255)
        return (alphaInt shl 24) or
            (red.roundToInt().coerceIn(0, 255) shl 16) or
            (green.roundToInt().coerceIn(0, 255) shl 8) or
            blue.roundToInt().coerceIn(0, 255)
    }

    private fun drawBgImageSegments(canvas: Canvas) {
        var rangeStartIndex = 0
        var rangeEndIndex = 0
        var currentBgImage = ""
        var currentBgImageFit = 0
        var currentBgImageScale = 1f
        var currentNpLeft = 0.1f
        var currentNpTop = 0.1f
        var currentNpRight = 0.1f
        var currentNpBottom = 0.1f
        var currentBleedMode = HighlightRule.BLEED_SMART
        var currentSpacingLeft = 0f
        var currentSpacingRight = 0f
        var currentSpacingTop = 0f
        var currentSpacingBottom = 0f
        var active = false
        fun sameStyle(
            bgImage: String,
            bgImageFit: Int,
            bgImageScale: Float,
            npLeft: Float,
            npTop: Float,
            npRight: Float,
            npBottom: Float,
            bleedMode: Int,
            spacingLeft: Float,
            spacingRight: Float,
            spacingTop: Float,
            spacingBottom: Float,
        ) = bgImage == currentBgImage && bgImageFit == currentBgImageFit &&
            bgImageScale == currentBgImageScale && npLeft == currentNpLeft &&
            npTop == currentNpTop && npRight == currentNpRight && npBottom == currentNpBottom &&
            bleedMode == currentBleedMode && spacingLeft == currentSpacingLeft &&
            spacingRight == currentSpacingRight && spacingTop == currentSpacingTop &&
            spacingBottom == currentSpacingBottom
        // 段的首尾列下标决定"邻字是谁"，智能策略要靠它判断能否借用邻接空白
        fun flush() = drawBgImageSegment(canvas, rangeStartIndex, rangeEndIndex)
        columns.forEachIndexed { index, column ->
            val textColumn = column as? TextBaseColumn
            val bgImage = textColumn?.bgImage ?: ""
            val bgImageFit = textColumn?.bgImageFit ?: 0
            val bgImageScale = textColumn?.bgImageScale ?: 1f
            val npLeft = textColumn?.npLeft ?: 0.1f
            val npTop = textColumn?.npTop ?: 0.1f
            val npRight = textColumn?.npRight ?: 0.1f
            val npBottom = textColumn?.npBottom ?: 0.1f
            val bleedMode = textColumn?.bgBleedMode ?: HighlightRule.BLEED_SMART
            val spacingLeft = textColumn?.bgSpacingLeft ?: 0f
            val spacingRight = textColumn?.bgSpacingRight ?: 0f
            val spacingTop = textColumn?.bgSpacingTop ?: 0f
            val spacingBottom = textColumn?.bgSpacingBottom ?: 0f
            when {
                bgImage.isEmpty() && active -> {
                    flush()
                    active = false
                }
                bgImage.isNotEmpty() && !active -> {
                    rangeStartIndex = index
                    rangeEndIndex = index
                    currentBgImage = bgImage
                    currentBgImageFit = bgImageFit
                    currentBgImageScale = bgImageScale
                    currentNpLeft = npLeft
                    currentNpTop = npTop
                    currentNpRight = npRight
                    currentNpBottom = npBottom
                    currentBleedMode = bleedMode
                    currentSpacingLeft = spacingLeft
                    currentSpacingRight = spacingRight
                    currentSpacingTop = spacingTop
                    currentSpacingBottom = spacingBottom
                    active = true
                }
                bgImage.isNotEmpty() && sameStyle(
                    bgImage, bgImageFit, bgImageScale, npLeft, npTop, npRight, npBottom,
                    bleedMode, spacingLeft, spacingRight, spacingTop, spacingBottom,
                ) -> {
                    rangeEndIndex = index
                }
                bgImage.isNotEmpty() -> {
                    flush()
                    rangeStartIndex = index
                    rangeEndIndex = index
                    currentBgImage = bgImage
                    currentBgImageFit = bgImageFit
                    currentBgImageScale = bgImageScale
                    currentNpLeft = npLeft
                    currentNpTop = npTop
                    currentNpRight = npRight
                    currentNpBottom = npBottom
                    currentBleedMode = bleedMode
                    currentSpacingLeft = spacingLeft
                    currentSpacingRight = spacingRight
                    currentSpacingTop = spacingTop
                    currentSpacingBottom = spacingBottom
                }
            }
            if (active && index == columns.lastIndex) {
                flush()
            }
        }
    }

    /**
     * 绘制高亮规则匹配文本的下划线段
     */
    private fun drawStyledUnderlines(canvas: Canvas, bookmarkPass: Boolean = false) {
        if (isImage || columns.isEmpty()) return
        if (columns.none { column ->
                val c = column as? TextBaseColumn ?: return@none false
                if (bookmarkPass) c.bookmarkUnderlineMode != 0 else c.underlineMode != 0
            }
        ) return
        var rangeStart = 0f
        var rangeEnd = 0f
        var mode = 0
        var color = 0
        var width = 1f
        var offset = 2f
        var svgPath = ""
        var active = false
        columns.forEachIndexed { index, column ->
            val textColumn = column as? TextBaseColumn
            val currentMode = if (bookmarkPass) {
                textColumn?.bookmarkUnderlineMode ?: 0
            } else {
                textColumn?.underlineMode ?: 0
            }
            val currentColor = if (bookmarkPass) {
                textColumn?.bookmarkUnderlineColor ?: ReadBookConfig.textColor
            } else {
                textColumn?.underlineColor ?: textColumn?.textColor ?: ReadBookConfig.textColor
            }
            val currentWidth = if (bookmarkPass) {
                textColumn?.bookmarkUnderlineWidth ?: 1.5f
            } else {
                textColumn?.underlineWidth ?: 1f
            }
            // 书签下划线没有 offset/svg，用固定值让分段键稳定
            val currentOffset = if (bookmarkPass) 2f else textColumn?.underlineOffset ?: 2f
            val currentSvgPath = if (bookmarkPass) "" else textColumn?.underlineSvgPath ?: ""
            val shouldContinue = active &&
                currentMode == mode &&
                currentColor == color &&
                currentWidth == width &&
                currentOffset == offset &&
                currentSvgPath == svgPath
            when {
                currentMode == 0 && active -> {
                    drawStyledUnderlineSegment(canvas, bookmarkPass, rangeStart, rangeEnd, mode, color, width, offset, svgPath)
                    active = false
                }
                currentMode != 0 && !active -> {
                    rangeStart = textColumn!!.start
                    rangeEnd = textColumn.end
                    mode = currentMode
                    color = currentColor
                    width = currentWidth
                    offset = currentOffset
                    svgPath = currentSvgPath
                    active = true
                }
                currentMode != 0 && shouldContinue -> {
                    rangeEnd = textColumn!!.end
                }
                currentMode != 0 -> {
                    drawStyledUnderlineSegment(canvas, bookmarkPass, rangeStart, rangeEnd, mode, color, width, offset, svgPath)
                    rangeStart = textColumn!!.start
                    rangeEnd = textColumn.end
                    mode = currentMode
                    color = currentColor
                    width = currentWidth
                    offset = currentOffset
                    svgPath = currentSvgPath
                }
            }
            if (active && index == columns.lastIndex) {
                drawStyledUnderlineSegment(canvas, bookmarkPass, rangeStart, rangeEnd, mode, color, width, offset, svgPath)
            }
        }
    }

    /**
     * 绘制当前搜索结果匹配区域的高亮背景
     */
    private fun drawCurrentSearchResultBackgrounds(canvas: Canvas) {
        if (columns.isEmpty() || searchResultColumnCount == 0) return
        var startX = 0f
        var endX = 0f
        var active = false
        columns.forEachIndexed { index, column ->
            val textColumn = column as? TextBaseColumn
            val current = textColumn?.isCurrentSearchResult == true
            when {
                current && !active -> {
                    startX = textColumn.start
                    endX = textColumn.end
                    active = true
                }
                current -> {
                    endX = textColumn.end
                }
                active -> {
                    drawCurrentSearchRange(canvas, startX, endX)
                    active = false
                }
            }
            if (active && index == columns.lastIndex) {
                drawCurrentSearchRange(canvas, startX, endX)
            }
        }
    }

    /**
     * 绘制搜索结果匹配范围的圆角背景
     */
    private fun drawCurrentSearchRange(canvas: Canvas, startX: Float, endX: Float) {
        val paint = PaintPool.obtain()
        paint.set(ChapterProvider.contentPaint)
        paint.color = ReadBookConfig.currentSearchHitBgColor
        paint.style = android.graphics.Paint.Style.FILL
        canvas.drawRoundRect(
            startX,
            searchPadding,
            endX,
            height - searchPadding,
            searchRadius,
            searchRadius,
            paint,
        )
        PaintPool.recycle(paint)
    }

    /**
     * 绘制单段下划线，用于高亮规则匹配区域，支持实线/虚线/波浪线/双下划线/自定义SVG/删除线/方框
     */
    private fun drawUnderlineSegment(
        canvas: Canvas,
        startX: Float,
        endX: Float,
        underlineMode: Int,
        underlineColor: Int,
        underlineWidth: Float = 1f,
        underlineOffset: Float = 2f,
        svgPathStr: String = "",
    ) {
        val paint = PaintPool.obtain()
        paint.set(ChapterProvider.contentPaint)
        paint.color = underlineColor
        paint.strokeWidth = underlineWidth.dpToPx()
        paint.style = android.graphics.Paint.Style.STROKE
        paint.isAntiAlias = true
        val lineY = height + underlineOffset.dpToPx()
        when (underlineMode) {
            1 -> canvas.drawLine(startX, lineY, endX, lineY, paint)
            2 -> drawDashedLine(canvas, paint, startX, lineY, endX, underlineWidth)
            3 -> drawWavyLine(canvas, paint, startX, lineY, endX, underlineWidth)
            4 -> {
                val line2Y = lineY + doubleLineGap + underlineWidth.dpToPx()
                canvas.drawLine(startX, lineY, endX, lineY, paint)
                canvas.drawLine(startX, line2Y, endX, line2Y, paint)
            }
            5 -> {
                if (svgPathStr.isNotBlank()) {
                    drawSvgPath(canvas, startX, endX, lineY, svgPathStr, paint)
                }
            }
            6 -> {
                // 删除线：在文字垂直中线处绘制
                val fm = paint.fontMetrics
                val baselineY = height - fm.descent
                val centerY = baselineY + (fm.ascent + fm.descent) / 2f
                canvas.drawLine(startX, centerY, endX, centerY, paint)
            }
            8 -> {
                // 方框：紧贴文字绘制矩形，整行匹配时自动变为长方形
                val fm = paint.fontMetrics
                val baselineY = height - fm.descent
                val pad = 1.dpToPx().toFloat()
                val boxTop = baselineY + fm.ascent - pad
                val boxBottom = baselineY + fm.descent + pad
                canvas.drawRect(startX, boxTop, endX, boxBottom, paint)
            }
        }
        PaintPool.recycle(paint)
    }

    /**
     * 分派一次下划线绘制：规则通道原样画，书签通道改按 NG 的几何画。
     *
     * 两条通道必须落在**不同高度**上，否则同款波浪线会完全重叠（任务 #9/#11 的根因）：
     * 规则线在行盒下方 `height + underlineOffset`（默认 2dp），
     * 书签线在行盒内部 `height - 1dp`（见 [drawBookmarkUnderlineSegment]）。
     */
    private fun drawStyledUnderlineSegment(
        canvas: Canvas,
        bookmarkPass: Boolean,
        startX: Float,
        endX: Float,
        mode: Int,
        color: Int,
        width: Float,
        offset: Float,
        svgPath: String,
    ) {
        if (bookmarkPass) {
            drawBookmarkUnderlineSegment(canvas, startX, endX, mode, color, width)
        } else {
            drawUnderlineSegment(canvas, startX, endX, mode, color, width, offset, svgPath)
        }
    }

    /**
     * 绘制一条书签下划线（第二趟绘制），几何对齐 NG。
     *
     * NG 的坐标见 `ContentTextView.drawTextHighlightSegmentWithoutSpacers`：
     * `val y = line.lineBottom - line.lineTop - 1.dpToPx()`，即画在**行盒内部**、距底 1dp；
     * 实线 2dp、波浪线 1.8dp（波浪波长 6dp、振幅 1.8dp，见 [drawBookmarkWavyLine]）。
     *
     * 本地规则下划线走 [drawUnderlineSegment]，坐标是 `height + underlineOffset`
     * （默认 2dp，行盒**下方**）。两者一内一外差 3dp，同款波浪线才能同时看见。
     */
    private fun drawBookmarkUnderlineSegment(
        canvas: Canvas,
        startX: Float,
        endX: Float,
        underlineMode: Int,
        underlineColor: Int,
        underlineWidth: Float,
    ) {
        if (endX <= startX) return
        val paint = PaintPool.obtain()
        paint.set(ChapterProvider.contentPaint)
        paint.color = underlineColor
        paint.strokeWidth = underlineWidth.dpToPx()
        paint.style = Paint.Style.STROKE
        paint.isAntiAlias = true
        val lineY = height - bookmarkUnderlineInset
        when (underlineMode) {
            Bookmark.STYLE_UNDERLINE ->
                canvas.drawLine(startX, lineY, endX, lineY, paint)
            Bookmark.STYLE_WAVY_UNDERLINE -> {
                // ⚠️ 波浪线必须用比实线更细的笔画：线宽一旦接近振幅，波形会被粗线
                // 填满，整条看起来就是一条直线（用户反馈的「书签波浪线变成直线」）。
                // 实线 2dp 保持原样；波浪线收到 1.2dp，振幅放大到 2.4dp，
                // 波形高度约为笔画的 2 倍，无论屏幕密度都能看出起伏。
                paint.strokeWidth = BookmarkWavyStrokeWidth.dpToPx()
                // 波浪中心上移到「振幅 + 半个笔画」以内，保证整条波形（含波谷）
                // 都落在行盒内部：否则波谷会越出行底，被下一行的背景盖掉半截，
                // 视觉上又退回一条直线。
                // 同时钳一个下限：字号很小 / 行距很矮时，行盒高度可能不到 7dp，
                // 无条件上移会让波峰撞进文字底部。留出 1/3 行高给文字。
                val lift = bookmarkWaveAmplitude + BookmarkWavyStrokeWidth.dpToPx() / 2f
                val minWaveY = height / 3f + bookmarkWaveAmplitude
                val waveY = maxOf(lineY - lift, minWaveY)
                drawBookmarkWavyLine(canvas, paint, startX, endX, waveY)
            }
            // 书签只会产生实线/波浪线；历史脏数据里有别的 mode 时按实线兜底，
            // 不能回落到规则通道的 y，否则又画到行外、与规则线重叠
            else -> canvas.drawLine(startX, lineY, endX, lineY, paint)
        }
        PaintPool.recycle(paint)
    }

    /**
     * 书签波浪线。
     *
     * 几何参数与 NG `drawTextHighlightWave` 的**波长**对齐（6dp），但振幅与笔画宽度
     * 按「波形可辨」重新配比 —— NG 那边振幅 1.8dp 配 1.8f 笔画同样偏粗，
     * 这也是本仓此前「波浪线看着像直线」的直接原因：
     *
     * | 参数 | 旧值 | 现值 | 理由 |
     * |---|---|---|---|
     * | 波长 | 6dp | 6dp | 与 NG 一致，密到像荧光笔的手写感 |
     * | 振幅 | 1.8dp | 2.4dp | 振幅必须明显大于笔画宽度，否则起伏被笔画吃掉 |
     * | 笔画 | 1.8dp | 1.2dp | 细笔画才画得出尖峰 |
     *
     * 规则波浪线仍走 [drawWavyLine]（波长 12dp、振幅 3dp），
     * 规则与书签即使同为波浪线也能从疏密上分辨出来。
     */
    private fun drawBookmarkWavyLine(
        canvas: Canvas,
        paint: Paint,
        startX: Float,
        endX: Float,
        y: Float,
    ) {
        val path = Path()
        path.moveTo(startX, y)
        var upward = true
        var x = startX
        while (x < endX) {
            val nextX = (x + bookmarkWaveLength).coerceAtMost(endX)
            path.quadTo(
                (x + nextX) / 2f,
                y + if (upward) -bookmarkWaveAmplitude else bookmarkWaveAmplitude,
                nextX,
                y,
            )
            upward = !upward
            x = nextX
        }
        canvas.drawPath(path, paint)
    }

    private fun drawSvgPath(
        canvas: Canvas,
        startX: Float,
        endX: Float,
        lineY: Float,
        svgPathStr: String,
        paint: Paint,
    ) {
        val baseWidth = 100f
        val baseY = 50f
        val path = io.legado.app.ui.book.read.config.SvgPathParser.parse(svgPathStr) ?: return

        val width = endX - startX
        val scaleX = width / baseWidth
        val scaleY = 1f
        val translateX = startX
        val translateY = lineY - baseY

        canvas.save()
        canvas.translate(translateX, translateY)
        canvas.scale(scaleX, scaleY)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    /**
     * 当前行正文/标题实际使用的画笔，用于把间距（em）换算成像素、以及量取邻字墨迹。
     * 优先取本行画笔（标题分段次行是缩放后的字号），回退才按 isTitle 取共享画笔。
     */
    private val stylePaint: Paint
        get() = lineTextPaint
            ?: if (isTitle) ChapterProvider.titlePaint else ChapterProvider.contentPaint

    /** 当前行字号，用于把背景图间距（em）换算成像素 */
    private val styleTextSize: Float get() = stylePaint.textSize

    /**
     * 当前行正文/标题的字体度量：九宫格上下范围以文字上下界为基准，不能用行盒内缩——
     * 文字基线贴着行盒底部，按行盒内缩会把字身上下各切掉一段（表现为背景包不住文字）。
     */
    private val styleFontMetrics: Paint.FontMetrics get() = stylePaint.fontMetrics

    /**
     * 邻接空白字符的宽度：邻字是无字形的空白（空格/制表符等）时返回其推进宽度，否则返回 0。
     * 智能策略只借用这份空白向外扩，邻字有字形时绝不外扩。
     */
    private fun blankNeighborWidth(index: Int): Float {
        val neighbor = columns.getOrNull(index) as? TextBaseColumn ?: return 0f
        val char = neighbor.charData
        if (char.isEmpty() || !char.isBlank()) return 0f
        return neighbor.end - neighbor.start
    }

    /**
     * 行内正文可用区域的右边界（与列坐标同为绝对坐标）。
     *
     * 列坐标由排版时 `absStartX + x` 生成（含 paddingLeft），所以用"本行起点 + 一页正文宽度"还原；
     * 再与页面右边界取小：双栏时本行在右栏两者相等，在左栏时只有取小才落在左栏的右边界上。
     */
    private fun contentRightEdge(): Float {
        val bound = lineStart + ChapterProvider.visibleWidth
        return minOf(bound, ChapterProvider.visibleRight.toFloat())
    }

    /**
     * 匹配段右侧可借用的空白宽度（智能策略用）。
     *
     * - 邻字本身是空白（空格等）→ 借它的推进宽度；
     * - 匹配段一直排到本行最后一列（段末 / 行末）→ 右侧到内容区右边界之间同样是空白，也可借用，
     *   但最多一个字符宽，否则段末右侧不外扩、与左侧（段首缩进的全角空格）不对称；
     * - 其余情况（邻字有字形）返回 0，绝不外扩。
     */
    private fun rightBlankSpace(endIndex: Int, endX: Float): Float {
        val neighbor = blankNeighborWidth(endIndex + 1)
        if (neighbor > 0f) return neighbor
        if (endIndex != columns.lastIndex) return 0f
        val remain = contentRightEdge() - endX
        if (remain <= 0f) return 0f
        return minOf(remain, styleTextSize)
    }

    /**
     * 行与行之间空白（行距）的一半：智能策略用它把背景上下撑开，正好填满行距段、
     * 与相邻行的背景相接，又不会压到上下行的字形。
     */
    private fun halfLineGap(): Float {
        val spacing = if (useTitleLineSpacing) {
            ChapterProvider.titleLineSpacing
        } else {
            ChapterProvider.lineSpacingExtra
        }
        val lineGap = height * (spacing - 1f)
        return if (lineGap > 0f) lineGap / 2f else 0f
    }

    /**
     * 绘制一段连续的背景图。[startIndex]..[endIndex] 为同一套样式的连续列，
     * 两端之外的第一列就是"邻字"，智能策略据此判断能否借用空白。
     */
    private fun drawBgImageSegment(canvas: Canvas, startIndex: Int, endIndex: Int) {
        val first = columns.getOrNull(startIndex) as? TextBaseColumn ?: return
        val last = columns.getOrNull(endIndex) as? TextBaseColumn ?: return
        val bitmap = getBgBitmap(first.bgImage) ?: return
        val startX = first.start
        val endX = last.end
        if (first.bgImageFit == 3) {
            // 九宫格：按用户调整的分割比例与外扩策略切图拉伸；上下以文字上下界为基准
            val textSize = styleTextSize
            val baseline = lineBase - lineTop
            val fontMetrics = styleFontMetrics
            drawNineSlice(
                bitmap, canvas, startX, baseline + fontMetrics.ascent, endX,
                baseline + fontMetrics.descent,
                first.npLeft, first.npTop, first.npRight, first.npBottom,
                first.bgBleedMode,
                leftBlankWidth = blankNeighborWidth(startIndex - 1),
                rightBlankWidth = rightBlankSpace(endIndex, endX),
                verticalBlankSpace = halfLineGap(),
                maxBleedX = textSize,
                spacingLeft = first.bgSpacingLeft * textSize,
                spacingRight = first.bgSpacingRight * textSize,
                spacingTop = first.bgSpacingTop * textSize,
                spacingBottom = first.bgSpacingBottom * textSize,
            )
            return
        }
        // 其余适配方式保持原有绘制范围
        val top = bgPaddingTop
        val bottom = height - bgPaddingBottom
        val paint = PaintPool.obtain()
        paint.style = android.graphics.Paint.Style.FILL
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        val rectWidth = endX - startX
        val rectHeight = bottom - top
        val scale = first.bgImageScale.coerceIn(0.1f, 5f)
        when (first.bgImageFit) {
            1 -> {
                val sw = rectWidth * scale
                val sh = rectHeight * scale
                val dx = startX + (rectWidth - sw) / 2f
                val dy = top + (rectHeight - sh) / 2f
                canvas.save()
                canvas.clipRect(startX, top, endX, bottom)
                canvas.drawBitmap(bitmap, null, android.graphics.RectF(dx, dy, dx + sw, dy + sh), paint)
                canvas.restore()
            }
            2 -> {
                val bw = bitmap.width.toFloat()
                val bh = bitmap.height.toFloat()
                val fitScale = (rectWidth / bw).coerceAtLeast(rectHeight / bh) * scale
                val scaledW = bw * fitScale
                val scaledH = bh * fitScale
                val dx = startX + (rectWidth - scaledW) / 2f
                val dy = top + (rectHeight - scaledH) / 2f
                canvas.save()
                canvas.clipRect(startX, top, endX, bottom)
                canvas.drawBitmap(bitmap, null, android.graphics.RectF(dx, dy, dx + scaledW, dy + scaledH), paint)
                canvas.restore()
            }
            else -> {
                val tileBitmap = if (scale != 1f) {
                    val sw = (bitmap.width * scale).toInt().coerceAtLeast(1)
                    val sh = (bitmap.height * scale).toInt().coerceAtLeast(1)
                    getScaledBitmap("${first.bgImage}_s$scale", bitmap, sw, sh)
                } else {
                    bitmap
                }
                val shader = BitmapShader(tileBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                val matrix = android.graphics.Matrix()
                matrix.setTranslate(startX, top)
                shader.setLocalMatrix(matrix)
                paint.shader = shader
                canvas.drawRect(startX, top, endX, bottom, paint)
                paint.shader = null
            }
        }
        PaintPool.recycle(paint)
    }

    /**
     * 触发行重绘，同时刷新页面缓存
     */
    fun invalidate() {
        invalidateSelf()
        textPage.invalidate()
    }

    /**
     * 仅触发行自身缓存失效
     */
    fun invalidateSelf() {
        canvasRecorder.invalidate()
    }

    /**
     * 释放 Canvas 录制器资源
     */
    fun recycleRecorder() {
        canvasRecorder.recycle()
    }

    /**
     * 静态常量和兼容性检测
     */
    @SuppressLint("NewApi")
    companion object {
        val emptyTextLine = TextLine()
        private val atLeastApi26 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val atLeastApi28 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        private val atLeastApi35 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
        private val bgPaddingTop = 1.dpToPx().toFloat()
        private val bgPaddingBottom = 1.dpToPx().toFloat()
        private val waveAmplitude = 3.dpToPx().toFloat()
        private val waveLength = 12.dpToPx().toFloat()
        private val doubleLineGap = 3.dpToPx().toFloat()
        /** 书签下划线距行盒底部的内缩（dp），对齐 NG 的 `lineBottom - lineTop - 1.dpToPx()` */
        private val bookmarkUnderlineInset = 1.dpToPx().toFloat()
        /** 书签波浪线波长（dp），对齐 NG `drawTextHighlightWave` 的 6.dpToPx() */
        private val bookmarkWaveLength = 6.dpToPx().toFloat()
        /**
         * 书签波浪线振幅（dp）。
         *
         * 旧值 1.8dp 与笔画宽度 1.8dp 相等，波形被笔画填满 →
         * 整条线看起来是直线（用户反馈「书签的波浪线划线变成直线」）。
         * 放大到 2.4dp 让峰谷高差约为笔画的 2 倍，起伏才看得出来。
         */
        private val bookmarkWaveAmplitude = 2.4f.dpToPx()
        /**
         * 书签波浪线的笔画宽度（dp）。
         *
         * 比实线（2dp）细：只有笔画明显小于振幅（2.4dp），`quadTo` 画出的峰谷
         * 才不会被笔画本身的粗细填平。取值 1.2dp，振幅/笔画 ≈ 2，任意密度下都能看出起伏。
         */
        private val BookmarkWavyStrokeWidth = 1.2f
        private val searchRadius = 5.dpToPx().toFloat()
        private val searchPadding = 1.dpToPx().toFloat()
        private val einkUnderlineWidth = 1.dpToPx().toFloat()
        private val bgBitmapCache = android.util.LruCache<String, Bitmap>(16 * 1024 * 1024)
        private val bgScaledBitmapCache = android.util.LruCache<String, Bitmap>(8 * 1024 * 1024)

        /** 智能策略借用邻接空白时只取其中的一部分，给后面那个字留出余量 */
        private const val SMART_BLANK_RATIO = 0.8f

        /** 备注气泡的不透明度（0~255）。压到 76% 与 NG 一致：气泡够显眼但不抢正文 */
        private const val NOTE_MARK_ALPHA = 194

        /**
         * 智能策略的最小外扩量（em）：一点空白都借不到时（中文密排、行末等）也要留出这么一点，
         * 否则目标矩形刚好等于匹配文字的外框，四角装饰只能压在自己匹配到的字上，
         * 表现为"背景包不住文字"。
         */
        private const val SMART_MIN_BLEED_RATIO = 0.1f
        private val bgSampleWidth by lazy {
            appCtx.resources.displayMetrics.widthPixels
        }
        private val bgSampleHeight by lazy {
            appCtx.resources.displayMetrics.heightPixels
        }

        fun getBgBitmap(path: String): Bitmap? {
            if (path.isBlank()) return null
            bgBitmapCache.get(path)?.let { return it }
            val bitmap = loadBgBitmap(path) ?: return null
            bgBitmapCache.put(path, bitmap)
            return bitmap
        }

        /**
         * 按分割比例换算出的左右四角厚度（位图像素，返回 `[左, 右]`），并按 [limit] 夹一次。
         *
         * 与 [drawNineSlice] 的切分口径一致（含"强制模式按可用空间夹一次"这一步），
         * 供排版阶段估算"强制"策略要给邻字让出多少空间——两边用量必须一致，否则推开的
         * 距离与背景实际外扩量对不上。
         */
        fun nineSliceSideWidth(
            bitmap: Bitmap,
            npLeft: Float,
            npRight: Float,
            limit: Float,
        ): FloatArray {
            val bw = bitmap.width
            if (bw <= 0) return floatArrayOf(0f, 0f)
            val rightCutX = bw - (bw * npRight.coerceIn(0f, 1f)).roundToInt()
            val leftCutX = (bw * npLeft.coerceIn(0f, 1f)).roundToInt().coerceAtMost(rightCutX)
            return floatArrayOf(
                leftCutX.toFloat().coerceAtMost(limit),
                (bw - rightCutX).toFloat().coerceAtMost(limit),
            )
        }

        /**
         * 手动九宫格绘制：按 [npLeft]/[npTop]/[npRight]/[npBottom]（占位图宽高比例，0-1，
         * 左右相加、上下相加不超过 1）把位图切成 3×3，四个角保持原始尺寸，四条边与中心分别拉伸。
         *
         * 四角一律画在目标矩形内部（对齐 .9.png 语义），目标矩形 = 匹配区 + 自动外扩 + 手动间距：
         * - [bleedMode] 决定**自动外扩**量：[HighlightRule.BLEED_STRICT] 不外扩；
         *   [HighlightRule.BLEED_SMART] 只占用邻接空白（水平借 [leftBlankWidth]/[rightBlankWidth]，
         *   垂直借 [verticalBlankSpace]，即一半行距）；[HighlightRule.BLEED_FORCE] 按四角厚度外扩，
         *   即原来的"向外包裹文字"行为，可能压到相邻未匹配文字。
         * - [spacingLeft]/[spacingRight]/[spacingTop]/[spacingBottom] 为手动微调（调用方已换算成像素）：
         *   正数把背景向外撑大、离文字更远，负数向内收；与自动外扩叠加，所以"严格 + 正间距"也仍是
         *   用户主动往外撑。
         * 目标矩形放不下两侧边框时按比例收缩，避免短匹配 / 大间距时绘制区域失控。
         */
        fun drawNineSlice(
            bitmap: Bitmap,
            canvas: Canvas,
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            npLeft: Float,
            npTop: Float,
            npRight: Float,
            npBottom: Float,
            bleedMode: Int,
            leftBlankWidth: Float,
            rightBlankWidth: Float,
            verticalBlankSpace: Float,
            maxBleedX: Float,
            spacingLeft: Float,
            spacingRight: Float,
            spacingTop: Float,
            spacingBottom: Float,
        ) {
            val bw = bitmap.width
            val bh = bitmap.height
            if (bw <= 0 || bh <= 0) return
            // 切割点先按 0-1 换算，交叉（比例之和超 1 的异常数据）时压回保证三段单调
            val rightCutX = bw - (bw * npRight.coerceIn(0f, 1f)).roundToInt()
            val leftCutX = (bw * npLeft.coerceIn(0f, 1f)).roundToInt().coerceAtMost(rightCutX)
            val rightCutY = bh - (bh * npBottom.coerceIn(0f, 1f)).roundToInt()
            val leftCutY = (bh * npTop.coerceIn(0f, 1f)).roundToInt().coerceAtMost(rightCutY)
            val srcX = intArrayOf(0, leftCutX, rightCutX, bw)
            val srcY = intArrayOf(0, leftCutY, rightCutY, bh)
            var leftW = srcX[1].toFloat()
            var rightW = (bw - srcX[2]).toFloat()
            var topH = srcY[1].toFloat()
            var bottomH = (bh - srcY[2]).toFloat()
            // 强制模式的外扩量取四角厚度，但必须先按可用空间夹一次：四角厚度是**位图原始像素**，
            // 与字号无关（1024px 宽的图、npTop=0.1 就是上下各 100px），不夹会铺满整行并压到上下行。
            // 水平上限 [maxBleedX]（一个字宽）、垂直上限 [verticalBlankSpace]（半格行距）。
            if (bleedMode == HighlightRule.BLEED_FORCE) {
                leftW = leftW.coerceAtMost(maxBleedX)
                rightW = rightW.coerceAtMost(maxBleedX)
                topH = topH.coerceAtMost(verticalBlankSpace)
                bottomH = bottomH.coerceAtMost(verticalBlankSpace)
            }
            // 两侧厚度之和超过匹配区时按比例收缩（与拆分前的口径一致，短匹配 / 大图时不失控）
            val matchW = right - left
            val matchH = bottom - top
            val horizontalFixed = leftW + rightW
            if (horizontalFixed > matchW && horizontalFixed > 0f) {
                val ratio = matchW / horizontalFixed
                leftW *= ratio
                rightW *= ratio
            }
            val verticalFixed = topH + bottomH
            if (verticalFixed > matchH && verticalFixed > 0f) {
                val ratio = matchH / verticalFixed
                topH *= ratio
                bottomH *= ratio
            }
            // 自动外扩量：按策略决定（[maxBleedX] 就是一个字宽，即字号）
            val smartMinBleed = maxBleedX * SMART_MIN_BLEED_RATIO
            val bleedLeft: Float
            val bleedRight: Float
            val bleedTop: Float
            val bleedBottom: Float
            when (bleedMode) {
                HighlightRule.BLEED_FORCE -> {
                    bleedLeft = leftW
                    bleedRight = rightW
                    bleedTop = topH
                    bleedBottom = bottomH
                }
                HighlightRule.BLEED_STRICT -> {
                    bleedLeft = 0f
                    bleedRight = 0f
                    bleedTop = 0f
                    bleedBottom = 0f
                }
                else -> {
                    // 借到的空白只取其中一部分；借不到时用最小外扩兜底，保证目标矩形比文字外框大一点
                    bleedLeft = maxOf(leftBlankWidth * SMART_BLANK_RATIO, smartMinBleed)
                    bleedRight = maxOf(rightBlankWidth * SMART_BLANK_RATIO, smartMinBleed)
                    bleedTop = maxOf(verticalBlankSpace, smartMinBleed)
                    bleedBottom = maxOf(verticalBlankSpace, smartMinBleed)
                }
            }
            // 四角/边条装饰只能占用"这一侧实际让出来的空隙"（自动外扩 + 手动间距）：
            // 超出部分会画到匹配文字上面，看起来就像背景没包住自己的文字。
            // 强制模式的空隙本来就等于四角自身，这里等价于不夹；严格模式不外扩也不夹，
            // 保持"只覆盖匹配文字"的原有观感。
            val marginLeft = (bleedLeft + spacingLeft).coerceAtLeast(0f)
            val marginRight = (bleedRight + spacingRight).coerceAtLeast(0f)
            val marginTop = (bleedTop + spacingTop).coerceAtLeast(0f)
            val marginBottom = (bleedBottom + spacingBottom).coerceAtLeast(0f)
            if (bleedMode != HighlightRule.BLEED_STRICT) {
                leftW = leftW.coerceAtMost(marginLeft)
                rightW = rightW.coerceAtMost(marginRight)
                topH = topH.coerceAtMost(marginTop)
                bottomH = bottomH.coerceAtMost(marginBottom)
            }
            // 目标矩形 = 匹配区 + 自动外扩 + 手动间距（正数向外撑、负数向内收）。
            // 强制模式会外扩到邻字上方，排版阶段已把邻字推开（见 TextChapterLayout.computeNeighborPush）
            val frameLeft = left - bleedLeft - spacingLeft
            val frameRight = right + bleedRight + spacingRight
            val frameTop = top - bleedTop - spacingTop
            val frameBottom = bottom + bleedBottom + spacingBottom
            if (frameRight - frameLeft <= 0f || frameBottom - frameTop <= 0f) return
            val dstX = floatArrayOf(frameLeft, frameLeft + leftW, frameRight - rightW, frameRight)
            val dstY = floatArrayOf(frameTop, frameTop + topH, frameBottom - bottomH, frameBottom)
            val paint = PaintPool.obtain()
            paint.style = android.graphics.Paint.Style.FILL
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            // 切片共享的边界若只是恰好贴合，两侧切片各自做抗锯齿会在拼接处留下半透明的
            // "切线"，底下的页面背景（尤其背景图片）会从缝里透出来。内部边界各向外扩半个
            // 像素让相邻切片互相叠压，拼缝处始终被完整覆盖；外框边缘保持原位不动。
            val seamOverlap = 0.5f
            for (row in 0..2) {
                for (col in 0..2) {
                    if (srcX[col] == srcX[col + 1] ||
                        srcY[row] == srcY[row + 1] ||
                        dstX[col] == dstX[col + 1] ||
                        dstY[row] == dstY[row + 1]
                    ) {
                        continue
                    }
                    canvas.drawBitmap(
                        bitmap,
                        android.graphics.Rect(srcX[col], srcY[row], srcX[col + 1], srcY[row + 1]),
                        android.graphics.RectF(
                            if (col == 0) dstX[col] else dstX[col] - seamOverlap,
                            if (row == 0) dstY[row] else dstY[row] - seamOverlap,
                            if (col == 2) dstX[col + 1] else dstX[col + 1] + seamOverlap,
                            if (row == 2) dstY[row + 1] else dstY[row + 1] + seamOverlap,
                        ),
                        paint,
                    )
                }
            }
            PaintPool.recycle(paint)
        }

        private fun openBgImageStream(path: String): java.io.InputStream? = try {
            when {
                path.startsWith("assets://") -> appCtx.assets.open(path.removePrefix("assets://"))
                path.startsWith("content://") ->
                    appCtx.contentResolver.openInputStream(android.net.Uri.parse(path))
                else -> {
                    val file = java.io.File(path)
                    if (file.exists()) {
                        file.inputStream()
                    } else {
                        val assetPath = if (path.startsWith("bg/")) path else "bg/$path"
                        kotlin.runCatching { appCtx.assets.open(assetPath) }.getOrNull()
                    }
                }
            }
        } catch (e: Exception) {
            null
        }

        private fun getScaledBitmap(path: String, source: Bitmap, width: Int, height: Int): Bitmap {
            if (width <= 0 || height <= 0) return source
            val key = "${path}_${width}_$height"
            bgScaledBitmapCache.get(key)?.let { return it }
            val scaled = Bitmap.createScaledBitmap(source, width, height, true)
            bgScaledBitmapCache.put(key, scaled)
            return scaled
        }

        private fun loadBgBitmap(path: String): Bitmap? = try {
            val ctx = appCtx
            if (path.startsWith("assets://")) {
                val assetPath = path.removePrefix("assets://")
                ctx.assets.open(assetPath).use { input ->
                    decodeSampledBitmap(input)
                }
            } else if (path.startsWith("content://")) {
                val uri = android.net.Uri.parse(path)
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    decodeSampledBitmap(input)
                }
            } else {
                val file = java.io.File(path)
                if (file.exists()) {
                    decodeSampledBitmapFile(path)
                } else {
                    val assetPath = if (path.startsWith("bg/")) path else "bg/$path"
                    kotlin.runCatching {
                        ctx.assets.open(assetPath).use { input ->
                            decodeSampledBitmap(input)
                        }
                    }.getOrNull()
                }
            }
        } catch (e: Exception) {
            null
        }

        private fun decodeSampledBitmap(input: java.io.InputStream): Bitmap? {
            val buffered = if (input.markSupported()) input else java.io.BufferedInputStream(input)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            buffered.mark(buffered.available())
            BitmapFactory.decodeStream(buffered, null, options)
            options.inSampleSize = calculateInSampleSize(options, bgSampleWidth, bgSampleHeight)
            options.inJustDecodeBounds = false
            buffered.reset()
            return BitmapFactory.decodeStream(buffered, null, options)
        }

        private fun decodeSampledBitmapFile(path: String): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            options.inSampleSize = calculateInSampleSize(options, bgSampleWidth, bgSampleHeight)
            options.inJustDecodeBounds = false
            return BitmapFactory.decodeFile(path, options)
        }

        private fun calculateInSampleSize(
            options: BitmapFactory.Options,
            reqWidth: Int,
            reqHeight: Int,
        ): Int {
            val (height, width) = options.outHeight to options.outWidth
            var inSampleSize = 1
            if (height > reqHeight || width > reqWidth) {
                val halfHeight = height / 2
                val halfWidth = width / 2
                while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize
        }

        fun clearBgBitmapCache() {
            bgBitmapCache.evictAll()
            bgScaledBitmapCache.evictAll()
        }

        fun copyBgImageToInternal(context: android.content.Context, sourcePath: String): String? {
            if (sourcePath.startsWith("assets://")) return sourcePath
            return try {
                val dir = java.io.File(context.filesDir, "bg_images")
                if (!dir.exists()) dir.mkdirs()
                val hash = Integer.toHexString(sourcePath.hashCode()).replace("-", "n")
                val ext = sourcePath.substringAfterLast('.', "png")
                val fileName = "bg_$hash.$ext"
                val destFile = java.io.File(dir, fileName)
                if (destFile.exists()) return destFile.absolutePath
                if (sourcePath.startsWith("content://")) {
                    val uri = android.net.Uri.parse(sourcePath)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        java.io.FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                } else {
                    val srcFile = java.io.File(sourcePath)
                    if (srcFile.exists()) {
                        srcFile.inputStream().use { input ->
                            java.io.FileOutputStream(destFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                    } else {
                        return sourcePath
                    }
                }
                destFile.absolutePath
            } catch (e: Exception) {
                sourcePath
            }
        }

        fun cleanupUnusedBgImages(context: android.content.Context, usedPaths: Set<String>) {
            val dir = java.io.File(context.filesDir, "bg_images")
            if (!dir.exists()) return
            dir.listFiles()?.forEach { file ->
                if (file.absolutePath !in usedPaths) {
                    bgBitmapCache.remove(file.absolutePath)
                    file.delete()
                }
            }
        }
        private val wordSpacingWorking by lazy {
            // issue 3785 3846
            val paint = PaintPool.obtain()
            val text = "一二 三"
            val width1 = paint.measureText(text)
            try {
                paint.wordSpacing = 10f
                val width2 = paint.measureText(text)
                width2 - width1 == 10f
            } catch (e: NoSuchMethodError) {
                false
            } finally {
                PaintPool.recycle(paint)
            }
        }
    }
}