package io.legado.app.ui.book.explore

/** 网页可以从任意页打开发现列表。只将查询串中的固定页码还原为规则，起始页单独传递。 */
internal data class ExplorePageRequest(val url: String?, val initialPage: Int) {
    companion object {
        const val EXTRA_INITIAL_PAGE = "exploreInitialPage"
        private val options = Regex(""",\s*\{(?!\{)""")
        private val fixedPage = Regex("""[?&]page=(\d+)(?=&|$)""", RegexOption.IGNORE_CASE)

        fun fromWebOpen(url: String?): ExplorePageRequest {
            val unchanged = ExplorePageRequest(url, 1)
            if (url == null || url.startsWith("@js:", true) || url.startsWith("<js>", true)) {
                return unchanged
            }
            // 不修改锚点、请求选项或 POST 数据里的 page，也不展开已有的 {{page}}。
            val address = url.substring(0, options.find(url)?.range?.first ?: url.length).substringBefore('#')
            val query = address.indexOf('?').takeIf { it >= 0 } ?: return unchanged
            val number = fixedPage.find(address, query)?.groups?.get(1) ?: return unchanged
            val page = number.value.toIntOrNull()?.coerceAtLeast(1) ?: 1
            return ExplorePageRequest(url.replaceRange(number.range, "{{page}}"), page)
        }
    }
}
