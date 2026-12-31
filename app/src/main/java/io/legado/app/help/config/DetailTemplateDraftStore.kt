package io.legado.app.help.config

import androidx.annotation.Keep
import io.legado.app.utils.GSON
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.fromJsonObject
import java.io.File

/** 草稿与正式配置分文件保存；初始快照用于脏检查，expected 用于保存时比较原稿。 */
@Keep
internal data class DetailTemplateDraft(
    val token: String,
    val initial: DetailPageTemplate,
    val value: DetailPageTemplate,
    val expected: DetailPageTemplate?,
) {
    val dirty: Boolean get() = initial != value
}

/**
 * 每种编辑器保留一份恢复草稿，不进入模板备份或已应用配置。
 * 实例只持有文件路径；共用锁仅串行化同进程写盘，正文/HTML 不进入日志。
 */
internal class DetailTemplateDraftStore(private val file: File) {
    fun read(): DetailTemplateDraft? = synchronized(lock) {
        if (!file.exists()) return null
        try {
            val dto = GSONStrict.fromJsonObject<Stored>(file.readText()).getOrThrow()
            require(dto.version == 1)
            val initial = requireNotNull(dto.initial)
            val value = requireNotNull(dto.value)
            val token = requireNotNull(dto.token).also { require(it.isNotBlank()) }
            require(value.id.startsWith("u") && initial.id == value.id && initial.type == value.type)
            require(!initial.builtin && !value.builtin && initial.assetPath.isEmpty() && value.assetPath.isEmpty())
            require(dto.expected == null || dto.expected.id == value.id && dto.expected.type == value.type)
            // 避免把反射读到的缺失字段直接交给编辑器。
            require(initial.normalized() == initial && value.normalized() == value)
            requireNotNull(initial.name)
            requireNotNull(initial.html)
            requireNotNull(value.name)
            requireNotNull(value.html)
            DetailTemplateDraft(token, initial, value, dto.expected)
        } catch (_: Exception) {
            throw IllegalStateException("Detail template draft is unreadable")
        }
    }

    fun write(draft: DetailTemplateDraft) = synchronized(lock) {
        val temp = File(file.path + ".tmp")
        temp.writeText(GSON.toJson(Stored(1, draft.token, draft.initial, draft.value, draft.expected)))
        check(temp.renameTo(file)) { "Detail template draft write failed" }
    }

    /** null 仅供用户明确丢弃不可读草稿；正常清理必须匹配编辑会话。 */
    fun clear(token: String?) = synchronized(lock) {
        if (!file.exists()) return
        if (token != null && read()?.token != token) return
        check(file.delete()) { "Detail template draft clear failed" }
    }

    @Keep
    private data class Stored(
        val version: Int? = null,
        val token: String? = null,
        val initial: DetailPageTemplate? = null,
        val value: DetailPageTemplate? = null,
        val expected: DetailPageTemplate? = null,
    )

    private companion object { val lock = Any() }
}
