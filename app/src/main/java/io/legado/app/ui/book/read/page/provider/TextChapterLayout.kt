package io.legado.app.ui.book.read.page.provider

import android.graphics.Paint
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.PageAnim
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.BookContent
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.BookmarkRelocator
import io.legado.app.help.book.ChapterTitleSplitter
import io.legado.app.help.book.getBookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.ImageProvider
import io.legado.app.model.ParagraphBubbleRenderer
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.entities.BookmarkNoteMark
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.utils.dpToPx
import io.legado.app.utils.fastSum
import io.legado.app.utils.getTextWidthsCompat
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.LinkedList
import kotlin.math.roundToInt
import android.util.Size
import android.util.Base64
import android.net.Uri
import androidx.core.text.HtmlCompat
import io.legado.app.constant.AppPattern.noWordCountRegex
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.atLeastApi28
import io.legado.app.ui.book.read.page.entities.column.TextHtmlColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider.reviewStr
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceStr
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceChar
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplacementChar
import io.legado.app.utils.StringUtils
import androidx.core.text.parseAsHtml
import androidx.core.util.component1
import androidx.core.util.component2
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.TextViewTagHandler.Companion.HR_PLACE_CHAR
import io.legado.app.help.TextViewTagHandler.Companion.HR_PLACE_STR
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.entities.column.textLengthInChapter
import io.legado.app.ui.book.read.config.highlight.HighlightRule
import io.legado.app.ui.book.read.config.highlight.HighlightRuleRepository
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStyle
import io.legado.app.ui.book.read.page.provider.ChapterProvider.reviewChar
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import splitties.init.appCtx
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext

/**
 * 章节文本排版器。
 *
 * 负责把章节内容、HTML 样式、链接、搜索状态和高亮规则转换成 TextPage/TextLine；
 * 高亮规则在这里完成正则匹配和 Span 标记，最终样式绘制交给 TextLine。
 */
