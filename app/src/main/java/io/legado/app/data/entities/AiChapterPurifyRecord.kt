package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Index

/**
 * 某一章「AI 整章净化」的处理记录。
 *
 * 移植自阅读C（`CCSSNE/legadoC` 的 `AiChapterPurifyRecord`），保留其核心语义：
 * 记录的是**该章缓存原文的一次修订**，而不是「处理过这本书」。
 *
 * 为什么必须带 [contentFingerprint]：章节原文会因为刷新目录、换源、更新而改变。
 * 只记 chapterIndex 时，用户刷新一章后会被判定「已处理」而跳过，
 * 新正文里的广告就永远清不掉。带上原文 SHA-256 后，原文一变指纹就变，
 * 自然会被重新处理，而没变的章节继续跳过（省 token）。
 *
 * [processedTypes] 记录该章实际被哪几类规则处理过（ad/typo/noise 的子集）。
 * 用户后来额外打开了某一类时，覆盖不全的记录也要重跑 —— 只看指纹会漏掉这种情况。
 *
 * @param state 完成 / 失败。失败记录不阻止下次重试，只是留个原因给诊断。
 */
@Entity(
    tableName = "ai_chapter_purify_records",
    primaryKeys = ["bookUrl", "chapterIndex"],
    indices = [Index(value = ["bookUrl"])]
)
data class AiChapterPurifyRecord(
    val bookUrl: String,
    val chapterIndex: Int,
    val contentFingerprint: String,
    val completedAt: Long = System.currentTimeMillis(),
    val ruleCount: Int = 0,
    val processedTypes: String = "",
    val state: Int = STATE_COMPLETED,
    val failureMessage: String? = null,
) {
    companion object {
        const val STATE_COMPLETED = 1
        const val STATE_FAILED = 2
    }
}
