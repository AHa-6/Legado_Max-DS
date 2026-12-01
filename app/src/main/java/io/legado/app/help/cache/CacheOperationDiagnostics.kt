package io.legado.app.help.cache

import io.legado.app.constant.AppLog

/**
 * 缓存操作诊断埋点。
 *
 * ## 这个类做什么 / 不做什么
 * 只做**观测**：记录一次缓存操作（抓取、落盘、GC）的阶段、耗时、输入输出量、失败原因。
 * **完全不参与业务判断**——所有调用点的返回值都只是 `trace`，业务分支从不读它；
 * `trace.fail(error)` 之后调用方依然会 `throw error`，异常传播路径不受影响。
 *
 * 换句话说：把这个类换成空实现，评论快照的抓取、存储、渲染、GC 行为
 * 不会有任何变化，只是诊断面板里看不到数据。
 *
 * ## 为什么本地需要自己写一份
 * 评论快照（参考阅读c）的实现里 39 处埋点都依赖本类。本地原本没有这个文件，
 * 直接搬阅读c 的代码会因缺符号而无法编译。这里按**实际被调用到的接口**实现：
 *
 * - `Domain.REVIEW`                       枚举，标识「评论缓存」域
 * - `Context(domain, sessionId, taskId, generation, chapterIndex)`
 *                                         一次操作的身份，可空
 * - `Context.forChapter(chapterIndex)`    派生：换章节但保留其余身份
 * - `Metrics(inputChars, outputChars, outputBytes, resourceCount)`
 *                                         度量，全部有默认值
 * - `begin(context, stage, metrics, startAlways) -> Operation`
 * - `Operation.done(metrics)` / `Operation.fail(error)`
 *
 * 接口面完全对齐阅读c 的调用形态，因此搬运其评论快照代码后可直接编译。
 *
 * ## 输出到哪
 * 走 [AppLog]，与项目其余埋点同一条通道。本地没有独立的「缓存诊断面板」
 * （阅读c 有 `ui/book/cache/` 下的页面），所以数据只进日志。
 * 这是唯一的差异，且不影响功能。
 */
object CacheOperationDiagnostics {

    /** 缓存域。目前只有评论快照用到。 */
    enum class Domain {
        /** 评论/章评/书评快照的抓取与存储 */
        REVIEW,
    }

    /**
     * 一次缓存操作的身份。
     *
     * 全部字段可空或有默认值：调用方在「不知道完整身份」的场合（例如单章手动刷新）
     * 只传 [chapterIndex] 也能构造出来。
     */
    data class Context(
        val domain: Domain = Domain.REVIEW,
        /** 所属会话（批量缓存时用来把同一批任务的日志串起来） */
        val sessionId: String? = null,
        /** 任务标识 */
        val taskId: String? = null,
        /** 任务代数：同一任务被重试时递增，用于区分「旧代的迟到回调」 */
        val generation: Int? = null,
        val chapterIndex: Int? = null,
    ) {

        /**
         * 派生一个只改章节号的副本。
         *
         * 阅读c 在 `ReviewSnapshotStore.put()` 里用它：
         * 外部传进来的 Context 是「任务级」的，落盘时要知道具体是哪一章。
         */
        fun forChapter(chapterIndex: Int): Context = copy(chapterIndex = chapterIndex)
    }

    /**
     * 一次操作的度量。
     *
     * 命名与阅读c 保持一致（inputChars / outputChars / outputBytes / resourceCount），
     * 避免搬运代码时逐处改名出错。
     */
    data class Metrics(
        val inputChars: Int? = null,
        val outputChars: Int? = null,
        val outputBytes: Long? = null,
        /** 资源数量：点击次数、下载资源数、丢弃资源数都用它 */
        val resourceCount: Int? = null,
    )

