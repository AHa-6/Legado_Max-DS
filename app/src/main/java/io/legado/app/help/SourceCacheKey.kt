package io.legado.app.help

/** 书源缓存键使用的历史键空间，供普通规则和网页规则共用。 */
internal object SourceCacheKey {
    fun scoped(sourceKey: String?, key: String): String? =
        sourceKey?.takeIf { it.isNotBlank() }?.let { "v_${it}_$key" }
}
