package io.legado.app.ui.config.detailpage

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.legado.app.R

internal enum class DetailHtmlAssistCategory(@StringRes val labelRes: Int, @StringRes val hintRes: Int) {
    FIELDS(R.string.detail_html_assist_fields, R.string.detail_html_assist_fields_hint),
    ACTIONS(R.string.detail_html_assist_actions, R.string.detail_html_assist_actions_hint),
    THEME(R.string.detail_html_assist_theme, R.string.detail_html_assist_theme_hint),
}

@Immutable
internal data class DetailHtmlSnippet(val key: String, @StringRes val descriptionRes: Int, val code: String)

internal fun detailHtmlSnippets(category: DetailHtmlAssistCategory): List<DetailHtmlSnippet> = when (category) {
    DetailHtmlAssistCategory.FIELDS -> FIELDS_SNIPPETS
    DetailHtmlAssistCategory.ACTIONS -> ACTIONS_SNIPPETS
    DetailHtmlAssistCategory.THEME -> THEME_SNIPPETS
}

/** Compose 的选区使用 UTF-16 坐标；只替换该区间，保留文档其余原始字符。插入结束旧输入组合。 */
internal fun insertDetailHtmlSnippet(current: TextFieldValue, snippet: String): TextFieldValue {
    val start = current.selection.min
    val end = current.selection.max
    return TextFieldValue(
        text = current.text.replaceRange(start, end, snippet),
        selection = TextRange(start + snippet.length),
        composition = null,
    )
}

/** 相同正文保留 IME 元数据；恢复不同正文时丢弃旧坐标与输入组合，避免作用到新文档。 */
internal fun syncDetailHtmlEditor(current: TextFieldValue, document: String): TextFieldValue =
    if (current.text == document) current else TextFieldValue(document, TextRange(document.length))

private fun actionSnippet(key: String, @StringRes descriptionRes: Int, arguments: String = "") =
    DetailHtmlSnippet(key, descriptionRes, "<button onclick=\"AppBookInfo.$key($arguments)\">$key</button>")

private val FIELDS_SNIPPETS = listOf(
    DetailHtmlSnippet("name", R.string.detail_html_field_name, "{{name}}"),
    DetailHtmlSnippet("author", R.string.detail_html_field_author, "{{author}}"),
    DetailHtmlSnippet("originalName", R.string.detail_html_field_originalname, "{{originalName}}"),
    DetailHtmlSnippet("intro", R.string.detail_html_field_intro, "{{intro}}"),
    DetailHtmlSnippet("introType", R.string.detail_html_field_introtype, "{{introType}}"),
    DetailHtmlSnippet("introHtml", R.string.detail_html_field_introhtml, "window.bookData.introHtml"),
    DetailHtmlSnippet("introWebHtml", R.string.detail_html_field_introwebhtml, "window.bookData.introWebHtml"),
    DetailHtmlSnippet("kinds", R.string.detail_html_field_kinds, "window.bookData.kinds"),
    DetailHtmlSnippet("latestChapter", R.string.detail_html_field_latestchapter, "{{latestChapter}}"),
    DetailHtmlSnippet("durChapterTitle", R.string.detail_html_field_durchaptertitle, "{{durChapterTitle}}"),
    DetailHtmlSnippet("durChapterIndex", R.string.detail_html_field_durchapterindex, "window.bookData.durChapterIndex"),
    DetailHtmlSnippet("totalChapters", R.string.detail_html_field_totalchapters, "window.bookData.totalChapters"),
    DetailHtmlSnippet("groupName", R.string.detail_html_field_groupname, "{{groupName}}"),
    DetailHtmlSnippet("showTags", R.string.detail_html_field_showtags, "window.bookData.showTags"),
    DetailHtmlSnippet("tags", R.string.detail_html_field_tags, "window.bookData.tags"),
    DetailHtmlSnippet("showReadRecord", R.string.detail_html_field_showreadrecord, "window.bookData.showReadRecord"),
    DetailHtmlSnippet("readRecordText", R.string.detail_html_field_readrecordtext, "{{readRecordText}}"),
    DetailHtmlSnippet("showAuthorWorks", R.string.detail_html_field_showauthorworks, "window.bookData.showAuthorWorks"),
    DetailHtmlSnippet("authorWorksState", R.string.detail_html_field_authorworksstate, "{{authorWorksState}}"),
    DetailHtmlSnippet("authorWorks", R.string.detail_html_field_authorworks, "window.bookData.authorWorks"),
    DetailHtmlSnippet("inBookshelf", R.string.detail_html_field_inbookshelf, "window.bookData.inBookshelf"),
    DetailHtmlSnippet("isLocal", R.string.detail_html_field_islocal, "window.bookData.isLocal"),
    DetailHtmlSnippet("isAudio", R.string.detail_html_field_isaudio, "window.bookData.isAudio"),
    DetailHtmlSnippet("isVideo", R.string.detail_html_field_isvideo, "window.bookData.isVideo"),
    DetailHtmlSnippet("isImage", R.string.detail_html_field_isimage, "window.bookData.isImage"),
    DetailHtmlSnippet("bookUrl", R.string.detail_html_field_bookurl, "{{bookUrl}}"),
    DetailHtmlSnippet("tocUrl", R.string.detail_html_field_tocurl, "{{tocUrl}}"),
    DetailHtmlSnippet("sourceName", R.string.detail_html_field_sourcename, "{{sourceName}}"),
    DetailHtmlSnippet("coverUrl", R.string.detail_html_field_coverurl, "{{coverUrl}}"),
    DetailHtmlSnippet("coverPath", R.string.detail_html_field_coverpath, "{{coverPath}}"),
    DetailHtmlSnippet("isNight", R.string.detail_html_field_isnight, "window.bookData.isNight"),
)

