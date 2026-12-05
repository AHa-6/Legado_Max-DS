package io.legado.app.help.ai

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiChapterPurifyRecord
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest

/**
 * AI 整章净化服务（移植自阅读C 的 `AiChapterPurifyService`）。
 *
 * 职责：拿缓存正文 → 调 [AiChapterPurifyHelper] 生成规则 → 落成全局替换净化规则 → 记指纹。
 *
 * ## 产物是「替换净化规则」，不是一次性文本替换
 *
 * 这是阅读C 这套设计的核心：AI 只负责**产出规则**，真正应用规则的是蝶书已有的
 * `ContentProcessor`。好处有三：
 * 1. 规则可见可改 —— 用户能在「替换净化」界面里看到 AI 生成的那几条并手工修正；
 * 2. 只跑一次 —— 规则落库后，之后每次读这章都免费生效，不再消耗 token；
 * 3. 可回退 —— 删掉规则即恢复原文，不会污染章节缓存。
 *
 * ## 为什么必须按「作用域」落库
 *
 * 每条规则都带 `scope = 书名;书源`。不带作用域时，"下载"这种错别字修正会命中全站所有书，
 * 把别的书正常的「下载」二字也改掉。作用域是这套方案的隔离边界，不能省。
 */
object AiChapterPurifyService {

    /** AI 生成规则的统一分组名，方便用户在替换净化页里筛选/批量删除。 */
    const val RULE_GROUP = "AI净化"

    /** 一次处理的结果统计。 */
    data class RunResult(
        val inspected: Int = 0,
        val skippedCompleted: Int = 0,
        val skippedUncached: Int = 0,
        val addedRules: Int = 0,
        val failedChapters: Int = 0,
        val message: String = "",
    )

    /** 进度事件，UI 用它画进度。 */
    sealed interface Progress {
        data class ChapterStarted(val index: Int, val total: Int, val title: String) : Progress
        data class ChapterFinished(val index: Int, val total: Int, val rules: Int) : Progress
        data class ChapterSkipped(val index: Int, val total: Int, val reason: String) : Progress
        data class Chunk(val chapterIndex: Int, val inner: AiChapterPurifyHelper.Progress) : Progress
    }

