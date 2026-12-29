/**
 * 纯 JavaScript 单文件书源模板。
 * config 配置对象加若干函数声明即完整书源：search、getChapters、getContent 必须实现，
 * getBookInfo 可选，config.exploreUrl 与 explore 成对使用。
 *
 * ── 引擎要点（务必先读，踩过的坑都在这）─────────────────────────────
 * 1. 可直接使用 java、source、cookie、cache、baseUrl 等绑定。网络请求为同步 API，
 *    如 java.ajax(url)；调试输出用 java.log(msg)；完整 API 参阅应用内帮助。
 * 2. 【先 String() 再用】book/chapter 属性、java.ajax、Jsoup 的返回值可能是 Java 字符串
 *    对象，调用 .trim()/.match()/.startsWith() 或判空前，先用 String(value) 转换。
 * 3. 支持常用 ES6+ 语法，包括 const、可选链（?.）、空值合并（??）和 async/await；
 *    其他高级语法请以实际规则测试结果为准。
 * 4. 每次函数调用在新作用域执行；跨请求状态用 cache.put/get 或 source.setVariable/getVariable。
 * 5. 【返回字段名必须匹配实体】引擎用字段名映射，拼错的字段会被静默丢弃：
 *    - 章节附加信息（目录里每章的小字，如更新时间/字数）是 tag，不是 updateTime
 *    - 音频真实地址是 resourceUrl；本章字数是 wordCount
 * ──────────────────────────────────────────────────────────────
 */

/**
 * 书源配置。字段名与 BookSource 实体一致。
 * 常用可选字段：header（JSON 请求头）、loginUi（表单登录，RowUi 数组）、
 * concurrentRate、enabledCookieJar、jsLib。单文件源的登录/按钮函数写在本文件顶层，
 * 不以 config.loginUrl 作为登录函数载体。
 * enabled、customOrder 等用户态字段由应用维护。
 */
const config = {
  bookSourceUrl: "https://example.com", // 必填；主键，编辑现有源时修改会同步关联书籍
  bookSourceName: "示例JS源", // 必填
  bookSourceType: 0, // 0 文本，1 音频，2 图片，3 下载
  bookSourceGroup: "",
  bookSourceComment: "",
  // 发现分类，由 explore 抓取。数组每项 {title, url, style?}，url 原样传入 explore；
  // 省略 url 的项渲染为分区标题。也接受“名称::url”每行一个的字符串形态。
  //
  // 【style 控制布局】style 是 FlexChildStyle，字段名带 layout_ 前缀（不是 CSS）：
  //   - layout_flexBasisPercent：占行宽比例，控制一行几个。1=整行 / 0.5=两个 / 0.25=四个
  //   - layout_flexGrow：拉伸填满剩余空间，通常配 1
  //   - layout_wrapBefore：true 强制本项另起一行
  //   - layout_alignSelf / layout_justifySelf："center" 等
  // 不写 style 走默认布局，标签会挤在一起显得乱；分区标题建议整行，条目建议按 0.25/0.5 分组。
  exploreUrl: [
    // { title: "—— 分类 ——", style: { layout_flexBasisPercent: 1, layout_justifySelf: "center" } },
    // { title: "玄幻", url: "https://example.com/sort/1", style: { layout_flexGrow: 1, layout_flexBasisPercent: 0.25 } },
    // { title: "都市", url: "https://example.com/sort/2", style: { layout_flexGrow: 1, layout_flexBasisPercent: 0.25 } },
  ],
  lastUpdateTime: 0, // 版本时间戳（毫秒）；导入值较新时提示更新
};

const Jsoup = org.jsoup.Jsoup;

/**
 * 搜索书籍。
 * @param {string} key 搜索关键词
 * @param {number} page 页码，从 1 开始
 * @returns { [{name, bookUrl, author, kind, coverUrl, intro, wordCount, latestChapterTitle, tocUrl, type}] } 书籍数组或 JSON 字符串；name、bookUrl 必填，地址用绝对 URL
 */
function search(key, page) {
  const html = java.ajax(
    `${config.bookSourceUrl}/search?q=${encodeURI(key)}&p=${page}`,
  );
  const list = [];
  // JSON 接口直接 JSON.parse 取字段；HTML 用 Jsoup：
  // const doc = Jsoup.parse(html);
  // const items = doc.select("li.book");
  // for (let i = 0; i < items.size(); i++) {
  //   const item = items.get(i);
  //   list.push({ name: String(item.select("a").text()), bookUrl: String(item.select("a").attr("href")) });
  // }
  return list;
}

/**
 * 获取发现页书籍，与 config.exploreUrl 成对使用。
 * @param {string} url exploreUrl 中的分类地址，原样传入
 * @param {number} page 页码，从 1 开始
 * @returns 同 search
 */
function explore(url, page) {
  const html = java.ajax(url);
  const list = [];
  return list;
}

