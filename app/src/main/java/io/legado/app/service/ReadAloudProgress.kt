package io.legado.app.service

/**
 * 朗读进度快照。
 *
 * 朗读引擎（TTS / HTTP TTS / 书源音频）是进度的唯一权威：它在推进朗读光标时
 * 通过 [BaseReadAloudService.publishReadAloudProgress] 发布本快照，UI 只消费、
 * 不反推。这样朗读面板的时间条/段落条与引擎真实位置始终一致，
 * 不会出现「UI 自己算了一套位置」的第二套真相。
 *
 * @param chapterIndex 当前朗读章节在书籍目录中的下标
 * @param position 进度点。PARAGRAPH 为朗读单元下标，TIME 为毫秒
 * @param total 进度总量。PARAGRAPH 为朗读单元总数，TIME 为总时长毫秒
 * @param kind 进度形态，决定 position/total 的语义与面板显示格式
 */
data class ReadAloudProgress(
    val chapterIndex: Int,
    val position: Int,
    val total: Int,
    val kind: Kind,
    /** 文本朗读的字符进度，用于连续时间估算；段落position仍是拖动传送的权威。 */
    val characterPosition: Int = 0,
    val characterTotal: Int = 0,
) {

    init {
        require(chapterIndex >= 0) { "chapterIndex must be non-negative: $chapterIndex" }
        require(total > 0) { "total must be positive: $total" }
        when (kind) {
            Kind.PARAGRAPH -> require(position in 0 until total) {
                "paragraph position must be within total: position=$position, total=$total"
            }

            Kind.TIME -> require(position in 0..total) {
                "time position must be within total: position=$position, total=$total"
            }
        }
    }

    /** 进度形态。PARAGRAPH 用于文本朗读，TIME 用于书源音频（有声书）。 */
    enum class Kind {
        PARAGRAPH,
        TIME,
    }
}
