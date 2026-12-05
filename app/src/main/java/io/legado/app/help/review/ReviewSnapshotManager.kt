package io.legado.app.help.review

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ReviewRule
import io.legado.app.help.book.getBookSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 评论快照的编排层：决定「抓什么、跳过什么、失败怎么记账」。
 *
 * ## 分层
 *
 * - [ReviewSnapshotCapture]：把真实评论页抓成自包含 HTML（含资源内联）
 * - [ReviewDataCapture]：纯 HTTP + JSON 协议的轻量通道（部分书源支持）
 * - [ReviewSnapshotStore]：按主键 `chapterUrl + buttonSrc` 存取
 * - 本对象：把三者接起来，处理跳过判定与失败记账
 *
 * ## 失败记账的铁律
 *
 * **每次尝试完一章，无论成功几个、失败几个，都必须写一次 [ReviewChapterSnapshotStatus]。**
 * 快照文件只在成功时存在，失败按钮没有文件；如果不写状态，「这章有几个按钮失败了」
 * 这个问题就永远无法回答，缓存管理页会显示 5/5 已缓存而实际只有 2 个。
 */
object ReviewSnapshotManager {

    /**
     * 单本书的抓取互斥锁。
     *
     * 用户可能同时触发「打开这一章自动缓存」和「管理页批量缓存」，
     * 两边抓同一批按钮会同时写同一批 md5 文件名——虽然 [ReviewSnapshotStore.put]
     * 是原子的（不会写出半截文件），但会白白把流量翻倍，而且状态文件会互相覆盖。
     */
    private val bookLocks = ConcurrentHashMap<String, Mutex>()

    private fun lockOf(bookUrl: String): Mutex =
        bookLocks.getOrPut(bookUrl) { Mutex() }

    /** partial 可离线显示，但在下载/重试统计中仍算未完成，与存储层及阅读C一致。 */
    private fun isCached(book: Book, chapter: BookChapter, buttonSrc: String): Boolean =
        ReviewSnapshotStore.hasComplete(book, chapter, buttonSrc)

    /**
     * 缓存一个评论按钮。
     *
     * @param fetchCommentUrl 把 buttonSrc 换成真实评论页地址（走书源 click/js）
     * @return 写入的快照；抓取失败或协议不支持返回 null
     */
    suspend fun cacheButton(
        book: Book,
        chapter: BookChapter,
        rule: ReviewRule,
        buttonSrc: String,
        fetchCommentUrl: suspend (String) -> String?,
    ): ReviewSnapshot? {
        if (isCached(book, chapter, buttonSrc)) return null
        val commentUrl = fetchCommentUrl(buttonSrc) ?: return null
        return captureInto(book, chapter, rule, buttonSrc, commentUrl)
    }

    /**
     * 缓存一个评论按钮（入参是 click 脚本本身）。
     *
     * 与 [cacheButton] 的差别只有一点：[cacheButton] 的 `buttonSrc` 是「带选项区的 src」，
     * 需要 [ReviewCommentUrlResolver.resolve] 先解析出脚本；这里的入参已经是阅读页
     * `ImageColumn.reviewKey` 那种脚本原文，所以直接走 [ReviewCommentUrlResolver.resolveClick]。
     *
     * 快照的 `buttonSrc` 记的仍然是传进来的这个字符串——**它同时是读快照的主键**，
     * 所以调用方读的时候必须用同一个值（也就是 `reviewKey`），不能换成 src。
     */
    suspend fun cacheButtonByClick(
        book: Book,
        chapter: BookChapter,
        rule: ReviewRule,
        reviewKey: String,
        source: BookSource? = null,
    ): ReviewSnapshot? {
        val key = reviewKey.trim()
        if (key.isBlank()) return null
        if (isCached(book, chapter, key)) return null
        val src = source ?: withContext(Dispatchers.IO) { book.getBookSource() } ?: return null
        val commentUrl = ReviewCommentUrlResolver.resolveClick(book, chapter, src, key) ?: return null
        return captureInto(book, chapter, rule, key, commentUrl, src)
    }