/**
 * 获取书籍详情。可选；仅写出的字段覆盖原值。
 * @param {Object} book 搜索结果中的书籍对象
 * @returns { {name, author, intro, coverUrl, kind, wordCount, latestChapterTitle, tocUrl, type, variable} } 字段补丁对象或 JSON 字符串
 */
function getBookInfo(book) {
  const html = java.ajax(String(book.bookUrl));
  return {
    intro: "",
    coverUrl: "",
    latestChapterTitle: "",
    tocUrl: String(book.bookUrl),
  };
}

/**
 * 获取目录。
 * @param {Object} book 书籍对象
 * @returns { [{title, url, isVolume, isVip, isPay, wordCount, tag, resourceUrl}] } 目录数组或 JSON 字符串；title、url 必填，数组序即目录序
 *
 * 【章节 url 的坑】引擎会对每条 url 调 getAbsoluteURL(book.tocUrl, url) 做绝对化。
 *   - 别用自造 scheme（如 "chapter://xxx"），非标准 scheme 会被拼接破坏。
 *   - 存完整 http(s) 绝对地址最稳（会被原样保留）；或存能与 tocUrl 正确拼接的相对路径。
 * 【章节小字信息】更新时间/字数那行小字放 tag 字段（不是 updateTime）。
 */
function getChapters(book) {
  const html = java.ajax(String(book.tocUrl));
  const chapters = [];
  // chapters.push({ title: "第一卷", url: "第一卷", isVolume: true })
  // chapters.push({ title: "第1章", url: "https://example.com/read/1", tag: "2024-01-01" })
  return chapters;
}

/**
 * 获取正文。运行时额外提供 nextChapterUrl，表示下一章地址，可能为 null。
 * @param {Object} chapter 章节对象
 * @param {Object} book 书籍对象
 * @returns {string} 正文文本；返回空字符串视为失败。纯文本段落用 \n 分隔；
 *   也可将正文 HTML 传入 java.htmlFormat(html, chapter.url) 转换为文本并保留插图。
 *
 * 【正文内插图/段评气泡】在返回文本里嵌入 <img src="真实地址,{...选项}"> 即可显示图片。
 *   选项支持 style（"full"整宽 / "text"文字大小随行）与 click（点击执行的 JS 语句）。
 *   例：正文末尾追加一个可点击的气泡图标——
 *     text += '\n<img src="' + iconDataUrl + ',{"click":"showCmt(\'' + bookId + '\')","style":"text"}">';
 *   click 里调用的函数（如 showCmt）走登录侧执行环境，须定义在 jsLib（共享库）里，
 *   那里可用 java.showBrowser(url, html, preloadJs, config) 弹出内置 WebView 展示 HTML。
 */
function getContent(chapter, book) {
  const html = java.ajax(String(chapter.url));
  // return java.htmlFormat(Jsoup.parse(html).select("div.content").html(), String(chapter.url))
  return html;
}

/**
 * ── 登录（可选）───────────────────────────────────────────────
 * JS 源的登录脚本载体就是本文件（mainJs）：login 函数、以及 loginUi 里按钮 action 引用的
 * 函数（如 changeMenu、各种设置函数），都直接写在本文件顶层即可，不要塞进 config.loginUrl。
 * 登录/按钮 action 的执行环境比正文侧能力更全（可用 java.showBrowser、java.reLoginView、
 * java.startBrowser 等）。表单值用 source.getLoginInfoMap().get("字段名") 读取。
 *
 * 非空 config.loginUi 必须配套顶层 login()；表单按钮的 action 也引用顶层函数。
 * 原先仅声明 loginUi(state)/loginAction(...) 的单文件源不会自动启用旧登录协议，
 * 需要作者改为 RowUi 配置和 login()。普通规则源及定时任务的 v2 登录不受此切换影响。
 *
 * ── jsLib 共享库（可选）───────────────────────────────────────
 * config.jsLib 里的函数是登录侧与正文侧共享的原型作用域。库内函数拿不到自由变量 java/source，
 * 必须用 const { java, source } = this 从运行时 this 取绑定；顶层函数裸调库函数时 this 会正确传导。
 * 需要被正文 <img> click 回调调用的函数（如上面的 showCmt）就放这里。
 *
 * ── 单文件源专属辅助 ──────────────────────────────────────────
 * java.postBase64Body(url, bodyBase64, headers)：仅 HTTPS，正文最多 512 KiB；
 * headers 可为对象或 JSON 字符串，返回包含 code/body 的 JSON 字符串。
 * java.gzipUtf8ToBase64(text) / java.decompressBase64ToUtf8(base64)：
 * gzip / zlib 解压展开上限 16 MiB，无压缩头时按 UTF-8 返回。
 * java.getQuickJsSandbox().evalString(script) / evalStringWithData(script, data)：
 * 同进程 Rhino 全新作用域，不注入宿主对象，并非 QuickJS/V8 或进程级安全沙箱。
 */