private val ACTIONS_SNIPPETS = listOf(
    actionSnippet("startRead", R.string.detail_html_action_startread),
    actionSnippet("toggleShelf", R.string.detail_html_action_toggleshelf),
    actionSnippet("changeSource", R.string.detail_html_action_changesource),
    actionSnippet("openToc", R.string.detail_html_action_opentoc),
    actionSnippet("changeGroup", R.string.detail_html_action_changegroup),
    actionSnippet("setTag", R.string.detail_html_action_settag),
    actionSnippet("openReadRecord", R.string.detail_html_action_openreadrecord),
    actionSnippet("searchName", R.string.detail_html_action_searchname),
    actionSnippet("searchAuthor", R.string.detail_html_action_searchauthor),
    actionSnippet("changeCover", R.string.detail_html_action_changecover),
    actionSnippet("showCover", R.string.detail_html_action_showcover),
    actionSnippet("refresh", R.string.detail_html_action_refresh),
    actionSnippet("searchAuthorWorks", R.string.detail_html_action_searchauthorworks),
    actionSnippet("openAuthorWork", R.string.detail_html_action_openauthorwork, "0"),
    DetailHtmlSnippet("onButtonClick", R.string.detail_html_action_onbuttonclick, "<div id=\"detail-intro\"></div>\n<script>\ndocument.getElementById(\"detail-intro\").innerHTML = window.bookData.introHtml;\n</script>"),
    actionSnippet("toast", R.string.detail_html_action_toast, "'...'"),
    actionSnippet("openMenu", R.string.detail_html_action_openmenu),
)

private val THEME_SNIPPETS = listOf(
    DetailHtmlSnippet("--app-primary", R.string.detail_html_theme_primary, "var(--app-primary)"),
    DetailHtmlSnippet("--app-accent", R.string.detail_html_theme_accent, "var(--app-accent)"),
    DetailHtmlSnippet("--app-background", R.string.detail_html_theme_background, "var(--app-background)"),
    DetailHtmlSnippet("--app-surface", R.string.detail_html_theme_surface, "var(--app-surface)"),
    DetailHtmlSnippet("--app-text", R.string.detail_html_theme_text, "var(--app-text)"),
    DetailHtmlSnippet("--app-text-secondary", R.string.detail_html_theme_text_secondary, "var(--app-text-secondary)"),
)
