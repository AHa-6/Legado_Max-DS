package io.legado.app.help.review

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicReference

/**
 * 把阅读页上的「评论气泡」还原成真实评论页地址。
 *
 * ## 为什么必须走书源 JS
 *
 * 气泡的 src 是书源为它生成的一段壳——番茄那类源写成
 * `data:image/svg+xml;base64,...`，真实地址藏在配套的 `click` / `pclick` 脚本里；
 * 另一些源干脆把 `dp:<count>,{...}` 协议塞进 src。**没有任何通用办法从 src 本身
 * 推出评论页 URL**：地址往往要靠 `java.ajax`、cookie、章节上下文一起算出来。
 *
 * 唯一可靠的手段就是「假装用户点了一下气泡」：执行书源定义的 click 脚本，
 * 从中截获它本想交给浏览器打开的地址（`java.showBrowser(url)`）。
 * 这也正是 [io.legado.app.ui.book.read.ReadBookActivity.clickImg] 走的那条路，
 * 所以**缓存下来的评论页与用户手动点开看到的完全一致**。
 *
 * ## 与真实点击的差别只有一处
 *
 * 真实点击里 `showBrowser` 会真的弹出一个 WebView 对话框。抓取时不能弹窗，
 * 所以这里用 [UrlProbe]（[SourceLoginJsExtensions] 的子类）顶替 `java`，
 * 只把地址记下来。其余方法——`ajax` / `getCookie` / `put` / `toast` 等等——
 * 全部沿用父类实现，与真实点击逐字一致。
 *
 * 只拦截第一个地址：书源在 click 里连开多个窗口是极罕见的写法，
 * 而且多开本身就没有「这一章的段评页」这个语义。
 *
 * ## 失败必须是「安静地失败」
 *
 * 评论是正文之外的附加内容。任何一个环节（脚本没开浏览器、报错、地址不是 http）
 * 都只返回 null，由调用方当作「这个按钮没有快照」，**绝不允许影响正文加载**。
 */
object ReviewCommentUrlResolver {

    /**
     * 从按钮 src 的选项区取 click/pclick 脚本。
     *
     * src 形如 `xxx,{"pclick":"...","status":"normal"}`，选项区由
     * [AnalyzeUrl.Companion.paramPattern] 定位——与排版层解析 img 选项同一套规则，
     * 所以「排版时认得的 click」在这里一定也认得。
     */
    private fun clickScriptOf(buttonSrc: String): String? {
        val matcher = paramPattern.matcher(buttonSrc)
        if (!matcher.find()) return null
        val optionStr = buttonSrc.substring(matcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull() ?: return null
        // pclick 优先：段评入口通常把「点气泡」与「点气泡里的数字」分成两个键，
        // pclick 才是「打开整个段评页」的那个，click 有时只是展开/收起。
        val pclick = option.entries
            .firstOrNull { it.key.equals("pclick", ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
        if (pclick != null) return pclick
        return option.entries
            .firstOrNull { it.key.equals("click", ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * 解析按钮对应的真实评论页地址。
     *
     * 入参是可以「先解析出脚本」的 src 形态（带 `,{...}` 选项区）。阅读页手上的
     * [io.legado.app.ui.book.read.page.entities.column.ImageColumn.reviewKey] 已经是
     * **脚本本身**，请直接调用 [resolveClick]，不要在这里再套一层——脚本里通常不含
     * 选项 JSON，`clickScriptOf` 会解析失败并静默返回 null，表现为「所有按钮都抓不到」。
     *
     * @return 评论页地址；脚本没开浏览器、报错、或压根没有 click 时返回 null
     */
    suspend fun resolve(
        book: Book,
        chapter: BookChapter,
        source: BookSource,
        buttonSrc: String,
    ): String? = resolveClick(book, chapter, source, clickScriptOf(buttonSrc) ?: return null)

    /**
     * 直接执行一段 click 脚本，截获它想打开的地址。
     *
     * 这是本对象唯一真正干活的方法。阅读页、缓存管理页、自动缓存链都走这里，
     * 保证「抓到的页面」与「用户点开看到的页面」出自同一段脚本、同一套绑定。
     */
    suspend fun resolveClick(
        book: Book,
        chapter: BookChapter,
        source: BookSource,
        click: String,
    ): String? {
        if (click.isBlank()) return null
        val probe = UrlProbe(source)
        try {
            // 绑定方式与 ReadBookActivity.clickImg 保持一致：把 java 换成 probe，
            // 并把 book / chapter / result 一并交进去。少任何一个，脚本里读到的
            // 就是 undefined，拼出来的地址会静默错位。
            source.evalJS(click) {
                put("java", probe)
                put("book", book)
                put("chapter", chapter)
                // 与真实点击一致：result 是气泡本身的 src。这里的入参已经是脚本，
                // 没有 src 可传，退回传脚本原文——绝大多数 click 根本不读 result，
                // 个别会用它拼参数的源也只会拿到一段自己的脚本文本，不会误拼出别的地址。
                put("result", click)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 脚本报错是常态（书源写法千奇百怪），不值得刷日志，留一条便于排查。
            AppLog.putDebug("[段评] 解析评论地址失败 click=${click.take(80)}: ${e.localizedMessage}")
            return null
        }
        val captured = probe.resolvedUrl?.trim() ?: return null
        // 空串、about:blank、以及书源误把 script: 之类当地址交出来，都当失败。
        return captured.takeIf { it.startsWith("http", ignoreCase = true) }
    }
}

/**
 * 只截获地址、不打开界面的 `java` 扩展。
 *
 * 继承 [SourceLoginJsExtensions] 而不是从零实现：段评脚本除了 `showBrowser`，
 * 还会调用 `java.ajax` / `java.getCookie` / `java.put` 等一大票方法，
 * 自己实现必然缺方法而抛异常。继承后只需要覆盖 [showBrowser] 这一个入口。
 *
 * `activity` 传 null 是正确的：本对象存在的意义就是不弹任何界面，
 * 而父类所有需要界面的方法（`toast` / `openUrl` …）对 null activity 本来就是空实现。
 */
private class UrlProbe(source: BookSource) : SourceLoginJsExtensions(
    activity = null,
    source = source,
    bookType = 0,
) {
    private val captured = AtomicReference<String?>(null)

    /** 截获到的地址；书源没调 [showBrowser] 时为 null。 */
    val resolvedUrl: String? get() = captured.get()

    override fun showBrowser(
        url: String,
        html: String?,
        preloadJs: String?,
        config: String?,
    ) {
        // 只认第一个：多开没有「这一章的段评页」语义，后续一律忽略。
        captured.compareAndSet(null, url)
    }
}