    /**
     * 把「已经拿到的评论页地址」抓成快照并落盘。
     *
     * 两条入口（[cacheButton] / [cacheButtonByClick]）只差「地址怎么来的」，
     * 后半段必须完全一致，否则会写出结构不同的快照，读的时候才暴露问题。
     *
     * 抓取策略按协议分流：
     * 1. [ReviewDataCapture.supports] 为真 → 走轻量 JSON 通道，不碰 WebView，快且省内存；
     * 2. 否则走 [ReviewSnapshotCapture] 完整网页快照，资源内联，可完全离线渲染。
     */
    private suspend fun captureInto(
        book: Book,
        chapter: BookChapter,
        rule: ReviewRule,
        buttonSrc: String,
        commentUrl: String,
        bookSource: BookSource? = null,
    ): ReviewSnapshot? {
        // 纯文字/JSON 页面也需要资源索引；不能等到第一张图片落盘时才创建。
        ReviewSnapshotResourceStore.prepareForCapture(book)
        ReviewResourceEpoch.markReviewStarted()
        // 路径 1：JSON 数据通道
        //
        // 注意 `supports` 的 protocol 是非空 String，而书源里 `snapshotProtocol` 是可空的，
        // 空值语义是「未声明协议」，与 `""` 等价，所以这里 orEmpty() 之后传进去。
        if (ReviewDataCapture.supports(commentUrl, null, null, rule.snapshotProtocol.orEmpty())) {
            val html = runCatchingCancellable {
                ReviewDataCapture.capture(
                    url = commentUrl,
                    headers = emptyMap(),
                    initialHtml = null,
                    trace = null,
                )
            }.getOrNull()
            if (!html.isNullOrBlank()) {
                val snapshot = ReviewSnapshot(
                    bookUrl = book.bookUrl,
                    chapterUrl = chapter.url,
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    buttonSrc = buttonSrc,
                    url = commentUrl,
                    title = chapter.title,
                    html = html,
                    // 本协议完全由我们自己渲染，资源（头像、图片、emoji）全部是外链，
                    // 没有内联到 HTML 里，所以这里诚实地声明「没有引用本地资源库的资源」。
                    resourceKeys = emptyList(),
                    partial = false,
                    savedAt = System.currentTimeMillis(),
                    downloadEngine = ReviewSnapshot.ENGINE_DATA,
                    resourceFailures = emptyList(),
                )
                return runCatching {
                    ReviewSnapshotStore.put(book, snapshot)
                    snapshot
                }.onFailure { AppLog.put("review snapshot put failed: ${it.localizedMessage}") }
                    .getOrNull()
            }
        }

        // 路径 2：完整网页快照（资源内联，离线可渲染）
        val src = bookSource ?: withContext(Dispatchers.IO) { book.getBookSource() } ?: return null
        val outcome = runCatchingCancellable {
            ReviewSnapshotCapture.capture(
                bookSource = src,
                book = book,
                chapter = chapter,
                buttonSrc = buttonSrc,
                url = commentUrl,
            )
        }.onFailure {
            AppLog.put("review capture failed @${chapter.title}: ${it.localizedMessage}")
        }.getOrNull() ?: return null

        // capture 内部已经构造好 ReviewSnapshot，这里只管落盘。
        return runCatching {
            ReviewSnapshotStore.put(book, outcome.snapshot)
            outcome.snapshot
        }.onFailure {
            AppLog.put("review snapshot put failed: ${it.localizedMessage}")
        }.getOrNull()
    }

    /**
     * 按一批 click 脚本缓存一整章（阅读页 / 自动缓存用）。
     *
     * 与 [cacheChapter] 的区别只在「按钮身份怎么来」：这里的 key 直接就是
     * `ImageColumn.reviewKey`，不需要再从 src 的选项区里解析脚本。
     *
     * 与 [cacheChapter] 一致地写一次章节状态。retryOnly 只接受旧状态里的失败按钮，
     * 保留原章总数；普通调用的 reviewKeys 必须包含本章全部按钮。
     */
    suspend fun cacheChapterByClicks(
        book: Book,
        chapter: BookChapter,
        rule: ReviewRule,
        reviewKeys: List<String>,
        source: BookSource? = null,
        retryOnly: Boolean = false,
    ): Int {
        val targets = reviewKeys.map(String::trim).filter { it.isNotBlank() }.distinct()
        val src = source ?: withContext(Dispatchers.IO) { book.getBookSource() }
        return runBatch(book, chapter, targets, retryOnly) { key ->
            if (src == null) null else cacheButtonByClick(book, chapter, rule, key, src)
        }
    }

    /**
     * 批量抓取并统一记账。
     *
     * [cacheChapter] 与 [cacheChapterByClicks] 共用这一段：并发调度、失败收集、
     * 「已有快照不算失败」的判定、以及最后的状态落盘必须逐字一致，
     * 否则两条入口会写出互相矛盾的章节状态。
     */
    private suspend fun runBatch(
        book: Book,
        chapter: BookChapter,
        targets: List<String>,
        retryOnly: Boolean = false,
        cacheOne: suspend (String) -> ReviewSnapshot?,
    ): Int = withContext(Dispatchers.IO) {
        lockOf(book.bookUrl).withLock {
            if (targets.isEmpty()) return@withLock 0
            ReviewSnapshotResourceStore.prepareForCapture(book)
            ReviewResourceEpoch.markReviewStarted()
            val previous = if (retryOnly) ReviewSnapshotStore.chapterStatus(book, chapter) else null
            val previousFailures = previous?.failedButtonSourcesForRetry()
            if (retryOnly) {
                check(previous != null && previousFailures != null && targets.all { it in previousFailures }) {
                    "review retry no longer matches persisted failed button identities"
                }
            }
            val snapshots = coroutineScope {
                targets.map { key ->
                    async { runCatchingCancellable { cacheOne(key) }.getOrNull() }
                }.awaitAll()
            }
            currentCoroutineContext().ensureActive()
            // 精确重试只处理失败子集，不能把“原章5个、重试2个”改成“整章只有2个”。
            val checkedTargets = if (retryOnly) previousFailures.orEmpty() else targets
            val failed = checkedTargets.filterNot { isCached(book, chapter, it) }
            val total = if (retryOnly) checkNotNull(previous).totalSnapshots else targets.size
            writeChapterStatus(book, chapter, total, failed)
            snapshots.count { it != null }
        }
    }

