package io.legado.app.ui.book.info.html

import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.info.BookInfoUiState
import io.legado.app.ui.book.info.BookInfoViewModel.AuthorOtherWorksState
import io.legado.app.utils.formatReadDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist
import splitties.init.appCtx

/** HTML 只接收详情页展示数据，不序列化整本书、书源、私有变量或本地文件地址。 */
internal object BookInfoHtmlDataBuilder {

    /** 原生简介仍由原渲染器处理；HTML 模板只接收可展示的富文本，不继承书源脚本权限。 */
    suspend fun build(
        book: Book,
        state: BookInfoUiState,
        works: AuthorOtherWorksState,
        cover: String,
    ): JSONObject = withContext(Dispatchers.Default) {
        val raw = book.getDisplayIntro().orEmpty().trim()
        val type = when {
            raw.startsWith("<usehtml>") -> "usehtml"
            raw.startsWith("<useweb>") -> "useweb"
            raw.startsWith("<md>") -> "md"
            else -> "text"
        }
        val rich = if (type == "useweb" || type == "usehtml") {
            cleanIntro(raw, type, type == "usehtml" && book.customIntro.isNullOrEmpty())
        } else ""
        val record = when {
            !state.showReadRecord -> ""
            state.readTimeMillis <= 0L -> appCtx.getString(R.string.no_read_record)
            else -> appCtx.getString(R.string.book_read_time_label, formatReadDuration(appCtx, state.readTimeMillis))
        }
        val status = when (works) {
            AuthorOtherWorksState.Idle -> "idle"
            AuthorOtherWorksState.Loading -> "loading"
            AuthorOtherWorksState.Empty -> "empty"
            is AuthorOtherWorksState.Error -> "error"
            is AuthorOtherWorksState.Success -> "success"
        }
        JSONObject().apply {
            put("name", state.name)
            put("author", state.author)
            put("originalName", "")
            val intro = if (type == "usehtml" || type == "useweb") {
                io.legado.app.utils.HtmlFormatter.formatToPlainText(rich)
            } else book.getDisplayIntroPlainText()
            put("intro", intro)
            put("introType", type)
            put("introHtml", if (type == "usehtml") rich else "")
            put("introWebHtml", if (type == "useweb") rich else "")
            put("kinds", JSONArray(state.kinds))
            put("latestChapter", state.latestChapterTitle.orEmpty())
            put("durChapterTitle", state.durChapterTitle.orEmpty())
            put("durChapterIndex", state.durChapterIndex)
            put("totalChapters", state.totalChapterNum)
            put("groupName", state.groupNames.orEmpty())
            put("showTags", state.showTagRow)
            put("tags", JSONArray(state.tags))
            put("showReadRecord", state.showReadRecord)
            put("readRecordText", record)
            put("showAuthorWorks", state.showAuthorOtherWorks)
            put("authorWorksState", status)
            put("authorWorks", buildAuthorWorks(if (state.showAuthorOtherWorks && works is AuthorOtherWorksState.Success) works.books else emptyList()))
            put("inBookshelf", state.inBookshelf)
            put("isLocal", state.isLocal)
            put("isAudio", book.isAudio)
            put("isVideo", book.isVideo)
            put("isImage", book.isImage)
            put("bookUrl", remote(book.bookUrl))
            put("tocUrl", remote(book.tocUrl))
            put("sourceName", state.originName)
            put("coverUrl", remote(book.coverUrl))
            put("coverPath", cover)
            put("isNight", AppConfig.isNightTheme)
        }
    }

    private fun introBody(raw: String, type: String) =
        Jsoup.parseBodyFragment(raw.substringAfter('>').substringBeforeLast("</$type>")).body()

    // 对齐 TextViewTagHandler 的“名称@onclick:回调”。网页只拿文字和引用，不拿书源脚本。
    private fun cleanIntro(raw: String, type: String, allowButtons: Boolean): String {
        val body = introBody(raw, type)
        body.select("button").forEachIndexed { index, button ->
            val parts = button.wholeText().split("@onclick:", limit = 2)
            button.text(parts.first())
            if (allowButtons && parts.size == 2) {
                button.attr("data-detail-button", "@detail:$index")
            } else {
                button.unwrap()
            }
        }
        val tags = Safelist.relaxed().removeTags("a").addTags("button")
            .addAttributes("button", "data-detail-button")
        return Jsoup.clean(body.html(), tags)
    }

    /** 只从当前书源的原始简介提取回调，绝不执行网页传进来的字符串。 */
    fun declaredButton(intro: String, name: String, click: String): List<String>? {
        introBody(intro, "usehtml").select("button").forEachIndexed { index, button ->
            val parts = button.wholeText().split("@onclick:", limit = 2)
            if (parts.size == 2 && name == parts[0] && (click == "@detail:$index" || click == parts[1])) {
                return parts
            }
        }
        return null
    }

    /** 预览普通文本时同样去掉按钮回调。 */
    fun plainIntro(book: Book): String {
        val raw = book.getDisplayIntro().orEmpty().trim()
        if (!raw.startsWith("<usehtml>") || "@onclick:" !in raw) return book.getDisplayIntroPlainText()
        return io.legado.app.utils.HtmlFormatter.formatToPlainText(cleanIntro(raw, "usehtml", false))
    }

    private fun remote(value: String?): String = value?.takeIf {
        it.startsWith("https://", true) || it.startsWith("http://", true)
    }?.substringBefore(',').orEmpty()

    /** 作者其他作品转 JSON 数组（供 HTML 模板展示，字段裁剪为展示所需的常用项） */
    private fun buildAuthorWorks(works: List<SearchBook>): JSONArray =
        JSONArray().apply {
            works.forEach { work ->
                put(
                    JSONObject().apply {
                        put("name", work.name)
                        put("author", work.author)
                        put("coverUrl", remote(work.coverUrl))
                        put("intro", work.intro ?: "")
                        put("bookUrl", remote(work.bookUrl))
                        put("origin", remote(work.origin))
                        put("originName", work.originName)
                        put("latestChapterTitle", work.latestChapterTitle ?: "")
                    },
                )
            }
        }
}