    /**
     * 处理一段连续章节。
     *
     * @param book 目标书
     * @param startChapterIndex 起始章（0 基）
     * @param chapterCount 处理多少章
     * @param force 只对起始章强制重跑（用户刚刷新/换源的那一章），窗口内其它已完成章节仍跳过。
     *   这个语义与阅读C 一致：刷新一章不该连坐重处理后续章节。
     * @param enabledTypes 启用的规则类型
     * @param ref 模型引用
     */
    suspend fun processRange(
        book: Book,
        startChapterIndex: Int,
        chapterCount: Int,
        force: Boolean = false,
        enabledTypes: List<String> = listOf(
            AiChapterPurifyHelper.TYPE_AD,
            AiChapterPurifyHelper.TYPE_TYPO,
            AiChapterPurifyHelper.TYPE_NOISE,
        ),
        ref: AiModelRef = AiConfigStore.purifyModel(),
        onProgress: (Progress) -> Unit = {},
    ): RunResult {
        require(chapterCount >= 1) { "处理章节数必须大于 0" }
        require(enabledTypes.isNotEmpty()) { "请至少启用一种净化类型" }

        val chapters = appDb.bookChapterDao.getChapterList(
            book.bookUrl,
            startChapterIndex,
            startChapterIndex + chapterCount - 1,
        )
        var inspected = 0
        var skippedCompleted = 0
        var skippedUncached = 0
        var addedRules = 0
        var failedChapters = 0
        var failureMessage: String? = null
        val typeKey = enabledTypes.sorted().joinToString(",")

        chapters.forEachIndexed { position, chapter ->
            currentCoroutineContext().ensureActive()
            onProgress(
                Progress.ChapterStarted(position + 1, chapters.size, chapter.title)
            )

            val cached = BookHelp.getContent(book, chapter)
            if (cached.isNullOrBlank()) {
                skippedUncached++
                onProgress(Progress.ChapterSkipped(position + 1, chapters.size, "未缓存"))
                return@forEachIndexed
            }
            inspected++
            val fingerprint = cached.sha256()

            // 强制只作用于本批次的起始章，其余按「指纹一致 + 类型覆盖完整」跳过
            val chapterForce = force && chapter.index == startChapterIndex
            val existing = appDb.aiChapterPurifyRecordDao.get(book.bookUrl, chapter.index)
            if (!chapterForce &&
                existing?.contentFingerprint == fingerprint &&
                existing.state == AiChapterPurifyRecord.STATE_COMPLETED &&
                typesCovered(existing.processedTypes, enabledTypes)
            ) {
                skippedCompleted++
                onProgress(Progress.ChapterSkipped(position + 1, chapters.size, "已完成"))
                return@forEachIndexed
            }

            try {
                val paragraphs = chapterParagraphs(book, chapter, cached)
                if (paragraphs.isEmpty()) {
                    skippedUncached++
                    onProgress(Progress.ChapterSkipped(position + 1, chapters.size, "正文为空"))
                    return@forEachIndexed
                }
                val result = AiChapterPurifyHelper.purifyChapter(
                    paragraphs = paragraphs,
                    chapterTitle = chapter.title,
                    enabledTypes = enabledTypes,
                    ref = ref,
                    onProgress = { inner ->
                        onProgress(Progress.Chunk(chapter.index, inner))
                    },
                )
                currentCoroutineContext().ensureActive()
                val inserted = insertRules(book, paragraphs, result.rules)
                addedRules += inserted
                currentCoroutineContext().ensureActive()
                // 成功分块的规则照常保留，但任何分块失败都必须允许整章重试。
                val hasFailedChunks = result.failedChunks > 0
                if (hasFailedChunks && failureMessage == null) failureMessage = result.failureMessage
                appDb.aiChapterPurifyRecordDao.insert(
                    AiChapterPurifyRecord(
                        bookUrl = book.bookUrl,
                        chapterIndex = chapter.index,
                        contentFingerprint = fingerprint,
                        ruleCount = inserted,
                        state = if (hasFailedChunks) {
                            AiChapterPurifyRecord.STATE_FAILED
                        } else {
                            AiChapterPurifyRecord.STATE_COMPLETED
                        },
                        failureMessage = if (hasFailedChunks) {
                            result.failureMessage ?: AiChapterPurifyHelper.userFailureReason(null)
                        } else {
                            null
                        },
                        processedTypes = typeKey,
                    )
                )
                if (hasFailedChunks) failedChapters++
                onProgress(Progress.ChapterFinished(position + 1, chapters.size, inserted))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                failedChapters++
                val reason = AiChapterPurifyHelper.userFailureReason(e)
                if (failureMessage == null) failureMessage = reason
                AppLog.put("AI 整章净化失败：${chapter.title}", e)
                appDb.aiChapterPurifyRecordDao.insert(
                    AiChapterPurifyRecord(
                        bookUrl = book.bookUrl,
                        chapterIndex = chapter.index,
                        contentFingerprint = fingerprint,
                        state = AiChapterPurifyRecord.STATE_FAILED,
                        failureMessage = reason,
                        processedTypes = typeKey,
                    )
                )
                onProgress(Progress.ChapterFinished(position + 1, chapters.size, 0))
            }
        }

        return RunResult(
            inspected = inspected,
            skippedCompleted = skippedCompleted,
            skippedUncached = skippedUncached,
            addedRules = addedRules,
            failedChapters = failedChapters,
            message = failureMessage.orEmpty(),
        )
    }

    /**
     * 章节被手工编辑 / 换源刷新后，作废它的记录。
     *
     * 不调用的后果：用户改了正文，指纹对不上，下次仍然会重跑 —— 所以这里其实是「省一次重跑」，
     * 而不是正确性必需。但换源是例外：书源换了之后旧规则可能不适用，必须显式清掉记录并
     * 建议用户清理该书的 AI 规则。
     */
    fun markChapterEdited(book: Book, chapterIndex: Int) {
        appDb.aiChapterPurifyRecordDao.deleteByBookUrl(book.bookUrl)
        AppLog.put("AI 净化记录已清空：${book.name}（章节 $chapterIndex 变更）")
    }

