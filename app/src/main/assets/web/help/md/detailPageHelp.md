# 详情页管理帮助

「我的 → 主题设置 → 界面管理 → 详情页管理」用于自定义书籍详情页的界面。
默认使用 **经典**，第二项为 **MD3版**。已有的模板选择不会因排序改变。内置两种原生布局和四种 HTML 风格，可复制后编辑。模板全局生效，预览不会应用模板。详情页模板单独保存，不随主题包导入导出。

---

## 两种模板类型

| 类型 | 说明 |
|------|------|
| 组件模板 | 「经典」与「MD3版」，按信息项显隐/顺序与字号调整 |
| HTML 模板 | 一段完整的 HTML 文档（含内联 CSS/JS），由 WebView 整页渲染，可自定义任意 UI 与布局 |

「经典」和「MD3版」不可删除。四种内置 HTML 风格可以删除。所有内置模板都需先「复制」再编辑或改名。

## 内置模板

| 模板 | 类型 | 说明 |
|------|------|------|
| 经典（默认） | 组件 | 居中封面、弧形背景、纵向信息行和底部双按钮 |
| MD3版 | 组件 | 左侧封面、横滚标签、四格操作、章节摘要与悬浮阅读按钮 |
| 动漫风 | HTML | 粉紫渐变、圆角卡片、漫画对话框简介、悬浮胶囊按钮 |
| 报纸风 | HTML | 米黄纸张、衬线报头、双栏档案、首字下沉正文 |
| 杂志风 | HTML | 大字刊头、封面主角区、编号信息网格、引语卡片 |
| 霓虹风 | HTML | 暗色背景、霓虹描边发光、终端窗口简介 |

## 管理操作

- **应用**：卡片上直接点「应用」，详情页实时切换。
- **预览**：卡片上的「预览」按钮以当前模板打开一本书的详情页预览（取书架最近阅读的书，书架为空时用示例书），不会改变已应用的模板。预览仅供查看，禁用原生操作和书源脚本，原生简介按纯文本显示。
- **新建**：底部「新建」选择底稿——选「空白模板」得到基础 HTML 骨架；选某个 HTML 模板进入编辑器并预填其代码；选组件模板则沿用组件编辑（显隐/调序/字号）。
- **编辑**：HTML 模板进入代码编辑器（模板名称 + HTML 代码）；组件模板进入信息项与字号编辑对话框。
- **复制**：以现有模板为底稿另存一份用户模板（复制内置 HTML 模板时会把内置代码复制到副本，可自由修改）。
- **删除**：点卡片的「更多 → 删除」，或长按卡片多选删除。删除动漫风、报纸风、杂志风或霓虹风后，该风格不再出现在列表和新建底稿中，不影响已复制的副本。删除正在使用的模板时，详情页自动切回「经典」。
- 重名模板会被拦截，保存前请改用不同名称。

---

## 备份与恢复

在「我的 → 备份与恢复 → 备份选择器 → 配置」中，可为本地和 WebDAV 分别勾选「详情页模板」。备份包含自定义模板的排版和 HTML 代码、当前使用的模板，以及已删除的内置风格记录。内置模板本体由应用提供，不随备份重复保存。只恢复可信来源的 HTML 模板。

- **合并**：本机未保存过模板配置时，直接采用备份。已有配置时保留本机的当前模板和内置风格选择，只补充自定义模板；同名同内容不重复添加，同名不同内容会加编号另存。
- **覆盖**：按备份还原整套模板配置，包括当前模板和内置风格删除记录，本机独有的自定义模板会被移除。
- 没勾选恢复此项，或旧备份没有此项时，不改变本机模板。

## 编辑原生模板

