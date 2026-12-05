package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReadAloudParagraph
import io.legado.app.domain.model.ReadAloudPlayerSnapshot

/**
 * 播放器读取契约。
 *
 * 两个方法都只读；挂载/未入架书的兜底、引擎标签解析和章节排版全部在实现里完成，
 * 调用方（ViewBinding 宿主）只拿到领域快照，不再接触 DAO 或 Room 实体。
 */
interface ReadAloudPlayerGateway {

    /**
     * @param fallback 未入书架时由宿主提供的旧 Parcelable 书籍身份；
     *   只用来补齐 bookUrl，查询结果仍以数据库最新记录为准。
     */
    suspend fun loadSession(bookUrl: String, fallback: ReadAloudBookHint?): ReadAloudPlayerSnapshot?

    /**
     * 章节不存在或排版不可用时返回空列表，取消必须向调用方透传。
     *
     * [fallback] 与 [loadSession] 同义：未入架书不在数据库里，必须用宿主提供的
     * 身份重建占位书籍，否则正文会被误判为空。
     */
    suspend fun loadParagraphs(
        bookUrl: String,
        chapterIndex: Int,
        fallback: ReadAloudBookHint? = null,
    ): List<ReadAloudParagraph>
}

/** 宿主侧能提供的最小书籍身份，不含正文与配置。 */
data class ReadAloudBookHint(
    val bookUrl: String,
    val name: String,
    val author: String,
    val origin: String?,
)