    /**
     * 一次进行中的操作。
     *
     * `done` / `fail` 都是幂等的：重复调用只记第一次，
     * 因为阅读c 里存在「try 正常完成 + finally 兜底」的写法。
     */
    class Operation internal constructor(
        private val context: Context,
        private val stage: String,
        private val startMetrics: Metrics,
        private val startAt: Long,
    ) {

        @Volatile
        private var finished = false

        /** 正常结束。 */
        fun done(metrics: Metrics = Metrics()) {
            if (finished) return
            finished = true
            val cost = System.currentTimeMillis() - startAt
            AppLog.putDebug(
                buildString {
                    append("[review-cache] ")
                    append(stage)
                    append(" done in ")
                    append(cost)
                    append("ms")
                    appendIdentity(context)
                    appendMetrics("in", startMetrics)
                    appendMetrics("out", metrics)
                }
            )
        }

        /** 失败结束。**调用方仍需自行抛出异常**，本方法不吞不抛。 */
        fun fail(error: Throwable) {
            if (finished) return
            finished = true
            val cost = System.currentTimeMillis() - startAt
            AppLog.put(
                "[review-cache] $stage failed after ${cost}ms" +
                    identityText(context) +
                    " error=${error.javaClass.simpleName}: ${error.message}",
                error,
            )
        }

        /**
         * 记录一个阶段标记。用于多阶段抓取的中途埋点，
         * 不影响 `finished` 状态，可与 `done` / `fail` 共存。
         *
         * @param force 为 true 时即使非调试构建也写入（用于诊断关键节点）
         */
        fun mark(tag: String, metrics: Metrics = Metrics(), force: Boolean = false) {
            val cost = System.currentTimeMillis() - startAt
            val text = buildString {
                append("[review-cache] ")
                append(stage)
                append(" mark ")
                append(tag)
                append(" @")
                append(cost)
                append("ms")
                appendIdentity(context)
                appendMetrics("in", startMetrics)
                appendMetrics("out", metrics)
            }
            if (force) AppLog.put(text) else AppLog.putDebug(text)
        }

        /**
         * 开始一个命名阶段。`startAlways` 为 true 时即使非调试构建也记录，
         * 用于诊断里的关键路径（资源下载、净化等）。
         */
        fun stageStart(
            stage: String,
            metrics: Metrics = Metrics(),
            startAlways: Boolean = false,
        ) {
            val cost = System.currentTimeMillis() - startAt
            val text = buildString {
                append("[review-cache] ")
                append(this@Operation.stage)
                append(" >> ")
                append(stage)
                append(" @")
                append(cost)
                append("ms")
                appendIdentity(context)
                appendMetrics("in", metrics)
            }
            if (startAlways) AppLog.put(text) else AppLog.putDebug(text)
        }

        /** 结束一个命名阶段。 */
        fun stageDone(stage: String, metrics: Metrics = Metrics()) {
            val cost = System.currentTimeMillis() - startAt
            AppLog.putDebug(
                buildString {
                    append("[review-cache] ")
                    append(this@Operation.stage)
                    append(" << ")
                    append(stage)
                    append(" done @")
                    append(cost)
                    append("ms")
                    appendIdentity(context)
                    appendMetrics("out", metrics)
                }
            )
        }

        /** 某个命名阶段失败（不改变整体 finished 状态，由调用方决定是否 fail）。 */
        fun stageFail(stage: String, error: Throwable? = null) {
            val cost = System.currentTimeMillis() - startAt
            AppLog.put(
                "[review-cache] ${this@Operation.stage} !! $stage failed @${cost}ms" +
                    identityText(context) +
                    (error?.let { " ${it.javaClass.simpleName}: ${it.message}" } ?: ""),
                error,
            )
        }

        /** 记录一次可恢复告警（不算失败，不改变 `finished`）。 */
        fun warn(tag: String, error: Throwable? = null) {
            val cost = System.currentTimeMillis() - startAt
            AppLog.put(
                "[review-cache] $stage warn $tag @" + cost + "ms" +
                    identityText(context) +
                    (error?.let { " ${it.javaClass.simpleName}: ${it.message}" } ?: ""),
                error,
            )
        }

        private fun StringBuilder.appendIdentity(ctx: Context) {
            append(identityText(ctx))
        }

        private fun StringBuilder.appendMetrics(prefix: String, m: Metrics) {
            val parts = buildList {
                m.inputChars?.let { add("${prefix}Chars=$it") }
                m.outputChars?.let { add("outChars=$it") }
                m.outputBytes?.let { add("outBytes=$it") }
                m.resourceCount?.let { add("resources=$it") }
            }
            if (parts.isNotEmpty()) {
                append(' ')
                append(parts.joinToString(" "))
            }
        }
    }

    /**
     * 开始一次操作。
     *
     * @param startAlways 阅读c 传入 true，表示「即使该域的诊断被关闭也要记录」。
     *   本地没有可关闭的开关，参数保留只为对齐调用签名。
     */
    fun begin(
        context: Context,
        stage: String,
        metrics: Metrics = Metrics(),
        @Suppress("UNUSED_PARAMETER") startAlways: Boolean = false,
    ): Operation {
        return Operation(context, stage, metrics, System.currentTimeMillis())
    }

    private fun identityText(ctx: Context): String = buildString {
        append(" domain=")
        append(ctx.domain.name)
        ctx.chapterIndex?.let { append(" chapter=").append(it) }
        ctx.sessionId?.let { append(" session=").append(it) }
        ctx.taskId?.let { append(" task=").append(it) }
        ctx.generation?.let { append(" gen=").append(it) }
    }
}