- **经典**：竖屏可调整封面、书名、分类、作者、书源、最新章节、分组、标签、目录、阅读时长、简介、作者其他作品共十二项。横屏左侧封面固定在信息上方，右侧简介独立滚动，不显示作者其他作品。底部书架和阅读按钮固定。
- **MD3版**：复制后可调整封面宽度或隐藏封面，选择是否允许跟随封面取色。书名、作者和书源可在信息列内调序；标签、分组和分类共用一条横滚栏。书架、目录、分组（长按设置标签）、换源按钮可以分别隐藏和调序。
- 快捷操作栏、章节摘要、简介、作者其他作品可以在正文区内调序。摘要内可以开关、排序目录标题、最新章节与进度，阅读时长跟随进度行，关闭进度时可单独显示。悬浮阅读按钮保留。
- 三档字号分别控制书名、信息与文字简介，网页简介内部样式由网页决定。灰色箭头表示不能再移动或不能跨区。标签、阅读时长、作者其他作品等还受全局开关与书籍状态限制。跟随封面取色需要全局开关开启且封面可见，墨水屏不启用。

## HTML 模板编写指南

模板是一份完整的 HTML 文档，请使用内联 CSS 和 JS、HTTPS 图片或图片数据地址。仅使用自己信任的模板。模板不能读取本地文件、书源变量或调用书源的通用脚本接口。渲染时宿主会自动注入以下能力。

### 1. 数据：`window.bookData` 与 `{{占位符}}`

初始化时 `window.bookData` 即为当前书籍的数据对象（`<head>` 内脚本执行前已注入，body 脚本可直接读取），同时模板里的
`{{key}}` 会被替换为对应字段的纯文本（一律 HTML 转义，因此 `{{introHtml}}` 得到的是转义文本；需要原始 HTML 时在 JS 中读取 `bookData.introHtml`），适合写静态骨架。

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | 字符串 | 书名 |
| `author` | 字符串 | 作者 |
| `originalName` | 字符串 | 原名（预留，当前为空串） |
| `intro` | 字符串 | 简介纯文本（三种标记格式均已转为纯文本，可直接显示） |
| `introType` | 字符串 | 简介格式：`text` / `usehtml` / `md` / `useweb` |
| `introHtml` | 字符串 | `<usehtml>` 简介清理后的 HTML，模板可用 `innerHTML` 直接渲染 |
| `introWebHtml` | 字符串 | `<useweb>` 简介清理后的静态内容，模板用 `<iframe srcdoc>` 渲染 |
| `kinds` | 数组 | 分类标签条内容 |
| `latestChapter` | 字符串 | 最新章节标题 |
| `durChapterTitle` | 字符串 | 当前阅读章节标题（未读为空） |
| `durChapterIndex` | 数字 | 当前阅读章节序号 |
| `totalChapters` | 数字 | 目录章节数（未知为 0） |
| `groupName` | 字符串 | 分组名 |
| `tags` | 数组 | 自定义标签 |
| `readRecordText` | 字符串 | 阅读时长摘要文案 |
| `showAuthorWorks` | 布尔 | 是否显示「作者其他作品」区（设置开关 + 非本地书 + 作者非空） |
| `authorWorks` | 数组 | 作者其他作品列表（`name`/`author`/`coverUrl`/`intro`/`bookUrl`/`origin`/`originName`/`latestChapterTitle`） |
| `authorWorksState` | 字符串 | 作者其他作品加载状态：`idle`/`loading`/`success`/`empty`/`error` |
| `inBookshelf` | 布尔 | 是否已加入书架 |
| `isLocal` / `isAudio` / `isVideo` / `isImage` | 布尔 | 书籍类型 |
| `bookUrl` / `tocUrl` | 字符串 | 书籍地址 / 目录地址（仅网络地址） |
| `sourceName` | 字符串 | 书源名 |
| `coverUrl` | 字符串 | 远程封面地址 |
| `coverPath` | 字符串 | 仅当前页面有效的封面地址，直接赋给 `img.src`，不要添加协议前缀 |
| `showTags` / `showReadRecord` | 布尔 | 是否显示标签行 / 阅读时长 |
| `isNight` | 布尔 | 当前是否夜间模式 |

数据变化（刷新、加入书架、改分组/标签/换封面等）后，宿主会先更新 `window.bookData`，再调用
`window.onBookDataChanged(newData)`（如模板定义了该函数，回调内抛错不影响数据落地），可在此重新渲染局部或整页。

### 2. 交互：`AppBookInfo` JS 桥

正常详情页中，模板按钮在用户触摸后可触发一次原生操作。预览不注入此桥：

| 方法 | 作用 |
|------|------|
| `AppBookInfo.startRead()` | 开始/继续阅读 |
| `AppBookInfo.toggleShelf()` | 加入/移出书架 |
| `AppBookInfo.changeSource()` | 换源 |
| `AppBookInfo.openToc()` | 打开目录 |
| `AppBookInfo.changeGroup()` | 设置分组 |
| `AppBookInfo.setTag()` | 设置标签 |
| `AppBookInfo.openReadRecord()` | 查看阅读记录 |
| `AppBookInfo.searchName()` | 按书名搜索 |
| `AppBookInfo.searchAuthor()` | 按作者搜索 |
| `AppBookInfo.changeCover()` | 更换封面 |
| `AppBookInfo.showCover()` | 查看封面大图 |
| `AppBookInfo.refresh()` | 刷新书籍信息 |
| `AppBookInfo.searchAuthorWorks()` | 搜索作者其他作品（结果经 `onBookDataChanged` 更新 `authorWorks`） |
| `AppBookInfo.openAuthorWork(index)` | 打开 `bookData.authorWorks[index]` 对应书籍的详情页 |
| `AppBookInfo.openMenu()` | 弹出原生顶部菜单（分享/编辑/缓存等） |
| `AppBookInfo.onButtonClick(name, click)` | 仅限当前原始 `<usehtml>` 简介中声明的按钮。可传其名称与 `data-detail-button` 引用，或匹配原声明的回调内容；不执行模板自定脚本 |
| `AppBookInfo.toast(msg)` | 显示系统 Toast |

示例：`<button onclick="AppBookInfo.startRead()">开始阅读</button>`

### 2.5 简介的三种格式

- 纯文本 / `<md>`：直接显示 `bookData.intro`；
- `<usehtml>`：把 `bookData.introHtml` 写入简介容器的 `innerHTML`（记得为容器加 `.intro` 的富文本样式，`img{max-width:100%}`）；
- `<useweb>`：用 `<iframe>` 的 `srcdoc` 承载 `bookData.introWebHtml`，仅显示静态内容。依赖书源脚本、缓存或原生接口的动态简介请切换到「MD3版」或「经典」。

参考内置模板（动漫风等）的 `renderIntro` 实现。

### 3. 主题色：CSS 变量

文档中可直接使用宿主主题色（在详情页装配时取值；日夜主题切换后重新进入页面即更新）：

```css
body { background: var(--app-background); color: var(--app-text); }
```

可用变量：`--app-primary`、`--app-accent`、`--app-background`、
`--app-surface`、`--app-text`、`--app-text-secondary`。
风格化模板（动漫/报纸等）也可以完全使用自己的配色而忽略这些变量。

### 4. 最小示例

```html
<!DOCTYPE html>
<html><head><meta charset="utf-8">
<style>body{margin:16px;background:var(--app-background);color:var(--app-text)}</style>
</head><body>
  <img id="cover" width="110">
  <h2>{{name}}</h2>
  <p>{{author}}</p>
  <div id="intro"></div>
  <button onclick="AppBookInfo.startRead()">阅读</button>
  <script>
    var b = window.bookData;
    if (b.coverPath) document.getElementById('cover').src = b.coverPath;
    document.getElementById('intro').textContent = b.intro;
    window.onBookDataChanged = function (d) { /* 数据更新后重绘 */ };
  </script>
</body></html>
```

提示：模板渲染异常（装配失败、主文档加载失败、WebView 渲染进程崩溃）或 HTML 为空时，详情页会回退到「经典」模板并给出提示（仅影响当次显示，不改动激活配置）。
顶部标题栏由系统保留（菜单、返回等仍然可用），模板负责标题栏以下整页区域。
