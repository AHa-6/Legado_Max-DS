package io.legado.app.help.review

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.getBookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.page.entities.TextChapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 「打开章节时顺手把这一章的段评缓存下来」。
 *
 * ## 为什么是「读完这一章之后」，不是「开始读之前」
 *
 * 按钮清单只能从**排版结果**里拿（理由见 [ReviewButtonCollector]）。开章那一刻正文
 * 还没解析，气泡的 click 脚本还不存在，此时去抓根本不知道要抓哪几个地址。
 * 等排版完成再动手，用户已经开始读了，抓取完全在后台跑，不影响翻页。
 *
 * ## 为什么必须可关，且默认关
 *
 * 这是会**自发产生流量**的功能：用户每翻一章，后台就可能抓 3~10 个网页。
 * 移动网络下这直接是用户的钱。所以默认关闭，用户明确打开才跑。
 *
 * ## 并发口径
 *
 * 全局一把闸：同一时刻只允许一个「自动缓存」任务在跑。用户快速连翻十章时，
 * 不会启动十路并行抓取，只有当前这一章在抓、其余排队。
 * 这条限制换来的是「流量可预期」——翻页快时把整本书的按钮一起抓，
 * 用户看流量统计时完全对不上自己做了什么。
 */
object ReviewAutoCache {

    /**
     * 全局单并发闸。
     *
     * 不是「每本书一把」：同时开两个阅读页（小窗 + 主窗）时会变成两路并发，
     * 而移动网络下的总带宽就那么点，两路只是让两边都变慢。
     */
    private val gate = Semaphore(1)

    /** 已经尝试过的章节（bookUrl#chapterUrl），避免同一章反复投递。 */
    private val attempted = ConcurrentHashMap<String, Boolean>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 在跑或排队中的任务，key 是 `bookUrl#chapterUrl`。
     *
     * 为什么是 Map 而不是单个 `current`：`gate` 是单并发闸，用户连翻十章时会有一串
     * 任务堆在 `withPermit` 后面排队。如果只记住最后一个 job，[cancel] 只能掐掉队尾，
     * 前面那些照样会依次拿到许可继续抓——用户已经退出阅读页、已经关掉开关，
     * 后台还在哗哗走流量。只撤销队尾那个 tag 也是错的：其余任务跑完仍会占着
     * `attempted`，表现是「关了开关也停不下来，开了开关又有些章永远不抓」。
     */
    private val pending = ConcurrentHashMap<String, Job>()

    /**
     * 章节排版完成后调用。
     *
     * 所有前置条件不满足时**静默返回**：这个函数在阅读页的每个章节加载完成后都会
     * 被调到，不能有任何 Toast 或日志刷屏。
     *
     * @param textChapter 已排版完成的章节；用来收集按钮
     */
    fun onChapterLayoutReady(book: Book?, chapter: BookChapter?, textChapter: TextChapter?) {
        if (!AppConfig.autoCacheReview) return
        if (book == null || chapter == null || textChapter == null) return
        val buttons = ReviewButtonCollector.collect(textChapter)
        // 没有气泡就没有要抓的东西。这条要在投递任务**之前**判，否则每一章都会
        // 白建一个协程、白开一次数据库查询。
        if (buttons.isEmpty()) return
        val tag = "${book.bookUrl}#${chapter.url}"
        if (attempted.putIfAbsent(tag, true) != null) return
        val job = scope.launch {
            gate.withPermit {
                // 自动缓存的一切失败都必须安静：用户在读书，不该看到后台抓取报错。
                // 但不能用 runCatching——它会连 CancellationException 一起吞掉，
                // 把「用户退出阅读页」记成一次抓取失败，在状态文件里写进一堆
                // 假失败按钮，下次开章还会去重抓这些根本没错的按钮。
                runCatchingCancellable { runChapterCache(book, chapter, buttons) }
            }
        }
        pending[tag] = job
        job.invokeOnCompletion { pending.remove(tag) }
    }

    /**
     * 真正干活的那一步。
     *
     * 单独抽出来是为了让「前置条件」与「抓取」分开：前者可以在主线程跑，
     * 后者必须整段在 IO 上跑，混在一起最容易在改一处时把数据库查询挪到主线程。
     *
     * 名字刻意不叫 `cacheChapter`：那会和 [ReviewSnapshotManager.cacheChapter] 撞，
     * 阅读时一眼看不出这里调的是哪一个，改签名时也容易改错对象。
     */
    private suspend fun runChapterCache(book: Book, chapter: BookChapter, buttons: List<String>) {
        val source = readSource(book) ?: return
        // 书源没声明段评规则时不做任何事：没有 reviewUrl / contentRule 就无从判断
        // 抓下来的东西是不是评论页，抓了也只会在缓存管理页里显示一堆打不开的条目。
        if (!source.hasReviewRule) return
        ReviewSnapshotManager.cacheChapterByClicks(
            book = book,
            chapter = chapter,
            rule = source.getReviewRule(),
            reviewKeys = buttons,
            source = source,
        )
    }

    private suspend fun readSource(book: Book): BookSource? =
        withContext(Dispatchers.IO) { book.getBookSource() }

    /**
     * 取消所有在跑/排队的自动缓存，并把这些章节从「已尝试」里撤回。
     *
     * 两个调用场景：用户关掉 [AppConfig.autoCacheReview] 开关、退出阅读页。
     *
     * 撤回 `attempted` 是关键：取消不等于「这一章抓过了」。若只 `cancel()` 而不撤标记，
     * 用户退出阅读页（此时取消）→ 再进来 → 同一个 tag 命中 `attempted` → 直接 return，
     * 这一章从此永远缓存不上，且不报错。
     *
     * 只撤 `pending` 里的 tag，**不整体清空 `attempted`**：已经跑完的章节是真的抓过了，
     * 清掉会让用户每进出一次阅读页就重抓一遍，白花流量。
     */
    fun cancel() {
        // 先按 key 快照再处理：invokeOnCompletion 会在 cancel 期间回调并改 pending，
        // 直接迭代 ConcurrentHashMap 的实时视图可能漏掉元素。
        val tags = pending.keys.toList()
        tags.forEach { tag ->
            pending[tag]?.cancel()
            pending.remove(tag)
            attempted.remove(tag)
        }
    }

    /** 供测试与「清缓存」使用：忘掉「已尝试过」的章节，让它们下次还能自动缓存。 */
    fun resetAttempted() {
        attempted.clear()
    }

    /**
     * 忘掉某一本书的「已尝试」标记。
     *
     * 缓存管理页清掉本书缓存后必须调这个：那些章节在 `attempted` 里还留着标记，
     * 不清的话本次会话内再怎么翻都不会重新缓存，用户会以为清缓存把功能弄坏了。
     *
     * 只按 `bookUrl#` 前缀清，**不动别的书**：用 [resetAttempted] 会把其他书的标记
     * 一起清掉，等于让那些书重抓一遍，白花流量。
     */
    fun forgetBook(bookUrl: String) {
        val prefix = "$bookUrl#"
        attempted.keys.filter { it.startsWith(prefix) }.forEach { attempted.remove(it) }
    }
}