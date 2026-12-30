# js变量和函数

> 阅读使用[Rhino v1.8.1](https://github.com/mozilla/rhino) 作为JavaScript引擎以便于[调用Java类和方法](https://m.jb51.net/article/92138.htm)，查看[ECMAScript兼容性表格](https://mozilla.github.io/rhino/compat/engines.html)　

> [Rhino运行时](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java/org/mozilla/javascript/ScriptRuntime.java)懒加载导入的Java类和方法

| 构造函数         | 函数                        | 对象                      | 调用类                                                                                                                                       | 简要说明                  |
| ------------ | ------------------------- | ----------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- | --------------------- |
| JavaImporter | importClass importPackage | <br />                  | [ImporterTopLevel](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java/org/mozilla/javascript/ImporterTopLevel.java)         | 导入Java类到JavaScript    |
| <br />       | getClass                  | Packages java javax ... | [NativeJavaTopPackage](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java/org/mozilla/javascript/NativeJavaTopPackage.java) | 默认导入JavaScript中的Java类 |
| JavaAdapter  | <br />                    | <br />                  | [JavaAdapter](https://github.com/mozilla/rhino/blob/master/rhino/src/main/java//org/mozilla/javascript/JavaAdapter.java)                  | 继承Java类               |

> 注意`java`变量指向已经被阅读修改，如果想要调用`java.*`下的包，请使用`Packages.java.*`

> 在书源规则中使用`@js` `<js>` `{{}}`可使用JavaScript调用阅读部分内置的类和方法

> 注意为了安全，阅读会屏蔽部分java类调用，见[RhinoClassShutter](https://github.com/gedoor/legado/blob/master/modules/rhino/src/main/java/com/script/rhino/RhinoClassShutter.kt)　

> 不同的书源规则中支持的调用的Java类和方法可能有所不同

> 注意使用 `const` 声明的变量不支持块级作用域，在循环里使用会出现值不变的问题，请改用 `var` 声明

| 变量名            | 调用类                                                                                                                  |
| -------------- | -------------------------------------------------------------------------------------------------------------------- |
| java           | 当前类                                                                                                                  |
| baseUrl        | 当前url,String                                                                                                         |
| result         | 上一步的结果                                                                                                               |
| book           | [书籍类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/Book.kt)            |
| rssArticle     | [Article类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/RssArticle.kt) |
| chapter        | [章节类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/BookChapter.kt)     |
| source         | [基础书源类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/data/entities/BaseSource.kt)    |
| cookie         | [cookie操作类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/http/CookieStore.kt)   |
| cache          | [缓存操作类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/CacheManager.kt)           |
| title          | 章节当前标题 String                                                                                                        |
| src            | 请求返回的源码                                                                                                              |
| nextChapterUrl | 下一章节url                                                                                                              |
| isFromBookInfo | 是否为详情页刷新                                                                                                             |

## 单文件 JS 书源（GEd520 版）

单文件源使用 `GEd520/legados` 公开历史提交 [83b05e21](https://github.com/GEd520/legados/tree/83b05e219ffc90b27fe0edc2397fc6f9a153281c) 的实现与协议，并接入蝶书现有的编辑器、共享库隔离和正文缓存流程。不是群内未公开版本，也不是把普通规则字段改成 `@js:`。判据是书源的 `mainJs` 非空；只有 `jsLib` 的普通源仍按原规则解析。

- 主文件声明 `config`，提供非空的 `bookSourceUrl`、`bookSourceName`，文本源必须实现 `search(key, page)`、`getChapters(book)`、`getContent(chapter, book, nextChapterUrl)`；`getBookInfo(book)` 可选。文件下载源必须实现 `search`、`getBookInfo`，详情提供 `downloadUrls`。
- 非空 `exploreUrl` 与 `explore(url, page)` 成对。详情返回字段补丁；`name`、`author` 按返回值覆盖，`variable` 返回 JSON 对象的字符串，而不是直接返回对象。主键和阅读进度等用户字段不由详情补丁修改。
- 抓书调用的绑定包含 `java`、`source`、`sourceApi`、`cookie`、`cache`、`baseUrl`；每次函数调用建立新的局部作用域。跨调用状态使用现有源变量或缓存，不依赖局部全局变量常驻。

### 保存、调试与校验

- 在编辑现有单文件源时修改 `config.bookSourceUrl`，保存会同步迁移关联书籍的源地址；新地址已被其他源占用时拒绝保存，不覆盖目标源。
- 调试前保存成功后，返回调用页会通知刷新；页面重建时恢复已保存的源地址与成功结果。调试之后继续输入但未保存的修改不会因此自动落库。
- 书源校验直接调用 `search`，无需额外填写普通规则源的 `searchUrl`；空目录和空正文按既有目录／正文失效分组处理，不当作 JS 脚本异常。

### 表单登录迁移

`config.loginUi` 使用现有 RowUi 数组（也可为返回表单的脚本）；非空时必须配套顶层 `login()`。登录函数和按钮 `action` 引用的函数都放在主文件顶层，表单值通过 `source.getLoginInfoMap()` 读取。主文件是单文件源的登录脚本载体，不要将这些函数只放进 `config.loginUrl`。

```js
// 放入 config 的属性；非空表单需配套下面的顶层函数
// loginUi: [{ name: "账号", type: "text" }, { name: "密码", type: "password" }]
function login() {
    var form = source.getLoginInfoMap();
    // 使用 form.get("账号") / form.get("密码") 执行实际站点登录。
}
```

仅声明旧 `loginUi(state)` / `loginAction(action, state, form)` 的单文件源不再自动启用函数式 v2 登录，需要作者调整。普通规则源及定时任务的 v2 标记与 `loginUrl` 登录脚本保留；已有登录信息的存储方式不变。按钮侧继续复用蝶书原有登录界面能力，不把抓书侧的 `java` 和界面侧能力视为完全相同。

单文件源的 `<useweb>` 登录宿主脚本会话同样提供 `sourceApi`（当前书源），与 `source` 指向同一对象；不向网页 `window` 直接暴露原生源对象，网页仍使用现有 `loginUI` 异步桥。

### 单文件源专属辅助

| 调用 | 契约 |
| --- | --- |
| `java.postBase64Body(url, bodyBase64, headers)` | HTTPS 二进制 POST，正文最多 512 KiB；请求头接受 JS 对象、Map 或 JSON 字符串；返回含 `code`、`body` 的 JSON 字符串。 |
| `java.gzipUtf8ToBase64(text)` | UTF-8 文本压缩后以 Base64 返回。 |
| `java.decompressBase64ToUtf8(base64)` | 检测 gzip / zlib，解压展开上限 16 MiB；无压缩头时按 UTF-8 返回。 |
| `java.getQuickJsSandbox().evalString(script)` | 使用全新 Rhino 作用域执行，不注入源、缓存和 Java 宿主入口；并非 QuickJS/V8 或进程级安全沙箱。 |
| `java.getQuickJsSandbox().evalStringWithData(script, data)` | 数据以字符串形参 `__data` 传入，脚本体用 `return` 返回结果。 |

模板可从新建 JS 书源入口查看。可选的 `getReviewSummary` / `getReviewDetail` 须成对声明；已迁入对应两阶段解析器，但当前阅读页尚未接入这组新解析入口，不能据此认为新段评协议已完整可用。原有图片点击、`onImageClick` 回调和离线评论快照路径保留。

## 当前类对象的可使用的部分方法

函数带有默认值的函数会自动重载，可以不填。

### [RssJsExtensions](https://github.com/Luoyacheng/legado/blob/main/app/src/main/java/io/legado/app/ui/rss/read/RssJsExtensions.kt)独有函数

> 在订阅源`shouldOverrideUrlLoading`规则中使用\
> 被下方`SourceLoginJsExtensions`类包含，也能使用这些函数\
> 订阅添加跳转url拦截, js, 返回true拦截,js变量url,可以通过js打开url\
> url跳转拦截规则不能执行耗时操作

- 调用阅读搜索

```js
* @param key 搜索关键词
* @param searchScope 搜索作用域，为空时调用所以书源搜索
//searchScope作用域,形式为`源名称::源地址`、或者`,`符号隔开的源分组名称
//在书源调用时可写为java.searchBook(key, source)，仅本书源进行搜索
java.searchBook(key: String, searchScope: String? = null)
```

- 添加书架

```js
java.addBook(bookUrl: String)
```

- 打开源界面

```js
* @param name 为"sort"打开订阅源分类界面、为"rss"打开订阅源正文界面、为"explore"打开书源发现界面、"search"打开书籍搜索界面、"login"打开源登录界面
* @param url 为传递到界面的链接，"sort"时为分类链接、"rss"时为正文链接、"explore"时为发现链接，"search"、"login"时该参数无意义
//特别说明，"sort"时url可以传序列化后的键值对用来打开多个分类界面
* @param title 为对应界面的标题，"search"时为搜索关键词，"login"时该参数无意义
* @param origin 打开指定源界面的源地址
java.open(name: String, url: String? = null, title: String? = null, origin: String? = null)
```

- 展示图片

```js
java.showPhoto(src: String)
```

### [SourceLoginJsExtensions](https://github.com/Luoyacheng/legado/blob/main/app/src/main/java/io/legado/app/ui/login/SourceLoginJsExtensions.kt)独有函数

> 只在`登录界面按钮`被触发、`界面按钮的回调`事件、`发现按钮`函数、`图片链接click键`、`购买规则`中有效

```js
//复制文本到剪贴板
java.copyText(text: String)
//实时更新登录界面用户信息，upLoginData(null)会全部重置为默认值
java.upLoginData(data: Map<String, String?>?)
//刷新登录界面
java.reLoginView(deltaUp: Boolean = false)
//刷新书籍详情页
java.refreshBookInfo()
//刷新书籍目录页
java.refreshBookToc()
//刷新书籍正文内容
java.refreshContent()
//清除tts源的缓存，仅限tts源的登录界面
java.clearTtsCache()
//刷新发现，仅限发现按钮
java.refreshExplore()
```

[AnalyzeUrl](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeUrl.kt) 部分函数

> js中通过java.调用,只在`登录检查JS`规则中有效

```js
initUrl() //重新解析url,可以用于登录检测js登录后重新解析url重新访问
getHeaderMap().putAll(source.getHeaderMap(true)) //重新设置登录头
getStrResponse( jsStr: String? = null, sourceRegex: String? = null) //返回访问结果,文本类型,书源内部重新登录后可调用此方法重新返回结果
getResponse(): Response //返回访问结果,网络朗读引擎采用的是这个,调用登录后在调用这方法可以重新访问,参考阿里云登录检测
```

### [AnalyzeRule](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt) 部分函数

- 获取文本/文本列表

> `mContent` 待解析源代码，默认为当前页面\
> `isUrl` 链接标识，默认为`false`

```js
java.getString(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false)
java.getStringList(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false)
```

- 设置解析内容

```js
java.setContent(content: Any?, baseUrl: String? = null):
```

- 获取Element/Element列表

> 如果要改变解析源代码，请先使用`java.setContent`

```js
java.getElement(ruleStr: String)
java.getElements(ruleStr: String)
```

- 重新搜索书籍/重新获取目录url

> 只能在刷新目录之前使用,有些书源书籍地址和目录url会变

```js
java.reGetBook()
java.refreshTocUrl()
```

- 变量存取

```js
java.get(key)
java.put(key, value)
```

### [js扩展类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/JsExtensions.kt) 部分函数

- 链接解析[JsURL](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/utils/JsURL.kt)　

```js
java.toURL(url: String, baseUrl: String? = null): JsURL
```

- 获取SystemWebView User-Agent

```js
java.getWebViewUA(): String
```

- 网络请求

```js

java.ajax(urlStr, callTimeout: Int? = null): String

* 并发访问网络
* @param skipRateLimit 为true时不受源并发率限制
java.ajaxAll(urlList: Array<String>, skipRateLimit: Boolean = false): Array<StrResponse>

//ajaxTestAll会忽略网络访问错误，错误类型由callTime()获取，对应的错误码值（-1超过设定时间，-2超时，-3域名错误，-4连接被拒绝，-5连接被重置，-6SSL证书错误，-7其它错误），无错误时callTime()为响应时间
java.ajaxTestAll(urlList: Array<String>, timeout: Int, skipRateLimit: Boolean = false): Array<StrResponse>

java.connect(urlStr, header = null, callTimeout: Int? = null): StrResponse
//返回的StrResponse对象具有的方法 body() code() message() headers() raw() toString() callTime()

java.post(url: String, body: String, headerMap: Map<String, String>, timeout: Int? = null): Connection.Response
java.post(url: String, body: String, headerJson: String?): Connection.Response

java.get(url: String, headerMap: Map<String, String>, timeout: Int? = null): Connection.Response
java.get(url: String, headerJson: String?): Connection.Response

java.head(url: String, headerMap: Map<String, String>, timeout: Int? = null): Connection.Response
java.head(url: String, headerJson: String?): Connection.Response

* 使用webView访问网络
* @param html 直接用webView载入的html, 如果html为空直接访问url
* @param url html内如果有相对路径的资源不传入url访问不了
* @param js 用来取返回值的js语句, 没有就返回整个源代码
* @param cacheFirst 优先使用缓存,为true能提高访问速度
* @param delayTime 延迟执行js的时间，不填默认为0
* @return 返回js获取的内容
java.webView(html: String?, url: String?, js: String?, cacheFirst: Boolean = false, delayTime: Long = 0): String?

* 使用webView获取跳转url
java.webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String, cacheFirst: Boolean = false, delayTime: Long = 0): String?

* 使用webView获取资源url
java.webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String, cacheFirst: Boolean = false, delayTime: Long = 0): String?

* 使用内置浏览器打开链接，可用于获取验证码 手动验证网站防爬
* @param url 要打开的链接
* @param title 浏览器的标题
* @param html 本地html代码
java.startBrowser(url: String, title: String, html: String? = null)

* 使用内置浏览器打开链接，并等待网页结果 .body()获取网页内容
* @param refetchAfterSuccess 为false时获取最终展示界面的源码
java.startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean = false, html: String? = null): StrResponse
```

- 书源自定义网页弹窗 `java.showBrowser(url, html, preloadJs, config)`

普通书源规则也能在当前页面底部弹出网页，不必先进入登录界面或 `<useweb>` 页面。只传 `url` 时打开链接；传入 `html` 时直接显示该 HTML，`url` 用作相对链接的基础地址。`preloadJs` 是预注入脚本，`config` 是弹窗配置的 JSON 字符串。末尾参数可省略，中间跳过的参数用 `null` 占位。

```js
// 半屏公告：直接传 HTML，不需要包裹 <useweb> 标签
java.showBrowser(baseUrl, '<h2>书源公告</h2><p>今晚维护，部分章节可能暂时无法访问。</p>', null,
    JSON.stringify({ heightPercentage: 0.5, expandedCornersRadius: 18 }))
```

预注入脚本 `preloadJs` 里，`cache` 和 `globalCache` 指向同一份全局缓存。只想记住当前书源或订阅源的选择时，用 `sourceCache`，例如 `sourceCache.put('notice', 'read')` 和 `sourceCache.get('notice')`。它也支持内存缓存和文件缓存。

调用后规则继续执行，不等待用户输入或关闭。没有关联源或可用的前台页面时不弹出。需要等待用户填写图片验证码时，仍用 `java.getVerificationCode(imageUrl)`。

[showBrowser](https://github.com/Luoyacheng/legado/wiki/java.showBrowser%E5%87%BD%E6%95%B0%E4%BB%8B%E7%BB%8D)函数介绍

- 调试

```js
java.log(msg)
java.logType(var)
```

- 获取用户输入的验证码

```js
java.getVerificationCode(imageUrl)
```

- 弹窗提示

```js
java.longToast(msg: Any?)
java.toast(msg: Any?)
```

- 获取用户阅读配置

```js
java.getReadBookConfig(): String
java.getReadBookConfigMap(): Map<String, Any>
```

- 获取用户主题配置

```js
java.getThemeConfig(): String
java.getThemeConfigMap(): Map<String, Any?>
```

- 获取用户主题模式

```js
* @return 0 跟随系统，1 亮色主题，2 暗色主题，3 墨水屏
fun getThemeMode(): String
```

- 从网络(由java.cacheFile实现)、本地读取JavaScript文件，导入上下文请手动`eval(String(...))`

```js
java.importScript(url)
//相对路径支持android/data/{package}/cache
java.importScript(relativePath)
java.importScript(absolutePath)
```

- 缓存网络文件

```js
获取
java.cacheFile(url)
java.cacheFile(url,saveTime)
执行内容
eval(String(java.cacheFile(url)))
使缓存失效
cache.delete(java.md5Encode16(url))
```

- 获取网络压缩文件里面指定路径的数据 \*可替换Zip Rar 7Z

```js
java.get*StringContent(url: String, path: String): String

java.get*StringContent(url: String, path: String, charsetName: String): String

java.get*ByteArrayContent(url: String, path: String): ByteArray?

```

- URI编码

```js
java.encodeURI(str: String, enc: String = "UTF-8")
```

- base64

> flags参数可省略，默认Base64.NO\_WRAP，查看[flags参数说明](https://blog.csdn.net/zcmain/article/details/97051870)　

```js
java.base64Decode(str: String)
java.base64Decode(str: String, charset: String)
java.base64DecodeToByteArray(str: String, flags: Int)
java.base64Encode(str: String, flags: Int)
```

- ByteArray

```js
Str转Bytes
java.strToBytes(str: String)
java.strToBytes(str: String, charset: String)
Bytes转Str
java.bytesToStr(bytes: ByteArray)
java.bytesToStr(bytes: ByteArray, charset: String)
```

- Hex

```js
HexString 解码为字节数组
java.hexDecodeToByteArray(hex: String)
hexString 解码为utf8String
java.hexDecodeToString(hex: String)
utf8 编码为hexString
java.hexEncodeToString(utf8: String)
```

- 标识id

```js
java.randomUUID()
java.androidId()
```

- 繁简转换

```js
将文本转换为简体
java.t2s(text: String): String
将文本转换为繁体
java.s2t(text: String): String
```

- 时间格式化

```js
java.timeFormatUTC(time: Long, format: String, sh: Int): String?
java.timeFormat(time: Long): String
```

- html格式化

```js
java.htmlFormat(str: String): String
```

- 文件

> 所有对于文件的读写删操作都是相对路径,只能操作阅读缓存/android/data/{package}/cache/内的文件

```js
//文件下载 url用于生成文件名，返回文件路径
downloadFile(url: String): String
//文件解压,zipPath为压缩文件路径，返回解压路径
unArchiveFile(zipPath: String): String
unzipFile(zipPath: String): String
unrarFile(zipPath: String): String
un7zFile(zipPath: String): String
//文件夹内所有文件读取
getTxtInFolder(unzipPath: String): String
//读取文本文件
readTxtFile(path: String): String
//删除文件
deleteFile(path: String) 
```

### [js加解密类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/JsEncodeUtils.kt) 部分函数

> 提供在JavaScript环境中快捷调用crypto算法的函数，由[hutool-crypto](https://www.hutool.cn/docs/#/crypto/概述)实现\
> 由于兼容性问题，hutool-crypto当前版本为5.8.22

> 注意：如果输入的参数不是Utf8String 可先调用`java.hexDecodeToByteArray java.base64DecodeToByteArray`转成ByteArray

- 对称加密

> 输入参数key iv 支持ByteArray|**Utf8String**

```js
// 创建Cipher
java.createSymmetricCrypto(transformation, key, iv)
```

> 解密加密参数 data支持ByteArray|Base64String|HexString|InputStream

```js
//解密为ByteArray String
cipher.decrypt(data)
cipher.decryptStr(data)
//加密为ByteArray Base64字符 HEX字符
cipher.encrypt(data)
cipher.encryptBase64(data)
cipher.encryptHex(data)
```

- 非对称加密

> 输入参数 key支持ByteArray|**Utf8String**

```js
//创建cipher
java.createAsymmetricCrypto(transformation)
//设置密钥
.setPublicKey(key)
.setPrivateKey(key)

```

> 解密加密参数 data支持ByteArray|Base64String|HexString|InputStream

```js
//解密为ByteArray String
cipher.decrypt(data,  usePublicKey: Boolean? = true)
cipher.decryptStr(data, usePublicKey: Boolean? = true)
//加密为ByteArray Base64字符 HEX字符
cipher.encrypt(data,  usePublicKey: Boolean? = true)
cipher.encryptBase64(data,  usePublicKey: Boolean? = true)
cipher.encryptHex(data,  usePublicKey: Boolean? = true)
```

- 签名

> 输入参数 key 支持ByteArray|**Utf8String**

```js
//创建Sign
java.createSign(algorithm)
//设置密钥
.setPublicKey(key)
.setPrivateKey(key)
```

> 签名参数 data支持ByteArray|inputStream|String

```js
//签名输出 ByteArray HexString
sign.sign(data)
sign.signHex(data)
```

- 摘要

```js
java.digestHex(data: String, algorithm: String,): String?

java.digestBase64Str(data: String, algorithm: String,): String?
```

- md5

```js
java.md5Encode(str: String)
java.md5Encode16(str: String)
```

- HMac

```js
java.HMacHex(data: String, algorithm: String, key: String): String

java.HMacBase64(data: String, algorithm: String, key: String): String
```

## book对象的可用属性

### 属性

> 使用方法: 在js中或{{}}中使用book.属性的方式即可获取.如在正文内容后加上 ##{{book.name+"正文卷"+title}} 可以净化 书名+正文卷+章节名称（如 我是大明星正文卷第二章我爸是豪门总裁） 这一类的字符.

```js
bookUrl // 详情页Url(本地书源存储完整文件路径)
tocUrl // 目录页Url (toc=table of Contents)
origin // 书源URL(默认BookType.local)
originName //书源名称 or 本地书籍文件名
name // 书籍名称(书源获取)
author // 作者名称(书源获取)
kind // 分类信息(书源获取)
customTag // 分类信息(用户修改)
coverUrl // 封面Url(书源获取)
customCoverUrl // 封面Url(用户修改)
intro // 简介内容(书源获取)
customIntro // 简介内容(用户修改)
charset // 自定义字符集名称(仅适用于本地书籍)
type // 0:text 1:audio
group // 自定义分组索引号
latestChapterTitle // 最新章节标题
latestChapterTime // 最新章节标题更新时间
lastCheckTime // 最近一次更新书籍信息的时间
lastCheckCount // 最近一次发现新章节的数量
totalChapterNum // 书籍目录总数
durChapterTitle // 当前章节名称
durChapterIndex // 当前章节索引
durChapterPos // 当前阅读的进度(首行字符的索引位置)
durChapterTime // 最近一次阅读书籍的时间(打开正文的时间)
canUpdate // 刷新书架时更新书籍信息
order // 手动排序
originOrder //书源排序
variable // 自定义书籍变量信息(用于书源规则检索书籍信息)
```

## book对象的部分可用函数

- 自定义书籍变量存取

```js
book.putVariable(key: String, variable: String?)
book.getVariable(key: String): String?
```

## chapter对象的部分可用属性

> 使用方法: 在js中或{{}}中使用chapter.属性的方式即可获取.如在正文内容后加上 ##{{chapter.title+chapter.index}} 可以净化 章节标题+序号(如 第二章 天仙下凡2) 这一类的字符.

```js
url // 章节地址
title // 章节标题
baseUrl //用来拼接相对url
bookUrl // 书籍地址
index // 章节序号
resourceUrl // 音频真实URL
tag //
start // 章节起始位置
end // 章节终止位置
variable //变量
```

## chapter对象的部分可用函数

- 自定义章节变量存取

```js
chapter.putVariable(key: String, variable: String?)
chapter.getVariable(key: String): String?
//在函数回调或登录界面等地方调用，chapter自身不会进行保存，需要调用chapter.update()
```

- 章节信息存储

```js
 chapter.putLyric(value: String?) // 存储音频章节歌词
 chapter.putImgUrl(value: String?) // 存储章节图标链接，比如标题上的段评图标链接
```

## source对象的部分可用函数

- 获取书源url

```js
source.getKey()
```

- 书源变量存取

```js
source.putVariable(variable: String?)
source.getVariable()
```

- 自定义书源变量存取

```js
source.put(key: String, variable: String?)
source.get(key: String): String?
```

- 登录头操作

```js
获取登录头
source.getLoginHeader()
获取登录头某一键值
source.getLoginHeaderMap().get(key: String)
保存登录头
source.putLoginHeader(header: String)
清除登录头
source.removeLoginHeader()
```

- 用户登录信息操作

> 使用`登录UI`规则，并成功登录，阅读自动加密保存登录UI规则中除type为button的信息

```js
login函数获取登录信息
source.getLoginInfo()
login函数获取登录信息键值
source.getLoginInfoMap().get(key: String)
清除登录信息
source.removeLoginInfo()
login函数存放登录信息，  
在登录界面时请调用java.upLoginData
source.putLoginInfo()
```

- 书源缓存刷新

```js
刷新发现
source.refreshExplore()
刷新jslib
source.refreshJSLib()
```

## cookie对象的部分可用函数

```js
获取全部cookie
cookie.getCookie(url: String)
获取cookie某一键值
cookie.getKey(url: String, key: String)
设置cookie
cookie.setCookie(url: String, cookie: String)
替换cookie
cookie.replaceCookie(url: String, cookie: String)
删除cookie
cookie.removeCookie(url: String)
设置内置浏览器cookie
cookie.setWebCookie(url: String, cookie: String)
```

## 书源并发工具

普通书源规则可以显式调用以下方法。同名操作按源隔离，不改变书源原有的并发率设置。

- `java.singleFlight(name, action, timeoutMs)`：重叠调用只执行第一个回调，其他调用等待完成。回调不返回结果给等待者，可通过 `sourceCache` 共享结果。
- `java.lock(name, action, timeoutMs)`：同名回调逐个执行，适合更新同一份数据。
- `java.tick(name)`：从 0 开始，返回当前值并加一。计数存在内存中，重启或淘汰后重新计数。

名称不能为空，最多 256 个字符。等待时间可省略，默认 15000 毫秒，范围 0～300000 毫秒。超时会报错，不会中断正在执行的回调。

```js
java.lock('history', function () {
    sourceCache.put('lastPage', String(page))
})
```

## cache对象的部分可用函数

普通书源的内容和地址规则中，`cache` 先读全局，未命中时再读当前源；写入和删除只操作全局。`globalCache` 只访问全局。当前源有有效标识时，`sourceCache` 只访问该源，和 `source.put` 共用键。删除全局值后，`cache.get` 仍可能读到同名源变量。

`put` 的过期时间对数据库和内存副本同时生效。单独用 `putMemory` 保存的值不设过期时间。字节数组用 `put` 保存、`getByteArray` 读取。

> saveTime单位:秒，可省略\
> 保存至数据库和缓存文件(50M)，保存的内容较大时请使用`getFile putFile`

```js
保存,saveTime为0时无过期时间
cache.put(key: String, value: String, saveTime: Int = 0)
读取数据库,onlyDisk为true时只从磁盘读取
cache.get(key: String, onlyDisk: Boolean = false): String?
删除
cache.delete(key: String)
缓存文件内容
cache.putFile(key: String, value: String, saveTime: Int)
读取文件内容
cache.getFile(key: String): String?
保存到内存
cache.putMemory(key: String, value: Any)
读取内存
cache.getFromMemory(key: String): Any?
删除内存
cache.deleteMemory(key: String)
```

## 跳转外部链接/应用函数

```js
// 跳转外部链接，传入http链接或者scheme跳转到浏览器或其他应用
// 指定mimeType，可以跳转指定类型应用，例如（video/*）
java.openUrl(url: String, mimeType: String = null)
```

## 视频播放器函数

```js
* @param url 视频播放链接
* @param title 视频的标题
* @param isFloat 是否悬浮窗打开
java.openVideoPlayer(url: String, title: String, isFloat: Boolean = false)
```

