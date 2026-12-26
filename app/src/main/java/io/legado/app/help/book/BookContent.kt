package io.legado.app.help.book

import io.legado.app.data.entities.ReplaceRule

data class BookContent(
    val sameTitleRemoved: Boolean,
    val textList: List<String>,
    //起效的替换规则
    val effectiveReplaceRules: List<ReplaceRule>?
) {

    /** 仅修饰阅读排版副本，不把提示拼回书源响应、净化输入或缓存文件。 */
    internal fun withCacheNotice(notice: String?): BookContent =
        if (notice == null) this else copy(textList = listOf(notice) + textList)

    override fun toString(): String {
        return textList.joinToString("\n")
    }

}
