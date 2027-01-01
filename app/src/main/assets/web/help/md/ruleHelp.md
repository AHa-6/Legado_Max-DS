# 源规则帮助

- [阅读3.0(Legado)规则说明](https://mgz0227.github.io/The-tutorial-of-Legado/)　
- [书源帮助文档](https://mgz0227.github.io/The-tutorial-of-Legado/Rule/source.html)　
- [订阅源帮助文档](https://mgz0227.github.io/The-tutorial-of-Legado/Rule/rss.html)　
- 辅助键盘❓中可插入URL参数模板,打开帮助,js教程,正则教程,选择文件
- 规则标志, {{......}}内使用规则必须有明显的规则标志,没有规则标志当作js执行

```
@@ 默认规则,直接写时可以省略@@
@XPath: xpath规则,直接写时以//开头可省略@XPath
@Json: json规则,直接写时以$.开头可省略@Json
: regex规则,不可省略,只可以用在书籍列表和目录列表
```

- 下一页懒加载

> 正文下一页必须填写规则才能启用。启用后正文下一页无法调试，需要在阅读器中阅读百分之80的内容后会开始加载下一页，自动拼接。防止正文下一页并发加载导致网站压力过大。

> 人话：此开关只适合文本源使用，其他类型源未适配。只要正文有下一页，就可以选择开启。因为阅读以前必须把一章正文和正文下一页全部加载好才能看，时间等待过长，而且疯狂并发请求下一页，有时会被封IP。基于此原因做出了此功能。

- 目录懒加载

> 在其他设置中启用，并且支持目录每页之间可以停顿一定时间后加载。打开此功能后，无法调试下一页目录，只调试第一页目录就会进入正文的调试，防止目录并发加载导致网站压力过大。而且开启此功能后，只要目录加载出一页，在详情中就能进行阅读或者查看目录。

- jsLib

> 注入JavaScript到RhinoJs引擎中，支持两种格式，可实现[函数共用](https://github.com/gedoor/legado/wiki/JavaScript%E5%87%BD%E6%95%B0%E5%85%B1%E7%94%A8)　

> `JavaScript Code` 直接填写JavaScript片段\
> `{"example":"https://www.example.com/js/example.js", ...}` 自动复用已经下载的js文件

> 注意此处定义的函数可能会被多个线程同时调用，在函数里的全局变量内容将会共享使用，对其进行修改可能会出现竞争问题
> 函数内声明全局变量必须使用var
> 此处能正常使用大多阅读内置函数

- 并发率

> 并发限制，单位ms，可填写两种格式

> 不填写默认无限制，建议填写
> `1000` 访问间隔1s\
> `20/60000` 60s内访问次数20\
> `source.putConcurrent(str: String)` 更改并发率(书源的并发率规则不为空时才生效)

- 书源类型: 文件

> 对于类似知轩藏书提供文件整合下载的网站，可以在书源详情的下载URL规则获取文件链接

> 通过截取下载链接或文件响应头头获取文件信息，获取失败会自动拼接`书名` `作者`和下载链接的`UrlOption`的`type`字段

> 压缩文件解压缓存会在下次启动后自动清理，不会占用额外空间

- 书源类型: 音频

> 将正文获得的字符串作为音频链接，返回序列化后的链接数组会将多个链接拼接成一条音频。

- book.type控制书源类型

> 通过 book.type 参数控制书籍 / 书源类型，原版只能在目录列表控制，经过lyc修改后正文规则也可以控制，book.type=几就对应数值含义
> 4: 音频  
> 8: 文本  
> 16: 更新失败  
> 32: 音频  
> 64: 图片  
> 128: 只提供下载服务的网站  
> 256: 本地  
> 512: 压缩包 表明书籍文件是从压缩包内解压来的  
> 1024: 未正式加入到书架的临时阅读书籍  
> [具体源码](app\src\main\java\io\legado\app\constant\BookType.kt)

- CookieJar

> 启用后会自动保存每次返回头中的Set-Cookie中的值，适用于验证码图片一类需要session的网站

- 登录URL

> 此处不少阅读内置函数不能使用，像try-catch就无法正常显示错误。一些功能适合放在jslib

- 登录UI

> 不使用内置webView登录网站，需要使用`登录URL`规则实现登录逻辑，可使用`登录检查JS`检查登录结果\
> 版本20221113重要更改：按钮支持调用`登录URL`规则里面的函数，必须实现`login`函数\
> 版本20260131：文本输入类型支持`action`键，在用户完成输入后执行js函数，用来判断用户输入内容并进行提示\
> 文本类输入需用户主动打勾保存，或调用java.upLoginData更新

```
//所有按钮类型："text"、"password"、"button"、"toggle"、"select"
规则填写示范
[
    {
        "name": "telephone",
        "type": "text",
        "default": "123"
    },
    {
        "name": "password",
        "type": "password",
        "action": "checkPassword()"
    },
    {
        "name": "注册",
        "type": "button",
        "action": "http://www.yooike.com/xiaoshuo/#/register?title=%E6%B3%A8%E5%86%8C"
    },
    {
        "name": "获取验证码",
        "type": "button",
        "action": "getVerificationCode()",
        "style": {
            "layout_flexGrow": 0,
            "layout_flexShrink": 1,
            "layout_alignSelf": "auto",
            "layout_flexBasisPercent": -1,
            "layout_wrapBefore": false
        }
    },
    {
        "name": "评论开关",
        "type": "toggle",
        "chars": ["❎", "☑️"],
        "default": "☑️"
    },
    {
        "name": "显示书名",
        "viewName": "book?.name||'未获取到书名'",
        "type": "button"
    },
    {
        "name": "选择排序",
        "viewName": "'排序按钮别名'",
        "type": "select",
        "chars": ["月票", "人气"],
        "default": "人气",
        "style": {
            "layout_flexGrow": 0,
            "layout_flexBasisPercent": -1,
            "layout_justifySelf": "flex_end"
        }
    }
]
```

- 登录UI 网页模式（useweb）

> `loginUi` 也可以直接填写 `<useweb>…</useweb>` HTML，或填写返回 `<useweb>` HTML 的 `@js:` / `<js>` 脚本（例如 `@js:buildLoginHtml()`）。此时登录弹窗保留顶部工具栏（✓ 确认、登录头查看/清除、日志），内容区显示该网页，并通过 `window.loginUI` 异步接口与 `登录URL` 脚本交互（与发现页 `<useweb>` 注入同步 `java`/`source`/`cache` 的环境不同，网页内只注入 `loginUI`）。
>
> 弹窗随网页内容自动增高、收起，超过可见空间时在网页内滚动。切换面板或显隐表单不需要手动上报尺寸；建议让 `body` 随内容自然排版，避免用 `height:100vh` 撑满窗口。
>
> 页面默认跟随登录卡片的日夜模式（`color-scheme`，未指定时补上 `html` 的 `data-theme="light"` 或 `data-theme="dark"`）。可用 `--login-bg`、`--login-text`、`--login-muted`、`--login-accent`、`--login-on-accent`、`--login-field-bg`、`--login-border` 分别获取底色、正文色、次要文字色、强调色、强调色上的文字色、输入框底色和描边色。例如 `button { background:var(--login-accent); color:var(--login-on-accent); }`。书源自己的样式可覆盖这些默认值。
>
> 页面内 `loginUI` 提供 5 个方法，均返回 Promise（也可用 `.then`）：
> - `loginUI.getData(keys)`：`keys` 为字段名数组、`{keys: [...]}` 或单个字符串，resolve 为 `{字段名: 值}` 对象（优先读取 `java.upLoginData` 刚推送的会话值，其次已保存的 `loginInfo` 与页面已提交字段；不存在的键不会出现在返回对象中，便于页面用 `v['源作者'] != null ? v['源作者'] : INIT.author` 回退）。
> - `loginUI.setData(values)`：合并并保存表单字段到 `loginInfo`（直接传字段对象，兼容 `{values: {...}}` 包裹写法；`loginUI.action` 与 `loginUI.submit` 的表单参数同样两种写法都支持）。脚本内 `java.upLoginData` 推送的字段在会话期间优先于已存 `loginInfo` 被 `getData` 读到（用户随后对同键调用 `setData` 则以用户输入为准），并会在关闭登录页（含 `loginUI.close()`）时合并写入 `loginInfo`（不覆盖脚本直接 `putLoginInfo` 写入的其他键，自动剔除 `_act`）。
> - `loginUI.action(name, values)`：在 `登录URL` 与 `jsLib` 共用的会话 Rhino 作用域中调用全局函数 `name`（如 `loginUI.action('alWebAction', form)`）。表单放在全局 `result`（Java Map，用 `result.get('账号')` 或 `String(result.get('账号'))` 读取）并作为首参传给该函数，返回 Promise（resolve 为脚本返回值，若脚本无返回值则 resolve 为 `true`）。函数内部可正常使用 `java.toast` / `java.longToast` / `java.ajax` / `java.getVerificationCode` / `java.upLoginData` / `java.showBrowser` 以及 `source.get` / `source.put` / `source.getLoginInfo` / `source.putLoginInfo` / `source.refreshExplore`。
> - `loginUI.submit(values)`：保存表单后执行 `登录URL` 中的 `login(result)`（首参 `result` 为非空表单 Map，脚本也可直接用 `result.get(...)` 读取）。返回布尔 `false` 时保留登录页供用户修改；执行过程中脚本调用了 `java.reLoginView()` 时不关闭登录页，而是在脚本结束并回包后重新生成 `<useweb>` 刷新页面（适用于“仅填源作者后解锁”场景）；其余返回（含无返回值）视为登录完成并关闭登录界面。
> - 点击原生工具栏 ✓ 与页面 `submit(values)` 分开：工具栏 ✓ 会先收集页面带 `name` 属性的 `input` / `select` / `textarea` 当前值合并进全局 `result`，再调用**无参** `login()`（`b === undefined` 分支，与原生登录弹窗右上角 ✓ 一致）。脚本正常执行结束后即关闭当前登录界面，不以返回 `false` 或 `reLoginView()` 请求阻止关闭；表单保存失败、缺少登录脚本、脚本报错或超时仍保留页面。关闭只表示结束当前确认流程，不代表账号已登录。
> - `loginUI.close()`：关闭登录界面并结束 `SourceLoginActivity`。
>
> 注意：若登录页的自定义脚本依赖 `loginUrl` 中的函数（如 `alWebAction`）或 `jsLib` 中的公共函数，会话脚本作用域已同时加载二者；使用网页 `loginUI.submit` 时，建议脚本在登录失败时显式 `return false`；网页提交或自定义动作需要重绘整个网页时调用 `java.reLoginView()`。

```js
// loginUi 示例：@js: 生成 <useweb> HTML（需保证登录URL已配置 doWebLogin 和 login 函数）
// '<useweb><!DOCTYPE html><html><head><meta charset="utf-8"></head><body>' +
// '<input id="u" name="账号" placeholder="账号"><input id="p" name="密码" type="password" placeholder="密码">' +
// '<button onclick="doLogin()">登录</button><script>' +
// 'function doLogin(){ var f={账号:document.getElementById("u").value, 密码:document.getElementById("p").value}; ' +
// 'loginUI.setData(f).then(function(){ return loginUI.action("doWebLogin", f); }); }' +
// '</script></body></html></useweb>'

// 登录URL 中配合实现：
// function doWebLogin(values) {
//     var account = String(result.get('账号') || '');
//     java.toast('正在登录 ' + account);
//     java.upLoginData({'status': '登录中'});
// }
```

- 登录URL

> 可填写登录链接或者实现登录UI的登录逻辑的JavaScript\
> 变量`isLongClick`为true时表示为按钮长按点击

```
示范填写
function login() {
    java.log("模拟登录请求");
    java.log(source.getLoginInfoMap());
}
function getVerificationCode() {
    java.log("登录UI按钮：获取到手机号码"+result.get("telephone"))
}

登录按钮函数获取登录信息
result.get("telephone")
login函数获取登录信息
source.getLoginInfo()
source.getLoginInfoMap().get("telephone")
source登录相关方法,可在js内通过source.调用,可以参考阿里云语音登录
login()
getHeaderMap(hasLoginHeader: Boolean = false)
getLoginHeader(): String?
getLoginHeaderMap(): Map<String, String>?
putLoginHeader(header: String)
removeLoginHeader()
setVariable(variable: String?)
getVariable(): String?
AnalyzeUrl相关函数,js中通过java.调用
initUrl() //重新解析url,可以用于登录检测js登录后重新解析url重新访问
getHeaderMap().putAll(source.getHeaderMap(true)) //重新设置登录头
getStrResponse( jsStr: String? = null, sourceRegex: String? = null) //返回访问结果,文本类型,书源内部重新登录后可调用此方法重新返回结果
getResponse(): Response //返回访问结果,网络朗读引擎采用的是这个,调用登录后在调用这方法可以重新访问,参考阿里云登录检测
```

- 发现url格式

> 对比登录ui，name换成了title，url用来打开发现页面，其余相同\
> 额外的变量[infoMap](https://github.com/Luoyacheng/legado/blob/main/app/src/main/java/io/legado/app/utils/InfoMap.kt)可读取按钮的切换值

```js
//读取值
var input = infoMap["关键词"];
//修改值
infoMap["关键词"] = "系统";
//替换infoMap
infoMap.set({ 键: "值" });
//保存infoMap
infoMap.save();
```

```
//所有按钮类型："url"、"text"、"button"、"toggle"、"select"
规则填写示范
[
  {
    "title": "xxx",
    "url": "",
    "style": {
      "layout_flexGrow": 0,
      "layout_flexShrink": 1,
      "layout_alignSelf": "auto",
      "layout_flexBasisPercent": -1,
      "layout_wrapBefore": false
    }
  },
  {
    "title": "关键词",
    "type": "text"
  }
]
```

- 请求头,支持http代理,socks4 socks5代理设置

> 注意请求头的key是区分大小写的\
> 正确格式 User-Agent Referer\
> 错误格式 user-agent referer

```
socks5代理    不支持需要验证的socks5代理
{ "proxy":"socks5://127.0.0.1:1080" }
http代理
{ "proxy":"http://127.0.0.1:1080" }
支持http代理服务器验证
{ "proxy":"http://127.0.0.1:1080@用户名@密码" }
注意:这些请求头是无意义的,会被忽略掉
```

- url添加js参数,解析url时执行,可在访问url时处理url,例

```
https://www.baidu.com,{"js":"java.headerMap.put('xxx', 'yyy')"}
https://www.baidu.com,{"js":"java.url=java.url+'yyyy'"}
```

- url添加bodyJs参数,对访问结果进行二次js处理,例

```
https://www.baidu.com,{"bodyJs":"if(result)'这里的文本作为访问返回的响应体body'else result"}
```

- url添加dnsIp参数,解析url时执行,强制指定链接访问的ip地址,例

```
https://dns.google,{"dnsIp":"8.8.8.8"}
```

- 地址选项 `method` 支持 `GET`、`POST`、`PUT`、`HEAD`，不区分大小写。`PUT` 可提交表单或 JSON；指定 `Content-Type` 时按该类型发送原始正文。开启 WebView 时先发出 PUT，再渲染返回的页面；没有响应正文时直接返回原响应，不再发起 GET。例如：

```text
https://example.org/progress,{"method":"PUT","body":"page=3"}
```

- 有声书地址可返回内联 m3u8 清单，使用 `data:application/vnd.apple.mpegurl;base64,` 加 Base64 内容，或 `data:application/vnd.apple.mpegurl,` 加百分号编码的清单。首行必须是 `#EXTM3U`，分片、子清单等请使用绝对地址。

- 增加js方法，用于重定向拦截
  - `java.get(urlStr: String, headers: Map<String, String>)`
  - `java.post(urlStr: String, body: String, headers: Map<String, String>)`
- 对于搜索重定向的源，可以使用此方法获得重定向后的url

```
(()=>{
  if(page==1){
    let url='https://www.yooread.net/e/search/index.php,'+JSON.stringify({
    "method":"POST",
    "body":"show=title&tempid=1&keyboard="+key
    });
    return source.put('surl',String(java.connect(url).raw().request().url()));
  } else {
    return source.get('surl')+'&page='+(page-1)
  }
})()
或者
(()=>{
  let base='https://www.yooread.net/e/search/';
  if(page==1){
    let url=base+'index.php';
    let body='show=title&tempid=1&keyboard='+key;
    return base+source.put('surl',java.post(url,body,{}).header("Location"));
  } else {
    return base+source.get('surl')+'&page='+(page-1);
  }
})()
```

- 图片链接支持修改headers

```
let options = {
"headers": {"User-Agent": "xxxx","Referrer":baseUrl,"Cookie":"aaa=vbbb;"}
};
'<img src="'+src+","+JSON.stringify(options)+'">'
```

- 字体解析使用

> 使用方法,在正文替换规则中使用,原理根据f1字体的字形数据到f2中查找字形对应的编码

```
<js>
(function(){
  var b64=String(src).match(/ttf;base64,([^\)]+)/);
  if(b64){
    var f1 = java.queryTTF(b64[1]);
    var f2 = java.queryTTF("https://alanskycn.gitee.io/teachme/assets/font/Source Han Sans CN Regular.ttf");
    // return java.replaceFont(result, f1, f2);
    return java.replaceFont(result, f1, f2, true); // 过滤掉f1中不存在的字形
  }
  return result;
})()
</js>
```

- 字内容规则

> 书籍为文本时，获取的内容会拼接到正文后面。\
> 书籍为音频时，获取的内容作为歌词显示。\
> 书籍为视频时，获取的内容作为弹幕文本来加载。

- 购买操作

> 可直接填写链接或者JavaScript，如果执行结果是网络链接将会自动打开浏览器,js返回true自动刷新目录和当前章节

- 回调操作

> 先启用事件监听按钮，然后软件触发事件时会执行回调规则的js代码。\
> 可空字符串变量`result`的值为事件对应内容。\
> 字符串变量`event`的值对应事件名称，目前的事件有

```js
"clickBookName"; //点击详情页书名
"longClickBookName"; //长按详情页书名
"clickAuthor"; //点击详情页作者
"longClickAuthor"; //长按详情页作者
"clickCustomButton"; //点击书源自定义按钮
"longClickCustomButton"; //长按书源自定义按钮（只存在小说的正文界面）
"clickShareBook"; //点击详情页分享按钮
"clickClearCache"; //点击详情页清理缓存按钮
"clickCopyBookUrl"; //点击详情页拷贝书籍URl按钮
"clickCopyTocUrl"; //点击详情页拷贝目录URl按钮
"clickCopyPlayUrl"; //音频、视频界面点击拷贝播放URL按钮
"clickBookLabel"; //点击详情页标签
"longClickBookLabel"; //长按详情页标签
//上面的事件回调执行结果返回true会消费事件，原本的软件操作不会再执行

//下面的事件无法被回调结果消费
"addBookShelf"; //添加到书架
"delBookShelf"; //移除书架
"saveRead"; //保存阅读进度
"startRead"; //开始阅读
"endRead"; //结束阅读
"startShelfRefresh"; //开始书架刷新
"endShelfRefresh"; //结束书架刷新
```

- 图片解密

> 适用于图片需要二次解密的情况，直接填写JavaScript，返回解密后的`ByteArray`\
> 部分变量说明：java（仅支持[js扩展类](https://github.com/gedoor/legado/blob/master/app/src/main/java/io/legado/app/help/JsExtensions.kt)），result为待解密图片的`ByteArray`，src为图片链接

```js
java.createSymmetricCrypto("AES/CBC/PKCS5Padding", key, iv).decrypt(result);
```

```js
function decodeImage(data, key) {
  var input = new Packages.java.io.ByteArrayInputStream(data);
  var out = new Packages.java.io.ByteArrayOutputStream();
  var byte;
  while ((byte = input.read()) != -1) {
    out.write(byte ^ key);
  }
  return out.toByteArray();
}

decodeImage(result, key);
```

- 封面解密

> 同图片解密 其中result为待解密封面的`inputStream`

```js
java.createSymmetricCrypto("AES/CBC/PKCS5Padding", key, iv).decrypt(result);
```

```js
function decodeImage(data, key) {
  var out = new Packages.java.io.ByteArrayOutputStream();
  var byte;
  while ((byte = data.read()) != -1) {
    out.write(byte ^ key);
  }
  return out.toByteArray();
}

decodeImage(result, key);
```

- 网页JS

> `window.close()` 关闭浏览器界面\
> `screen.orientation.lock()` 全屏后可控制屏幕方向\
> lock参数"landscape"->横屏且受重力控制正反、"landscape-primary"->正向横屏、"landscape-secondary"->反向横屏

> 本地html中的额外支持的js函数

> 异步执行阅读函数，并返回字符串结果

```js
window
  .run("java.toast('执行成功');'成功'")
  .then((r) => alert(r))
  .catch((e) => alert("执行出错:" + e));
```

- 图片链接控制样式

> 在书源正文\
> 图片链接含有"click"键时，图片被点击就会执行\
> 点击图片执行js键为兼容性保留,需要用户主动开启兼容设置，或者手动刷新图片
> js字段只用来输出返回新的图片链接，click字段用于执行点击操作。二者作用区分开来

```js
//建议使用
var url = `https://www.baidu.com/img/flexible/logo/pc/result.png,{"click": "java.toast('这是'+book.name+'正文的图被点击了');"}`;
result = `<img src = "${url}">`;
```

```js
//不建议使用
var url = `https://www.baidu.com/img/flexible/logo/pc/result.png,{"js": "if (book) java.toast('这是'+book.name+'正文的图被点击了');result", "style": "TEXT"}`;
result = `<img src = "${url}">`;
```

> "width"键值控制图片宽度\
> 键值为数字时为像素宽度，带`%`时为最大宽度百分比

> "style"键值控制单个图片的样式\
> 目前支持"text"、"full"、"single"、"left"、"right"\
> 在书源正文样式为大写"TEXT"时，占1.5个字符位(text样式宽度与汉字保持一致，不受width控制)

```
<img src = "https://du.com/result.png,{'style': 'center','width':'50%'}">
<img src = "https://du.com/result.png,{'style': 'right','width':'300'}">
<img src = "data:image/svg+xml;base64,QQ,{'style': 'left','width':'100%'}">
```

- 详情页html

> 书籍详情页支持轻度显示html字符串样式（同字典规则）\
> 获取到的简介字符串需要用`<usehtml></usehtml>`包裹起来才能识别\
> 按钮文本需要含有@onclick:执行内容才能被识别

> 简介规则直接填整段 usehtml 字面量会被当成 CSS 选择器解析，结果为空。\
> 需要用 `@js:` 前缀 + 反引号包成模板字符串，让分析器走 JS 模式返回完整字符串：

```
@js:`<usehtml><button>点击跳转@onclick:java.toast("按钮被点击")</button></usehtml>`
```

```xml
<usehtml>
<p style="text-align:end">右对齐文本</p>
<button>点我@onclick:java.toast("Hello World")</button>
</usehtml>
```

> 支持Markdown语法，需要用`<md></md>`包裹起来\
> 支持使用浏览器渲染，需要用`<useweb></useweb>`包裹起来

```
@js:`
<md>
# 简介标题

这是 **加粗**、*斜体*、[链接](https://example.com)

- 列表项 1
- 列表项 2

\`\`\`
代码块
\`\`\`
</md>
`
```

> `useweb` 页面会自动注入当前源的 `jsLib`、`java`、`source`、`cache`。\
> 书籍详情页的 `<useweb>` 简介可用 `globalCache` 访问原来的全局 `cache`。有有效书源标识时，`sourceCache` 按书源读写，同名键与全局缓存互不覆盖。\
> 因此可以直接在 `jsLib` 中定义函数，再在 `<useweb>` 页面里调用。\
> 适合做发现页按钮、跳转、提示、局部交互等简单页面逻辑。

> 在 `<useweb>` 页面脚本中可直接使用注入的 `java`、`source`、`cache`。\
> 按钮点击直接调用页面或 `jsLib` 中的函数即可，例如 `<button onclick="set()">刷新</button>`。

```html
<useweb>
  <div style="padding:12px">
    <br />
    <button onclick="set()">刷新</button>
  </div>
</useweb>
```

> `useweb` 内联页面只有同步函数（`java.ajax()`、`java.get()` 等），没有 `ajaxAwait` 这类异步桥。\
> 需要异步请求能力时，用 `java.showBrowser(url, html, preloadJs, config)` 弹出底部 WebView 对话框：\
> `url` 为加载内容的基础地址，`html` 为要加载的页面内容，`preloadJs`、`config` 可选。\
> 传入 `preloadJs` 时对话框内会注入完整 JS 桥，可直接使用 `ajaxAwait`、`getAwait`、`run` 等异步函数；\
> 不传 `preloadJs` 时对话框内只有与内联页面相同的同步函数。

- 发现页 useweb

> 新旧版发现均支持直接填写 `<useweb>...</useweb>`，也可以用 `@js:` 或 `<js>...</js>` 返回网页字符串。JSON 分类用 `type: "html"`，网页可放在 `url`、`title` 或由 `viewName` 脚本返回。新版发现中，纯网页源独占内容区；同时有普通分类时，网页显示在书单上方。\
> 这种写法适合把多个排行、专区、标签筛选做成一个自定义发现入口页。\
> 普通分类列表建议直接写发现 url 或发现 url JSON，会更简单。

> `<useweb>` 只是入口页面；按钮打开的列表仍然使用本书源的发现规则解析，所以列表规则、书名、作者、封面、详情页规则照常填写。\
> 按钮通常调用 `java.open("explore", url, title)`：`explore` 表示打开发现列表，`url` 是要解析的列表地址，`title` 是打开后的页面标题。\
> 列表地址需要分页时保留 `{{page}}` 占位。也可以传入 `?page=7` 之类的数字查询参数，从第 7 页开始，后续由原生列表翻页。路径里的固定数字不会自动改写。\
> 网页注入 `java`、`source`、`cache` 和当前源的 `jsLib`。发现网页和生成分类的脚本还可使用 `globalCache`（原有全局 `cache`）与 `sourceCache`（按书源区分）。例如 `sourceCache.put("filter", "热门")`、`sourceCache.get("filter")`；仅需进程内记忆时使用 `putMemory`、`getFromMemory`。网页自身的 `window.page` 与原生书单的 `{{page}}` 分开管理。

> 模板：填入`发现地址规则（url）`，修改 `items` 中的标题和地址即可。

```js
<js>
//模板仅供参考剩下的自己摸索
//可以调用阅读函数
var base = ""
//网页source.key
var items = [
  ["全部", "/{{page}}"],
  ["最新", "/{{page}}"],
  ["热门", "/{{page}}"],
  ["推荐", "/{{page}}"]
];
// 地址里的 {{page}} 留给原生书单，每次翻页时自动代入
var html = `
<useweb>
<!doctype html>
<html>
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <style>
    body { margin: 0; padding: 12px; background: transparent; }
    .grid { display: flex; flex-wrap: wrap; gap: 8px; }
    button {
      flex: 1 0 calc(25% - 8px);
      min-width: 72px;
      padding: 10px 8px;
      border: 0;
      border-radius: 8px;
      background: #3498db;
      color: white;
      font-size: 13px;
      font-weight: 500;
    }
  </style>
</head>
<body>
  <div class="grid" id="grid"></div>
  <script>
    var baseUrl = "${base}";
    var items = ${JSON.stringify(items)};
    function openExplore(path, title) {
      var url = path; // 保留 {{page}}，交给原生书单按请求页码替换
      if (!/^https?:\\/\\//.test(url)) {
        url = baseUrl + url;
      }
      java.open("explore", url, title);
    }

    var grid = document.getElementById("grid");
    items.forEach(function(item) {
      var button = document.createElement("button");
      button.textContent = item[0];
      button.onclick = function() {
        openExplore(item[1], item[0]);
      };
      grid.appendChild(button);
    });
  </script>
</body>
</html>
</useweb>`;
html;
</js>
```

---

## URL 规则的本地调试

书源/订阅源调试界面开启「本地调试」后，URL 规则（searchUrl 等）立即在本地执行：`@js:`、`<js></js>`、`{{key}}/{{page}}` 替换与 URL 选项（method/headers/body 等）解析照常进行，但不再按结果发起网络请求：

- 结果是网址（`http(s)://`、`data:`、`/` 开头）→ 把算出的请求打进调试日志，以空内容继续跑解析规则（纯 JS 规则照常执行，依赖网页内容的规则解析结果为空）
- 其余结果视为内容（JSON/HTML/文本）→ 直接交给后续解析规则；规则内部 `java.ajax()` 等取内容调用照常联网

判定先按 `,{...}` 切掉尾部 URL 选项段，再按前缀启发式，极端写法可能误判。