class TextChapterLayout(
    val scope: CoroutineScope,
    private val textChapter: TextChapter,
    private val textPages: ArrayList<TextPage>,
    private val book: Book,
    private val bookContent: BookContent,
) {

    @Volatile
    private var listener: LayoutProgressListener? = textChapter

    private val paddingLeft = ChapterProvider.paddingLeft
    private val paddingRight = ChapterProvider.paddingRight
    private val paddingTop = ChapterProvider.paddingTop

    private val titlePaint = ChapterProvider.titlePaint
    private val titlePaintTextHeight = ChapterProvider.titlePaintTextHeight
    private val titlePaintFontMetrics = ChapterProvider.titlePaintFontMetrics
    // 标题分段后次行用的画笔，字号可单独设置
    private val titleSubPaint = ChapterProvider.titleSubPaint
    private val titleSubPaintTextHeight = ChapterProvider.titleSubPaintTextHeight
    private val titleSubPaintFontMetrics = ChapterProvider.titleSubPaintFontMetrics

    private val contentPaint = ChapterProvider.contentPaint
    private val reviewCharWidth by lazy { contentPaint.measureText(srcReplaceStr) * 1.5556f }

    // 高亮规则字体测宽专用画笔，参数在每次使用前按当前排版画笔设置
    private val highlightFontPaint = TextPaint().apply { isAntiAlias = true }
    private val contentPaintTextHeight = ChapterProvider.contentPaintTextHeight
    private val contentPaintFontMetrics = ChapterProvider.contentPaintFontMetrics

    private val titleTopSpacing = ChapterProvider.titleTopSpacing
    private val titleBottomSpacing = ChapterProvider.titleBottomSpacing
    private val lineSpacingExtra = ChapterProvider.lineSpacingExtra
    private val titleLineSpacing = ChapterProvider.titleLineSpacing
    private val paragraphSpacing = ChapterProvider.paragraphSpacing

    /** 九宫格适配方式的取值（与 HighlightRule.bgImageFit / TextLine.drawNineSlice 口径一致） */
    private val bgImageFitNine = 3

    /** 九宫格"强制"策略需要从列末尾扣掉的宽度（见 [computeNeighborPush]），按段落排版时写入 */
    private var columnTrimEnd: FloatArray? = null

    /**
     * HTML 段落的命中字距（px）：命中段首字符的左侧留白与尾字符的右侧留白。
     *
     * StaticLayout 已把留白算进推进宽度，列坐标取的是布局坐标，所以要把它从列范围里剥掉：
     * 首字符列右移留白量、尾字符列左收留白量，背景才不会被留白撑宽（见 [setTypeHtml]）。
     */
    private var matchSpacingBefore: FloatArray? = null
    private var matchSpacingAfter: FloatArray? = null

    /**
     * 九宫格"强制"策略在**段首带缩进**时给缩进额外让出的宽度（见 [computeNeighborPush]）。
     *
     * 两端对齐时首行缩进是用固定宽度的占位列重建的（见 [addCharsToLineFirst]），读不到宽度数组里
     * 那份加宽，所以单独带一份过来补在最后一个缩进列上。
     */
    private var columnIndentExtra: Float = 0f

    private val visibleHeight = ChapterProvider.visibleHeight
    private val visibleWidth = ChapterProvider.visibleWidth

    private val viewWidth = ChapterProvider.viewWidth
    private val doublePage = ChapterProvider.doublePage
    private val indentCharWidth = ChapterProvider.indentCharWidth
    private val stringBuilder = StringBuilder()

    private val paragraphIndent = ReadBookConfig.paragraphIndent
    private val titleMode = ReadBookConfig.titleMode
    private val useZhLayout = ReadBookConfig.useZhLayout
    private val allowPunctAtLineStart = ReadBookConfig.allowPunctAtLineStart
    private val isMiddleTitle = ReadBookConfig.isMiddleTitle
    private val isRightTitle = ReadBookConfig.isRightTitle
    private val textFullJustify = ReadBookConfig.textFullJustify
    private val adaptSpecialStyle = AppConfig.adaptSpecialStyle

    // 保留空行：ContentProcessor 会为空行放进空段落，这里给它一个等高的空行
    private val keepBlankLine = AppConfig.keepBlankLine
    private val pageAnim = book.getPageAnim()
    private val compiledHighlightRules by lazy {
        HighlightRuleRepository.loadEnabledRules(appCtx).mapNotNull { rule ->
            kotlin.runCatching {
                CompiledHighlightRule(
                    rule = rule,
                    regex = rule.toRegex(),
                )
            }.getOrNull()
        }
    }

    private var pendingTextPage = TextPage()

    /**
     * 覆盖到本章的书签原始记录，**只在排版期查库一次**。
     *
     * 走 BookmarkDao.getHighlightsByChapter 在 SQL 里按章过滤：一本书的书签可能上千条，
     * 全查出来再在内存里筛会拖慢每次排版（排版是同步阻塞在 IO 线程上的）。
     * 查询失败按"没有高亮"处理，不能让书签表的异常把整章排版带崩。
     *
     * 之所以不用 `by lazy`：命中测试（点击划线唤出菜单、点击备注标识看备注）跑在 UI 线程上，
     * lazy 的首次求值会把那次查库拖到主线程。改成普通字段 + 排版期显式求值，
     * UI 侧经 [resolvedBookmarks] 只能读到已解析好的结果。
     */
    private var resolvedBookmarks: List<Bookmark> = emptyList()

    /**
     * 本章已解析的书签记录，供 UI 线程做命中测试。
     *
     * 排版未跑完时返回空列表——此时页面本身也还不存在，正常时序下不会走到。
     * 刻意不提供"未解析就去查库"的兜底：主线程查库换一次点击命中不值得。
     */
    val chapterBookmarks: List<Bookmark> get() = resolvedBookmarks

    /** 本章要渲染的高亮区间，由 [resolvedBookmarks] 编译而来（同一份数据，不重复查库） */
    private var chapterHighlights: List<CompiledBookmarkHighlight> = emptyList()

    /**
     * 本章要挂「带备注」标识的锚点，同样由 [resolvedBookmarks] 派生。
     *
     * 排版循环每行都要读它，所以求值一次缓存下来，不能在 [collectNoteMarks] 里现算——
     * 一章几百行，每行都过滤一遍书签列表是白扔的开销。
     */
    private var noteMarkAnchors: List<NoteMarkAnchor> = emptyList()

    /**
     * 求值本章书签：查一次库，同时算出渲染用的区间列表和标识锚点。
     *
     * 在 init 的 IO 协程体最前面调用一次，此后 [chapterBookmarks]、
     * [chapterHighlights] 与 [noteMarkAnchors] 都是纯内存读取。
     *
     * @param layoutText 与排版字符序列等价的章节全文（见 [buildLayoutEquivalentText]），
     *   为 null 表示无法等价重建，此时退化为「完全按存下来的偏移渲染」。
     */
    private fun resolveChapterBookmarks(layoutText: String?) {
        resolvedBookmarks = kotlin.runCatching {
            appDb.bookmarkDao.getHighlightsByChapter(book.name, book.author, bookChapter.index)
        }.getOrElse {
            AppLog.put("读取书签高亮失败", it)
            emptyList()
        }
        if (layoutText != null) {
            // 换源后重定位章内偏移（问题 #13）。分两层解决，缺一不可：
            // - 章节层：换源时按章节名把书签归位（见 BookmarkSourceMigrator），
            //   否则旧 chapterIndex 会让 getHighlightsByChapter 的区间条件筛掉
            //   全部书签，这里连数据都拿不到；
            // - 正文层：下面这一步，用 BookmarkRelocator 的三级匹配
            //   （精确 → 片段 → 滑窗容错）重算偏移，容忍盗版源的错字与分段差异。
            //
            // ⚠️ **必须用排版坐标系，不能用纯正文原文**（问题 #1/#2 的根因）：
            // 书签里的 chapterPos / endChapterPos 与 TextLine.chapterPosition 同一套坐标系，
            // 而后者把**标题**也算进偏移了 —— getTextChapter 排标题时走 setTypeText(isTitle=true)，
            // 函数末尾 `stringBuilder.append("\n")`，所以每行正文的 chapterPosition 都含
            // 「标题各行的字数 + 每行段末的 1」这个前缀。
            // 早先这里传的是 bookContent.toString()（= textList 用 "\n" 拼起来的纯正文），
            // 少了这段前缀，于是：
            //   1) 在正文里算出来的偏移被当成排版偏移用 → 划线整体前移一个标题长度，
            //      表现为「划的是这段、画到了前一段」（问题 #2）；
            //   2) 换源时 near 也是错的，正文里 indexOf 就近匹配会挑中另一处的同一个字，
            //      划一个字就可能命中「渡的」「的手」（问题 #1）。
            val index = bookChapter.index
            resolvedBookmarks = BookmarkRelocator.run {
                resolvedBookmarks.map { it.relocateIn(layoutText, index) }
            }
        }
        chapterHighlights = resolvedBookmarks.mapNotNull { it.toCompiledHighlight(bookChapter.index) }
        noteMarkAnchors = resolveNoteMarkAnchors()
    }

    /**
     * 构造与排版字符序列**完全等价**的章节全文，供换源重定位使用。
     *
     * 书签的 `chapterPos` / `endChapterPos` 与 [TextLine.chapterPosition] 属同一套坐标系，
     * 而那个坐标系的字符序列**不是原文**，是排版器加工后的结果。必须逐条复现：
     * - 标题占一段前缀：[getTextChapter] 先排标题，每个标题行末尾
     *   `stringBuilder.append("\n")`；标题首行若带 [BookChapter.imgUrl]，无论样式
     *   都额外占 1 个字符（小图写占位字符、大图走 [setTypeImage] 里的 `append(" ")`）；
     * - 每个 `<img>` 恰好占 1 个字符：`TEXT` 风格写 [reviewChar]、`text` 风格写
     *   [srcReplaceChar]、大图同样是 1 个字符 —— 所以这里**不需要**解析图片尺寸与样式，
     *   也因此 [preprocessBubbleJs] 改写 img src 内容不影响字符数；
     * - 原文里的 [srcReplaceChar] 换成 [srcReplacementChar]（与 [layoutBodyContents] 一致）；
     * - 每段末尾追加一个 `"\n"`；
     * - `[newpage]` 段与空行段（[keepBlankLine] 开启时）只占位、不产生任何字符，
     *   也**不**追加换行。
     *
     * 早先这里只补标题前缀、正文直接用 `bookContent.toString()`，于是含 `<img>`、
     * 含替换字符或含空行段的章节整体错位：偏移被当成排版偏移使用，表现为
     * 「划的是这段、画到了前一段」（问题 #2）；换源时 `near` 同样错，就近匹配会
     * 挑中另一处的同一个字（问题 #1）。
     *
     * 标题是否排版照抄排版侧判据 `titleMode != 2 || isVolume || contents.isEmpty()`：
     * 注意是 `||` —— 卷名章节、正文为空的章节**都**要排标题。旧实现写成
     * `titleMode == 2 || isVolume` 就提前返回，卷名章节会少一整段前缀。
     *
     * @return 与排版字符序列等价的全文；无法等价重建时返回 null（见内联说明）
     */
    private fun buildLayoutEquivalentText(contents: List<String>): String? {
        val prefix = StringBuilder()
        if (titleMode != 2 || bookChapter.isVolume || contents.isEmpty()) {
            val titleLines = ChapterTitleSplitter.split(
                displayTitle,
                ReadBookConfig.titleSplitMode,
                ReadBookConfig.titleSplitValue,
            ).splitNotBlank("\n")
            titleLines.forEachIndexed { index, line ->
                prefix.append(line)
                if (index == 0 && !bookChapter.imgUrl.isNullOrEmpty()) {
                    prefix.append(reviewChar)
                }
                prefix.append('\n')
            }
        }
        val body = StringBuilder()
        val sb = StringBuffer()
        for (content in contents) {
            if (adaptSpecialStyle) {
                val trimmed = content.trim()
                // [newpage] 只触发换页，不产生字符、也不追加段末换行
                if (trimmed == "[newpage]") continue
                // <usehtml> 走 [setTypeHtml]，字符序列由 StaticLayout 解析 HTML 决定，
                // 排版前无法等价复现。宁可让调用方退化为「按库里偏移渲染」，
                // 也不要拿一份长度不对的文本去重定位 —— 那必然把书签推到错处。
                if (trimmed.startsWith("<usehtml>")) return null
            }
            if (keepBlankLine && content.isBlank()) continue
            val text = content.replace(srcReplaceChar, srcReplacementChar)
            sb.setLength(0)
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                matcher.appendReplacement(sb, reviewChar.toString())
            }
            matcher.appendTail(sb)
            body.append(sb)
            body.append('\n')
        }
        return prefix.append(body).toString()
    }

    /**
     * 挑出「本章该出标识」的书签，转成 [NoteMarkAnchor]。
     *
     * 三个过滤条件缺一不可：
     * - `isTextHighlight`：位置书签没有划线，末端也就没有"末端"可挂；
     * - `content` 非空：备注为空时不该出标识，否则纯高亮的页面右侧会挂满点不到备注的三角；
     * - `endChapterIndex == 本章`：**只在末章出**。跨章高亮在非末章调
     *   [Bookmark.highlightEndIn] 拿到的是 [Int.MAX_VALUE]（表示"一直到章尾"），
     *   这个值会让 [collectNoteMarks] 的行区间判定对每一行都成立，
     *   整章每行右侧都会画一个三角。末章过滤是唯一能把 [Int.MAX_VALUE] 挡在
     *   进入排版循环之前的地方，所以必须在这里做，不能指望下游。
     *
     * `end <= 0` 挡的是脏数据：终点为 0 的高亮没有可见末端，画出来会贴在章首。
     */
    private fun resolveNoteMarkAnchors(): List<NoteMarkAnchor> {
        val targetChapter = bookChapter.index
        return resolvedBookmarks.mapNotNull { bookmark ->
            if (!bookmark.isTextHighlight) return@mapNotNull null
            if (bookmark.content.isBlank()) return@mapNotNull null
            if (bookmark.endChapterIndex != targetChapter) return@mapNotNull null
            val end = bookmark.highlightEndIn(targetChapter)
            if (end <= 0) return@mapNotNull null
            NoteMarkAnchor(
                time = bookmark.time,
                color = bookmark.highlightColor,
                end = end,
            )
        }
    }



    private val bookChapter inline get() = textChapter.chapter
    private val displayTitle inline get() = textChapter.title
    private val chaptersSize inline get() = textChapter.chaptersSize

    private var durY = 0f
    private var absStartX = paddingLeft
    private var floatArray = FloatArray(128)
    // 首排和后续正文、提示共用一条排版顺序，不能在首排结束前修改末页。
    private val appendMutex = Mutex(locked = true)
    private val job: Coroutine<*>

    var exception: Throwable? = null

    var channel = Channel<TextPage>(Channel.UNLIMITED)

    init {
        job = Coroutine.async(
            scope,
            start = CoroutineStart.LAZY,
            executeContext = IO,
        ) {
            // 书签求值必须在协程体内（IO 线程）：TextChapterLayout 的构造点
            // ChapterProvider.getTextChapterAsync 可能在主线程被调用，放在 init 里
            // 会把那次查库拖到主线程。原来用 by lazy 时首次求值发生在
            // mergeBookmarkStyles（已在 IO 上），这里显式提前到排版最前面，
            // 保证正文与标题两条路径都能读到。
            resolveChapterBookmarks(buildLayoutEquivalentText(bookContent.textList))
            launch {
                val bookSource = book.getBookSource() ?: return@launch
                BookHelp.saveImages(bookSource, book, bookChapter, bookContent.toString())
            }
            getTextChapter(book, bookChapter, displayTitle, bookContent)
        }.onError {
            exception = it
            onException(it)
        }.onCancel {
            channel.cancel()
        }
        job.invokeOnCompletion { appendMutex.unlock() }
        job.start()
    }

    fun cancel() {
        job.cancel()
        listener = null
    }

    /** 由阅读协程在 IO 线程调用，完成时末页已经可以刷新。 */
    suspend fun appendContent(newContents: List<String>) {
        if (newContents.isEmpty()) return
        appendMutex.withLock {
            if (job.isCancelled || exception != null) return
            try {
                appendContentInternal(newContents)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("追加内容失败: ${e.localizedMessage}", e)
            }
        }
    }

    private suspend fun appendContentInternal(newContents: List<String>) {
        val processedContents = if (newContents.any { AppPattern.imgPattern.matcher(it).find() }) {
            preprocessBubbleJs(newContents)
        } else newContents
        val imageStyle = book.getImageStyle()
        val isTextImageStyle = imageStyle.equals(Book.imgStyleText, true)
        val bodyHighlightStyles = buildBodyHighlightStyles(processedContents)

        // 续排逻辑：如果最后一页没排满，摘回来继续排
        if (textPages.isNotEmpty()) {
            val lastPage = textPages.last()
            val lastLine = lastPage.lines.lastOrNull()
            if (lastLine != null && !lastLine.isParagraphEnd) {
                // 最后一行不是段落结尾，说明页面没排满，摘回来续排
                AppLog.putReaderDebug("懒加载排版: 最后一页未排满，摘回续排，当前页行数=${lastPage.lines.size}")
                pendingTextPage = lastPage
                pendingTextPage.isResumed = true
                textPages.removeAt(textPages.lastIndex)
                // 恢复排版状态
                durY = lastLine.lineBottom
                stringBuilder.clear()
                // 重建 stringBuilder 内容（从该页第一行开始）
                for (line in lastPage.lines) {
                    stringBuilder.append(line.text)
                    if (line.isParagraphEnd) stringBuilder.append("\n")
                }
            } else if (lastLine != null && lastLine.isParagraphEnd && lastPage.height < visibleHeight) {
                // 段落结束了但页面还有空间，也摘回来续排
                AppLog.putReaderDebug("懒加载排版: 最后一页有剩余空间，摘回续排，当前高度=${lastPage.height}, 可视高度=$visibleHeight")
                pendingTextPage = lastPage
                textPages.removeAt(textPages.lastIndex)
                durY = lastPage.height
                stringBuilder.clear()
                for (line in lastPage.lines) {
                    stringBuilder.append(line.text)
                    if (line.isParagraphEnd) stringBuilder.append("\n")
                }
            }
        }

        layoutBodyContents(
            contents = processedContents,
            imageStyle = imageStyle,
            isTextImageStyle = isTextImageStyle,
            bodyHighlightStyles = bodyHighlightStyles,
            breakPageAfterImage = true,
        )

        val textPage = pendingTextPage
        val endPadding = 20.dpToPx()
        val durYPadding = durY + endPadding
        if (textPage.height < durYPadding) {
            textPage.height = durYPadding
        } else {
            textPage.height += endPadding
        }
        textPage.text = stringBuilder.toString()
        currentCoroutineContext().ensureActive()
        onPageCompleted()

        pendingTextPage = TextPage()
        stringBuilder.clear()
        durY = 0f
        absStartX = paddingLeft
    }

    /**
     * 正文段落排版主循环，首次排版与懒加载续排共用。
     *
     * @param breakPageAfterImage 大图之后是否强制换页：首排仅在单图模式下换页，续排始终换页（沿用既有行为）
     * @return 本次排版的正文字数
     */
    private suspend fun layoutBodyContents(
        contents: List<String>,
        imageStyle: String?,
        isTextImageStyle: Boolean,
        bodyHighlightStyles: BodyHighlightStyles,
        breakPageAfterImage: Boolean,
    ): Int {
        val sb = StringBuffer()
        var isSetTypedImage = false
        var wordCount = 0
        for ((contentIndex, content) in contents.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (adaptSpecialStyle) {
                val text = content.trim()
                if (text == "[newpage]") {
                    prepareNextPageIfNeed()
                    continue
                } else if (text.startsWith("<usehtml>")) {
                    val endInt = text.lastIndexOf("<")
                    if (endInt > 9) {
                        setTypeHtml(imageStyle, book, text.substring(9, endInt))
                        continue
                    }
                }
            }
            if (keepBlankLine && content.isBlank()) {
                // 空行占位段落：只占一行的高度，不产生字符
                addBlankLine()
                continue
            }
            var text = content.replace(srcReplaceChar, srcReplacementChar)
            if (isTextImageStyle) {
                val srcList = LinkedList<String>()
                val clickList = LinkedList<String?>()
                sb.setLength(0)
                val matcher = AppPattern.imgPattern.matcher(text)
                while (matcher.find()) {
                    matcher.group(1)?.let { src ->
                        val bubbleResult = tryParseForcedBubbleSrcWithClick(src)
                        srcList.add(bubbleResult.renderSrc)
                        clickList.add(bubbleResult.click)
                        matcher.appendReplacement(sb, srcReplaceStr)
                    }
                }
                matcher.appendTail(sb)
                text = sb.toString()
                wordCount += text.replace(noWordCountRegex, "").length
                setTypeText(
                    book,
                    text,
                    contentPaint,
                    contentPaintTextHeight,
                    contentPaintFontMetrics,
                    imageStyle,
                    srcList = srcList,
                    clickList = clickList,
                    bodyHighlightStyles = bodyHighlightStyles,
                    bodyHighlightStart = bodyHighlightStyles.startAt(contentIndex),
                )
            } else {
                if (breakPageAfterImage && isSetTypedImage) {
                    isSetTypedImage = false
                    prepareNextPageIfNeed()
                }
                var start = 0
                // 本段排版文本在全文中的起始偏移；被大图拆成多段时随 flush / 跳图推进
                var layoutTextOffset = bodyHighlightStyles.startAt(contentIndex)
                val srcList = LinkedList<String>()
                val clickList = LinkedList<String?>()
                sb.setLength(0)
                var isFirstLine = true
                if (content.contains("<img")) {
                    val matcher = AppPattern.imgPattern.matcher(text)
                    while (matcher.find()) {
                        currentCoroutineContext().ensureActive()
                        val img = resolveBodyImage(matcher.group(1)!!, imageStyle)
                        if (start < matcher.start()) {
                            sb.append(text.subSequence(start, matcher.start()))
                        }
                        when (img.style) {
                            "TEXT" -> {
                                sb.append(reviewChar)
                                srcList.add(img.src)
                                clickList.add(img.click)
                            }
                            "text" -> {
                                sb.append(srcReplaceChar)
                                srcList.add(img.src)
                                clickList.add(img.click)
                            }
                            else -> {
                                val textBefore = sb.toString()
                                if (textBefore.isNotBlank()) {
                                    wordCount += textBefore.replace(noWordCountRegex, "").length
                                    setTypeText(
                                        book,
                                        textBefore,
                                        contentPaint,
                                        contentPaintTextHeight,
                                        contentPaintFontMetrics,
                                        "TEXT",
                                        isFirstLine = isFirstLine,
                                        srcList = srcList,
                                        clickList = clickList,
                                        bodyHighlightStyles = bodyHighlightStyles,
                                        bodyHighlightStart = layoutTextOffset,
                                    )
                                    layoutTextOffset += textBefore.length
                                    sb.setLength(0)
                                    isFirstLine = false
                                }
                                setTypeImage(
                                    book,
                                    img.src,
                                    contentPaintTextHeight,
                                    img.style,
                                    img.size,
                                    img.click,
                                    img.isAnimated,
                                )
                                // 大图不进排版文本，跳过全文中对应的占位字符
                                layoutTextOffset += 1
                                isSetTypedImage = true
                            }
                        }
                        start = matcher.end()
                    }
                }
                if (start < content.length) {
                    if (breakPageAfterImage && isSetTypedImage) {
                        isSetTypedImage = false
                        prepareNextPageIfNeed()
                    }
                    sb.append(content.subSequence(start, content.length))
                }
                text = sb.toString()
                if (text.isNotBlank()) {
                    wordCount += text.replace(noWordCountRegex, "").length
                    setTypeText(
                        book,
                        text,
                        contentPaint,
                        contentPaintTextHeight,
                        contentPaintFontMetrics,
                        "TEXT",
                        isFirstLine = isFirstLine,
                        srcList = srcList,
                        clickList = clickList,
                        bodyHighlightStyles = bodyHighlightStyles,
                        bodyHighlightStart = layoutTextOffset,
                    )
                }
            }
            pendingTextPage.lines.lastOrNull()?.isParagraphEnd = true
            stringBuilder.append("\n")
        }
        return wordCount
    }

    /**
     * 排版一个空行：占一行的高度，不产生任何字符列。
     *
     * 空行由 [io.legado.app.help.book.ContentProcessor] 在开启"保留空行"时以空段落的形式
     * 放进 textList，这里给它一个与正文行等高的空行，原文的空行在排版结果里就仍然留白。
     *
     * 空行不是段落，有三处约束：
     * - **不能**标记 [TextLine.isParagraphEnd]，也**不能**往 stringBuilder 追加 "\n"：
     *   page.text 里会多出一个换行，而朗读的 contentList 会把空文本条目过滤掉
     *   （BaseReadAloudService: `.split("\n").filter { it.isNotEmpty() }`），两个列表从此错位，
     *   听书高亮就会跟不上实际朗读的段落。
     * - **不能**保留 [calcTextLinePosition] 算出来的段落号（故随后归零）：空行恰好排在分页边界
     *   （它正好是某页最后一行、下一段从下一页开头排）时，该页会多出一个 0 字长的"幽灵段落"，
     *   `TextPage.paragraphs` 比正文多一条，按页听书的段落索引
     *   （[TextChapter.getParagraphNum] 的 pageSplit 分支）与实际朗读段落从此错一位。
     * - 段落号归零不会断号：下一段的首行按 `paragraphNum > 0` 找到的是上一段的末行，
     *   仍接在上一段之后编号。
     */
    private suspend fun addBlankLine() {
        prepareNextPageIfNeed(durY + contentPaintTextHeight)
        val textLine = TextLine()
        textLine.text = ""
        // 只借 calcTextLinePosition 算好行在章节/页面里的字符位置，段落号随后归零
        calcTextLinePosition(textPages, textLine, stringBuilder.length)
        textLine.paragraphNum = 0
        textLine.upTopBottom(durY, contentPaintTextHeight, contentPaintFontMetrics)
        val textPage = pendingTextPage
        textPage.addLine(textLine)
        durY += contentPaintTextHeight * lineSpacingExtra
        if (textPage.height < durY) {
            textPage.height = durY
        }
    }

    private class BodyImage(
        val src: String,
        val style: String?,
        val size: Size,
        val click: String?,
        val isAnimated: Boolean,
    )

    /**
     * 解析正文 <img> 的地址与 URL 选项（style/width/click），并按尺寸推断默认样式
     */
    private suspend fun resolveBodyImage(rawImgSrc: String, imageStyle: String?): BodyImage {
        val bubbleResult = tryParseForcedBubbleSrcWithClick(rawImgSrc)
        val imgSrc = bubbleResult.renderSrc
        val isBubble = ParagraphBubbleRenderer.isBubbleSrc(imgSrc)
        var style: String? = if (isBubble) "TEXT" else null
        var click: String? = bubbleResult.click
        var imgSize = safeImageSize(book, imgSrc)
        // 气泡 URL 走软件渲染，跳过动图检测避免无意义判断
        val isAnimated = if (isBubble) false else ImageProvider.isAnimated(book, imgSrc, ReadBook.bookSource)
        val urlMatcher = paramPattern.matcher(imgSrc)
        if (urlMatcher.find()) {
            var width: String? = null
            val urlOptionStr = imgSrc.substring(urlMatcher.end())
            GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()?.let { map ->
                map.forEach { (key, value) ->
                    when (key) {
                        "style" -> style = value
                        "width" -> width = value
                        "click" -> if (click == null) click = value
                    }
                }
            }
            width?.let { value ->
                if (value.endsWith("%")) {
                    value.dropLast(1).toIntOrNull()?.let { percentage ->
                        val imgWidth = visibleWidth * percentage / 100
                        val (sizeHeight, sizeWidth) = imgSize
                        imgSize = Size(imgWidth, sizeHeight * imgWidth / sizeWidth)
                    }
                } else {
                    value.toIntOrNull()?.let { width ->
                        val (sizeHeight, sizeWidth) = imgSize
                        imgSize = Size(width, sizeHeight * width / sizeWidth)
                    }
                }
            }
        }
        val finalStyle = style ?: if (imgSize.width < SMALL_IMAGE_THRESHOLD_PX &&
            imgSize.height < SMALL_IMAGE_THRESHOLD_PX
        ) {
            "text"
        } else {
            imageStyle
        }
        return BodyImage(imgSrc, finalStyle, imgSize, click, isAnimated)
    }

    /**
     * 排版期取图片尺寸：单张图下载失败只落占位尺寸（按竖版漫画常见 2:3 比例排出可重试的图列），
     * 异常不外抛——一张坏图不能打断整章排版
     */
    private suspend fun safeImageSize(book: Book, src: String): Size {
        return kotlin.runCatching {
            ImageProvider.getImageSize(book, src, ReadBook.bookSource)
        }.onFailure {
            if (it is CancellationException) throw it
            AppLog.put("图片尺寸获取失败，占位排版后可重试：\n${it.localizedMessage}")
        }.getOrDefault(Size(visibleWidth, visibleWidth * 3 / 2))
    }

    private fun onPageCompleted() {
        val textPage = pendingTextPage
        textPage.index = textPages.size
        textPage.chapterIndex = bookChapter.index
        textPage.chapterSize = chaptersSize
        textPage.title = displayTitle
        textPage.doublePage = doublePage
        textPage.paddingTop = paddingTop
        textPage.isCompleted = true
        textPage.textChapter = textChapter
        textPage.upLinesPosition()
        textPage.upRenderHeight()
        textPages.add(textPage)
        if (!textPage.isResumed) {
            channel.trySend(textPage)
        }
        try {
            listener?.onLayoutPageCompleted(textPages.lastIndex, textPage)
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        }
    }

    private fun onCompleted() {
        channel.close()
        try {
            listener?.onLayoutCompleted()
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        } finally {
            listener = null
        }
    }

    private fun onException(e: Throwable) {
        channel.close(e)
        if (e is CancellationException) {
            listener = null
            return
        }
        try {
            listener?.onLayoutException(e)
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        } finally {
            listener = null
        }
    }

    /**
     * 获取拆分完的章节数据
     */
    private suspend fun getTextChapter(
        book: Book,
        bookChapter: BookChapter,
        displayTitle: String,
        bookContent: BookContent,
    ) {
        val contents = preprocessBubbleJs(bookContent.textList)
        val imageStyle = book.getImageStyle()
        val isSingleImageStyle = imageStyle.equals(Book.imgStyleSingle, true)

        if (titleMode != 2 || bookChapter.isVolume || contents.isEmpty()) {
            var firstLine = true
            // 标题非隐藏
            // 分段只在这一处改动显示用的字符串，不写回 displayTitle：页眉页脚、书架、目录、
            // 朗读标题仍用未分段的标题，替换规则与正文首行去重的判断对象也不会被改动
            val showTitle = ChapterTitleSplitter.split(
                displayTitle,
                ReadBookConfig.titleSplitMode,
                ReadBookConfig.titleSplitValue,
            )
            // 只有本次分段真正切出了多行，标题各行之间才改用独立的标题行距（不跟随正文行距段距）。
            // 用 showTitle != displayTitle 判定而非单纯看行数：书源自带的换行标题在未开启
            // 分段（或分段未命中）时仍按正文行距排，不受这项新设置影响
            val titleLines = showTitle.splitNotBlank("\n")
            val useTitleLineSpacing = titleLines.size > 1 && showTitle != displayTitle
            titleLines.forEach { text ->
                val srcList = LinkedList<String>()
                val clickList = LinkedList<String?>()
                // firstLine 下面会被置 false，先把本行是不是首行记下来，供字号与封面图判断
                val isTitleFirstLine = firstLine
                val titleImg = if (firstLine) {
                    firstLine = false
                    bookChapter.imgUrl
                } else {
                    null
                }
                val imgText = if (titleImg.isNullOrEmpty()) {
                    null
                } else {
                    val urlMatcher = paramPattern.matcher(titleImg)
                    var click: String? = null
                    var style: String? = if (ParagraphBubbleRenderer.isBubbleSrc(titleImg)) "TEXT" else null
                    var imgSize = safeImageSize(book, titleImg)
                    val isAnimated = ImageProvider.isAnimated(book, titleImg, ReadBook.bookSource)
                    if (urlMatcher.find()) {
                        var width: String? = null
                        val urlOptionStr = titleImg.substring(urlMatcher.end())
                        GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()
                            ?.let { map ->
                                map.forEach { (key, value) ->
                                    when (key) {
                                        "style" -> style = value
                                        "width" -> width = value
                                        "click" -> click = value
                                    }
                                }
                            }
                        width?.let {
                            if (width.endsWith("%")) {
                                width.dropLast(1).toIntOrNull()?.let { percentage ->
                                    val imgWidth = visibleWidth * percentage / 100
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(imgWidth, sizeHeight * imgWidth / sizeWidth)
                                }
                            } else {
                                width.toIntOrNull()?.let { width ->
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(width, sizeHeight * width / sizeWidth)
                                }
                            }
                        }
                    }
                    if (style == null) {
                        style = if (imgSize.width < 80 && imgSize.height < 80) {
                            "text"
                        } else {
                            imageStyle
                        }
                    }
                    when (style) {
                        "text" -> {
                            srcList.add(titleImg)
                            clickList.add(click)
                            srcReplaceChar
                        }
                        "TEXT" -> {
                            srcList.add(titleImg)
                            clickList.add(click)
                            reviewChar
                        }
                        else -> {
                            setTypeImage(
                                book,
                                titleImg,
                                contentPaintTextHeight,
                                style,
                                imgSize,
                                click,
                                isAnimated,
                            )
                            null
                        }
                    }
                }
                setTypeText(
                    book,
                    if (imgText != null) text + imgText else text,
                    if (isTitleFirstLine) titlePaint else titleSubPaint,
                    if (isTitleFirstLine) titlePaintTextHeight else titleSubPaintTextHeight,
                    if (isTitleFirstLine) titlePaintFontMetrics else titleSubPaintFontMetrics,
                    imageStyle,
                    srcList = srcList,
                    clickList = clickList,
                    isTitle = true,
                    emptyContent = contents.isEmpty(),
                    isVolumeTitle = bookChapter.isVolume,
                    useTitleLineSpacing = useTitleLineSpacing,
                )
                pendingTextPage.lines.last().isParagraphEnd = true
                stringBuilder.append("\n")
            }
            durY += titleBottomSpacing

            // 如果是单图模式且当前页有内容，强制分页
            if (isSingleImageStyle && pendingTextPage.lines.isNotEmpty() && contents.isNotEmpty()) {
                prepareNextPageIfNeed()
            }
        }

        val isTextImageStyle = imageStyle.equals(Book.imgStyleText, true)
        val bodyHighlightStyles = buildBodyHighlightStyles(contents)

        val wordCount = layoutBodyContents(
            contents = contents,
            imageStyle = imageStyle,
            isTextImageStyle = isTextImageStyle,
            bodyHighlightStyles = bodyHighlightStyles,
            breakPageAfterImage = isSingleImageStyle,
        )
        // 提示段落以及被排除的正文不能改写目录字数。
        if (!bookChapter.cacheQualityExcluded) {
            val chapterWordCount = StringUtils.wordCountFormat(wordCount.toString())
            bookChapter.wordCount = chapterWordCount
            appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, chapterWordCount)
        }
        val textPage = pendingTextPage
        val endPadding = 20.dpToPx()
        val durYPadding = durY + endPadding
        if (textPage.height < durYPadding) {
            textPage.height = durYPadding
        } else {
            textPage.height += endPadding
        }
        textPage.text = stringBuilder.toString()
        currentCoroutineContext().ensureActive()
        onPageCompleted()
        pendingTextPage = TextPage()
        stringBuilder.clear()
        durY = 0f
        absStartX = paddingLeft
        onCompleted()
    }

    /**
     * 排版图片
     */
    private suspend fun setTypeImage(
        book: Book,
        src: String,
        textHeight: Float,
        imageStyle: String?,
        size: Size,
        click: String?,
        isAnimated: Boolean = false,
    ) {
        if (size.width > 0 && size.height > 0) {
            prepareNextPageIfNeed(durY)
            var height = size.height
            var width = size.width
            when (imageStyle?.uppercase()) {
                Book.imgStyleFull -> {
                    width = visibleWidth
                    height = size.height * visibleWidth / size.width
                    if (pageAnim != PageAnim.scrollPageAnim && height > visibleHeight - durY) {
                        if (height > visibleHeight) {
                            width = width * visibleHeight / height
                            height = visibleHeight
                        }
                        prepareNextPageIfNeed(durY + height)
                    }
                }

                Book.imgStyleSingle -> {
                    width = visibleWidth
                    height = size.height * visibleWidth / size.width
                    if (height > visibleHeight) {
                        width = width * visibleHeight / height
                        height = visibleHeight
                    }
                    if (durY > 0f) {
                        prepareNextPageIfNeed()
                    }

                    // 图片竖直方向居中：调整 Y 坐标
                    if (height < visibleHeight) {
                        val adjustHeight = (visibleHeight - height) / 2f
                        durY = adjustHeight // 将 Y 坐标设置为居中位置
                    }
                }

                else -> {
                    if (size.width > visibleWidth) {
                        height = size.height * visibleWidth / size.width
                        width = visibleWidth
                    }
                    if (height > visibleHeight) {
                        width = width * visibleHeight / height
                        height = visibleHeight
                    }
                    prepareNextPageIfNeed(durY + height)
                }
            }
            val textLine = TextLine(isImage = true)
            textLine.text = " "
            textLine.lineTop = durY + paddingTop
            durY += height
            textLine.lineBottom = durY + paddingTop
            val (start, end) = if (visibleWidth > width) {
                when (imageStyle?.uppercase()) {
                    "RIGHT" -> Pair(visibleWidth - width, visibleWidth)
                    "LEFT" -> Pair(0f, width)
                    else -> {
                        val adjustWidth = (visibleWidth - width) / 2f
                        Pair(adjustWidth, adjustWidth + width)
                    }
                }
            } else {
                Pair(0f, width)
            }
            textLine.addColumn(
                ImageColumn(
                    start = absStartX + start.toFloat(),
                    end = absStartX + end.toFloat(),
                    src = src,
                    click = click,
                    isAnimated = isAnimated,
                ),
            )
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(" ") // 确保翻页时索引计算正确
            pendingTextPage.addLine(textLine)
        }
        durY += textHeight * paragraphSpacing / 10f
    }

    /**
     * 排版html样式
     */
    private suspend fun setTypeHtml(
        imageStyle: String?,
        book: Book,
        htmlContent: String,
    ) {
        val textViewTagHandler = TextViewTagHandler()
        val spanned = applyHighlightRules(
            SpannableStringBuilder(
                htmlContent.parseAsHtml(
                    HtmlCompat.FROM_HTML_MODE_COMPACT,
                    tagHandler = textViewTagHandler,
                ),
            ),
        )
        val width = visibleWidth
        val textPaint = contentPaint
        // 九宫格"强制"策略：HTML 走 StaticLayout，只有把推开的宽度挂到邻字身上（Span），
        // 断行与两端对齐才会一起生效
        val neighborPush = computeNeighborPush(
            spanned,
            collectForcedBleedSegments(spanned),
            textPaint,
        ) { index -> textPaint.measureText(spanned, index, index + 1) }
        columnTrimEnd = neighborPush?.trimEnd
        columnIndentExtra = neighborPush?.indentAdd ?: 0f
        neighborPush?.let { push ->
            for (i in push.widthAdd.indices) {
                if (push.widthAdd[i] > 0f) {
                    spanned.setSpan(
                        HighlightSpacingSpan(push.widthAdd[i]),
                        i,
                        i + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
        // 命中字距：同样挂到字符自身的推进宽度上，StaticLayout 断行与两端对齐才按真实宽度算；
        // 留白量另存一份，建列时从列范围里剥掉（背景不跟着变宽）。
        // 备注气泡让位也在这条通道上（问题 #10）：那段 HTML 在整个章节里的起点即
        // 段末的章节偏移，必须用它换算锚点，否则气泡会跑到别处或多让一格。
        val htmlBaseOffset = chapterOffsetOf(stringBuilder.length)
        applyMatchLetterSpacing(spanned, htmlBaseOffset)
        val textColor = ReadBookConfig.textColor
        if (textPaint.color != textColor) {
            textPaint.color = textColor
        }
        val staticLayout = if (atLeastApi28) {
            StaticLayout.Builder.obtain(spanned, 0, spanned.length, textPaint, width)
                .setIncludePad(true)
                .setUseLineSpacingFromFallbacks(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            StaticLayout(
                spanned,
                textPaint,
                width,
                Layout.Alignment.ALIGN_NORMAL,
                1f,
                0f,
                true,
            )
        }
        val tempPaint = TextPaint(textPaint)
        for (lineIndex in 0 until staticLayout.lineCount) {
            val lineStart = staticLayout.getLineStart(lineIndex)
            val lineEnd = staticLayout.getLineEnd(lineIndex)
            if (lineStart == lineEnd) { // 这一行没有内容，跳过
                continue
            }
            val textLine = TextLine(isHtml = true)
            val lineText = StringBuilder()
            val lineLeft = staticLayout.getLineLeft(lineIndex)
            textLine.startX = absStartX + lineLeft // x坐标
            val mLineTop = staticLayout.getLineTop(lineIndex).toFloat()
            val mLineBottom = staticLayout.getLineBottom(lineIndex).toFloat()
            val lineHeight = mLineBottom - mLineTop
            prepareNextPageIfNeed(durY + lineHeight)
            textLine.upTopBottom(durY, lineHeight, textPaint.fontMetrics) // y坐标
            // 本行首字符的章节绝对偏移：与随后 calcTextLinePosition 写入 chapterPosition
            // 用的是同一个公式、同一次 stringBuilder.length 读数，故必然相等。
            // 必须在 prepareNextPageIfNeed 之后取：翻页会清空 stringBuilder。
            val lineChapterPos = chapterOffsetOf(stringBuilder.length)
            // 本行逐字符的书签样式一次性取好，循环里只做数组下标。
            // 这个方法已在 JVM 方法字节码体积的上限附近（2026-11-14 编译在 ASM
            // InsnList.toArray 处 OOM），循环体内每多一个局部变量、每多一次函数调用
            // 都要付状态机帧与指令的代价，所以逐字符查询挪到这里做。
            val lineBookmarkStyles = bookmarkStylesForRange(lineChapterPos, lineEnd - lineStart)

            val columns = mutableListOf<BaseColumn>()
            var charIndex = lineStart
            while (charIndex < lineEnd) {
                val char = spanned[charIndex].toString()
                lineText.append(char)
                if (char == "\n") {
                    textLine.isParagraphEnd = true
                    durY += lineHeight * paragraphSpacing / 10f // 段距
                    charIndex++
                    continue
                }
                val charX = staticLayout.getPrimaryHorizontal(charIndex)
                // 命中字距已算进布局推进宽度，列范围要把它剥掉，背景才不会被留白撑宽
                val spacingBeforeChar = matchSpacingBefore?.getOrNull(charIndex) ?: 0f
                val spacingAfterChar = matchSpacingAfter?.getOrNull(charIndex) ?: 0f
                val textSize = extractTextSize(spanned, charIndex, textPaint.textSize)
                val textColor = extractTextColor(spanned, charIndex)
                val linkUrl = extractLinkUrl(spanned, charIndex)
                val highlightStyle = extractHighlightStyle(spanned, charIndex)
                val underlineMode = highlightStyle?.underlineMode ?: 0
                val underlineColor = highlightStyle?.underlineColor
                val bgColor = highlightStyle?.bgColor
                val bgImage = highlightStyle?.bgImage ?: ""
                val bgImageFit = highlightStyle?.bgImageFit ?: 0
                val bgImageScale = highlightStyle?.bgImageScale ?: 1f
                val npLeft = highlightStyle?.npLeft ?: 0.1f
                val npTop = highlightStyle?.npTop ?: 0.1f
                val npRight = highlightStyle?.npRight ?: 0.1f
                val npBottom = highlightStyle?.npBottom ?: 0.1f
                val bgBleedMode = highlightStyle?.bgBleedMode ?: HighlightRule.BLEED_SMART
                val bgSpacingLeft = highlightStyle?.bgSpacingLeft ?: 0f
                val bgSpacingRight = highlightStyle?.bgSpacingRight ?: 0f
                val bgSpacingTop = highlightStyle?.bgSpacingTop ?: 0f
                val bgSpacingBottom = highlightStyle?.bgSpacingBottom ?: 0f
                val highlightFontPath = extractFontPath(spanned, charIndex)
                // 书签专用字段：取不到 highlightStyle——HTML 路径的规则样式来自 Span，
                // 书签是另一套数据，按本行预取好的数组直接取下标，
                // 结果仍写回列上，与 [TextColumn] 侧同一口径
                val bookmarkStyle = lineBookmarkStyles?.get(charIndex - lineStart)
                val charRight = if (charIndex + 1 < lineEnd) {
                    staticLayout.getPrimaryHorizontal(charIndex + 1)
                } else {
                    tempPaint.textSize = textSize
                    // 行尾字符无下一列可取坐标，需按该字符实际字体测宽，保持与绘制一致；
                    // 该字符自带命中字距时，布局推进宽度里已含留白，量宽时一并补上口径才一致
                    tempPaint.typeface = HighlightFontCache.getTypefaceFor(
                        highlightFontPath,
                        textPaint.typeface,
                    ) ?: textPaint.typeface
                    val charWidth = tempPaint.measureText(char)
                    charX + charWidth + spacingBeforeChar + spacingAfterChar
                }
                var needAddText = true
                spanned.getSpans(charIndex, charIndex + 1, ImageSpan::class.java).firstOrNull()?.let { span ->
                    // 处理图片
                    val source = span.source ?: return@let
                    val urlMatcher = paramPattern.matcher(source)
                    if (urlMatcher.find()) {
                        val urlOptionStr = source.substring(urlMatcher.end())
                        val urlOption = GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull() ?: return@let
                        var iStyle = urlOption["style"]
                        val width = urlOption["width"]
                        // 强制软件气泡检测（提前到 getImageSize 之前，避免对气泡 URL 执行无意义的网络请求）
                        val bubbleResult = tryParseForcedBubbleSrcWithClick(source)
                        val forcedBubbleSrc = bubbleResult.renderSrc
                        val isForcedBubble = ParagraphBubbleRenderer.isBubbleSrc(forcedBubbleSrc) &&
                            !ParagraphBubbleRenderer.isBubbleSrc(source)
                        val click = if (isForcedBubble) {
                            bubbleResult.click
                        } else {
                            listOfNotNull(urlOption["pclick"]?.takeIf { it.isNotBlank() }, urlOption["click"]?.takeIf { it.isNotBlank() }).firstOrNull()
                        }
                        val effectiveSrc = forcedBubbleSrc
                        var imgSize = safeImageSize(book, effectiveSrc)
                        val isAnimated = if (isForcedBubble) false else ImageProvider.isAnimated(book, effectiveSrc, ReadBook.bookSource)
                        width?.let {
                            if (width.endsWith("%")) {
                                width.dropLast(1).toIntOrNull()?.let { percentage ->
                                    val imgWidth = visibleWidth * percentage / 100
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(imgWidth, sizeHeight * imgWidth / sizeWidth)
                                }
                            } else {
                                width.toIntOrNull()?.let { width ->
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(width, sizeHeight * width / sizeWidth)
                                }
                            }
                        }
                        if (isForcedBubble) {
                            iStyle = "TEXT"
                        } else if (iStyle == null) {
                            iStyle = if (imgSize.width < 80 && imgSize.height < 80) {
                                "text"
                            } else {
                                imageStyle
                            }
                        }
                        when (iStyle?.uppercase()) {
                            "TEXT" -> {
                                val renderSrc = effectiveSrc
                                val isBubbleSrc = ParagraphBubbleRenderer.isBubbleSrc(renderSrc)
                                if (!isBubbleSrc) {
                                    // 单图失败不影响排版：绘制期显示错误占位并自动重试
                                    try {
                                        ImageProvider.cacheImage(book, renderSrc, ReadBook.bookSource)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        AppLog.put("图片缓存失败，稍后重试：$renderSrc\n${e.localizedMessage}")
                                    }
                                }
                                columns.add(
                                    ImageColumn(
                                        start = absStartX + charX,
                                        end = absStartX + charRight,
                                        src = renderSrc,
                                        click = click,
                                        isAnimated = if (isBubbleSrc) false else isAnimated,
                                        // 只有真气泡才挂段评身份；普通小图仍走原有点击策略
                                        reviewKey = if (isBubbleSrc) click?.takeIf { it.isNotBlank() } else null,
                                    ),
                                )
                            }
                            else -> {
                                setTypeImage(
                                    book,
                                    effectiveSrc,
                                    contentPaintTextHeight,
                                    iStyle,
                                    imgSize,
                                    click,
                                    isAnimated,
                                )
                            }
                        }
                    } else {
                        val bubbleResult = tryParseForcedBubbleSrcWithClick(source)
                        val forcedSrc = bubbleResult.renderSrc
                        val isBubble = ParagraphBubbleRenderer.isBubbleSrc(forcedSrc)
                        if (isBubble) {
                            columns.add(
                                ImageColumn(
                                    start = absStartX + charX,
                                    end = absStartX + charRight,
                                    src = forcedSrc,
                                    click = bubbleResult.click,
                                    isAnimated = false,
                                    reviewKey = bubbleResult.click?.takeIf { it.isNotBlank() },
                                ),
                            )
                        } else {
                            val imgSize = safeImageSize(book, source)
                            val isAnimated = ImageProvider.isAnimated(book, source, ReadBook.bookSource)
                            setTypeImage(
                                book,
                                source,
                                contentPaintTextHeight,
                                imageStyle,
                                imgSize,
                                null,
                                isAnimated,
                            )
                        }
                    }
                    needAddText = false
                }
                // 只认自定义标签用的 ReplacementSpan：邻字外推挂的 HighlightSpacingSpan
                // 与命中字距挂的 BoundarySpacingSpan 都不算
                spanned.getSpans(charIndex, charIndex + 1, ReplacementSpan::class.java)
                    .firstOrNull { it !is HighlightSpacingSpan && it !is BoundarySpacingSpan }?.let { _ ->
                        // 自定义标签
                        if (char == HR_PLACE_CHAR) {
                            columns.add(
                                TextHtmlColumn(
                                    absStartX.toFloat(),
                                    (absStartX + width - paddingRight).toFloat(),
                                    HR_PLACE_STR,
                                    textSize,
                                    textColor,
                                    linkUrl,
                                    underlineMode,
                                    underlineColor,
                                    bgColor = bgColor,
                                    bgImage = bgImage,
                                    bgImageFit = bgImageFit,
                                    bgImageScale = bgImageScale,
                                    npLeft = npLeft,
                                    npTop = npTop,
                                    npRight = npRight,
                                    npBottom = npBottom,
                                    bgBleedMode = bgBleedMode,
                                    bgSpacingLeft = bgSpacingLeft,
                                    bgSpacingRight = bgSpacingRight,
                                    bgSpacingTop = bgSpacingTop,
                                    bgSpacingBottom = bgSpacingBottom,
                                    fontPath = highlightFontPath,
                                    bookmarkBgColor = bookmarkStyle?.bookmarkBgColor,
                                    bookmarkUnderlineMode = bookmarkStyle?.bookmarkUnderlineMode ?: 0,
                                    bookmarkUnderlineColor = bookmarkStyle?.bookmarkUnderlineColor ?: 0,
                                    bookmarkUnderlineWidth = bookmarkStyle?.bookmarkUnderlineWidth ?: 1.5f,
                                ),
                            )
                            needAddText = false
                        }
                    }
                if (needAddText) {
                    columns.add(
                        TextHtmlColumn(
                            absStartX + charX + spacingBeforeChar,
                            // 九宫格"强制"外推与命中字距给字符多加的宽度都要扣掉，否则背景会跟着一起变宽
                            absStartX + charRight -
                                (columnTrimEnd?.getOrNull(charIndex) ?: 0f) - spacingAfterChar,
                            char,
                            textSize,
                            textColor,
                            linkUrl,
                            underlineMode,
                            underlineColor,
                            bgColor = bgColor,
                            bgImage = bgImage,
                            bgImageFit = bgImageFit,
                            bgImageScale = bgImageScale,
                            npLeft = npLeft,
                            npTop = npTop,
                            npRight = npRight,
                            npBottom = npBottom,
                            bgBleedMode = bgBleedMode,
                            bgSpacingLeft = bgSpacingLeft,
                            bgSpacingRight = bgSpacingRight,
                            bgSpacingTop = bgSpacingTop,
                            bgSpacingBottom = bgSpacingBottom,
                            fontPath = highlightFontPath,
                            bookmarkBgColor = bookmarkStyle?.bookmarkBgColor,
                            bookmarkUnderlineMode = bookmarkStyle?.bookmarkUnderlineMode ?: 0,
                            bookmarkUnderlineColor = bookmarkStyle?.bookmarkUnderlineColor ?: 0,
                            bookmarkUnderlineWidth = bookmarkStyle?.bookmarkUnderlineWidth ?: 1.5f,
                        ),
                    )
                }
                charIndex++
                if (charIndex == lineEnd && lineIndex == staticLayout.lineCount - 1) {
                    textLine.isParagraphEnd = true
                    durY += lineHeight * paragraphSpacing / 10f // 段距
                }
            }
            textLine.text = lineText.toString()
            // 备注气泡：HTML 路径原本完全不挂标识（collectNoteMarks 只在 setTypeText 调用），
            // 这里补上。两端对齐按"列宽"重排，会把 StaticLayout 排出来的字间间隔抹平——
            // 而气泡空档正是一段间隔，所以先算好"哪一列之后要留空"，重排时补回去。
            val noteSpacerFlags = noteSpacerColumnFlags(columns, lineStart, htmlBaseOffset)
            val noteSpacerWidth = BookmarkNoteMark.spacerWidthPx()
            val noteSpacerTotal =
                if (noteSpacerFlags == null) 0f else noteSpacerWidth * noteSpacerFlags.count { it }
            if (textFullJustify && !textLine.isParagraphEnd) {
                justifyHtmlLine(
                    columns,
                    textLine,
                    visibleWidth - noteSpacerTotal.toInt(),
                    noteSpacerFlags,
                    noteSpacerWidth,
                )
            } else {
                textLine.addColumns(columns)
            }
            // 必须在 addColumns 之后 collectNoteMarks：noteMarkTipX 靠列的 end 取锚点 x。
            // 也必须在 calcTextLinePosition 之后：collectNoteMarks 按 chapterPosition 判行区间。
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            if (noteMarkAnchors.isNotEmpty()) {
                collectNoteMarks(textLine, noteMarkAnchors)
            }
            stringBuilder.append(lineText)
            val textPage = pendingTextPage
            textPage.addLine(textLine)
            durY += lineHeight * lineSpacingExtra // 行距
            if (textPage.height < durY) {
                textPage.height = durY
            }
        }
    }

    /**
     * 标出本行哪一列之后要留出备注气泡的空档。
     *
     * 只给 HTML 路径用：那边两端对齐会按"列宽"重排所有列，StaticLayout 排出来的字间
     * 间隔会被整体抹平重分——气泡空档也是一段间隔，不显式补回去就会被后文压住。
     *
     * 与 [applyNoteMarkSpacing] 同一份锚点、同一套换算：anchor.end 是左闭右开边界，
     * 锚点字符是 end - 1。
     *
     * @param columns 本行的列（顺序与文本一致，不含缩进列）
     * @param lineStart 本行首字符在 Spanned 中的下标
     * @param baseOffset 本段 HTML 首字符的章节绝对偏移
     * @return 与 [columns] 等长的标记数组；无气泡时返回 null（零分配）
     */
    private fun noteSpacerColumnFlags(
        columns: List<BaseColumn>,
        lineStart: Int,
        baseOffset: Int,
    ): BooleanArray? {
        if (noteMarkAnchors.isEmpty() || columns.isEmpty()) return null
        var result: BooleanArray? = null
        noteMarkAnchors.forEach { anchor ->
            val index = (anchor.end.toLong() - 1 - baseOffset).toInt()
            if (index !in lineStart until lineStart + columns.size) return@forEach
            val columnIndex = index - lineStart
            // 文本列与列的对应可能因图片列而错位，越界就放弃这一条，宁可不错位
            if (columnIndex !in columns.indices) return@forEach
            val flags = result ?: BooleanArray(columns.size).also { result = it }
            flags[columnIndex] = true
        }
        return result
    }

    /**
     * 对HTML行进行两端对齐。
     *
     * @param noteSpacerFlags 非 null 时，对应列之后额外留出 [noteSpacerWidth] 的空档
     *   （备注气泡位置）。那段空档不属于可分配的空间，所以先把行宽减掉再按老规则分配，
     *   分配完再把空档加回去——这样气泡以后的内容整体后移，气泡落在真实间隔里。
     */
    private fun justifyHtmlLine(
        columns: MutableList<BaseColumn>,
        textLine: TextLine,
        lineWidth: Int,
        noteSpacerFlags: BooleanArray? = null,
        noteSpacerWidth: Float = 0f,
    ) {
        if (columns.isEmpty()) return
        // 计算当前行的总宽度
        val firstCol = columns.first()
        val lastCol = columns.last()
        val currentWidth = lastCol.end - firstCol.start
        // 计算剩余空间
        val residualWidth = lineWidth - currentWidth

        if (residualWidth <= 0) {
            textLine.addColumns(columns)
            return
        }

        // 统计空格数量
        val spaceCount = columns.count {
            (it as? TextBaseColumn)?.charData == " "
        }

        if (spaceCount > 1) {
            // 多个空格：调整空格间距
            val spaceIncrement = residualWidth / spaceCount
            textLine.wordSpacing = spaceIncrement

            // 重新计算字符位置
            var currentX = firstCol.start
            for (i in columns.indices) {
                val col = columns[i]
                val width = col.end - col.start

                if ((col as? TextBaseColumn)?.charData == " " && i != columns.lastIndex) {
                    // 空格，增加额外的间距
                    col.start = currentX
                    col.end = currentX + width + spaceIncrement
                } else {
                    // 非空格或最后一个字符
                    col.start = currentX
                    col.end = currentX + width
                }
                // 备注气泡空档：只把后文推后，不并进本列范围，
                // 否则高亮背景会把气泡那块也涂上（与命中字距同一口径）
                currentX = col.end + if (noteSpacerFlags?.getOrNull(i) == true) {
                    noteSpacerWidth
                } else {
                    0f
                }

                textLine.addColumn(col)
            }
        } else {
            // 没有或只有一个空格：调整字符间距
            val gapCount = columns.lastIndex
            if (gapCount > 0) {
                val charIncrement = residualWidth / gapCount
                var currentX = firstCol.start
                for (i in columns.indices) {
                    val col = columns[i]
                    val width = col.end - col.start

                    if (i != columns.lastIndex) {
                        // 非最后一个字符，增加额外的间距
                        col.start = currentX
                        col.end = currentX + width + charIncrement
                    } else {
                        // 最后一个字符，不增加额外间距
                        col.start = currentX
                        col.end = currentX + width
                    }
                    currentX = col.end + if (noteSpacerFlags?.getOrNull(i) == true) {
                        noteSpacerWidth
                    } else {
                        0f
                    }

                    textLine.addColumn(col)
                }
            } else {
                // 只有一个字符，不需要调整
                textLine.addColumns(columns)
            }
        }
    }

    private fun extractTextSize(spanned: Spanned, index: Int, defaultSize: Float): Float {
        val relativeSpans = spanned.getSpans(index, index + 1, RelativeSizeSpan::class.java)
        // 如果有 RelativeSizeSpan，基于基准大小计算
        relativeSpans.firstOrNull()?.let { span ->
            return defaultSize * span.sizeChange
        }
//        val sizeSpans = spanned.getSpans(index, index + 1, AbsoluteSizeSpan::class.java)
//        sizeSpans.firstOrNull()?.let { span ->
//            return span.size.toFloat()
//        }
        return defaultSize
    }

    private fun extractTextColor(spanned: Spanned, index: Int): Int? {
        val foregroundSpans = spanned.getSpans(index, index + 1, ForegroundColorSpan::class.java)
        return foregroundSpans.lastOrNull()?.foregroundColor
    }

    private fun extractFontPath(spanned: Spanned, index: Int): String {
        val spans = spanned.getSpans(index, index + 1, HighlightTypefaceSpan::class.java)
        return spans.lastOrNull()?.fontPath.orEmpty()
    }

    /**
     * 高亮规则指定字体时，按高亮字体重新测量对应字符宽度，
     * 保证排版宽度与最终绘制一致。
     */
    private fun adjustWidthsForHighlightFont(
        text: String,
        widthsArray: FloatArray,
        charStyles: Array<CharStyle?>?,
        textPaint: TextPaint,
    ) {
        if (charStyles == null) return
        for (i in text.indices) {
            val fontPath = charStyles[i]?.font
            if (fontPath.isNullOrEmpty()) continue
            // 原 width 为 0 的下标属于代理对/组合字符簇的延续，重测会破坏聚类
            if (widthsArray[i] <= 0f) continue
            val typeface = HighlightFontCache.getTypefaceFor(fontPath, textPaint.typeface) ?: continue
            highlightFontPaint.textSize = textPaint.textSize
            highlightFontPaint.letterSpacing = textPaint.letterSpacing
            highlightFontPaint.textScaleX = textPaint.textScaleX
            highlightFontPaint.textSkewX = textPaint.textSkewX
            highlightFontPaint.typeface = typeface
            widthsArray[i] = highlightFontPaint.measureText(text, i, i + 1)
        }
    }

    /**
     * 存在高亮字体时，把命中区间包成带 HighlightTypefaceSpan 的 SpannableString，
     * 让 StaticLayout 断行测量与逐字符列宽使用同一套字体，避免行宽错位。
     */
    private fun buildFontAwareLayoutText(
        text: String,
        charStyles: Array<CharStyle?>?,
        widthAdd: FloatArray? = null,
    ): CharSequence {
        if (charStyles == null) return text
        var spanStart = -1
        var spanFont = ""
        var spannable: SpannableString? = null
        for (i in 0..text.length) {
            val font = if (i < text.length) charStyles[i]?.font.orEmpty() else ""
            if (font != spanFont) {
                if (spanFont.isNotEmpty() && spanStart in 0 until i) {
                    val sb = spannable ?: SpannableString(text).also { spannable = it }
                    sb.setSpan(
                        HighlightTypefaceSpan(spanFont),
                        spanStart,
                        i,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                spanStart = i
                spanFont = font
            }
        }
        // 邻字外推：把多占的宽度挂到邻字第身上，StaticLayout 断行与两端对齐才会按真实宽度计算
        if (widthAdd != null) {
            for (i in widthAdd.indices) {
                if (widthAdd[i] > 0f) {
                    val sb = spannable ?: SpannableString(text).also { spannable = it }
                    sb.setSpan(
                        HighlightSpacingSpan(widthAdd[i]),
                        i,
                        i + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
        return spannable ?: text
    }

    private fun extractHighlightStyle(spanned: CharSequence, index: Int): HighlightStyleSpan? {
        val spans = (spanned as? Spanned)?.getSpans(
            index,
            index + 1,
            HighlightStyleSpan::class.java,
        ) ?: return null
        if (spans.isEmpty()) return null
        var underlineMode = 0
        var underlineColor = 0xFF63C37D.toInt()
        var underlineWidth = 1f
        var underlineOffset = 2f
        var underlineSvgPath = ""
        var bgColor: Int? = null
        var bgImage = ""
        var bgImageFit = 0
        var bgImageScale = 1f
        var npLeft = 0.1f
        var npTop = 0.1f
        var npRight = 0.1f
        var npBottom = 0.1f
        var bgBleedMode = HighlightRule.BLEED_SMART
        var bgSpacingLeft = 0f
        var bgSpacingRight = 0f
        var bgSpacingTop = 0f
        var bgSpacingBottom = 0f
        var hasUnderline = false
        var hasBgImage = false
        var hasBgColor = false
        spans.forEach { span ->
            if (span.underlineMode != 0) {
                underlineMode = span.underlineMode
                underlineColor = span.underlineColor
                underlineWidth = span.underlineWidth
                underlineOffset = span.underlineOffset
                underlineSvgPath = span.underlineSvgPath
                hasUnderline = true
            }
            if (span.bgImage.isNotEmpty()) {
                bgImage = span.bgImage
                bgImageFit = span.bgImageFit
                bgImageScale = span.bgImageScale
                npLeft = span.npLeft
                npTop = span.npTop
                npRight = span.npRight
                npBottom = span.npBottom
                bgBleedMode = span.bgBleedMode
                bgSpacingLeft = span.bgSpacingLeft
                bgSpacingRight = span.bgSpacingRight
                bgSpacingTop = span.bgSpacingTop
                bgSpacingBottom = span.bgSpacingBottom
                hasBgImage = true
            }
            if (span.bgColor != null) {
                bgColor = span.bgColor
                hasBgColor = true
            }
        }
        if (!hasUnderline && !hasBgImage && !hasBgColor) return null
        return HighlightStyleSpan(
            underlineMode = if (hasUnderline) underlineMode else 0,
            underlineColor = underlineColor,
            underlineWidth = underlineWidth,
            underlineOffset = underlineOffset,
            underlineSvgPath = if (hasUnderline) underlineSvgPath else "",
            bgColor = if (hasBgColor) bgColor else null,
            bgImage = if (hasBgImage) bgImage else "",
            bgImageFit = if (hasBgImage) bgImageFit else 0,
            bgImageScale = if (hasBgImage) bgImageScale else 1f,
            npLeft = if (hasBgImage) npLeft else 0.1f,
            npTop = if (hasBgImage) npTop else 0.1f,
            npRight = if (hasBgImage) npRight else 0.1f,
            npBottom = if (hasBgImage) npBottom else 0.1f,
            bgBleedMode = bgBleedMode,
            bgSpacingLeft = bgSpacingLeft,
            bgSpacingRight = bgSpacingRight,
            bgSpacingTop = bgSpacingTop,
            bgSpacingBottom = bgSpacingBottom,
        )
    }

    private fun extractLinkUrl(spanned: Spanned, index: Int): String? {
        // 检查URLSpan（超链接）
        val urlSpans = spanned.getSpans(index, index + 1, URLSpan::class.java)
        urlSpans.firstOrNull()?.let { span ->
            return span.url
        }
        return null
    }

    /**
     * 对整章正文做一次高亮匹配，构建每字符样式数组。
     *
     * 与逐段建 SpannableStringBuilder 再 setSpan 的旧方案等价，
     * 但每条规则只产生一个共享样式对象，命中只做数组写入，
     * 排版期逐字符消费改为数组下标访问。
     *
     * 拼接时与排版侧保持一致：先把 img 标签压成单个占位字符再拼，
     * 保证 starts 里的偏移与排版文本逐字符对齐——否则含段评气泡/插图的段落
     * 会把它后面的段落整体推偏，跨段规则的高亮会落到气泡或错误字符上。
     *
     * 占位必须是单字符：排版侧气泡用 reviewChar、小图用 srcReplaceStr（取值为单字符），
     * 大图不进排版文本而由游标 +1；若把占位改成多字符，偏移会静默错位且不报错。
     */
    private fun buildBodyHighlightStyles(contents: List<String>): BodyHighlightStyles {
        // 无正文高亮规则时不必拼全文跑正则（styles 为 null，排版期不设置任何样式）
        if (compiledHighlightRules.none { it.rule.appliesTo(false, book.name, book.origin) }) {
            return BodyHighlightStyles(null, emptyList())
        }
        val starts = ArrayList<Int>(contents.size)
        val fullText = StringBuilder()
        val imgSb = StringBuffer()
        contents.forEachIndexed { index, content ->
            starts.add(fullText.length)
            val text = content.replace(srcReplaceChar, srcReplacementChar)
            imgSb.setLength(0)
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                // 与排版侧一致：img 标签压缩为单个占位字符（气泡/小图在排版文本里就是单字符，
                // 大图由排版游标跳过），维持偏移对齐
                matcher.appendReplacement(imgSb, reviewChar.toString())
            }
            matcher.appendTail(imgSb)
            fullText.append(imgSb)
            if (index != contents.lastIndex) {
                fullText.append('\n')
            }
        }
        if (fullText.isEmpty()) {
            return BodyHighlightStyles(null, starts)
        }
        return BodyHighlightStyles(
            createHighlightStyles(fullText.toString(), isTitle = false),
            starts,
        )
    }

    /**
     * 对指定文本按启用的高亮规则生成每字符样式数组，无命中时返回 null。
     * 重叠规则按字段级合并，与旧 Span 方案的合并语义一致。
     */
    private fun createHighlightStyles(text: String, isTitle: Boolean): Array<CharStyle?>? {
        if (text.isEmpty()) return null
        var styles: Array<CharStyle?>? = null
        compiledHighlightRules.forEach { compiled ->
            if (!compiled.rule.appliesTo(isTitle, book.name, book.origin)) return@forEach
            compiled.regex.findAll(text).forEach { match ->
                val start = match.range.first
                val end = match.range.last + 1
                if (start >= end) return@forEach
                val style = compiled.charStyle
                val active = styles ?: arrayOfNulls<CharStyle>(text.length).also { styles = it }
                for (i in start until end) {
                    // 命中字距只落在命中段首尾字符上：留白属于命中段与邻字之间，段内不加
                    val charStyle = style.withMatchBoundary(i == start, i == end - 1)
                    active[i] = when (val existing = active[i]) {
                        null -> charStyle
                        else -> existing.mergedWith(charStyle)
                    }
                }
            }
        }
        return styles
    }

    //region 书签文字高亮
    /**
     * 本行第一个字符在**章节正文**里的绝对偏移。
     *
     * 与 [calcTextLinePosition] 写进 `TextLine.chapterPosition` 的值同源同算法：
     * 上一个已完成页面的末行结束位置 + 当前页 stringBuilder 已累积的长度。
     * 书签存的 `chapterPos` 就是这个坐标系（由 `TextPage.getPosByLineColumn` +
     * `TextChapter.getReadLength` 算出），两边必须一致，高亮才会落在原文上。
     *
     * 双页模式与懒加载续排都成立：
     * - 双页翻页只换 `absStartX`，不动 `textPages` 也不清 `stringBuilder`；
     * - 续排把末页摘回 `pendingTextPage` 并按其行文本重建 `stringBuilder`，
     *   摘掉的那页正好从 `textPages` 移除，两边一增一减，偏移不变。
     */
    private fun chapterOffsetOf(sbLength: Int): Int {
        val lastLine = textPages.lastOrNull()?.lines?.lastOrNull()
        val previousEnd = lastLine?.let {
            it.chapterPosition + it.charSize + if (it.isParagraphEnd) 1 else 0
        } ?: 0
        return previousEnd + sbLength
    }

    /**
     * 一次性取出 `[start, start + length)` 这一行内每个字符的书签样式。
     *
     * HTML 路径的规则样式走 [HighlightStyleSpan]，书签却不在其中：那些 Span 是排版前
     * 按规则一次性建好的，排版期再往 Spanned 上挂会改变 StaticLayout 的测量结果。
     * 所以这一侧改为按偏移读 [chapterHighlights]——与 [mergeBookmarkStyles] 同一份数据、
     * 同一套章节绝对偏移，只是那边面向逐段样式数组，这边面向字符下标。
     *
     * 做成「按行预取」而不是「逐字符查询」，是因为调用点 [setTypeHtml] 的逐字符循环已经
     * 贴着 JVM 方法字节码体积上限（2026-11-14 编译在 ASM `InsnList.toArray` 处 OOM）：
     * 循环里少一次函数调用、少四个局部变量，状态机帧就小一截。返回 `null` 表示本章
     * 没有书签（最常见情形，零分配）。一章通常只有个位数书签，展开量约等于书签与本行的交集。
     *
     * @param start 本行首字符的章节绝对偏移
     * @param length 本行字符数（与 `charIndex - lineStart` 同口径）
     */
    private fun bookmarkStylesForRange(start: Int, length: Int): Array<CharStyle?>? {
        if (chapterHighlights.isEmpty() || length <= 0) return null
        var result: Array<CharStyle?>? = null
        val end = start + length
        chapterHighlights.forEach { highlight ->
            val from = maxOf(start, highlight.start)
            val to = minOf(end, highlight.end)
            if (from >= to) {
                return@forEach
            }
            val array = result ?: arrayOfNulls<CharStyle>(length).also { result = it }
            for (index in from until to) {
                val offset = index - start
                array[offset] = array[offset]?.withBookmark(highlight.charStyle)
                    ?: highlight.charStyle
            }
        }
        return result
    }

    /**
     * 把命中本行的书签高亮并进段落样式数组。
     *
     * 书签区间是**章节绝对偏移**，样式数组是**段落文本下标**，两者按
     * `段落下标 = lineStart + (章节偏移 - chapterOffset)` 换算。跨行/跨页的长高亮
     * 在每一行各自裁一次，行外的部分自然落到后续行的调用里。
     *
     * 与规则高亮用 [CharStyle.withBookmark] 合并：书签写的是**专用字段**（bookmarkBgColor /
     * bookmarkUnderlineMode），规则字段一个都不动，所以「规则波浪线 + 手划波浪线」这类
     * 同款叠加也能同时画出来，不会互相覆盖。规则的留白与行距同样不受影响，
     * 不会改变已完成的测量与断行。
     *
     * @param chapterOffset 本行首字符的章节绝对偏移（见 [chapterOffsetOf]）
     * @param lineStart 本行在段落文本中的起始下标
     * @param lineEnd 本行在段落文本中的结束下标（不含）
     * @return 合并后的样式数组；无任何命中时原样返回入参（可能是 null）
     */
    private fun mergeBookmarkStyles(
        charStyles: Array<CharStyle?>?,
        textLength: Int,
        chapterOffset: Int,
        lineStart: Int,
        lineEnd: Int,
    ): Array<CharStyle?>? {
        if (chapterHighlights.isEmpty()) return charStyles
        if (textLength <= 0 || lineEnd <= lineStart) return charStyles
        var result = charStyles
        chapterHighlights.forEach { highlight ->
            // 用 Long 做偏移换算：跨章高亮的 end 是 Int.MAX_VALUE，直接加会溢出成负数
            val start = (lineStart + (highlight.start.toLong() - chapterOffset))
                .coerceIn(lineStart.toLong(), lineEnd.toLong()).toInt()
            val end = (lineStart + (highlight.end.toLong() - chapterOffset))
                .coerceIn(lineStart.toLong(), lineEnd.toLong()).toInt()
            if (start >= end) return@forEach
            val active = result ?: arrayOfNulls<CharStyle>(textLength).also { result = it }
            val style = highlight.charStyle
            for (index in start until end) {
                active[index] = active[index]?.withBookmark(style) ?: style
            }
        }
        return result
    }

    /**
     * 把「备注气泡让位」写进划线末字符的样式里（问题 #10 的根治点）。
     *
     * 这里只写宽度，不建 [BookmarkNoteMark]：气泡坐标要等这一行排完才有 `height`，
     * 由 [`collectNoteMarks`] 事后补。两件事共用同一份 [noteMarkAnchors]，
     * 所以「让位发生在哪个字符」与「气泡挂在哪个字符」必然一致。
     *
     * 旧实现只在绘制期 `translate` 后文，排版期仍按满宽排字，行末标识会把后面几个字
     * 顶出画布再被 `clipRect` 裁掉。让位一旦参与断行，这一行会自己少排一个字，
     * 气泡落进真实空档，末字也不会丢。
     *
     * **只应在断行之前调用一次**（[setTypeText] 里 `widthsArray` 之前），入参是整段
     * 而非单行：逐行循环里那时断行早已完成，再写只影响列坐标、不影响这一行放得下几个字。
     * 正因如此 [mergeBookmarkStyles] 不再调用本函数——那里的 `withBookmark` 会用
     * `maxOf` 保住已写好的让位量。
     *
     * @return 可能新分配的样式数组；没有任何锚点落在本段时原样返回，零分配
     */
    private fun applyNoteMarkSpacing(
        charStyles: Array<CharStyle?>?,
        textLength: Int,
        chapterOffset: Int,
        lineStart: Int,
        lineEnd: Int,
    ): Array<CharStyle?>? {
        if (noteMarkAnchors.isEmpty()) return charStyles
        var result = charStyles
        // 注意：入参可能是 null，而 [BodyHighlightStyles.stylesAt] 在整段没有任何规则样式时
        // 也返回 null（最常见的情形——只有划线、没配高亮规则）。这条路径下必须自己建数组，
        // 否则「有备注的那一行」恰恰是唯一漏掉让位的一行。
        val spacer = BookmarkNoteMark.spacerWidthPx()
        noteMarkAnchors.forEach { anchor ->
            // anchor.end 是左闭右开边界，锚点字符是 end - 1；本行内偏移 = 锚点 - 章节偏移
            val index = lineStart + (anchor.end.toLong() - 1 - chapterOffset).toInt()
            if (index !in lineStart until lineEnd) return@forEach
            if (index < 0 || index >= textLength) return@forEach
            val active = result ?: arrayOfNulls<CharStyle>(textLength).also { result = it }
            // 该字符原本可能没有样式（正文普通字），这里现造一个只带让位量的样式
            active[index] = (active[index] ?: CharStyle()).copy(noteMarkSpacer = spacer)
        }
        return result
    }

    /**
     * 书签高亮的渲染样式。
     *
     * 背景色统一压到 [HIGHLIGHT_BG_ALPHA] 透明度：书签色是不透明的荧光色，
     * 直接铺满会把正文压得看不清；半透明叠在页面背景上才是荧光笔的观感，
     * 且与夜间模式共用同一套取值（深色底上叠亮色同样读得清）。
     */
    private fun bookmarkCharStyle(style: Int, color: Int): CharStyle {
        return when (style) {
            Bookmark.STYLE_UNDERLINE -> CharStyle(
                bookmarkUnderlineMode = 1,
                bookmarkUnderlineColor = color,
                bookmarkUnderlineWidth = BOOKMARK_UNDERLINE_WIDTH,
            )

            Bookmark.STYLE_WAVY_UNDERLINE -> CharStyle(
                // 绘制层（TextLine.drawBookmarkUnderlineSegment）按 Bookmark.STYLE_* 枚举分派，
                // 这里必须用同一套常量。写死 3 会落到 else 兜底的实线分支，
                // 表现就是「选了波浪线却画成直线」（问题 #9）。
                bookmarkUnderlineMode = Bookmark.STYLE_WAVY_UNDERLINE,
                bookmarkUnderlineColor = color,
                bookmarkUnderlineWidth = BOOKMARK_WAVY_UNDERLINE_WIDTH,
            )

            else -> CharStyle(
                bookmarkBgColor = (color and 0x00FFFFFF) or (HIGHLIGHT_BG_ALPHA shl 24),
            )
        }
    }

    /**
     * 书签 → 本章的渲染区间。返回 null 表示这条书签在本章不需要渲染
     * （脏数据、位置书签、或区间没覆盖到本章）。
     */
    private fun Bookmark.toCompiledHighlight(chapterIndex: Int): CompiledBookmarkHighlight? {
        if (!isTextHighlight || !coversChapter(chapterIndex)) return null
        val start = highlightStartIn(chapterIndex)
        val end = highlightEndIn(chapterIndex)
        if (end <= start) return null
        return CompiledBookmarkHighlight(start, end, bookmarkCharStyle(highlightStyle, highlightColor))
    }

    /**
     * 带备注的书签 → 本章的标识锚点区间。
     *
     * 与 [toCompiledHighlight] 分开是有意的：渲染只要区间和样式，
     * 而标识除区间外还要 [Bookmark.time]（点击据此定位记录）和原始颜色（标识要与划线同色，
     * 而渲染用的样式已经把背景压成半透明、下划线则完全不含背景色）。
     * 所以标识这条链自己带书签本体，不从 [CompiledBookmarkHighlight] 反推。
     *
     * 只保留 `content` 非空的高亮：备注为空时末端不该出现标识，
     * 否则纯高亮的页面右侧会挂满点不到任何备注的三角。
     */
    private class NoteMarkAnchor(
        val time: Long,
        val color: Int,
        val end: Int,
    )

    /**
     * 从高亮列表里挑出本行该挂的标识。
     *
     * 调用点在 `upTopBottom` **之后**：`TextLine.height` 是 `lineBottom - lineTop`，
     * 两者都由 `upTopBottom` 设置，之前算出来的行盒高度是 0，标识会贴到行顶。
     *
     * 一行只挂一个标识（[TextLine.noteMark] 是单值字段）：同一行有两条带备注的划线时
     * 取结束位置更靠后的那条——它是"这一行最后结束的高亮"，视觉上更接近行尾，
     * 也不会因为多条挤在一起谁都点不准。前一条的备注仍可从文字高亮本身点开。
     */
    private fun collectNoteMarks(textLine: TextLine, anchors: List<NoteMarkAnchor>) {
        if (anchors.isEmpty()) return
        val lineStartPosition = textLine.chapterPosition
        // 段末行要额外算上换行符占的那个章节偏移：calcTextLinePosition 对
        // isParagraphEnd 的行做了 +1，这个偏移不属于任何一行的字符区间。
        // 用户选中整段时书签的 end 正好落在它上面，不补这一格整条标识都会丢
        // （下一行的 chapterPosition 已跨过它，end > lineStart 也不再成立）。
        val lineEndPosition = lineStartPosition + textLine.charSize +
            if (textLine.isParagraphEnd) 1 else 0
        var best: NoteMarkAnchor? = null
        for (index in anchors.indices) {
            val anchor = anchors[index]
            if (anchor.end <= lineStartPosition || anchor.end > lineEndPosition) continue
            // 局部 val 中转一下：best 在循环里被赋值，直接判空拿不到智能转换
            val current = best
            if (current == null || anchor.end > current.end) best = anchor
        }
        val anchor = best ?: return
        // offsetInLine 可能比 charSize 大 1（上面补的换行格），此时列累加找不到终点，
        // noteMarkTipX 会退到行末——正是段末行该有的位置
        val tipX = noteMarkTipX(textLine, anchor.end - lineStartPosition) ?: return
        val size = BookmarkNoteMark.SIZE_DP.dpToPx()
        // 贴着行盒下沿（与 NG 的 lineBottom - markerSize 等价，这里是行内坐标系）
        val top = (textLine.height - size).coerceAtLeast(0f)
        val left = tipX + BookmarkNoteMark.GAP_DP.dpToPx()
        val hitHalf = (BookmarkNoteMark.MIN_HIT_SIZE_DP.dpToPx() / 2f)
            .coerceAtLeast(size / 2f)
        val centerX = left + size / 2f
        val centerY = top + size / 2f
        textLine.noteMark = BookmarkNoteMark(
            time = anchor.time,
            color = anchor.color,
            tipX = tipX,
            left = left,
            top = top,
            size = size,
            hitLeft = centerX - hitHalf,
            hitTop = centerY - hitHalf,
            hitRight = centerX + hitHalf,
            hitBottom = centerY + hitHalf,
        )
    }

    /**
     * 算出标识尖角应有的 x（页面绝对坐标）。
     *
     * 与 NG 的 `textHighlightNoteEndpointX` 同一算法：沿本行列累加章节偏移，
     * 找出高亮终点落在哪一列里，取那一列的 `end` 作为锚点。
     *
     * 累加用的 [textLengthInChapter] 与写入侧 `TextPage.getPosByLineColumn` 共用同一份实现，
     * 保证「章节坐标 → 页面 x」和「选区 → 章节坐标」两个方向可逆：
     * 行内图片在 `line.text` 里各占一个占位字符，只数文字列会让图片之后的标识整体左偏。
     *
     * @param offsetInLine 高亮终点相对本行行首的字符偏移（≥ 1，因为终点是左闭右开边界）
     *
     * 找不到时返回 null（终点落在图片列、或列区间算不准），此时宁可不画标识——
     * 画错位置比不画更糟，会出现"标识指向别的字"的错觉。
     */
    private fun noteMarkTipX(textLine: TextLine, offsetInLine: Int): Float? {
        if (offsetInLine <= 0) return null
        var position = 0
        textLine.columns.forEach { column ->
            val length = column.textLengthInChapter()
            val columnEnd = position + length
            if (length > 0 && offsetInLine <= columnEnd) {
                // 列 end 是字形右边缘，**不含**本字符的备注让位：两条路径都把让位加到了
                // 下一个字符的起点上（text 路径 `x = x1 + lineSpacingAfter(..)`，
                // HTML 路径 `currentX = col.end + spacer`），所以这里直接取 column.end
                // 就是气泡应该开始的地方。
                return column.end
            }
            position = columnEnd
        }
        // 本行的列里找不到对应终点：退到行末，保证标识至少贴着这一行
        return textLine.lineEnd.takeIf { it > 0f }
    }

    /**
     * 一条书签高亮在**某一章**内的渲染区间（章节绝对偏移，左闭右开）与样式快照。
     *
     * 跨章书签会在它覆盖的每一章各生成一条：首章从 `chapterPos` 起到章尾，
     * 中间章整章，末章从章首到 `endChapterPos`（见 [Bookmark.highlightStartIn]）。
     */
    private class CompiledBookmarkHighlight(
        val start: Int,
        val end: Int,
        val charStyle: CharStyle,
    )
    //endregion

    private fun applyHighlightRules(
        spannable: SpannableStringBuilder,
        isTitle: Boolean = false,
    ): SpannableStringBuilder {
        compiledHighlightRules.forEach { compiled ->
            // 按标题/正文作用域和书籍作用域过滤
            if (!compiled.rule.appliesTo(isTitle, book.name, book.origin)) return@forEach
            applyRuleSpans(spannable, compiled.rule, compiled.regex)
        }
        return spannable
    }

    private fun applyRuleSpans(
        spannable: SpannableStringBuilder,
        rule: HighlightRule,
        regex: Regex,
    ) {
        regex.findAll(spannable).forEach { match ->
            val start = match.range.first
            val end = match.range.last + 1
            if (start >= end) return@forEach
            applyRuleSpan(spannable, rule, start, end)
        }
    }

    private fun applyRuleSpan(
        spannable: SpannableStringBuilder,
        rule: HighlightRule,
        start: Int,
        end: Int,
    ) {
        val style = HighlightRuleStyle.from(rule)
        style.textColor?.let { color ->
            spannable.setSpan(
                ForegroundColorSpan(color),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        if (style.font.isNotBlank()) {
            // 字体属于影响测量的样式，StaticLayout 排版需要 MetricAffectingSpan
            spannable.setSpan(
                HighlightTypefaceSpan(style.font),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        // 只设了命中字距的规则同样要带样式 Span：留白靠它传给排版测量
        if (style.hasDecoration || style.hasLetterSpacing) {
            spannable.setSpan(
                HighlightStyleSpan(style),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun setTypeText(
        book: Book,
        text: String,
        textPaint: TextPaint,
        textHeight: Float,
        fontMetrics: Paint.FontMetrics,
        imageStyle: String?,
        isTitle: Boolean = false,
        isFirstLine: Boolean = true,
        emptyContent: Boolean = false,
        isVolumeTitle: Boolean = false,
        /**
         * 是否是「分段后的标题」行：只有正文标题被分段成多行时才为 true。
         * 这些行之间用独立的标题行距，不跟随正文行距与段距（未分段时标题只有一行，
         * 行距段距本就不生效，行为与原先完全一致）。
         */
        useTitleLineSpacing: Boolean = false,
        srcList: LinkedList<String>? = null,
        clickList: LinkedList<String?>?,
        bodyHighlightStyles: BodyHighlightStyles? = null,
        bodyHighlightStart: Int? = null,
    ) {
        // 整章样式数组按段落切片；无整章上下文时（标题、被图片分割的残段）就地扫描
        var charStyles = if (!isTitle && bodyHighlightStyles != null && bodyHighlightStart != null) {
            bodyHighlightStyles.stylesAt(bodyHighlightStart, text.length)
        } else {
            createHighlightStyles(text, isTitle)
        }
        // 备注气泡让位必须赶在**断行之前**写进样式（问题 #10 的根治点）。
        //
        // 断行由下面 layoutWidthsArray 决定，它只看宽度、不看样式：
        // 让位量晚一步写（旧位置在 mergeBookmarkStyles，那是逐行循环内）就只影响
        // 后面加字符时的列坐标，不影响这一行放得下几个字——行末标识照样会把后文
        // 顶出画布，再被绘制期的 clipRect 裁掉，表现为「有备注的那行末尾缺字」。
        //
        // 章节偏移取段落首字符的位置：本章前面已排完的字符数 + 本页已累积的长度，
        // 与 calcTextLinePosition 写进 chapterPosition 的同一套坐标系。
        charStyles = applyNoteMarkSpacing(
            charStyles,
            text.length,
            chapterOffsetOf(stringBuilder.length),
            0,
            text.length,
        )
        val widthsArray = allocateFloatArray(text.length)
        textPaint.getTextWidthsCompat(text, widthsArray, reviewCharWidth)
        adjustWidthsForHighlightFont(text, widthsArray, charStyles, textPaint)
        // 调整气泡内联宽度
        if (srcList != null && srcList.isNotEmpty()) {
            var imageIndex = 0
            text.forEachIndexed { index, char ->
                if (char == srcReplaceChar || char == reviewChar) {
                    val src = srcList.getOrNull(imageIndex)
                    if (src != null && ParagraphBubbleRenderer.isBubbleSrc(src)) {
                        widthsArray[index] = ParagraphBubbleRenderer.inlineWidth(widthsArray[index])
                    }
                    imageIndex++
                }
            }
        }
        // 九宫格"强制"策略：把左右邻字向外推开一个正文字距。加宽写进 widthsArray 参与断行与两端
        // 对齐，列末尾再按 trimEnd 扣回来，保证背景本身不被撑宽（见 computeNeighborPush）
        // 标题左对齐（且没有被"居中"分支接管）时行首就是正文列左边界，行首匹配要靠整行右移让出背景
        val titleStartAligned = isTitle &&
            !isMiddleTitle &&
            !isRightTitle &&
            !emptyContent &&
            !isVolumeTitle &&
            imageStyle?.uppercase() != Book.imgStyleSingle
        // 标题右对齐时行末（最后一行/单行）就是正文列右边界，行末匹配要靠整行左移让出背景
        val titleEndAligned = isTitle &&
            isRightTitle &&
            !emptyContent &&
            !isVolumeTitle &&
            imageStyle?.uppercase() != Book.imgStyleSingle
        // 正文段首无缩进时行首同样是正文列左边界，行首匹配也要整行右移让出背景（段首带缩进时走
        // computeNeighborPush 的缩进右移路径；被图片分割出的续段首行没有缩进、同样适用）；
        // 正文段末匹配落在末行，末行是左对齐的、没有可整体左移的余量，改为按需压缩行宽
        val indentLength = paragraphIndentLength(text, isTitle)
        val bodyStartAligned = !isTitle && indentLength == 0
        val neighborPush = computeNeighborPush(
            text,
            collectForcedBleedSegments(charStyles),
            textPaint,
            indentLength,
            titleStartAligned || bodyStartAligned,
            titleEndAligned || !isTitle,
        ) { index -> widthsArray.getOrElse(index) { 0f } }
        columnTrimEnd = neighborPush?.trimEnd
        columnIndentExtra = neighborPush?.indentAdd ?: 0f
        // 逐列排版在加字符时直接按字符样式让出命中字距，不需要 HTML 路径那份坐标修正
        matchSpacingBefore = null
        matchSpacingAfter = null
        neighborPush?.let { push ->
            for (i in push.widthAdd.indices) {
                if (push.widthAdd[i] != 0f) widthsArray[i] += push.widthAdd[i]
            }
        }
        // 命中字距要计入断行，否则行尾命中时整行会被压窄、与预览的换行位置不一致；
        // 但列位置在加字符时按留白让位（见 addCharsToLine*），所以留白只并进"断行用的副本"，
        // 不污染 widthsArray，避免同一份留白被算两次
        // 注意 widthsArray 是复用缓存，长度可能大于 text.length（见 allocateFloatArray，
        // 上一段更长时尾部留下的还是脏数据），这里只能按文本长度取值
        val matchSpacingWidths = charStyles.matchSpacingWidths(text.length)
        val layoutWidthsArray = if (matchSpacingWidths == null) {
            widthsArray
        } else {
            FloatArray(text.length) { index ->
                widthsArray.getOrElse(index) { 0f } + matchSpacingWidths[index]
            }
        }
        // 标点允许行首是「无视中文标点禁则」的诉求，只有自研断行器能实现（StaticLayout 由平台
        // 按 UAX#14 硬编码避头尾，无 API 可关），因此该开关开启时强制走 ZhLayout
        val layout = if (useZhLayout || allowPunctAtLineStart) {
            val (words, widths) = measureTextSplit(text, layoutWidthsArray)
            val indentSize = if (isFirstLine) paragraphIndent.length else 0
            ZhLayout(
                text,
                textPaint,
                visibleWidth,
                words,
                widths,
                indentSize,
                ignorePunctRules = allowPunctAtLineStart,
            )
        } else {
            StaticLayout(
                buildFontAwareLayoutText(
                    text,
                    charStyles,
                    mergeWidthAdd(neighborPush?.widthAdd, matchSpacingWidths),
                ),
                textPaint,
                visibleWidth,
                Layout.Alignment.ALIGN_NORMAL,
                0f,
                0f,
                true,
            )
        }
        durY = when {
            // 标题y轴居中
            emptyContent && textPages.isEmpty() -> {
                val textPage = pendingTextPage
                if (textPage.lineSize == 0) {
                    val ty = (visibleHeight - layout.lineCount * textHeight) / 2
                    if (ty > titleTopSpacing) ty else titleTopSpacing.toFloat()
                } else {
                    var textLayoutHeight = layout.lineCount * textHeight
                    val fistLine = textPage.getLine(0)
                    if (fistLine.lineTop < textLayoutHeight + titleTopSpacing) {
                        textLayoutHeight = fistLine.lineTop - titleTopSpacing
                    }
                    textPage.lines.forEach {
                        it.lineTop -= textLayoutHeight
                        it.lineBase -= textLayoutHeight
                        it.lineBottom -= textLayoutHeight
                    }
                    durY - textLayoutHeight
                }
            }

            isTitle && textPages.isEmpty() && pendingTextPage.lines.isEmpty() -> {
                when (imageStyle?.uppercase()) {
                    Book.imgStyleSingle -> {
                        val ty = (visibleHeight - layout.lineCount * textHeight) / 2
                        if (ty > titleTopSpacing) ty else titleTopSpacing.toFloat()
                    }

                    else -> durY + titleTopSpacing
                }
            }

            else -> durY
        }
        for (lineIndex in 0 until layout.lineCount) {
            val textLine = TextLine(isTitle = isTitle)
            // 测量用的画笔就是本行绘制用的画笔：标题分段次行在这里落下缩放后的字号，
            // 否则绘制层按 isTitle 回退到首行标题画笔，次行字号调了不生效
            textLine.lineTextPaint = textPaint
            val lineStart = layout.getLineStart(lineIndex)
            val lineEnd = layout.getLineEnd(lineIndex)
            val lineText = text.substring(lineStart, lineEnd)
            // 命中行行距：包含命中的行才加，同一行内上/下留白各取较大值
            val (highlightLineTop, highlightLineBottom) =
                extractLineSpacing(charStyles, lineStart, lineEnd)
            // 命中行行距也要算进翻页判断，否则命中行落在页底时会被推到版面外看不见
            prepareNextPageIfNeed(durY + highlightLineTop + textHeight + highlightLineBottom)
            // 书签文字高亮：按本行的章节绝对偏移把命中样式并进段落样式数组。
            // 放在 prepareNextPageIfNeed 之后、calcTextLinePosition 之前：翻页会把整页移进
            // textPages 并清空 stringBuilder，此后 stringBuilder.length 才是本行的页内偏移，
            // 与紧接着 calcTextLinePosition 用到的值完全同一个（同公式、同入参、同调用时序），
            // 所以算出来的偏移与写进 textLine.chapterPosition 的值必然相等。
            // 标题行同样参与：标题也占章节偏移（calcTextLinePosition 对标题行一样编号），
            // 选中标题生成的高亮按同一坐标系存，渲染也必须按同一坐标系读。
            // 书签样式只带背景色/下划线，不带字体、字距与行距，因此上面已完成的测量、
            // StaticLayout 断行与命中留白都不受影响（见 mergeBookmarkStyles）。
            charStyles = mergeBookmarkStyles(
                charStyles,
                textLength = text.length,
                chapterOffset = chapterOffsetOf(stringBuilder.length),
                lineStart = lineStart,
                lineEnd = lineEnd,
            )
            // 本行命中字距实际占的宽度：两端对齐与标题对齐的基准都要含它，否则整行右侧溢出
            val lineMatchSpacing = charStyles.measureLineMatchSpacing(lineStart, lineEnd)
            val (words, widths) = measureTextSplit(lineText, widthsArray, lineStart)
            val desiredWidth = widths.fastSum()
            textLine.text = lineText
            // 行首匹配让出的外扩量加在整行起始偏移上（标题首行；正文无缩进的段首同理，
            // 只有首行会被行首匹配影响）
            val lineStartExtra = if (lineIndex == 0) {
                neighborPush?.lineStartAdd ?: 0f
            } else {
                0f
            }
            // 标题右对齐时段末匹配让出的外扩量从整行起始偏移里扣掉（只有最后一行/单行会被段末匹配影响）
            val titleEndExtra = if (isTitle && lineIndex == layout.lineCount - 1) {
                neighborPush?.lineEndSub ?: 0f
            } else {
                0f
            }
            // 正文段末匹配的外扩量：末行右端空白不够时按两端对齐的方式压缩行宽让出（标题右对齐
            // 用"整行左移"，正文末行左对齐、没有可左移的余量）；空白足够则无需处理
            val endBleed = if (!isTitle && lineIndex == layout.lineCount - 1) {
                neighborPush?.lineEndSub ?: 0f
            } else {
                0f
            }
            // 行尾要压回 visibleWidth - endBleed 才放得下背景右缘；末行右侧空白不足时才需要压缩
            // （行宽判断同样要含命中字距，留白是真实占位）
            val endSqueezeNeeded = endBleed > 0f &&
                (visibleWidth - lineStartExtra - desiredWidth - lineMatchSpacing) < endBleed
            when (lineIndex) {
                0 if layout.lineCount > 1 && !isTitle && isFirstLine -> {
                    // 多行的第一行 非标题
                    addCharsToLineFirst(
                        book, absStartX, textLine, words, textPaint,
                        desiredWidth, lineMatchSpacing, widths, srcList, clickList, charStyles, lineStart,
                        lineStartExtra,
                    )
                }
                layout.lineCount - 1 -> {
                    // 最后一行、单行
                    // 标题x轴对齐
                    val startX = if (isTitle) {
                        when {
                            isMiddleTitle ||
                                emptyContent ||
                                isVolumeTitle ||
                                imageStyle?.uppercase() == Book.imgStyleSingle -> {
                                (visibleWidth - desiredWidth - lineMatchSpacing) / 2
                            }
                            // 右对齐：扣掉段末匹配让出的外扩量，背景右侧边缘正好落在正文列右边界；
                            // 行满时扣成负数会把左侧文字挤进页边距，改为保住文字、外扩量部分溢出
                            isRightTitle -> (visibleWidth - desiredWidth - lineMatchSpacing - titleEndExtra)
                                .coerceAtLeast(0f)
                            else -> lineStartExtra
                        }
                    } else {
                        // 单行正文段落同样可能吃到行首匹配的整行右移
                        if (lineIndex == 0) lineStartExtra else 0f
                    }
                    if (!isTitle && textFullJustify && endSqueezeNeeded) {
                        // 末行右端放不下段末外扩：走两端对齐的压缩分布。addCharsToLineMiddle 的
                        // 行尾基准是 visibleWidth，desiredWidth 补上全部外扩量后 residual 恒为负、
                        // 行尾正好落在 visibleWidth - endBleed，背景右缘贴住正文列右边界。
                        // 这里的负 residual 是刻意压缩，clampNegativeResidual 必须关掉
                        addCharsToLineMiddle(
                            book, absStartX, textLine, words, textPaint,
                            desiredWidth + startX + endBleed + lineMatchSpacing, startX,
                            widths, srcList, clickList, charStyles, lineStart,
                            clampNegativeResidual = false,
                        )
                    } else {
                        addCharsToLineNatural(
                            book, absStartX, textLine, words,
                            startX, !isTitle && lineIndex == 0, widths, srcList, clickList, charStyles, lineStart,
                        )
                    }
                }
                else -> {
                    if (isTitle) {
                        // 标题对齐
                        val startX = when {
                            isMiddleTitle ||
                                emptyContent ||
                                isVolumeTitle ||
                                imageStyle?.uppercase() == Book.imgStyleSingle -> {
                                (visibleWidth - desiredWidth - lineMatchSpacing) / 2
                            }
                            isRightTitle -> visibleWidth - desiredWidth - lineMatchSpacing
                            else -> lineStartExtra
                        }
                        addCharsToLineNatural(
                            book, absStartX, textLine, words,
                            startX, false, widths, srcList, clickList, charStyles, lineStart,
                        )
                    } else {
                        // 中间行；续段（被图片分割出的残段）首行没有缩进、同样可能吃到行首匹配的
                        // 整行右移，desiredWidth 同步补上右移量、命中字距一并补上，
                        // 让行尾仍落在正文列右边界（留白已参与自然换行，不允许再压负 residual）
                        addCharsToLineMiddle(
                            book, absStartX, textLine, words, textPaint,
                            desiredWidth + lineStartExtra + lineMatchSpacing, lineStartExtra,
                            widths, srcList, clickList, charStyles, lineStart,
                            clampNegativeResidual = lineMatchSpacing > 0f,
                        )
                    }
                }
            }
            if (doublePage) {
                textLine.isLeftLine = absStartX < viewWidth / 2
            }
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(lineText)
            // 上留白把整行下移，下留白加在行后：命中行与上下行之间留出空白，行盒本身高度不变
            textLine.upTopBottom(durY + highlightLineTop, textHeight, fontMetrics)
            // 备注标识必须在这里算：height = lineBottom - lineTop，全部由上一行的
            // upTopBottom 设置，之前算出来的行盒高度还是 0，标识会贴到行顶。
            // 也必须早于 addLine：addLine 之后这一行已经进了页，改它要额外触发重绘。
            if (noteMarkAnchors.isNotEmpty()) {
                collectNoteMarks(textLine, noteMarkAnchors)
            }
            textLine.useTitleLineSpacing = useTitleLineSpacing
            val textPage = pendingTextPage
            textPage.addLine(textLine)
            // 分段后的标题行之间用独立的标题行距；其余行（正文、未分段的单行标题）跟随正文行距
            val lineSpacing = if (useTitleLineSpacing) titleLineSpacing else lineSpacingExtra
            durY += highlightLineTop + textHeight * lineSpacing + highlightLineBottom
            if (textPage.height < durY) {
                textPage.height = durY
            }
        }
        // 分段后的标题行之间不加正文段距；其余段落照旧
        if (!useTitleLineSpacing) {
            durY += textHeight * paragraphSpacing / 10f
        }
    }

    /** 合并两份"额外宽度"数组（九宫格外推 + 命中字距），都为 null 时返回 null */
    private fun mergeWidthAdd(a: FloatArray?, b: FloatArray?): FloatArray? = when {
        a == null -> b
        b == null -> a
        else -> FloatArray(a.size) { a[it] + b.getOrElse(it) { 0f } }
    }

    /**
     * 命中行上下行距：取 [start, end) 范围内命中字符给出的上/下留白（px），无命中行为 (0, 0)。
     */
    private fun extractLineSpacing(
        charStyles: Array<CharStyle?>?,
        start: Int,
        end: Int,
    ): Pair<Float, Float> {
        if (charStyles == null || end <= start) return 0f to 0f
        var top = 0f
        var bottom = 0f
        for (index in start.coerceAtLeast(0) until minOf(end, charStyles.size)) {
            val style = charStyles[index] ?: continue
            if (!style.lineSpacingEnabled) continue
            if (style.lineSpacingTop > top) top = style.lineSpacingTop
            if (style.lineSpacingBottom > bottom) bottom = style.lineSpacingBottom
        }
        return top to bottom
    }

    private fun calcTextLinePosition(
        textPages: ArrayList<TextPage>,
        textLine: TextLine,
        sbLength: Int,
    ) {
        val lastLine = pendingTextPage.lines.lastOrNull { it.paragraphNum > 0 }
            ?: textPages.lastOrNull()?.lines?.lastOrNull { it.paragraphNum > 0 }
        val paragraphNum = when {
            lastLine == null -> 1
            lastLine.isParagraphEnd -> lastLine.paragraphNum + 1
            else -> lastLine.paragraphNum
        }
        textLine.paragraphNum = paragraphNum
        textLine.chapterPosition =
            (
                textPages.lastOrNull()?.lines?.lastOrNull()?.run {
                    chapterPosition + charSize + if (isParagraphEnd) 1 else 0
                } ?: 0
                ) + sbLength
        textLine.pagePosition = sbLength
    }

    /**
     * 有缩进,两端对齐
     */
    private suspend fun addCharsToLineFirst(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        textPaint: TextPaint,
        /**自然排版长度**/
        desiredWidth: Float,
        /** 本行命中字距占的宽度：两端对齐的剩余宽度要扣掉它 **/
        lineMatchSpacing: Float,
        textWidths: List<Float>,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        lineStart: Int,
        /** 行首匹配让出的外扩量：整行右移让出背景（与标题左对齐同理，正文仅无缩进的段首会出现） **/
        startExtra: Float = 0f,
    ) {
        var x = startExtra
        if (!textFullJustify) {
            addCharsToLineNatural(
                book, absStartX, textLine, words,
                x, true, textWidths, srcList, clickList, charStyles, lineStart,
            )
            return
        }
        val bodyIndent = paragraphIndent
        val indentExtra = columnIndentExtra
        repeat(bodyIndent.length) { index ->
            // 段首有"强制"外扩时，最后一个缩进列要多让出外扩量，缩进后的文字随之整体右移
            val x1 = x + indentCharWidth +
                if (index == bodyIndent.lastIndex) indentExtra else 0f
            textLine.addColumn(
                TextColumn(
                    charData = ChapterProvider.indentChar,
                    start = absStartX + x,
                    end = absStartX + x1,
                ),
            )
            x = x1
            textLine.indentWidth = x
        }
        textLine.indentSize = bodyIndent.length
        if (words.size > bodyIndent.length) {
            val text1 = words.subList(bodyIndent.length, words.size)
            val textWidths1 = textWidths.subList(bodyIndent.length, textWidths.size)
            addCharsToLineMiddle(
                book, absStartX, textLine, text1, textPaint,
                // 整行右移让出背景后，两端对齐的终点要扣回同样的量，行尾仍落在正文列右边界
                // （有缩进时 startExtra 恒为 0，缩进路径不受影响）
                desiredWidth + startExtra + lineMatchSpacing, x, textWidths1, srcList, clickList,
                charStyles, lineStart + bodyIndent.length,
                clampNegativeResidual = lineMatchSpacing > 0f,
            )
        }
    }

    /**
     * 无缩进,两端对齐
     */
    private suspend fun addCharsToLineMiddle(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        textPaint: TextPaint,
        /**
         * 自然排版长度：字形宽度之和，再加上行首让位量与本行命中字距（调用方已补）。
         * 命中字距必须算进来，否则两端对齐后整行会多出留白那么宽，高亮文字从右侧溢出
         */
        desiredWidth: Float,
        /**起始x坐标**/
        startX: Float,
        textWidths: List<Float>,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        lineStart: Int,
        /**
         * 是否禁止 residual 为负（只有带命中字距的行才传 true）。
         *
         * 命中字距已经参与自然换行，再按负 residual 分配等于把正文字符压到一起（字挤在一起）；
         * 而**刻意压缩整行**给段末外扩让位的分支仍然是负 residual（见 setTypeText 的
         * endSqueezeNeeded 分支），所以默认保持旧行为、由调用方决定。
         */
        clampNegativeResidual: Boolean = false,
    ) {
        if (!textFullJustify) {
            addCharsToLineNatural(
                book, absStartX, textLine, words,
                startX, false, textWidths, srcList,
                clickList, charStyles, lineStart,
            )
            return
        }
        val residualWidth = (visibleWidth - desiredWidth).let {
            if (clampNegativeResidual) it.coerceAtLeast(0f) else it
        }
        val spaceSize = words.count { it == " " }
        textLine.startX = absStartX + startX
        if (spaceSize > 1) {
            val d = residualWidth / spaceSize
            textLine.wordSpacing = d
            var x = startX
            for (index in words.indices) {
                val char = words[index]
                val cw = textWidths[index]
                // 命中字距：留白加在命中段与邻字之间（命中段跨行时行首/行尾同样让出），
                // 不计入字符列本身，背景也就不会跟着变宽
                val charIndex = lineStart + index
                x += charStyles.lineSpacingBefore(charIndex, index == 0)
                val x1 = if (char == " ") {
                    if (index != words.lastIndex) (x + cw + d) else (x + cw)
                } else {
                    (x + cw)
                }
                addCharToLine(
                    book, absStartX, textLine, char,
                    x, x1, index + 1 == words.size, srcList,
                    clickList, charStyles, charIndex,
                )
                x = x1 + charStyles.lineSpacingAfter(charIndex, index == words.lastIndex)
            }
        } else {
            val gapCount: Int = words.lastIndex
            val d = if (gapCount > 0) residualWidth / gapCount else 0f
            textLine.extraLetterSpacingOffsetX = -d / 2
            textLine.extraLetterSpacing = d / textPaint.textSize
            var x = startX
            for (index in words.indices) {
                val char = words[index]
                val cw = textWidths[index]
                // 命中字距：留白加在命中段与邻字之间（命中段跨行时行首/行尾同样让出），
                // 不计入字符列本身，背景也就不会跟着变宽
                val charIndex = lineStart + index
                x += charStyles.lineSpacingBefore(charIndex, index == 0)
                val x1 = if (index != words.lastIndex) (x + cw + d) else (x + cw)
                addCharToLine(
                    book, absStartX, textLine, char,
                    x, x1, index + 1 == words.size, srcList,
                    clickList, charStyles, charIndex,
                )
                x = x1 + charStyles.lineSpacingAfter(charIndex, index == words.lastIndex)
            }
        }
        exceed(absStartX, textLine, words)
    }

    /**
     * 自然排列
     */
    private suspend fun addCharsToLineNatural(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        startX: Float,
        hasIndent: Boolean,
        textWidths: List<Float>,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        lineStart: Int,
    ) {
        val indentLength = paragraphIndent.length
        var x = startX
        textLine.startX = absStartX + startX
        for (index in words.indices) {
            val char = words[index]
            val cw = textWidths[index]
            // 命中字距：留白加在命中段与邻字之间（命中段跨行时行首/行尾同样让出），
            // 不计入字符列本身，背景也就不会跟着变宽
            val charIndex = lineStart + index
            x += charStyles.lineSpacingBefore(charIndex, index == 0)
            val x1 = x + cw
            addCharToLine(
                book,
                absStartX,
                textLine,
                char,
                x,
                x1,
                index + 1 == words.size,
                srcList,
                clickList,
                charStyles,
                charIndex,
            )
            x = x1 + charStyles.lineSpacingAfter(charIndex, index == words.lastIndex)
            if (hasIndent && index == indentLength - 1) {
                textLine.indentWidth = x
            }
        }
        exceed(absStartX, textLine, words)
    }

    /**
     * 添加字符
     */
    private suspend fun addCharToLine(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        char: String,
        xStart: Float,
        xEnd: Float,
        isLineEnd: Boolean,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        textIndex: Int,
    ) {
        val style = charStyles?.getOrNull(textIndex)
        val textColor = style?.textColor
        val underlineMode = style?.underlineMode ?: 0
        val underlineColor = style?.underlineColor
        val underlineWidth = style?.underlineWidth ?: 1f
        val underlineOffset = style?.underlineOffset ?: 2f
        val underlineSvgPath = style?.underlineSvgPath ?: ""
        val bgColor = style?.bgColor
        val bgImage = style?.bgImage ?: ""
        val bgImageFit = style?.bgImageFit ?: 0
        val bgImageScale = style?.bgImageScale ?: 1f
        val npLeft = style?.npLeft ?: 0.1f
        val npTop = style?.npTop ?: 0.1f
        val npRight = style?.npRight ?: 0.1f
        val npBottom = style?.npBottom ?: 0.1f
        val bgBleedMode = style?.bgBleedMode ?: HighlightRule.BLEED_SMART
        val bgSpacingLeft = style?.bgSpacingLeft ?: 0f
        val bgSpacingRight = style?.bgSpacingRight ?: 0f
        val bgSpacingTop = style?.bgSpacingTop ?: 0f
        val bgSpacingBottom = style?.bgSpacingBottom ?: 0f
        val fontPath = style?.font.orEmpty()
        val bookmarkBgColor = style?.bookmarkBgColor
        val bookmarkUnderlineMode = style?.bookmarkUnderlineMode ?: 0
        val bookmarkUnderlineColor = style?.bookmarkUnderlineColor ?: 0
        val bookmarkUnderlineWidth = style?.bookmarkUnderlineWidth ?: 1.5f
        val column = when {
            !srcList.isNullOrEmpty() && (char == srcReplaceStr || char == reviewStr) -> {
                val src = srcList.removeFirst()
                val click = clickList?.removeFirst()
                val isBubble = ParagraphBubbleRenderer.isBubbleSrc(src)
                if (!isBubble) {
                    // 单图失败不影响排版：绘制期显示错误占位并自动重试
                    try {
                        ImageProvider.cacheImage(book, src, ReadBook.bookSource)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.put("图片缓存失败，稍后重试：\n${e.localizedMessage}")
                    }
                }
                val isAnimated = if (isBubble) false else ImageProvider.isAnimated(book, src, ReadBook.bookSource)
                ImageColumn(
                    start = absStartX + xStart,
                    end = absStartX + xEnd,
                    src = src,
                    click = click,
                    isAnimated = isAnimated,
                    // 段评身份直接取自「src 是气泡协议」这一既成事实 + 原始 click 脚本，
                    // 不需要额外的并行链表：气泡的 click 从书源解析时就已经在 clickList 里。
                    // 非气泡（普通小图/gif）一律留 null，否则它们会被当成段评入口。
                    reviewKey = if (isBubble) click?.takeIf { it.isNotBlank() } else null,
                )
            }
//            isLineEnd && char == ChapterProvider.reviewChar -> {
//                ReviewColumn(
//                    start = absStartX + xStart,
//                    end = absStartX + xEnd,
//                    count = 10
//                )
//            }

            else -> {
                TextColumn(
                    start = absStartX + xStart,
                    // 九宫格"强制"策略给最后一个字加的宽度要扣掉，否则背景会跟着一起变宽
                    end = absStartX + xEnd - (columnTrimEnd?.getOrNull(textIndex) ?: 0f),
                    charData = char,
                    textColor = textColor,
                    underlineMode = underlineMode,
                    underlineColor = underlineColor,
                    underlineWidth = underlineWidth,
                    underlineOffset = underlineOffset,
                    underlineSvgPath = underlineSvgPath,
                    bgColor = bgColor,
                    bgImage = bgImage,
                    bgImageFit = bgImageFit,
                    bgImageScale = bgImageScale,
                    npLeft = npLeft,
                    npTop = npTop,
                    npRight = npRight,
                    npBottom = npBottom,
                    bgBleedMode = bgBleedMode,
                    bgSpacingLeft = bgSpacingLeft,
                    bgSpacingRight = bgSpacingRight,
                    bgSpacingTop = bgSpacingTop,
                    bgSpacingBottom = bgSpacingBottom,
                    fontPath = fontPath,
                    bookmarkBgColor = bookmarkBgColor,
                    bookmarkUnderlineMode = bookmarkUnderlineMode,
                    bookmarkUnderlineColor = bookmarkUnderlineColor,
                    bookmarkUnderlineWidth = bookmarkUnderlineWidth,
                )
            }
        }
        textLine.addColumn(column)
    }

    /**
     * 超出边界处理
     */
    private fun exceed(absStartX: Int, textLine: TextLine, words: List<String>) {
        var size = words.size
        if (size < 2) return
        val visibleEnd = absStartX + visibleWidth
        val columns = textLine.columns
        var offset = 0
        val endColumn = if (words.last() == " ") {
            size--
            offset++
            columns[columns.lastIndex - 1]
        } else {
            columns.last()
        }
        val endX = endColumn.end.roundToInt()
        if (endX > visibleEnd) {
            textLine.exceed = true
            val cc = (endX - visibleEnd) / size
            for (i in 0..<size) {
                textLine.getColumnReverseAt(i, offset).let {
                    val py = cc * (size - i)
                    it.start -= py
                    it.end -= py
                }
            }
        }
    }

    private suspend fun prepareNextPageIfNeed(requestHeight: Float = -1f) {
        if (requestHeight > visibleHeight || requestHeight == -1f) {
            val textPage = pendingTextPage
            // 双页的 durY 不正确，可能会小于实际高度
            if (textPage.height < durY) {
                textPage.height = durY
            }
            if (doublePage && absStartX < viewWidth / 2) {
                // 当前页面左列结束
                textPage.leftLineSize = textPage.lineSize
                absStartX = viewWidth / 2 + paddingLeft
            } else {
                // 当前页面结束,设置各种值
                if (textPage.leftLineSize == 0) {
                    textPage.leftLineSize = textPage.lineSize
                }
                textPage.text = stringBuilder.toString()
                currentCoroutineContext().ensureActive()
                onPageCompleted()
                // 新建页面
                pendingTextPage = TextPage()
                stringBuilder.clear()
                absStartX = paddingLeft
            }
            durY = 0f
        }
    }

    private fun allocateFloatArray(size: Int): FloatArray {
        if (size > floatArray.size) {
            floatArray = FloatArray(size)
        }
        return floatArray
    }

    /**
     * "邻字外推"的结果。
     *
     * [widthAdd] 参与断行与两端对齐：加在**邻字自己**的推进量上，所以剩下的文字仍然整齐；
     * [trimEnd] 记录加在"匹配区最后一个字"上的那份，建列时要从列末尾扣掉——否则背景会跟着
     * 一起变宽，等于没把邻字推开。
     */
    private class NeighborPush(val widthAdd: FloatArray, val trimEnd: FloatArray) {

        /**
         * 段首缩进额外让出的宽度：加在**最后一个缩进字**上，缩进后的文字整体右移。
         * 两端对齐的缩进列是按固定宽度重建的，读不到 [widthAdd]，所以额外带一份。
         */
        var indentAdd: Float = 0f

        /**
         * 行首额外右移量：匹配从**本行第一列**开始（行首没有邻字可推）时，把外扩量加到
         * 整行的起始偏移上，背景的左侧边缘就落在文字起始位置（见 [computeNeighborPush]）。
         */
        var lineStartAdd: Float = 0f

        /**
         * 行末额外左移量：匹配到**本行最后一列**（行末没有邻字可推）时，把外扩量从整行的
         * 起始偏移里扣掉，背景的右侧边缘就落在文字结束位置（见 [computeNeighborPush]）。
         */
        var lineEndSub: Float = 0f
    }

    /** 参与"邻字外推"计算的一段九宫格强制高亮（只保留与背景图外扩相关的字段） */
    private class BleedSegment(
        val start: Int,
        val end: Int,
        val bgImage: String,
        val spacingLeft: Float,
        val spacingRight: Float,
        val npLeft: Float,
        val npRight: Float,
    )

    private fun CharStyle.isForcedBleed(): Boolean = bgImage.isNotEmpty() &&
        bgImageFit == bgImageFitNine &&
        bgBleedMode == HighlightRule.BLEED_FORCE

    private fun CharStyle?.sameBleedAs(other: CharStyle): Boolean = this != null &&
        bgImage == other.bgImage &&
        bgImageFit == other.bgImageFit &&
        bgBleedMode == other.bgBleedMode &&
        npLeft == other.npLeft &&
        npRight == other.npRight &&
        bgSpacingLeft == other.bgSpacingLeft &&
        bgSpacingRight == other.bgSpacingRight

    private fun HighlightStyleSpan.isForcedBleed(): Boolean = bgImage.isNotEmpty() &&
        bgImageFit == bgImageFitNine &&
        bgBleedMode == HighlightRule.BLEED_FORCE

    /** 从整章字符样式数组里收集需要"推开邻字"的九宫格强制段 */
    private fun collectForcedBleedSegments(charStyles: Array<CharStyle?>?): List<BleedSegment> {
        if (charStyles == null) return emptyList()
        val segments = ArrayList<BleedSegment>()
        var index = 0
        while (index < charStyles.size) {
            val style = charStyles[index]
            if (style == null || !style.isForcedBleed()) {
                index++
                continue
            }
            var end = index + 1
            while (end < charStyles.size && charStyles[end].sameBleedAs(style)) end++
            segments.add(
                BleedSegment(
                    index,
                    end,
                    style.bgImage,
                    style.bgSpacingLeft,
                    style.bgSpacingRight,
                    style.npLeft,
                    style.npRight,
                ),
            )
            index = end
        }
        return segments
    }

    /** 从 HTML 的高亮 Span 里收集需要"推开邻字"的九宫格强制段 */
    private fun collectForcedBleedSegments(spanned: Spanned): List<BleedSegment> {
        val segments = ArrayList<BleedSegment>()
        spanned.getSpans(0, spanned.length, HighlightStyleSpan::class.java).forEach { span ->
            if (!span.isForcedBleed()) return@forEach
            val start = spanned.getSpanStart(span)
            val end = spanned.getSpanEnd(span)
            if (start < end) {
                segments.add(
                    BleedSegment(
                        start,
                        end,
                        span.bgImage,
                        span.bgSpacingLeft,
                        span.bgSpacingRight,
                        span.npLeft,
                        span.npRight,
                    ),
                )
            }
        }
        return segments
    }

    /**
     * 把命中字距挂到 HTML 段落的字符上，并记下每字符的留白量。
     *
     * 命中段首字符带左侧留白、尾字符带右侧留白（描边拆开是为了让留白落在命中段外侧，
     * 而不是挤进命中段内部）；重叠规则同一侧取较大值。
     *
     * 备注气泡让位（问题 #10）也走这条通道：让位量并进 `after[锚点字符]`，于是
     * ①StaticLayout 断行时该字符多占 16dp，这一行自己少排一个字；②建列时
     * `charRight` 会把这段留白剥掉，背景色不会被撑宽。与规则命中字距同构，
     * 所以不需要新的 Span 类型，也不需要新的成员数组。
     *
     * @param baseOffset 本片段首字符的章节绝对偏移（[chapterOffsetOf]），
     *   用于把 [noteMarkAnchors] 的章节坐标折算成 Spanned 下标
     */
    private fun applyMatchLetterSpacing(spanned: Spannable, baseOffset: Int) {
        matchSpacingBefore = null
        matchSpacingAfter = null
        val spans = spanned.getSpans(0, spanned.length, HighlightStyleSpan::class.java)
            .filter { it.letterSpacingBefore > 0f || it.letterSpacingAfter > 0f }
        if (spans.isEmpty() && noteMarkAnchors.isEmpty()) return
        val before = FloatArray(spanned.length)
        val after = FloatArray(spanned.length)
        spans.forEach { span ->
            val start = spanned.getSpanStart(span)
            val end = spanned.getSpanEnd(span)
            if (start < 0 || end <= start || start >= spanned.length) return@forEach
            if (span.letterSpacingBefore > before[start]) before[start] = span.letterSpacingBefore
            val lastIndex = end - 1
            if (lastIndex in after.indices && span.letterSpacingAfter > after[lastIndex]) {
                after[lastIndex] = span.letterSpacingAfter
            }
        }
        // 备注气泡：锚点字符右侧让出气泡+两侧空隙。anchor.end 是左闭右开边界，
        // 锚点字符是 end - 1，换算到本片段下标要减掉片段首字符的章节偏移
        if (noteMarkAnchors.isNotEmpty()) {
            val spacer = BookmarkNoteMark.spacerWidthPx()
            noteMarkAnchors.forEach { anchor ->
                val index = (anchor.end.toLong() - 1 - baseOffset)
                if (index < 0 || index >= spanned.length) return@forEach
                val i = index.toInt()
                if (spacer > after[i]) after[i] = spacer
            }
        }
        for (index in before.indices) {
            if (before[index] <= 0f && after[index] <= 0f) continue
            spanned.setSpan(
                BoundarySpacingSpan(before[index], after[index]),
                index,
                index + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        matchSpacingBefore = before
        matchSpacingAfter = after
    }

    /**
     * 段落首行的缩进长度；没有缩进（标题、用户把缩进设为 0、非段落开头）时返回 0。
     */
    private fun paragraphIndentLength(text: CharSequence, isTitle: Boolean): Int {
        if (isTitle) return 0
        val indent = paragraphIndent
        if (indent.isEmpty() || text.length <= indent.length) return 0
        return if (text.startsWith(indent)) indent.length else 0
    }

    /**
     * 九宫格"强制"策略：把左右邻字向外推开的宽度。
     *
     * 目标：背景照旧向外包裹（外扩量 = 四角厚度 + 间距），但邻字与背景边缘之间保留一个**正文字距**，
     * 于是邻字要向外让出的量 = 外扩量 + 正文字距 − 邻字与匹配区之间本来已有的空隙。
     * 加宽加在邻字自己的推进量上，因此断行与两端对齐都会按真实宽度处理，剩下的文字仍然整齐。
     *
     * 让出的距离由**背景元素自身**决定（四角厚度 + 间距），不再固定为一个字宽：间距调大时邻字会被
     * 推得更远，背景始终完整地包住匹配文字。
     *
     * 段首缩进是例外：此时左邻字就是段落自己的缩进。缩进是段落必需的排版空间，不能按"邻字已有空隙"
     * 抵扣（抵扣后背景的左侧边缘会压进缩进里，这一段看上去缩进比别的段落小）。改为**按外扩量把缩进
     * 后的文字整体右移**：缩进的让出量写进 [NeighborPush.indentAdd]，背景边缘正好落在缩进后的文字
     * 起始位置，且与匹配文字的距离保持不变。
     *
     * 另一种"行首没有邻字"的情况同理：匹配从本行第一列开始（标题左对齐时最常见，行首右边就是正文列
     * 左边界），左侧没有列可以加宽。此时若该行确实顶着正文列左边界（[lineStartAligned]），把外扩量
     * 记进 [NeighborPush.lineStartAdd]，由调用方加到整行的起始偏移上——背景左侧边缘落在文字起始位置，
     * 不会溢出到页边距里被裁掉。居中的行不需要（外扩量落在行首外的空白里，视觉上本来就是完整的）。
     *
     * 行末是镜像情况：匹配到本行最后一列（标题右对齐时最常见，行末左边就是正文列右边界），右侧没有
     * 列可以加宽。此时若该行确实顶着正文列右边界（[lineEndAligned]），把外扩量记进
     * [NeighborPush.lineEndSub]，由调用方从整行的起始偏移里扣掉——背景右侧边缘落在文字结束位置。
     */
    private fun computeNeighborPush(
        text: CharSequence,
        segments: List<BleedSegment>,
        textPaint: TextPaint,
        /** 段落首行的缩进长度（0 = 无缩进），左邻字落在缩进里时改用"整段右移" */
        indentLength: Int = 0,
        /** 该行文字是否紧贴正文列左边界（行首匹配时要把整行右移，见 [NeighborPush.lineStartAdd]） */
        lineStartAligned: Boolean = false,
        /** 该行文字是否紧贴正文列右边界（行末匹配时要把整行左移，见 [NeighborPush.lineEndSub]） */
        lineEndAligned: Boolean = false,
        advance: (Int) -> Float,
    ): NeighborPush? {
        if (segments.isEmpty()) return null
        val textSize = textPaint.textSize
        val bodySpacing = textPaint.letterSpacing * textSize
        val push = NeighborPush(FloatArray(text.length), FloatArray(text.length))
        val inkBounds = android.graphics.Rect()

        /** 邻字与匹配区之间已有的空隙：左侧看邻字的右侧空，右侧看邻字的左侧空 */
        fun bearing(index: Int, isLeftNeighbor: Boolean): Float {
            val char = text[index].toString()
            if (char.isBlank()) return advance(index)
            textPaint.getTextBounds(char, 0, char.length, inkBounds)
            return if (isLeftNeighbor) {
                (advance(index) - inkBounds.right).coerceAtLeast(0f)
            } else {
                (-inkBounds.left).toFloat().coerceAtLeast(0f)
            }
        }

        var applied = false
        segments.forEach { segment ->
            val bitmap = TextLine.getBgBitmap(segment.bgImage) ?: return@forEach
            val sides = TextLine.nineSliceSideWidth(
                bitmap,
                segment.npLeft,
                segment.npRight,
                textSize,
            )
            val spacingLeft = segment.spacingLeft * textSize
            val spacingRight = segment.spacingRight * textSize
            // 左侧：把匹配区连同背景一起往右挪，邻字不动
            if (segment.start > 0) {
                val index = segment.start - 1
                if (indentLength > 0 && index < indentLength) {
                    // 段首缩进：外扩量加在最后一个缩进字上，缩进后的文字整体右移，背景的左侧边缘
                    // 就落在缩进后的文字起始位置（与匹配文字的距离 = 外扩量，保持不变）
                    val extra = (sides[0] + spacingLeft).coerceAtLeast(0f)
                    if (extra > 0f) {
                        val target = indentLength - 1
                        push.widthAdd[target] = maxOf(push.widthAdd[target], extra)
                        push.indentAdd = maxOf(push.indentAdd, extra)
                        applied = true
                    }
                } else {
                    val size = (sides[0] + spacingLeft + bodySpacing - bearing(index, true))
                        .coerceAtLeast(0f)
                    if (size > 0f) {
                        push.widthAdd[index] = maxOf(push.widthAdd[index], size)
                        applied = true
                    }
                }
            } else if (lineStartAligned) {
                // 匹配从本行第一列开始（标题左对齐）：左侧没有列可以加宽，外扩量交给整行起始偏移，
                // 背景的左侧边缘就落在文字起始位置（与匹配文字的距离 = 外扩量，保持不变）
                val extra = (sides[0] + spacingLeft).coerceAtLeast(0f)
                if (extra > 0f) {
                    push.lineStartAdd = maxOf(push.lineStartAdd, extra)
                    applied = true
                }
            }
            // 右侧：加在匹配区最后一个字上（它后面的字才会被推开），因此记下要扣回背景的量
            if (segment.end < text.length) {
                val index = segment.end - 1
                val size = (sides[1] + spacingRight + bodySpacing - bearing(segment.end, false))
                    .coerceAtLeast(0f)
                if (size > 0f) {
                    push.widthAdd[index] = maxOf(push.widthAdd[index], size)
                    push.trimEnd[index] = maxOf(push.trimEnd[index], size)
                    applied = true
                }
            } else if (lineEndAligned) {
                // 匹配到本行最后一列（标题右对齐最常见）：右侧没有列可以加宽，外扩量从整行起始
                // 偏移里扣掉，背景的右侧边缘就落在文字结束位置（与匹配文字的距离 = 外扩量，保持不变）
                val extra = (sides[1] + spacingRight).coerceAtLeast(0f)
                if (extra > 0f) {
                    push.lineEndSub = maxOf(push.lineEndSub, extra)
                    applied = true
                }
            }
        }
        return push.takeIf { applied }
    }

    private fun measureTextSplit(
        text: String,
        widthsArray: FloatArray,
        start: Int = 0,
    ): Pair<ArrayList<String>, ArrayList<Float>> {
        val length = text.length
        var clusterCount = 0
        for (i in start..<start + length) {
            if (widthsArray[i] > 0) clusterCount++
        }
        val widths = ArrayList<Float>(clusterCount)
        val stringList = ArrayList<String>(clusterCount)
        var i = 0
        while (i < length) {
            val clusterBaseIndex = i++
            widths.add(widthsArray[start + clusterBaseIndex])
            while (i < length && widthsArray[start + i] == 0f && !isZeroWidthChar(text[i])) {
                i++
            }
            stringList.add(text.substring(clusterBaseIndex, i))
        }
        return stringList to widths
    }

    private fun isZeroWidthChar(char: Char): Boolean {
        val code = char.code
        return code == 8203 || code == 8204 || code == 8205 || code == 8288
    }

    /**
     * 已预编译正则的高亮规则，避免排版时重复编译 pattern。
     */
    private data class CompiledHighlightRule(
        val rule: HighlightRule,
        val regex: Regex,
    ) {
        /** 该规则的渲染样式快照，整章共享一个对象，命中只写数组引用 */
        val charStyle: CharStyle by lazy {
            val style = HighlightRuleStyle.from(rule)
            CharStyle(
                textColor = style.textColor,
                underlineMode = style.underlineMode,
                underlineColor = style.resolvedAccentColor,
                underlineWidth = style.underlineWidth,
                underlineOffset = style.underlineOffset,
                underlineSvgPath = style.underlineSvgPath,
                bgColor = style.bgColor,
                bgImage = style.bgImage,
                bgImageFit = style.bgImageFit,
                bgImageScale = style.bgImageScale,
                npLeft = style.npLeft,
                npTop = style.npTop,
                npRight = style.npRight,
                npBottom = style.npBottom,
                bgBleedMode = style.bgBleedMode,
                bgSpacingLeft = style.bgSpacingLeft,
                bgSpacingRight = style.bgSpacingRight,
                bgSpacingTop = style.bgSpacingTop,
                bgSpacingBottom = style.bgSpacingBottom,
                letterSpacingBefore = style.letterSpacingBefore,
                letterSpacingAfter = style.letterSpacingAfter,
                lineSpacingEnabled = style.lineSpacingEnabled,
                lineSpacingTop = style.lineSpacingTop,
                lineSpacingBottom = style.lineSpacingBottom,
                font = style.font,
            )
        }
    }

    /**
     * 正文高亮匹配结果。
     *
     * [starts] 保存每段 content 拼接后在全文中的起始偏移；
     * [styles] 为整章每字符样式数组，无任何命中时为 null；
     * [startAt] 返回指定 content 的全局起始偏移，供 setTypeText 定位切片。
     */
    private class BodyHighlightStyles(
        val styles: Array<CharStyle?>?,
        val starts: List<Int>,
    ) {
        fun startAt(contentIndex: Int): Int = starts.getOrElse(contentIndex) { 0 }

        /**
         * 取指定偏移起、指定长度的样式切片，该范围内无任何样式时返回 null。
         */
        fun stylesAt(offset: Int, length: Int): Array<CharStyle?>? {
            val source = styles ?: return null
            if (length <= 0 || offset >= source.size) return null
            val copyLength = minOf(length, source.size - offset)
            var hasStyle = false
            for (i in 0 until copyLength) {
                if (source[offset + i] != null) {
                    hasStyle = true
                    break
                }
            }
            if (!hasStyle) return null
            val result = arrayOfNulls<CharStyle>(length)
            for (i in 0 until copyLength) {
                source[offset + i]?.let { result[i] = it }
            }
            return result
        }
    }

    /** 判断规则是否对当前文本生效，同时检查书籍作用域、排版作用域、主题作用域和标题/正文作用域 */
    private fun HighlightRule.appliesTo(isTitle: Boolean, bookName: String, bookOrigin: String): Boolean {
        if (!matchesScope(bookName, bookOrigin)) return false
        if (!matchesLayout(ReadBookConfig.durConfig.name)) return false
        if (!matchesTheme(AppConfig.isNightTheme)) return false
        return when (targetScope) {
            HighlightRule.TARGET_TITLE -> isTitle
            HighlightRule.TARGET_BODY -> !isTitle
            else -> true
        }
    }

    //region 强制软件气泡

    /** 强制气泡解析结果：renderSrc 为气泡 URL 或原始 src，click 为从原始 option 中提取的点击脚本 */
    private data class ForcedBubbleResult(val renderSrc: String, val click: String?)

    /**
     * 尝试将非气泡图片源转换为 bubble://paragraph URL（仅返回 renderSrc）。
     * 当需要同时保留 click 时请使用 [tryParseForcedBubbleSrcWithClick]。
     */
    private fun tryParseForcedBubbleSrc(src: String): String = tryParseForcedBubbleSrcWithClick(src).renderSrc

    /**
     * 尝试将非气泡图片源转换为 bubble://paragraph URL，同时保留原始 click 脚本。
     *
     * 当 [AppConfig.forceSoftwareParagraphBubble] 开启时，检测图片源是否为段评入口
     * （如内联 SVG、特定 type/click 等），如果是则转换为软件气泡 URL，
     * 并将原始 option 中的 click/pclick 脚本保留到结果中。
     *
     * 已是气泡 URL 或开关关闭时返回原始 src 和 null click。
     */
    private fun tryParseForcedBubbleSrcWithClick(src: String): ForcedBubbleResult {
        if (!AppConfig.forceSoftwareParagraphBubble) return ForcedBubbleResult(src, null)
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) return ForcedBubbleResult(src, null)
        // dp: 协议快速解析（如 dp:12,{"pclick":"...","status":"normal"}）
        if (src.startsWith(PARAGRAPH_BUBBLE_PREFIX, ignoreCase = true)) {
            return parseParagraphBubble(src)
        }
        val urlMatcher = paramPattern.matcher(src)
        if (!urlMatcher.find()) return ForcedBubbleResult(src, null)
        val renderSrc = src.substring(0, urlMatcher.start())
        val optionStr = src.substring(urlMatcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull()
            ?: return ForcedBubbleResult(src, null)
        val candidate = isForcedBubbleCandidate(src, option)
        val displayText = if (candidate) extractForcedBubbleDisplayText(src, renderSrc, option) else null
        if (displayText == null) {
            if (candidate || option.valueIgnoreCase("style").equals("TEXT", ignoreCase = true)) {
                val safe = ParagraphBubbleScriptPolicy.imageOptions(option)
                if (safe !== option) {
                    val callback = safe.valueIgnoreCase("pclick")?.takeIf { it.isNotBlank() }
                        ?: safe.valueIgnoreCase("click")
                    return ForcedBubbleResult("$renderSrc,${GSON.toJson(safe)}", callback)
                }
            }
            return ForcedBubbleResult(src, null)
        }
        val status = option.valueIgnoreCase("status")?.takeIf { it.isNotBlank() } ?: "normal"
        val displayColor = extractForcedBubbleColor(src, renderSrc, option)
        val colorQuery = displayColor?.let { "&displayColor=${Uri.encode(it)}" }.orEmpty()
        val encodedText = Uri.encode(displayText)
        val encodedStatus = Uri.encode(status)
        val pclick = option.valueIgnoreCase("pclick")?.takeIf { it.isNotBlank() }
        val click = option.valueIgnoreCase("click")?.takeIf { it.isNotBlank() }
        val bubbleUrl = "bubble://paragraph?displayText=$encodedText&num=$encodedText&status=$encodedStatus$colorQuery"
        return ForcedBubbleResult(bubbleUrl, pclick ?: click)
    }

    /**
     * 解析 dp: 协议的段评气泡 src。
     *
     * 格式：dp:<count>,{"pclick":"...","status":"normal","displayColor":"..."}
     * - count 部分作为气泡显示文本的 fallback
     * - option JSON 中的 displayText/num/count 等优先作为显示文本
     * - pclick/click 保留为点击脚本
     */
    private fun parseParagraphBubble(src: String): ForcedBubbleResult {
        val payload = src.substring(PARAGRAPH_BUBBLE_PREFIX.length).trim()
        val optionIndex = payload.indexOf(",{")
        val count = if (optionIndex >= 0) {
            payload.substring(0, optionIndex)
        } else {
            payload
        }.trim()
        val option = if (optionIndex >= 0) {
            GSON.fromJsonObject<Map<String, String>>(payload.substring(optionIndex + 1))
                .getOrNull()
                .orEmpty()
        } else {
            emptyMap()
        }
        val displayText = extractForcedBubbleDisplayText(src, src, option) ?: count
        val status = option.valueIgnoreCase("status")?.takeIf { it.isNotBlank() } ?: "normal"
        val displayColor = extractForcedBubbleColor(src, src, option)
        val colorQuery = displayColor?.let { "&displayColor=${Uri.encode(it)}" }.orEmpty()
        val encodedText = Uri.encode(displayText)
        val encodedStatus = Uri.encode(status)
        val pclick = option.valueIgnoreCase("pclick")?.takeIf { it.isNotBlank() }
        val click = option.valueIgnoreCase("click")?.takeIf { it.isNotBlank() }
        val bubbleUrl = "bubble://paragraph?displayText=$encodedText&num=$encodedText&status=$encodedStatus$colorQuery"
        return ForcedBubbleResult(bubbleUrl, pclick ?: click)
    }

    /** 判断图片源是否像段评气泡入口 */
    private fun isForcedBubbleCandidate(src: String, option: Map<String, String>): Boolean {
        val style = option.valueIgnoreCase("style")
        val styleText = style.equals("TEXT", ignoreCase = true)
        if (!style.isNullOrBlank() && !styleText) return false
        val type = option.valueIgnoreCase("type").orEmpty().lowercase()
        val knownType = type in FORCED_BUBBLE_TYPES
        val click = listOfNotNull(option.valueIgnoreCase("click"), option.valueIgnoreCase("pclick"))
            .joinToString(separator = "\n")
            .lowercase()
        val clickLike = click.contains("showcmt(") ||
            click.contains("showcomment(") ||
            click.contains("showreview(") ||
            click.contains("paragraph")
        val dataSvg = src.trimStart().startsWith("data:image/svg+xml", ignoreCase = true)
        return knownType || clickLike || (styleText && dataSvg)
    }

    /** 从图片源中提取气泡显示文本 */
    private fun extractForcedBubbleDisplayText(
        src: String,
        renderSrc: String,
        option: Map<String, String>,
    ): String? {
        ParagraphBubbleScriptPolicy.displayKeys.forEach { key ->
            normalizeForcedBubbleText(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf("click", "pclick", "js").forEach { key ->
            extractForcedBubbleTextFromScript(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf(src, renderSrc).distinct().forEach { source ->
            FORCED_BUBBLE_DISPLAY_PARAM_REGEX.find(source)?.groupValues?.getOrNull(1)?.let {
                normalizeForcedBubbleText(Uri.decode(it))?.let { value -> return value }
            }
            val optionMatcher = paramPattern.matcher(source)
            val sourcePart = if (optionMatcher.find()) {
                source.substring(0, optionMatcher.start())
            } else {
                source
            }
            decodeDataSvg(sourcePart)
                ?.let { extractForcedBubbleTextFromSvg(it) }
                ?.let { return it }
        }
        return null
    }

    /** 从脚本中提取 createSvg 调用的 count 参数 */
    private fun extractForcedBubbleTextFromScript(script: String): String? {
        if (script.isBlank()) return null
        return ParagraphBubbleScriptPolicy.createSvgCountRegex.find(script)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { normalizeForcedBubbleText(it) }
    }

    /** 从 SVG 中提取 <text> 标签内容 */
    private fun extractForcedBubbleTextFromSvg(svg: String): String? {
        val texts = FORCED_BUBBLE_TEXT_REGEX.findAll(svg)
            .mapNotNull { normalizeForcedBubbleText(it.groupValues[1]) }
            .toList()
        return texts.firstOrNull { text -> text.any { it.isDigit() } }
            ?: texts.singleOrNull()
            ?: texts.firstOrNull()
    }

    /** 从图片源中提取气泡颜色 */
    private fun extractForcedBubbleColor(
        src: String,
        renderSrc: String,
        option: Map<String, String>,
    ): String? {
        listOf("displayColor", "color", "\$color", "\${color}", "{{color}}").forEach { key ->
            normalizeForcedBubbleText(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf(src, renderSrc).distinct().forEach { source ->
            FORCED_BUBBLE_COLOR_PARAM_REGEX.find(source)?.groupValues?.getOrNull(1)?.let {
                normalizeForcedBubbleText(Uri.decode(it))?.let { value -> return value }
            }
        }
        return null
    }

    /** 规范化气泡文本：去除 HTML 标签、trim、限制长度 */
    private fun normalizeForcedBubbleText(raw: String): String? = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY)
        .toString()
        .trim()
        .takeIf { it.isNotBlank() }
        ?.take(24)

    /** 解码 data:image/svg+xml URL */
    private fun decodeDataSvg(sourcePart: String): String? {
        if (!sourcePart.startsWith("data:image/svg+xml", ignoreCase = true)) return null
        return runCatching {
            if (sourcePart.contains(";base64,", ignoreCase = true)) {
                val base64 = sourcePart.substringAfter(";base64,")
                String(Base64.decode(base64, Base64.DEFAULT), Charsets.UTF_8)
            } else {
                Uri.decode(sourcePart.substringAfter(",", ""))
            }
        }.getOrNull()
    }

    //endregion

    /**
     * 预处理段评气泡的 js 字段：扫描所有段落的 <img> 标签，
     * 对含 js 字段且可能是段评入口的 src，异步执行 JS 并用返回值替换原始 src。
     *
     * 执行失败时保持原 src 不变（走原有逻辑），不重试不缓存。
     */
    private suspend fun preprocessBubbleJs(contents: List<String>): List<String> {
        if (!AppConfig.forceSoftwareParagraphBubble) return contents
        val source = ReadBook.bookSource ?: return contents

        // 限制气泡 js 执行并发：对话生成气泡场景下几乎每段正文都是含 js 字段的气泡，
        // 全量并行执行会在瞬间向书源服务器发起大量请求（js 内含 java.ajax 等网络调用），
        // 触发服务器限流/过载返回 HTML 错误页，连带正文的 /content 请求也拿到 HTML，
        // 导致书源规则里的 JSON.parse 抛出
        // "SyntaxError: Unexpected token: <"（表现为获取正文失败，刷新后可恢复）。
        val jsSemaphore = Semaphore(BUBBLE_JS_MAX_CONCURRENCY)

        // 并行处理每个段落
        return contents.map { content ->
            scope.async { preprocessBubbleJsInText(content, source, jsSemaphore) }
        }.awaitAll()
    }

    /**
     * 处理单个段落：找出所有含 js 字段的 img src，异步执行 JS，替换为 JS 返回值
     */
    private suspend fun preprocessBubbleJsInText(
        text: String,
        source: BaseSource,
        jsSemaphore: Semaphore,
    ): String {
        val matcher = AppPattern.imgPattern.matcher(text)
        // 收集需要处理的 (start, end, originalSrc)
        val tasks = mutableListOf<Triple<Int, Int, String>>()
        while (matcher.find()) {
            val originalSrc = matcher.group(1) ?: continue
            if (isJsBubbleSrc(originalSrc)) {
                tasks.add(Triple(matcher.start(1), matcher.end(1), originalSrc))
            }
        }
        if (tasks.isEmpty()) return text

        // 段落内多个 img 的 JS 执行同样受全局信号量限制，避免并发请求轰炸书源服务器
        val results = tasks.map { (_, _, src) ->
            scope.async {
                currentCoroutineContext().ensureActive()
                jsSemaphore.withPermit {
                    executeBubbleJs(src, source)
                }
            }
        }.awaitAll()

        // 按位置倒序替换，避免偏移问题
        var result = text
        for (i in tasks.indices.reversed()) {
            val (start, end, originalSrc) = tasks[i]
            val newRenderSrc = results[i]
            if (newRenderSrc != null && newRenderSrc != originalSrc) {
                // 从 originalSrc 中分离出 option 部分，拼装成 "newRenderSrc,option"
                val urlMatcher = paramPattern.matcher(originalSrc)
                if (urlMatcher.find()) {
                    val optionStr = originalSrc.substring(urlMatcher.end())
                    val replaced = "$newRenderSrc,$optionStr"
                    result = result.substring(0, start) + replaced + result.substring(end)
                }
            }
        }
        return result
    }

    /**
     * 判断 img src 是否需要执行 js 字段：
     * - 已含 js 字段
     * - style=TEXT 或没有 style（参考强制气泡候选判断）
     */
    private fun isJsBubbleSrc(src: String): Boolean {
        val urlMatcher = paramPattern.matcher(src)
        if (!urlMatcher.find()) return false
        val optionStr = src.substring(urlMatcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull() ?: return false
        if (option.valueIgnoreCase("js").isNullOrBlank()) return false
        if (ParagraphBubbleScriptPolicy.isClickScript(option)) return false
        if (ParagraphBubbleScriptPolicy.hasStaticDisplayHint(option)) return false
        // 必须是可能的段评入口：style=TEXT 或其他强信号
        val style = option.valueIgnoreCase("style")
        val styleText = style.equals("TEXT", ignoreCase = true)
        val type = option.valueIgnoreCase("type").orEmpty().lowercase()
        val knownType = type in FORCED_BUBBLE_TYPES
        val click = listOfNotNull(option.valueIgnoreCase("click"), option.valueIgnoreCase("pclick"))
            .joinToString(separator = "\n").lowercase()
        val clickLike = click.contains("showcmt(") ||
            click.contains("showcomment(") ||
            click.contains("showreview(") ||
            click.contains("paragraph")
        return styleText || knownType || clickLike
    }

    /**
     * 执行 js 字段，返回 JS 的执行结果（字符串）。
     * 执行失败或返回无效值时返回 null（保持原 src 不变）。
     */
    private suspend fun executeBubbleJs(
        src: String,
        source: BaseSource,
    ): String? {
        val urlMatcher = paramPattern.matcher(src)
        if (!urlMatcher.find()) return null
        val urlNoOption = src.substring(0, urlMatcher.start())
        val optionStr = src.substring(urlMatcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull() ?: return null
        val js = option.valueIgnoreCase("js")?.takeIf { it.isNotBlank() } ?: return null

        return try {
            val result = AnalyzeRule(book, source).apply {
                setCoroutineContext(currentCoroutineContext())
                setBaseUrl(bookChapter.url)
                setChapter(bookChapter)
            }.evalJS(js, urlNoOption)?.toString()
            // 点击脚本的无关返回值不能污染正文图片地址。
            result?.trim()?.takeIf { ParagraphBubbleScriptPolicy.isRenderableSrc(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("强制气泡JS执行失败: ${e.localizedMessage}", e)
            null
        }
    }

    private companion object {
        /** 气泡 js 执行的最大并发数，防止瞬时请求压垮书源服务器（见 preprocessBubbleJs 注释） */
        private const val BUBBLE_JS_MAX_CONCURRENCY = 2

        /** 书签背景高亮的透明度（约 40%），见 [bookmarkCharStyle] */
        private const val HIGHLIGHT_BG_ALPHA = 0x66

        /** 书签实线下划线宽度（dp），对齐 NG `ContentTextView` 的 2.dpToPx() */
        private const val BOOKMARK_UNDERLINE_WIDTH = 2f

        /**
         * 书签波浪下划线宽度（dp）。
         *
         * 取 1.2f，与绘制层 [io.legado.app.ui.book.read.page.entities.TextLine] 的
         * `BookmarkWavyStrokeWidth = 1.2f` 严格一致。
         *
         * 旧值是照抄 NG 的 1.8f，但绘制层会无条件用 1.2f 覆盖 `paint.strokeWidth`
         * （波浪线笔画必须明显细于振幅 2.4dp，否则波形被粗线填满、看着就是一条直线）。
         * 两边不一致时这个常量只是一颗会误导人的死值 —— 谁按 1.8f 去推算振幅或行盒
         * 让位量，都会算错。
         */
        private const val BOOKMARK_WAVY_UNDERLINE_WIDTH = 1.2f
        val FORCED_BUBBLE_TEXT_REGEX = Regex(
            """<text\b[^>]*>(.*?)</text>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val FORCED_BUBBLE_DISPLAY_PARAM_REGEX = Regex(
            """(?:^|[?&,])(?:displayText|num|\${'$'}num|\${'$'}\{num\}|\{\{num\}\}|count|text|label)=([^&,\s]{1,48})""",
            RegexOption.IGNORE_CASE,
        )
        val FORCED_BUBBLE_COLOR_PARAM_REGEX = Regex(
            """(?:^|[?&,])(?:displayColor|color|\${'$'}color|\${'$'}\{color\}|\{\{color\}\})=([^&,\s]{1,32})""",
            RegexOption.IGNORE_CASE,
        )

        /** 宽高均小于该值的图片按文字内嵌（text）样式排版 */
        private const val SMALL_IMAGE_THRESHOLD_PX = 80
        const val PARAGRAPH_BUBBLE_PREFIX = "dp:"
        val FORCED_BUBBLE_TYPES = setOf(
            "qd",
            "fqpl",
            "fanqie",
            "cmt",
            "comment",
            "comments",
            "review",
            "paragraph",
            "paragraphcomment",
        )
    }
}