    /** 删除一本书的全部净化记录（删书 / 清缓存时调用）。 */
    fun dropBookRecords(book: Book) {
        appDb.aiChapterPurifyRecordDao.deleteByBookUrl(book.bookUrl)
    }

    /**
     * 取章节段落。
     *
     * `useReplace = true` 是刻意的：AI 应该看到「用户当前实际看到的正文」，
     * 而不是绕过已有替换规则的原始缓存。否则用户手动修好的错字会被 AI 再"发现"一次。
     *
     * `includeTitle = false`：标题不属于正文章节，把它喂进去会让模型把标题当第一段。
     */
    private fun chapterParagraphs(
        book: Book,
        chapter: BookChapter,
        cached: String,
    ): List<String> {
        val processed = ContentProcessor.get(book).getContent(
            book = book,
            chapter = chapter,
            content = cached,
            includeTitle = false,
            useReplace = true,
        )
        return processed.textList
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * 把规则落成 `replace_rules`。
     *
     * 去重按「作用域 + 原文 + 替换」三者相同判定，与阅读C 一致：
     * 同一章的同一处错字被多次生成时不该堆出多条一样的规则。
     */
    private fun insertRules(
        book: Book,
        paragraphs: List<String>,
        rules: List<AiChapterPurifyHelper.Rule>,
    ): Int {
        if (rules.isEmpty()) return 0
        val scope = listOf(book.name, book.origin)
            .filter { it.isNotBlank() }
            .joinToString(";")
        if (scope.isBlank()) return 0

        var nextOrder = appDb.replaceRuleDao.maxOrder + 1
        // 一次性取全量规则在内存里比对：替换规则总量是几十到几百条，
        // 比在 DAO 里加一个「字面量等值查询」更省事（那个查询还要额外处理空字符串与 NULL）。
        // 读一次而不是每条规则读一次，避免 N 次数据库往返。
        val existingRules = appDb.replaceRuleDao.all
        val toInsert = mutableListOf<ReplaceRule>()
        rules.forEach { rule ->
            val pattern: String
            val replacement: String
            when (rule.type) {
                // 广告是整段删除：用整段原文做匹配才是最稳的
                AiChapterPurifyHelper.TYPE_AD -> {
                    pattern = paragraphs.getOrNull(rule.paragraphIndex) ?: return@forEach
                    replacement = ""
                }
                else -> {
                    pattern = rule.old
                    replacement = rule.new
                }
            }
            if (pattern.isBlank()) return@forEach
            val duplicated = toInsert.any {
                it.pattern == pattern && it.replacement == replacement
            } || existingRules.any {
                it.pattern == pattern && it.replacement == replacement && it.scope == scope
            }
            if (duplicated) return@forEach
            toInsert.add(
                ReplaceRule(
                    name = buildRuleName(rule, pattern),
                    group = RULE_GROUP,
                    pattern = pattern,
                    replacement = replacement,
                    scope = scope,
                    scopeTitle = false,
                    scopeContent = true,
                    isEnabled = true,
                    // 必须是字面量：AI 返回的 old 是原文片段，里面完全可能带 . * ( ) 等正则元字符，
                    // 按正则处理会匹配到意料之外的文本，甚至让整条规则超时。
                    isRegex = false,
                    timeoutMillisecond = 3000L,
                    order = nextOrder++,
                )
            )
        }
        if (toInsert.isNotEmpty()) {
            appDb.replaceRuleDao.insert(*toInsert.toTypedArray())
        }
        return toInsert.size
    }

    private fun buildRuleName(rule: AiChapterPurifyHelper.Rule, pattern: String): String {
        val label = when (rule.type) {
            AiChapterPurifyHelper.TYPE_AD -> "广告"
            AiChapterPurifyHelper.TYPE_TYPO -> "错字"
            AiChapterPurifyHelper.TYPE_NOISE -> "噪声"
            else -> rule.type
        }
        return "AI净化 $label: ${pattern.take(24)}"
    }

    /** 已处理的类型是否覆盖本次启用的全部类型。 */
    private fun typesCovered(processed: String, enabled: List<String>): Boolean {
        if (processed.isBlank()) return false
        val done = processed.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return enabled.all { it in done }
    }

    private fun String.sha256(): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}