    /**
     * 缓存一章的全部评论按钮，并写下章节状态。
     *
     * @param buttonSrcs 这一章需要抓的按钮 src 列表；决定 `totalSnapshots`
     * @param fetchCommentUrl 把 buttonSrc 换成真实评论页地址
     * @return 本次新写入的快照数
     */
    suspend fun cacheChapter(
        book: Book,
        chapter: BookChapter,
        rule: ReviewRule,
        buttonSrcs: List<String>,
        fetchCommentUrl: suspend (String) -> String?,
    ): Int {
        val targets = buttonSrcs.map(String::trim).filter { it.isNotBlank() }.distinct()
        return runBatch(book, chapter, targets) { buttonSrc ->
            cacheButton(book, chapter, rule, buttonSrc, fetchCommentUrl)
        }
    }

    /** 按「目录里还剩哪些章节」批量缓存，逐章写状态。 */
    suspend fun cacheChapters(
        book: Book,
        chapters: List<BookChapter>,
        rule: ReviewRule,
        buttonSrcsOf: suspend (BookChapter) -> List<String>,
        fetchCommentUrl: suspend (String) -> String?,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int {
        var written = 0
        chapters.forEachIndexed { index, chapter ->
            val srcs = runCatchingCancellable { buttonSrcsOf(chapter) }.getOrDefault(emptyList())
            written += cacheChapter(book, chapter, rule, srcs, fetchCommentUrl)
            onProgress(index + 1, chapters.size)
        }
        return written
    }

    /**
     * 写章节状态。
     *
     * 这里显式构造 `failedButtonSources`：数量为 0 时写空列表（「确定没有失败」），
     * 而不是留 null（「不知道谁失败了」）。两者在下游的行为完全不同——
     * null 会强制整章重抓，空列表表示这章已经干净。
     */
    private fun writeChapterStatus(
        book: Book,
        chapter: BookChapter,
        total: Int,
        failed: List<String>,
    ) {
        val status = ReviewChapterSnapshotStatus(
            bookUrl = book.bookUrl,
            chapterUrl = chapter.url,
            chapterIndex = chapter.index,
            chapterTitle = chapter.title,
            totalSnapshots = total,
            failedSnapshots = failed.size,
            failedButtonSources = failed,
            updatedAt = System.currentTimeMillis(),
        )
        // 状态写入失败必须反馈给管理页；成功快照不能证明整章统计也已持久化。
        ReviewSnapshotStore.putChapterStatus(book, status)
    }

    /** 以真实完整快照为准；旧成功状态不能掩盖缺失文件或新增的评论按钮。 */
    fun needsCapture(book: Book, chapter: BookChapter, buttonSrcs: List<String>): Boolean =
        missingButtons(book, chapter, buttonSrcs).isNotEmpty()

    /** 返回当前按钮清单中缺少完整快照的身份，不从上次失败子集推断全部按钮。 */
    fun missingButtons(book: Book, chapter: BookChapter, buttonSrcs: List<String>): List<String> =
        buttonSrcs.map(String::trim).filter(String::isNotEmpty).distinct()
            .filterNot { isCached(book, chapter, it) }

    /** 删除整本书的评论快照目录。清缓存时调用。 */
    suspend fun clearBook(book: Book): Boolean = withContext(Dispatchers.IO) {
        lockOf(book.bookUrl).withLock {
            val dir = ReviewSnapshotStore.reviewsDir(book)
            !dir.exists() || dir.deleteRecursively()
        }
    }
}

/**
 * 与 [runCatching] 相同，但不吞掉协程取消。
 *
 * 标准库的 `runCatching` 会捕获 `CancellationException`，导致「打开章节 → 立刻返回
 * → 抓取协程被取消」这条路径上，取消被当成一次普通的抓取失败记录下来，
 * 于是状态文件里写进一堆假的失败按钮。下次打开章节会去重抓这些根本没错的按钮。
 *
 * 所有在 `async` / `launch` 里做的「失败可接受」包装都必须用这个版本。
 */
internal suspend inline fun <T> runCatchingCancellable(
    crossinline block: suspend () -> T,
): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }