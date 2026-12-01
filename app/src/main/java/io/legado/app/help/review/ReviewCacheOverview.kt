package io.legado.app.help.review

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter

/**
 * 缓存管理页要展示的一份快照统计。
 *
 * ## 为什么统计要单独一个类，而不是让界面自己读文件
 *
 * 界面层（Compose）读磁盘会卡帧，而且「怎么算一章算完」这条规则和
 * [ReviewSnapshotManager] 里的记账必须一致——两边各写一遍，迟早会出现
 * 「界面显示 5/5，实际只有 2 个能打开」。这里把口径固定在一处，界面只负责画。
 *
 * ## 三态为什么不能合并
 *
 * [ChapterItem.cached] 与 [ChapterItem.total] 都来自章节状态文件；
 * [ChapterItem.known] 为 false 表示这一章**从来没有尝试过**（没有状态文件），
 * 此时 total 无意义，界面必须显示「未缓存」而不是「0/N 已缓存」——
 * 后者会让用户以为抓过了但失败了。
 */
data class ReviewCacheOverview(
    val totalSnapshots: Int,
    val totalBytes: Long,
    val chapters: List<ChapterItem>,
) {
    /** 曾经尝试过（有状态文件）的章节数。 */
    val attemptedChapters: Int get() = chapters.count { it.known }

    /** 全部成功的章节数。 */
    val doneChapters: Int get() = chapters.count { it.known && it.failed == 0 }

    /** 有失败按钮、可重试的按钮总数。 */
    val retryableButtons: Int get() = chapters.sumOf { it.retryable.size }

    val hasAnything: Boolean get() = totalSnapshots > 0 || chapters.any { it.known }

    /**
     * 单章统计。
     *
     * @param chapterUrl 章节稳定标识。**不是 index**——index 会变（前插章、合并、换源）
     * @param chapterIndex 展示与反查用的章节序号；章节已从目录里消失时为 -1。
     *   重试需要它来构造 [ReviewChapterSnapshotStatus]，不能再靠标题反查
     *   （同名章节在真实书源里很常见，按标题查会重试到另一章）
     * @param chapterTitle 展示用标题；章节已从目录里消失时留空
     * @param total 这一章一共有几个评论按钮（上次尝试时的快照总数）
     * @param cached 已经成功落盘的按钮数
     * @param retryable 可以精确重试的失败按钮身份。
     *   **空列表不代表「没有失败」**：旧格式状态只记了失败数量没记身份时，
     *   这里也是空的，但 [failed] > 0，界面应提示「需要整章重抓」
     * @param failed 失败按钮数
     * @param known 是否曾经尝试过（有状态文件）
     */
    data class ChapterItem(
        val chapterUrl: String,
        val chapterIndex: Int,
        val chapterTitle: String,
        val total: Int,
        val cached: Int,
        val retryable: List<String>,
        val failed: Int,
        val known: Boolean,
    ) {
        /** 这一章是否已经全部缓存好。 */
        val isDone: Boolean get() = known && failed == 0 && total > 0 && cached >= total

        /** 有失败但拿不到可信的失败身份，只能整章重抓。 */
        val needsFullRetry: Boolean get() = failed > 0 && retryable.isEmpty()
    }

    companion object {

        /**
         * 读一本书的缓存概况。
         *
         * **必须在 IO 线程调用**：会遍历 `reviews/` 目录并逐个读文件头。
         *
         * 章节标题与序号从 [chapters] 里取；目录里已不存在的章节（换源、删章）
         * 标题留空、序号记 -1，但条目仍然保留——它的快照还占着磁盘，
         * 用户需要看到并清掉。
         *
         * @param chapters 当前目录。调用方一次性查出，避免这里对每章各查一次数据库
         */
        fun read(
            book: Book,
            chapters: List<BookChapter> = emptyList(),
        ): ReviewCacheOverview {
            val byUrl = chapters.associateBy { it.url }
            val counts = ReviewSnapshotStore.snapshotCounts(book)
            val statuses = ReviewSnapshotStore.chapterStatuses(book).associateBy { it.chapterUrl }
            val dir = ReviewSnapshotStore.reviewsDir(book)
            val bytes = dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }

            // 章节目录与状态文件两边可能不一致：只有状态没有快照（全失败）、
            // 只有快照没有状态（旧版本写的，或状态文件损坏被跳过）。
            // 后者必须也要出现，否则那些快照在界面上不可见、也删不掉。
            val urls = LinkedHashSet<String>()
            urls += statuses.keys
            urls += ReviewSnapshotStore.chapterUrls(book)

            val items = urls.map { url ->
                val status = statuses[url]
                val cached = counts.forChapter(url)
                val retryable = status?.failedButtonSourcesForRetry().orEmpty()
                val chapter = byUrl[url]
                ChapterItem(
                    chapterUrl = url,
                    chapterIndex = chapter?.index ?: status?.chapterIndex ?: -1,
                    chapterTitle = chapter?.title ?: status?.chapterTitle.orEmpty(),
                    total = status?.totalSnapshots ?: cached,
                    cached = cached,
                    retryable = retryable,
                    failed = status?.failedSnapshots ?: 0,
                    known = status != null,
                )
            }.sortedWith(
                compareBy<ChapterItem> { it.isDone }
                    .thenByDescending { it.failed }
                    .thenBy { it.chapterIndex },
            )

            return ReviewCacheOverview(
                totalSnapshots = counts.total,
                totalBytes = bytes,
                chapters = items,
            )
        }
    }
}
