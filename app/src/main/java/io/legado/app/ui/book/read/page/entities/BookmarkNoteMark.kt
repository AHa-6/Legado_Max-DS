package io.legado.app.ui.book.read.page.entities

import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import io.legado.app.R
import io.legado.app.utils.dpToPx
import splitties.init.appCtx

/**
 * 「这条划线带备注」的行末标识。
 *
 * 排版期由 TextChapterLayout 算好并挂到所属 [TextLine] 上，绘制期 TextLine 按这里的
 * 坐标画气泡并给后文让出等宽空白，点击命中也用它做判定——三处共用同一份数据，
 * 不会出现"看得见点不着"或"点得着看不见"。
 *
 * 只在**高亮真正结束的那一行**挂一个：跨行、跨章的长划线如果每行都画，
 * 页面右侧会有一整列气泡，反而看不出哪个是末端。跨章高亮只在末章
 * （chapterIndex == endChapterIndex）出标识，见 TextChapterLayout.collectNoteMarks。
 *
 * @param time 所属书签的主键，点击后据此定位记录
 * @param color 书签的高亮色。自 2026-11-14 起**不再用于着色**：气泡颜色改取
 *        正文强调色（见 [TextLine.drawNoteMark]），因为浅色高亮画的标识在纸底上
 *        看不见。字段保留，供以后按划线分色等用途取用。
 * @param tipX 划线末字符的右边缘（页面绝对坐标，与列的 start/end 同口径）。
 *        标识从这里往右让出 [spacerWidth] 宽的空位，气泡本体落在空位里
 * @param left 气泡左边的 x。排版期按 `tipX + GAP_DP` 算好
 * @param top 气泡上边的 y。**行内坐标系**：以行盒顶部为 0，
 *        排版期取 `height - size`，即气泡贴着行盒下沿（正文基线以下的降部带）
 * @param size 气泡边长（px），对应 [SIZE_DP]
 * @param hitLeft/hitTop/hitRight/hitBottom 点击热区，同样是**行内坐标系**。
 *        气泡本身只有 12dp 见方，远小于手指，热区按 [MIN_HIT_SIZE_DP] 向四周外扩。
 *
 * 坐标口径提醒：x 是页面绝对坐标，y 是行内相对坐标——这与 [TextLine] 的绘制口径一致
 * （排版期给整行做了 `translate(0, lineTop)` 之后再画）。所以命中测试时
 * x 可直接比，y 必须先加上该行的 `lineTop`（[TextLine.isTouch] 还要再加 `relativeOffset`），
 * 直接拿视图坐标的 y 和这里的 hitTop 比会整页偏移一个行距。
 */
@Keep
data class BookmarkNoteMark(
    val time: Long,
    val color: Int,
    val tipX: Float,
    val left: Float,
    val top: Float,
    val size: Float,
    val hitLeft: Float,
    val hitTop: Float,
    val hitRight: Float,
    val hitBottom: Float,
) {

    /**
     * 标识在后文前面占掉的宽度（px）：气泡左侧留白 + 气泡本体 + 尾部留白。
     *
     * 让位**在排版期**完成：宽度写进 `CharStyle.noteMarkSpacer` 并参与断行
     * （见 `TextChapterLayout.applyNoteMarkSpacing`），绘制期只按列坐标画字，
     * 不再 `translate` 后文。这一点不能退回旧实现——同一份宽度若在断行和绘制期
     * 各算一次，后文会被推两次，行末字符直接顶出画布。
     * 与 NG 的 `textHighlightNoteSpacerWidthPx` 同口径。
     */
    val spacerWidth: Float
        get() = GAP_DP.dpToPx() + size + TRAILING_GAP_DP.dpToPx()

    /** 命中判定：热区内即算点中标识（优先于划线本体的命中） */
    fun isTouch(x: Float, y: Float): Boolean {
        return x in hitLeft..hitRight && y in hitTop..hitBottom
    }

    companion object {
        /** 气泡边长（dp）：24dp 的图标缩到这个尺寸还认得出是对话气泡 */
        const val SIZE_DP = 12f

        /** 划线末字右边缘与气泡之间的空隙（dp），避免气泡贴着字 */
        const val GAP_DP = 2f

        /** 气泡右侧留白（dp）：气泡与后一个字符之间要留出视觉间隔，不能糊成一片 */
        const val TRAILING_GAP_DP = 2f

        /**
         * 让位总宽度（px）的静态算法，与实例 [BookmarkNoteMark.spacerWidth] 同一公式。
         *
         * 排版期（TextChapterLayout）在还没有任何 [BookmarkNoteMark] 实例时就要知道这个宽度：
         * 它得先把宽度交给断行，断行之后才排得出 tipX，最后才算得出气泡位置。
         * 所以公式必须能脱离实例求值。
         */
        fun spacerWidthPx(): Float = GAP_DP.dpToPx() + SIZE_DP.dpToPx() + TRAILING_GAP_DP.dpToPx()

        /** 点击热区最小边长（dp）。气泡只有 [SIZE_DP] 见方，远小于手指，
         *  热区必须外扩；但标识贴着行末，热区再大就会吃掉相邻字符的点击，
         *  故取 24dp（约一个汉字见方）——比 Material 建议的 48dp 触摸目标小，
         *  是在"点得到"与"不误触正文"之间的折中。 */
        const val MIN_HIT_SIZE_DP = 24f

        /**
         * 气泡图标。与 NG 用同一张 `ic_ai_chat_suggestion`，避免自绘路径在
         * 不同字号/密度下的形状漂移。
         *
         * 全进程只解一次：行绘制每帧都要跑，逐行 `AppCompatResources.getDrawable`
         * 会反复走缓存查找；`mutate()` 保证后续 `setTint` 不污染共享的常量状态。
         */
        private var markerDrawable: Drawable? = null

        fun markerDrawable(): Drawable? {
            markerDrawable?.let { return it }
            return AppCompatResources.getDrawable(appCtx, R.drawable.ic_ai_chat_suggestion)
                ?.let { DrawableCompat.wrap(it).mutate() }
                ?.also { markerDrawable = it }
        }
    }
}