package io.legado.app.help.config

import io.legado.app.help.CacheManager
import java.util.UUID

/** 只中转不可变模板快照。Intent 仅传随机 key，大 HTML 不进入 Binder 或正式配置。 */
internal object DetailTemplatePreview {
    private const val PREFIX = "detailTemplatePreview:"

    fun put(template: DetailPageTemplate): String = (PREFIX + UUID.randomUUID()).also {
        CacheManager.putMemory(it, template.normalized())
    }

    fun get(key: String): DetailPageTemplate? =
        if (key.startsWith(PREFIX)) CacheManager.getFromMemory(key) as? DetailPageTemplate else null

    fun remove(key: String) {
        if (key.startsWith(PREFIX)) CacheManager.deleteMemory(key)
    }
}
