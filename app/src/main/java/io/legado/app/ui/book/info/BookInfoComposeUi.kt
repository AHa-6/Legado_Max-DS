package io.legado.app.ui.book.info

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.fadingEdge
import io.legado.app.ui.widget.components.AppBookCover
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.utils.formatReadDuration

/**
 * 书籍详情页（Compose 版）的版式层。
 *
 * ## 与 md3 参考版的关系
 * 版式（几何与层次）参考 `HapeLee/legado-with-MD3` 的 `BookInfoHeader` / `BookInfoActions` /
 * `BookInfoSummary`：封面左置 + 右侧书名/作者/来源、其下标签行与分类行、四宫格动作卡、
 * 摘要块。**代码不复用**，原因是实测出的三处硬不兼容：
 * 1. md3 全程用 `LegadoTheme.colorScheme` / `.typography`（object 访问器），而 max 的
 *    `LegadoTheme` 只是个 Composable 函数，没有这些访问器 —— 这里一律用 `MaterialTheme`；
 * 2. md3 的 `TextCard` 带 `onClick`，max 的 `TextCard` 没有该参数 —— 可点标签改用 `Surface`；
 * 3. md3 依赖 Miuix（`top.yukonga.miuix.kmp`）、coil3、`kotlinx.collections.immutable`、
 *    `org.koin.compose`，max 都没有，引入等于给详情页塞三套新依赖。
 *
 * ## 与 md3 的刻意差异
 * - 封面比例不自适应：md3 通过 `onImageAspectRatio` 回调 + `cachedCoverAspectRatio` 缓存按
 *   真实宽高比算高度（112dp 宽，clamp 到 124.4~218.3dp）。max 的 `AppBookCover` 没有该回调，
 *   故这里用默认比例 5:7（112×157dp）。要自适应需先给 `AppBookCover` 加回调，属后续项。
 * - 可点标签高度抬到 48dp：md3 的胶囊约 36dp，但 UI-ARCHITECTURE.md §15.3 是可点击区域
 *   ≥48×48dp 的硬卡项，且「48dp 下限优先于视觉紧凑」，因此这里用 `heightIn(min = 48.dp)`。
 * - 摘要不显示「已读 x/y 章」：md3 用的 `read_chapter_total` / `read_chapter_index` /
 *   `is_unread` 三个字符串在 max 的资源里不存在，改用 max 已有的 `all_chapter_num`。
 * - 阅读时长：md3 放在动作区第四格（点开出阅读记录 Sheet）。max 已有独立的
 *   `BookReadRecordActivity`，且阅读时长是「累计值」而非入口，故这里放到书名区作者行下方，
 *   以次要色小字显示，点击仍进阅读记录页 —— 详情页少占一格，信息却不丢。
 *
 * 本文件只含版式与状态载体，不含宿主 Activity / ViewModel 接线，接入分两步走以避免
 * 一次改动过大导致详情页整体不可用。
 */

// ── 版式常量（对齐 md3 的封面几何）────────────────────────────────

/**
 * 详情页封面宽度，取 md3 的 `BOOK_INFO_COVER_WIDTH_DP`
 */
private val BookInfoCoverWidth: Dp = 112.dp

/**
 * md3 的 `BOOK_INFO_COVER_DEFAULT_ASPECT_RATIO`：5:7。
 *
 * 未拿到真实封面比例时的兜底比例；112dp 宽对应该比例约 156.8dp 高，
 * 与旧实现写死的 157dp 等价（[bookInfoCoverHeightDp] 直接算出来，不需要再存常量）。
 */
private const val BookInfoCoverDefaultAspectRatio: Float = 5f / 7f

/**
 * 按真实宽高比算封面高度，照抄 md3 的 `bookInfoCoverHeightDp`。
 *
 * md3 的 clamp 上下限是从搜索列表的 80~140dp 按 72→112 宽度等比换算而来：
 * 同一张封面在列表与详情页即使同时触底 clamp，两端宽高比仍一致，共享元素转场飞行中
 * 不会出现比例形变。本仓没有共享元素转场，但保留同一套 clamp 值可以让详情页封面
 * 尺寸与 md3 逐值相同（用户「照抄 md3」的硬要求）。
 *
 * @param aspectRatio 真实封面的 width / height；非法值回落到 5:7
 */
private fun bookInfoCoverHeightDp(aspectRatio: Float): Dp {
    val safeAspectRatio = if (aspectRatio.isFinite() && aspectRatio > 0f) {
        aspectRatio
    } else {
        BookInfoCoverDefaultAspectRatio
    }
    val minHeight = 80f * BookInfoCoverWidth.value / 72f
    val maxHeight = 140f * BookInfoCoverWidth.value / 72f
    return (BookInfoCoverWidth.value / safeAspectRatio).coerceIn(minHeight, maxHeight).dp
}

/** 封面圆角：md3 详情页封面是直角卡片，max 沿用自身的封面圆角档位保持全局一致 */
private val BookInfoCoverCornerRadius: Dp = AppDimens.bookCoverCornerRadius

/** 摘要区左右内边距，对齐 md3 `BookInfoSummary` 的 16dp */
private val BookInfoHorizontalPadding: Dp = 16.dp
/**
 * 头部底部的留白。
 *
 * 弧形装饰已整体移除（见 activity_book_info.xml 注释），这里不再需要给弧条让位，
 * 只留 8dp 与下方内容自然衔接 —— 颜色过渡由头部自身的整幅渐变负责（见
 * [BookInfoHeaderWithBackdrop]），没有形状参与，也就不存在弧顶错位与实心块遮挡。
 */
private val BookInfoHeaderBottomPadding: Dp = 8.dp

/**
 * 标签胶囊的纵向内边距。
 *
 * 参考图（md3）里胶囊高约 40dp、文字 15~16sp，左右留白明显大于上下。
 * 36dp = 8dp×2 + 20dp 行高，是「一眼能看清、又不把头部撑高」的折中。
 */
private val BookInfoTagVerticalPadding: Dp = 8.dp

/** 标签胶囊的横向内边距：参考图约 16dp，比旧实现的 10dp 更舒展 */
private val BookInfoTagHorizontalPadding: Dp = 14.dp

/** 标签胶囊的可点高度下限：胶囊本体 36dp，点击热区补到 44dp，不外扩视觉尺寸 */
private val BookInfoTagMinTouchHeight: Dp = 44.dp

/**
 * 动作卡固定高度。
 *
 * md3 的 `BookInfoActionCard`：`padding(horizontal = 8.dp, vertical = 12.dp)` +
 * 24dp 图标 + 4dp 间距 + 单行 bodySmall（16dp 行高）≈ 68dp。取 72dp 让两字/三字
 * 按钮都有均匀的上下呼吸，同时比上一轮「两行文字撑出来的 ~84dp」矮一档。
 */
private val BookInfoActionCardHeight: Dp = 72.dp

/**
 * 悬浮阅读按钮（FAB）四周的留白。
 *
 * md3 的 FAB 由 `Scaffold` 的 `floatingActionButton` 槽位自动摆放，四周间距取
 * Material 默认（16dp）；本仓 `AppScaffold` 没有 FAB 槽位，改为把 FAB 放进
 * `activity_book_info.xml` 的 `fl_action` 容器、右下约束对齐，因此这里手动补上
 * 那 16dp。底部额外的导航栏避让由 Activity 的 `applyNavigationBarPadding` 叠加。
 */
private val BookInfoFabMargin: Dp = 16.dp

/**
 * 头部区的文字颜色。
 *
 * 头部叠在 `bg_book`（模糊封面）之上，蒙层是透明起笔的 md3 曲线渐变
 * （`BookInfoBackdropDrawable`），顶部几乎不盖东西，因此文字一律走主题前景色。
 *
 * 2026-12-01 由 `onBackground` 改为 `onSurface`：md3 的 `BookInfoHeader` 里书名是
 * `AnimatedTextLine(style = headlineSmall, fontWeight = Bold)`，**不传 color**，
 * 取的就是 `onSurface`。本仓 `background` 与 `surface` 在跟封面取色后并不相等
 * （`tintedColorScheme` 刻意只动 surface 一族），用 `onBackground` 会在取色后
 * 与整页底色差半档，正是用户第 5 条「字体颜色问题」的一半。
 * 柔光也一并去掉：md3 头部文字没有任何 shadow，字边干净。
 *
 * 历史：旧实现是固定 `#50000000` 黑遮罩 + 写死白字，浅色主题整页发灰，且遮罩不随主题
 * 变化，只能永远配白字。md3 方向相反（渐变压实 + 主题色文字），本文件已改跟 md3。
 */
private val BookInfoOnBackdrop: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface

/**
 * 头部自身那层渐变（md3 `BookInfoHeader` 的做法）。
 *
 * **必须和页级渐变同时存在**，这不是重复上色：页级渐变（[BookInfoBackdropDrawable]）
 * 按 md3 的 `fillMaxSize()` 铺满整屏、负责「模糊封面 → 内容底色」的整段过渡；
 * 头部这层负责同一段过渡里靠近末端的压实，让头部最后一行落在纯底色上。
 * md3 就是两层叠着来的（`BookInfoBackdrop` 一层 + `BookInfoHeader` 一层），
 * 少一层会让头部末行显得发灰。
 *
 * 两层都从**透明**起步。旧实现是「页级 43% 白 + 头部又从 30% 白起步」，两条曲线起点
 * 不一致，相接处自然出现色阶台阶（用户反馈的「顶栏与详情页的衔接颜色突兀」）；
 * 现在两条都是 md3 的透明起笔，顶部不再有任何「白雾」，模糊封面原样露出。
 *
 */
@Composable
private fun Modifier.bookInfoHeaderFade(
    seed: Color?,
    applySeedOverlay: Boolean,
    weight: Float = 1f,
): Modifier {
    // 末站必须用 surface 而不是 background：下方 `ll_content_bg` 收到的是
    // `BookInfoBody` 回传的 `scheme.surface`（`tintedColorScheme` 故意只动 surface 一族、
    // 不动 background），页级 drawable 的 baseColor 也是它。头部若收口到 background，
    // 三者就在头部底边撞出一条色阶缝——这正是用户反馈过的「衔接突兀」。
    val fadeEnd = MaterialTheme.colorScheme.surface
    // md3 `BookInfo.kt:1275-1285`：头部渐变的中间站是
    // `lerp(colorScheme.surface, seedColor, 0.08f)`，不是纯 surface。
    // 8% 很轻，只在头部中段留下一层极淡的封面色相，作用是让「模糊封面 → 底色」的
    // 过渡不是纯灰阶，跟前 40% 的 seedOverlay 雾衔接得上。
    // 中间站同样按取色权重缩放：否则色板还在淡入时，头部中段已经先吃到 8% 封面色，
    // 与下方正文出现一层短暂的色差（用户第 5 条「字体颜色问题」的同类观感）
    val mid = if (applySeedOverlay && seed != null) {
        lerp(fadeEnd, seed, 0.08f * weight.coerceIn(0f, 1f))
    } else {
        fadeEnd
    }
    return this.background(
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to Color.Transparent,
                0.50f to mid.copy(alpha = 0.5f),
                1f to fadeEnd,
            )
        )
    )
}

/**
 * 详情页 UI 状态载体。
 *
 * 只收 max 侧真实存在的字段，不照搬 md3 的 `BookInfoUiState`：md3 那份含私密书籍、
 * 书架冲突、角色/知识/事件等 max 没有的功能位，带过来只会是永远为默认值的死字段。
 *
 * @param coverPath 展示封面路径（调用方传 `BookCover.getDisplayCover(book)`）
 * @param kinds 分类标签（`book.getKindList()`：字数 + kind 拆分），点击进搜索
 * @param tags max 独有的书籍标签（`BookTagHelper.parse(book.customTag)`），仅展示，编辑在编辑页
 * @param groupNames 分组名（`viewModel.loadGroup` 回调结果），信息行区渲染「分组：xxx」行；
 *   为空/空白时该行落到「未分组」兜底文案。头部不再渲染分组胶囊（避免与信息行重复）
 * @param readTimeMillis 累计阅读时长（毫秒），≤0 时显示「暂无阅读记录」
 * @param showReadRecord 是否显示阅读时长，对应 `AppConfig.enableReadRecord &&
 *   AppConfig.bookInfoShowReadRecord`
 */
data class BookInfoUiState(
    val name: String = "",
    val author: String = "",
    val originName: String = "",
    /**
     * 书源标识（`Book.origin`），**不是**显示名 [originName]。
     *
     * 两个消费方都需要它：
     * 1. 取色 —— 网络封面要带 Referer/Cookie 才拉得到（见 `loadSeedColor`）；
     * 2. 封面解码 —— `AppBookCover` 的 `sourceOrigin` 同理。
     * 缺了它，受保护书源的封面在详情页会取不到图、也取不到色。
     */
    val origin: String? = null,
    val coverPath: String? = null,
    val kinds: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val groupNames: String? = null,
    val inBookshelf: Boolean = false,
    val totalChapterNum: Int = 0,
    /**
     * 当前阅读进度所在章下标（0 起）与章内偏移。
     *
     * 摘要区（[BookInfoSummary]）要按 md3 显示「共 N 章 | 已读至第 M 章」，
     * 判定分三支：两者都为 0 → 未开始；`index + 1 == total` → 已读完；其余 → 第 index + 1 章。
     * 这两个值来自 `Book.durChapterIndex` / `Book.durChapterPos`，由 Activity 在 `showBook`
     * 与 `upLoading` 就绪后写入。
     *
     * 只给摘要区用：目录页/正文的进度判定各有自己的数据源，不要拿这里反推。
     */
    val durChapterIndex: Int = 0,
    val durChapterPos: Int = 0,
    val durChapterTitle: String? = null,
    val latestChapterTitle: String? = null,
    val tocLoading: Boolean = false,
    val tocLoadFailed: Boolean = false,
    val readTimeMillis: Long = 0L,
    val showReadRecord: Boolean = false,
    /**
     * 是否渲染标签行（[BookInfoHeader] 的 `BookInfoTagRow`）。
     *
     * 对应 Activity `upTag` 的可见性判定：`AppConfig.bookInfoShowBookTag && 已入架`。
     * 行显示时即使 [tags] 为空也要渲染（文案落到「未设置标签」），否则用户没有
     * 给无标签书籍设置第一个标签的入口。
     *
     * 注意：这里管的是**头部胶囊**里那行书架标签。分组不在此列 —— 分组已按 md3
     * 并入 [BookInfoHeader] 的分类胶囊行，由 `groupNames` 直接决定，不受本开关控制。
     */
    val showTagRow: Boolean = false,
    /** 本地书：分组行的空分组兜底文案不同（本地未分组 / 未分组），与 `upGroup` 一致 */
    val isLocal: Boolean = false,
    /**
     * 网页文件（`book.isWebFile`）：目录尚未就绪，目录行显示「加载中」而非真实章节名。
     * 对应原 XML 中 `llToc.gone()` + 「下载中...」那一支。
     */
    val isWebFile: Boolean = false,
    /**
     * 是否渲染「作者其他作品」区块（[BookInfoBody]）。
     *
     * 对应 Activity `upAuthorOtherWorksVisibility` 的判定：
     * `AppConfig.bookInfoShowAuthorOtherWorks && !isLocal && 作者名非空`。
     * 这是「整块显不显示」的开关；块内的加载中 / 空 / 失败 / 有数据四态仍由
     * `showAuthorOtherWorks(state)` 直接操作 View，不经过这里。
     */
    val showAuthorOtherWorks: Boolean = false,
)

// ── 头部：封面 + 书名 / 作者 / 来源 + 阅读时长 ─────────────────────

/**
 * 详情页头部带渐变的包装。
 *
 * 渐变分两层，与 md3 一致且分工明确：
 * 1. **页级**（`vw_bg` 的 `BookInfoBackdropDrawable`，Activity 运行时画）：
 *    按 md3 的 `fillMaxSize()` 铺满**整屏**，负责「模糊封面 → 内容底色」的整段过渡；
 * 2. **头部**（[bookInfoHeaderFade]）：同一段里靠近末端的压实，保证头部最后一行落在纯底色上。
 *
 * 2026-11-14 之前的写法是「页级固定 43%→92% 白 + 头部 30%→70%→100% 白」，两条曲线起点
 * 不一致，相接处出现色阶台阶，整页又被均匀的 43% 白蒙住 —— 所以用户看到的是
 * 「衔接突兀」+「额外铺了一层模糊遮罩」，而不是渐变。现在两条都从透明起笔，问题消失。
 *
 * 2026-11-18 用户要求「封面模糊和封面模糊上的那层都照抄 md3」：页级渐变的曲线改用
 * md3 的原值（0 / 0.20 / 0.40 / 0.60 / 0.80 / 1），且不再把曲线归一化到头部底边 ——
 * md3 就是铺满整屏的。头部这一层早在 md3 里也是 `0f → 0.5 → 1f` 三站，本文件的
 * [bookInfoHeaderFade] 与之逐值一致，无需改动。
 */
@Composable
fun BookInfoHeaderWithBackdrop(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    showTags: Boolean = true,
    showOrigin: Boolean = true,
    showAuthor: Boolean = true,
    onCoverClick: () -> Unit = {},
    onCoverLongClick: (() -> Unit)? = null,
    onNameClick: () -> Unit = {},
    onNameLongClick: (() -> Unit)? = null,
    onAuthorClick: () -> Unit = {},
    onAuthorLongClick: (() -> Unit)? = null,
    onOriginClick: () -> Unit = {},
    onKindClick: (String) -> Unit = {},
    onKindLongClick: ((String) -> Unit)? = null,
    /**
     * 是否让配色跟随封面（md3 的「颜色跟随书封面」，用户主清单第 2 条）。
     *
     * 默认开启。取色失败（封面是纯黑白、加载不出来）时自动回退到主题原色板，
     * 不会出现「开了开关但页面变成灰色」。
     */
    followCoverColor: Boolean = true,
    /**
     * 页级 seedOverlay 叠加色的回传口（ARGB）。`0` 表示不叠加。
     *
     * 页级蒙层 `BookInfoBackdropDrawable` 在 View 层，拿不到 Compose 的 seed，
     * 只能由这里把 [bookInfoSeedOverlay] 算出的色值送下去 —— 不送的话，
     * 渐变前 40% 与整页 34% 叠加层都画不出来，页面会退回「纯底色深浅」的旧观感。
     */
    onSeedOverlayChange: (Int) -> Unit = {},
) {
    val baseScheme = MaterialTheme.colorScheme
    val rawSeed by rememberCoverSeedColor(
        coverPath = state.coverPath,
        enabled = followCoverColor,
        sourceOrigin = state.origin,
    )
    // ── 取色过渡（md3 的 400ms 色板插值）。
    //
    // 用户第 9 条「无动画」：md3 拿到封面主色后不是硬切，而是把整份色板在 400ms 内
    // 从「主题原色」插值到「跟随封面」。他们的注释写明理由：一次性切换会在转场里
    // 闪出一帧平台底色，观感更差。
    //
    // 本仓没有 `animateColorSchemeAsState`，改为对**调色权重**做动画（0→1，400ms），
    // 再把权重传给 `tintedColorScheme` 缩放全部混合比例。weight=0 时结果与主题原色
    // 逐值相同，因此首帧绝不会偏色，进入页面看到的是封面色调逐渐渗入。
    val tintProgress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (rawSeed != null) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 400),
        label = "book_info_tint",
    )
    val seed = rawSeed
    val seedOverlay = remember(baseScheme, seed, followCoverColor, tintProgress) {
        if (followCoverColor) bookInfoSeedOverlay(baseScheme, seed, tintProgress) else null
    }
    // 把 seedOverlay 回传给 Activity：页级蒙层（BookInfoBackdropDrawable）跑在 View 层，
    // Compose 的 colorScheme 到不了那里，只能显式回传。null 表示关掉叠加层。
    SideEffect { onSeedOverlayChange(seedOverlay?.toArgb() ?: 0) }
    // 取色只覆盖头部这一层（BookInfoHeaderWithBackdrop 的调用方在 Activity 里，
    // 只包住 compose_header 这个 ComposeView）。理由：
    // 详情页下半部分是 ll_content_bg 的 View 层（不透明 @color/background），
    // Compose 的 MaterialTheme 覆盖不到 View，强行让整页跟随会出现「上半跟随、下半不跟随」
    // 的割裂。头部本来就是叠在模糊封面上的区域，跟随封面在这里语义最自然也最不容易出错。
    val headerScheme = remember(baseScheme, seed, followCoverColor, tintProgress) {
        if (!followCoverColor) {
            baseScheme
        } else {
            tintedColorScheme(
                base = baseScheme,
                seed = seed,
                dark = baseScheme.background.luminance() < 0.5f,
                weight = tintProgress,
            )
        }
    }
    MaterialTheme(colorScheme = headerScheme) {
        BookInfoHeader(
            modifier = modifier.bookInfoHeaderFade(
                seed = seed,
                applySeedOverlay = seedOverlay != null,
                weight = tintProgress,
            ),
            state = state,
            showTags = showTags,
            showOrigin = showOrigin,
            showAuthor = showAuthor,
            onCoverClick = onCoverClick,
            onCoverLongClick = onCoverLongClick,
            onNameClick = onNameClick,
            onNameLongClick = onNameLongClick,
            onAuthorClick = onAuthorClick,
            onAuthorLongClick = onAuthorLongClick,
            onOriginClick = onOriginClick,
            onKindClick = onKindClick,
            onKindLongClick = onKindLongClick,
        )
    }
}

/**
 * 详情页头部（md3 `BookInfoHeader` 的版式）。
 *
 * 结构：左侧封面，右侧依次是书名、作者、所属书源，作者行下方靠右是累计阅读时长；
 * 其下是标签行与分类行。
 *
 * @param modifier Modifier（§3.1：永远是第一个参数）
 * @param state 页面状态
 * @param showTags 是否显示标签行（未入架的书不显示，与 max 现有 `upTag` 判定一致）
 * @param onCoverClick 封面点击（看大图）
 * @param onNameClick 书名点击（搜索书名）
 * @param onAuthorClick 作者点击（搜索作者）
 * @param onOriginClick 书源点击（看书源）
 * @param onKindClick 分类标签点击（按分类搜索）
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun BookInfoHeader(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    showTags: Boolean = true,
    /**
     * 是否渲染「所属书源」行。
     *
     * 分阶段接线的开关：头部先只接管封面/书名/分类，书源行仍由 `ll_info` 里的
     * `tv_origin` + `tv_change_source`（换源按钮）承担，两处同时渲染会把书源显示两遍。
     * 竖屏接线已完成（2026-11-14 `showOrigin = true`），信息行区那组旧行早已删除；
     * 保留开关是因为 `layout-land` 仍是旧 View 头部，横屏迁移完成前不能把两套头部
     * 写死成同一种渲染。
     */
    showOrigin: Boolean = true,
    /**
     * 是否渲染「作者」行。
     *
     * 竖屏已打开（作者行由头部接管，`ll_info` 的 `tv_author` 行已随信息行区 Compose 化删除）；
     * 保留开关是因为 layout-land 仍是旧 View 头部，横屏迁移完成前不能把两套头部写死成同一种渲染。
     */
    showAuthor: Boolean = true,
    onCoverClick: () -> Unit = {},
    onCoverLongClick: (() -> Unit)? = null,
    onNameClick: () -> Unit = {},
    onNameLongClick: (() -> Unit)? = null,
    onAuthorClick: () -> Unit = {},
    onAuthorLongClick: (() -> Unit)? = null,
    onOriginClick: () -> Unit = {},
    onKindClick: (String) -> Unit = {},
    onKindLongClick: ((String) -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = BookInfoHorizontalPadding,
                top = BookInfoHorizontalPadding,
                end = BookInfoHorizontalPadding,
                // 底部留白：渐变已在包装层收满整幅，这里只留 8dp 呼吸，不再给弧条让位
                bottom = BookInfoHeaderBottomPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 封面高度按真实比例自适应（照抄 md3 的 `bookInfoCoverHeightDp`）。
        // 初值 5:7 → 拿到真实图片比例后重算，与 md3 的 `cachedCoverAspectRatio`
        // 作用相同；本仓没有跨进程的比例缓存，改成每次进入页面等图片解码完再回报，
        // 代价是首帧按 5:7 显示、解码完成后一个自然过渡（md3 有缓存所以不会跳）。
        // 不做缓存是有意的：缓存键要跨页面共享，得挂在 `BookCover` 里，
        // 而这属于「封面模块」的改动面，超出本轮任务范围。
        var coverAspectRatio by remember(state.coverPath) {
            mutableStateOf(BookInfoCoverDefaultAspectRatio)
        }
        val coverHeight = bookInfoCoverHeightDp(coverAspectRatio)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(BookInfoHorizontalPadding),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(BookInfoCoverWidth)
                    .height(coverHeight)
                    // 长按看大图（PhotoDialog）：原来挂在 CoverImageView 的 setOnLongClickListener 上，
                    // 换 Compose 后必须由 combinedClickable 承担，否则该入口静默丢失
                    .combinedClickable(
                        onClick = onCoverClick,
                        onLongClick = onCoverLongClick,
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = state.name
                    },
            ) {
                AppBookCover(
                    modifier = Modifier.size(BookInfoCoverWidth, coverHeight),
                    name = state.name,
                    author = state.author,
                    coverPath = state.coverPath,
                    // 详情页封面不参与图集身份取图：`AppBookCover` 内部已按 coverPath 走
                    // 「图集 → 真实图 → HTML → 默认封面」链路，这里只补一个稳定身份
                    galleryIdentity = state.name,
                    contentDescription = state.name,
                    // 与取色同一理由：受保护书源的封面要来源信息才下载得到
                    sourceOrigin = state.origin,
                    cornerRadius = BookInfoCoverCornerRadius,
                    // 真实封面解码完成后回报宽高比，用于把上面的 112×157 改成真实比例
                    onImageAspectRatio = { coverAspectRatio = it },
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    // 垂直居中照 md3（`BookInfoHeader` 的 `.align(Alignment.CenterVertically)`）
                    .align(Alignment.CenterVertically)
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // ── 书名：md3 是 headlineSmall + Bold + onSurface，无文字前缀、无光晕。
                //
                // 用户第 4 条「md3 没有来源、作者等字眼」：此前这里渲染的是
                // `stringResource(R.string.author_show, ...)` / `origin_show`，会带上
                // 「作者：」「来源：」两个中文标签。md3 的 `BookInfoHeader` 只排值本身
                // （`book.realAuthor`、`book.originName`），标签靠位置和字号区分层级，
                // 不靠文字。多语言资源里的 `author_show` 仍留给横屏旧布局使用。
                Text(
                    text = state.name,
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = onNameClick,
                            onLongClick = onNameLongClick,
                        )
                        .semantics {
                            role = Role.Button
                            contentDescription = state.name
                        },
                    style = MaterialTheme.typography.headlineSmall,
                    color = BookInfoOnBackdrop,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // ── 作者 / 来源：md3 的字号阶梯是「书名 24sp → 作者 16sp → 来源 12sp」，
                // 颜色是「onSurface → onSurfaceVariant → primary」。
                //
                // 用户第 5 条「字体颜色问题」、第 6 条「右侧信息栏字体大小、间距、颜色」：
                // 旧实现给这三行都加了 `BookInfoBackdropTextShadow`（背景色 65% 的 3px 光晕）。
                // 光晕在模糊封面上会把笔画边缘染成一圈灰，字看着发脏、颜色也不是 md3 的黑/灰/主色。
                // md3 的文字直接在模糊封面 + 渐变上，没有任何 shadow；对比度靠渐变压实，
                // 不靠描边。这里跟随 md3 去掉光晕，颜色回到色板本身。
                if (showAuthor && state.author.isNotBlank()) {
                    val authors = remember(state.author) {
                        state.author.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        authors.forEach { author ->
                            Text(
                                text = author,
                                modifier = Modifier.combinedClickable(
                                    onClick = onAuthorClick,
                                    onLongClick = onAuthorLongClick,
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                // md3 的作者行就是 `colorScheme.onSurfaceVariant`，
                                // 不是「前景色降透明度」。后者在模糊封面上会显得发灰、
                                // 与来源行的 primary 之间缺少中间层级（用户第 5、6 条）。
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (showOrigin && state.originName.isNotBlank()) {
                    val actionLabel = stringResource(R.string.change_origin)
                    Row(
                        modifier = Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = actionLabel,
                            onClick = onOriginClick,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 来源只用书源名本身（md3 `BookInfoHeader` 的第三行），字号从
                        // labelMedium(12sp) 提到 bodyMedium(14sp)：参考图里它与作者只差半档，
                        // 12sp 在 112dp 宽封面旁显得过于细小（用户第 6 条）。
                        Text(
                            text = state.originName,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.SwapHoriz,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }

        // 标签行：max 独有的书架标签，仅展示（编辑入口已移到编辑页）
        if (showTags && state.tags.isNotEmpty()) {
            // 纯展示：不传 onClick，走 List<String> 重载（该重载 onClick 默认为 null）
            BookInfoTagRow(
                labels = state.tags,
                keyPrefix = "tag",
            )
        }
        // ── 分类胶囊行：分组 + 书源 kind，**照 md3 合并成同一行**。
        //
        // md3 `BookInfoHeader`（`/tmp/md3bi/BookInfo.kt:1457-1490`）只有一个
        // `LazyRow`，条件是 `kindLabels.isNotEmpty() || !groupNames.isNullOrBlank()`，
        // 分组作为第一颗胶囊（`stringResource(R.string.group_s, it)`）排在分类标签之前。
        // 旧实现刻意把分组排除在胶囊之外、改在正文放一张「分组：xxx」卡，结果是同一句
        // 「分组：追更中」在头部和正文各出现一次（问题 5 说的「重复功能」）。
        // 现在回到 md3 的分工：**头部胶囊只负责「显示」**，编辑入口只有动作区第三格
        // （[BookInfoActions] 的分组·标签格：点按改分组 / 长按改标签）。
        val groupLabel = state.groupNames?.takeIf { it.isNotBlank() }?.let {
            stringResource(R.string.group_s, it)
        }
        val kindRowLabels = buildList {
            groupLabel?.let { add(it to null) }   // 分组：只展示，不可点（md3 同款无 onClick）
            addAll(state.kinds.map { it to it })  // 分类：点击进搜索
        }
        if (kindRowLabels.isNotEmpty()) {
            BookInfoTagRow(
                labels = kindRowLabels,
                onClick = onKindClick,
                onLongClick = onKindLongClick,
                keyPrefix = "kind",
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookInfoTagRow(
    modifier: Modifier = Modifier,
    labels: List<Pair<String, String?>>,
    onClick: ((String) -> Unit)?,
    keyPrefix: String,
    onLongClick: ((String) -> Unit)? = null,
) {
    // 胶囊形状：md3 的 `TextCard` 是全域圆角，参考图里的「番茄,不可下载」「8.5分」
    // 在 40dp 左右的高度上是**真半圆**（pill），不是 8dp 的小圆角。
    //
    // 用户第 2 条「md3 为胶囊样式，而蝶书是方块」：旧实现写死 8dp 圆角，在 20dp 高
    // （更早的 NG 档位）时勉强能看，但胶囊本身已经被抬到 36dp 高 —— 8dp 对 36dp 就是
    // 一个「没磨圆的方块」。改为 50% 百分比圆角，任意高度都是胶囊。
    val shape = RoundedCornerShape(percent = 50)
    val listState = rememberLazyListState()
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth().fadingEdge(listState),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(labels, key = { index, _ -> "$keyPrefix-$index" }) { _, item ->
            val (label, payload) = item
            val action = if (payload != null && onClick != null) {
                Modifier.heightIn(min = BookInfoTagMinTouchHeight).combinedClickable(
                    role = Role.Button,
                    onClick = { onClick(payload) },
                    onLongClick = onLongClick?.let { callback -> { callback(payload) } },
                )
            } else Modifier
            Box(modifier = action, contentAlignment = Alignment.Center) {
                Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(
                            horizontal = BookInfoTagHorizontalPadding,
                            vertical = BookInfoTagVerticalPadding,
                        ),
                        // 参考图的胶囊文字约 15~16sp、字重中等；labelLarge(14sp) 偏小
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 只有文案的标签行重载，供纯展示场景（书籍标签）调用 */
@Composable
private fun BookInfoTagRow(
    modifier: Modifier = Modifier,
    labels: List<String>,
    keyPrefix: String,
    onClick: ((String) -> Unit)? = null,
    onLongClick: ((String) -> Unit)? = null,
) {
    BookInfoTagRow(
        modifier = modifier,
        labels = labels.map { it to null },
        onClick = onClick,
        onLongClick = onLongClick,
        keyPrefix = keyPrefix,
    )
}

// ── 动作区：四宫格 ────────────────────────────────────────────

/**
 * 详情页动作区（md3 `BookInfoActions` 的版式）。
 *
 * 四格等宽：**书架 / 目录 / 分组·标签 / 阅读记录**。
 *
 * 版式取自 md3（`ref_repos/legado_MD3/.../BookInfoScreen.kt:1484-1532`：shelf / toc /
 * source / readRecord），但格子内容按用户 2026-11-17 的补充重排：
 *
 * - **换源格已删除**。换源改成「点书源名就进换源页」这一条唯一入口（见
 *   `BookInfoHeader` 的 `onOriginClick` 与 `BookInfoActivity.installComposeHeader`）。
 *   理由：书源名是「这本书来自哪」的自然位置，点它就该换；四格里再放一格就是同一动作
 *   两处入口，而用户明确说「或许换源按钮删除，只保留点击书源名称」。
 * - **新增「目录」格**。md3 的第二格本来就是目录；本仓目录入口此前只在信息行的
 *   「目录：xxx 查看」小胶囊里，四格化后是主操作级别的入口，值得占一格。
 * - **第三格「分组·标签」是详情页唯一的编辑入口**：点按 = 改分组（`GroupSelectDialog`），
 *   长按 = 改标签（`BookTagSelectDialog`）。用户希望「有点按/长按的不同功能」，
 *   而分组与标签都是「这本书怎么归类」，天然属于同一格；拆成两格就变五格，
 *   四格等宽会被压缩到每格不足 70dp，中文 4 字放不下。
 *
 *   ⚠️ 这一格**不能删**：`BookInfoEditActivity`（`ui/book/info/edit/`）至今没有任何
 *   分组 / 标签代码，「已移到编辑页」只是计划。2026-11-18 删掉正文那两张
 *   「分组：xxx」「标签：xxx」卡片（问题 5 的重复入口）之后，本格是竖屏下换分组
 *   与设置标签的唯一入口。头部胶囊只负责**展示**，不承担编辑。
 * - 第四格**不是**「阅读」：md3 的阅读入口只有右下角那颗 FAB，本仓对应
 *   [BookInfoBottomActionBar]。此前第四格放「阅读」，同屏就出现两个「阅读」按钮、
 *   点的是同一件事，而 md3 里真正的第四格「阅读记录」只藏在头部那行 34dp 小字里 ——
 *   用户说的「蝶书的按钮数量和 md3 不一样」正是这一处（主清单第 4 项）。
 *
 * @param modifier Modifier
 * @param inBookshelf 是否已在书架，决定第一格的图标与文案
 * @param onShelfClick 书架格点击（加入 / 移出）
 * @param onTocClick 目录格点击（查看目录）
 * @param onGroupClick 分组·标签格**点按**（改分组）
 * @param onTagLongClick 分组·标签格**长按**（改标签）
 * @param onReadRecordClick 阅读记录格点击（头部阅读时长行是同一动作的第二个入口，
 *   那里是 34dp 小字行、不属于按钮位，不构成按钮重复）
 */
@Composable
fun BookInfoActions(
    modifier: Modifier = Modifier,
    inBookshelf: Boolean = false,
    onShelfClick: () -> Unit = {},
    onTocClick: () -> Unit = {},
    onGroupClick: () -> Unit = {},
    onTagLongClick: () -> Unit = {},
    onReadRecordClick: () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = BookInfoHorizontalPadding, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            label = stringResource(
                if (inBookshelf) R.string.already_in_bookshelf else R.string.add_to_bookshelf
            ),
            icon = if (inBookshelf) Icons.Outlined.Book else Icons.Default.BookmarkAdd,
            onClick = onShelfClick,
        )
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.view_toc),
            icon = Icons.AutoMirrored.Filled.FormatListBulleted,
            onClick = onTocClick,
        )
        // 分组·标签一格两用：点按改分组、长按改标签。文案取两者共名「分组·标签」，
        // 让两个动作都能从按钮上读出来；内容描述同时说明两种手势，读屏用户才知道长按有别。
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.group) + "·" + stringResource(R.string.book_tag),
            icon = Icons.Default.Label,
            onClick = onGroupClick,
            onLongClick = onTagLongClick,
        )
        BookInfoActionCard(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.read_record),
            icon = Icons.Default.Timeline,
            onClick = onReadRecordClick,
        )
    }
}

/**
 * 单个动作卡。
 *
 * 用 max 已有的 `GlassCard`（md3 用的也是同名组件，但那是它自己的实现）。
 *
 * @param label 文案
 * @param icon 图标
 * @param onClick 点按
 * @param onLongClick 长按。为 null 时卡片只有单击语义（旧行为）；非 null 时通过
 *   [GlassCard] 的 `onLongClick` 走 `combinedClickable`，并把它写进无障碍描述，
 *   否则读屏用户无从得知这颗按钮长按还有另一个动作。
 */
@Composable
private fun BookInfoActionCard(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    GlassCard(
        modifier = modifier
            // 固定高度而不是 minHeight + minLines=2：上一轮为了让四格等高，把文字锁成两行，
            // 结果是「目录」这种两字按钮下面空出半行，整条动作区被顶高（用户第 8 条「按钮大小」）。
            // md3 的 `BookInfoActionCard` 是「12dp 内边距 + 24dp 图标 + 4dp 间距 + 单行文字」，
            // 四格天然等高，不需要靠行数撑。
            .height(BookInfoActionCardHeight)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
            },
        onClick = onClick,
        onLongClick = onLongClick,
        // md3 用 surfaceContainerLow；本仓把它提一档到 surfaceContainer 才能和页面 surface
        // 区分开（两者在原色板里只差 2.5% 亮度）。描边一并去掉：md3 的无衬卡片没有边框，
        // 参考图里四格的边界完全由底色差给出。
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            icon?.let { Icon(it, null, Modifier.size(24.dp)) }
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// ── 悬浮阅读按钮 ──────────────────────────────────────────────

/**
 * 悬浮阅读按钮（竖屏）：md3 的 `ExtendedFloatingActionButton`。
 *
 * 2026-11-17 按用户主清单第 2 条「md3 的阅读按钮为悬浮的」改成真正的 FAB：
 * 旧实现是「58dp 条状容器 + 右对齐胶囊」，KDoc 里给的理由是「FAB 的悬浮形态会和
 * `fl_action` 的背景色、导航栏内边距打架」——那个理由针对的是**旧 XML 结构**：
 * 当时 `fl_action` 是 `vw_bg` 内部的 `match_parent` 横条（带 `@color/background_menu`
 * 底色 + 上方 1px 分隔线），FAB 放进条里必然还是条。
 *
 * 本次一并改了 XML（`activity_book_info.xml`）：`fl_action` 已移出 `vw_bg`、成为
 * `ConstraintLayout` 的直接子元素、`wrap_content` × `wrap_content`、右下约束、背景透明、
 * 分隔线删除。于是这里可以放心用原生 FAB —— 它自己就是悬浮层，四周留白由
 * [BookInfoFabMargin] 给，导航栏避让仍由 Activity 的 `applyNavigationBarPadding` 负责。
 *
 * 「加入书架」不在这里：动作区第一格已有同一入口，同屏两个相同按钮只会让人怀疑点哪个。
 * （横屏 layout-land 仍是旧的双按钮条，未受影响。）
 *
 * @param modifier Modifier（§3.1：永远是第一个参数）
 * @param onReadClick 阅读点击
 */
@Composable
fun BookInfoBottomActionBar(
    modifier: Modifier = Modifier,
    onReadClick: () -> Unit = {},
) {
    // 外层只负责留白：FAB 自己画容器、阴影与内边距，外面再包 Row/Box 居中会破坏悬浮感
    // （Row + fillMaxWidth 就等于把 FAB 重新塞回一条不可见的底栏里）。
    ExtendedFloatingActionButton(
        onClick = onReadClick,
        modifier = modifier.padding(BookInfoFabMargin),
        // md3 用 primaryContainer / onPrimaryContainer（见 md3 `BookInfoScreen` 343-356）。
        // 不跟 primary：详情页大面积是 surface，primary 饱和度过高，悬浮按钮会抢走全部注意力。
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        icon = {
            Icon(
                imageVector = Icons.Filled.Book,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        text = {
            Text(
                text = stringResource(R.string.reading),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
            )
        },
    )
}

// ── 摘要区 ────────────────────────────────────────────────────

/**
 * 详情页摘要区（md3 `BookInfoSummary` 的版式，不含简介渲染）。
 *
 * ## 版式（照抄 md3 `BookInfoSummary`，`/tmp/md3bi/BookInfo.kt:1641-1732`）
 *
 * ```
 * 目录：第 1024 章 雪中行        ← titleMedium + Bold
 * 最新：第 1245 章 归山          ← bodyMedium + onSurfaceVariant
 * 共 1245 章 | 已读至第 1025 章   ← labelMedium：primary Bold / secondary / secondary
 * [备注卡片]（有备注时才出现）    ← GlassCard(surfaceContainerLow)
 * ```
 *
 * ## 为什么现在才接上（问题 6）
 *
 * 这个函数早在本轮之前就按 md3 写好了，但**从来没有调用点** —— 详情页实际渲染的是
 * `BookInfoInfoRows`。后者是旧 View 版 `ll_info` 的直译：一行「最新」+ 一行「目录：… 查看」，
 * 再把分组 / 标签拆成两张独立卡片。于是用户看到的是「最新章节显示和标签栏未照抄 md3」。
 *
 * 现在本函数接管摘要区，`BookInfoInfoRows` 一并删除 —— 两者是同一块区域的两种画法。
 *
 * ## 与 md3 的三处刻意差异
 *
 * 1. **没有备注段**：md3 的 `BookInfoSummary` 末尾有一张 `GlassCard` 展示 `book.remark`，
 *    而 max 的 `Book` 实体（`data/entities/Book.kt`）没有 `remark` 字段 —— 那是 md3 自己的
 *    扩展，本仓从未有过备注功能。凭空加一栏空数据只会留下一个永远不渲染的死分支，
 *    因此这一段明确不画；[onRemarkClick] 保留为将来的扩展入口，当前不产生任何 UI。
 * 2. **简介不在这里**：max 的简介有四个渲染分支（`<useweb>` / `<usehtml>` / `<md>` / 纯文本），
 *    走 `AndroidView` 挂 Activity 持有的 `introContainer`，仍由 [BookInfoBody] 直接渲染。
 *    硬搬进来会让这一层同时依赖 WebView 池与本文件的版式，改动面失控。
 * 3. **「已读完」复用 `smart_tag_rule_finished`**、不借 md3 的硬编码中文字面量：
 *    本仓是多语言项目，任何新文案都必须落在 `strings.xml`。
 *
 * @param modifier Modifier（§3.1：永远是第一个参数）
 * @param state 页面状态
 * @param onRemarkClick 预留给将来的备注编辑入口；本仓无备注数据，当前不会触发
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookInfoSummary(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    onRemarkClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // md3 原样带着这层 `.background(LegadoTheme.colorScheme.surface)`，照抄过来。
            // 一般情况下它与 `BookInfoBody` 通过 `SideEffect` 回传给 `ll_content_bg` 的底色
            // 是同一个颜色，肉眼看不出差别；留着是为了两件事：
            // ① 版式契约与 md3 一致，后续改动有明确比对基线；
            // ② 万一外层底色被别处改掉，摘要区不会意外透出下层颜色。
            // 顺序也不能反：先铺背景再 padding，底色才铺满整个宽度（含左右 16dp 留白）。
            .background(MaterialTheme.colorScheme.surface)
            .padding(
                start = BookInfoHorizontalPadding,
                end = BookInfoHorizontalPadding,
                top = 8.dp,
                bottom = BookInfoHorizontalPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // ── 第 1 行：当前目录章（md3 用 titleMedium + Bold，是本区块视觉重心）
        Text(
            // md3 摘要区第一行是「在读 · 第 N 章」，**不带**「目录：」这种两位标签。
            // 用户第 4 条「md3 没有来源、作者等字眼」里的「等」就是这类前缀：
            // 位置本身已经说明这是当前进度，再加一个冒号标签只是把信息密度让给噪声。
            text = stringResource(
                R.string.book_info_reading_chapter,
                state.durChapterTitle ?: stringResource(R.string.loading),
            ),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // ── 第 2 行：最新章节（降一档字号 + onSurfaceVariant，与上一行形成主次）
        Text(
            text = stringResource(
                R.string.book_info_latest_chapter,
                state.latestChapterTitle ?: "",
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // ── 第 3 行：总章数 | 已读进度
        // 进度三支判定照 md3：两者都为 0 = 未开始；index+1 == total = 已读完；其余 = 第 index+1 章。
        // 已读完分支需要 total > 0 兜底，否则空目录（total=0）会被误判成「已读完」。
        val progressText = when {
            state.durChapterIndex == 0 && state.durChapterPos == 0 ->
                stringResource(R.string.is_unread)
            state.totalChapterNum > 0 && state.durChapterIndex + 1 == state.totalChapterNum ->
                stringResource(R.string.smart_tag_rule_finished)
            else -> stringResource(R.string.read_chapter_index, state.durChapterIndex + 1)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.all_chapter_num, state.totalChapterNum),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            // 分隔线用 secondary（md3 同款）：它比 primary 淡，不会把两段数字抢成并列重点
            Text(
                text = "|",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            Text(
                text = progressText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            if (state.showReadRecord && state.readTimeMillis > 0L) {
                Text(
                    text = stringResource(R.string.book_read_time_label, formatReadDuration(LocalContext.current, state.readTimeMillis)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.tocLoadFailed) {
                Text(
                    text = " · ",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    text = stringResource(R.string.error_load_toc),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        // ── 备注段：md3 有一张 GlassCard 展示 `book.remark`，本仓**不移植**。
        // 理由：`Book` 实体（`data/entities/Book.kt`）没有 `remark` 字段 —— 那是 md3 自己
        // 的扩展，本仓从未有过备注功能。为对齐版式凭空加一栏空数据、或先编一个字段再等
        // 别处填，都只会留下一个永远不渲染的死分支，不如明确不画。
    }
}

/**
 * 阅读记录底部弹窗占位。
 *
 * md3 用 `BookInfoReadRecordSheet`（含按天分格的时间轴 + 每次阅读起止）。max 的数据层已有
 * 等价能力（`ReadRecordRepository.getBookReadTime` 及会话查询），但时间轴 UI 需要另做；
 * 当前先复用已有的 `BookReadRecordActivity`（见 [BookInfoActions] 的点击），
 * 这个弹窗留作后续把 md3 的时间轴搬过来时的落点。
 */
@Composable
fun BookInfoReadRecordSheet(
    modifier: Modifier = Modifier,
    show: Boolean,
    totalReadTime: Long,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    AppModalBottomSheet(
        modifier = modifier,
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.read_record),
    ) {
        Text(
            text = if (totalReadTime <= 0L) {
                stringResource(R.string.no_read_record)
            } else {
                stringResource(
                    R.string.book_read_time_label,
                    formatReadDuration(context, totalReadTime),
                )
            },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(AppDimens.screenPadding),
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}

/** 详情页内容区的滚动内边距：底部让开导航条，供宿主传入 LazyColumn 的 contentPadding */
val BookInfoContentPadding: PaddingValues
    @Composable get() = PaddingValues(bottom = 16.dp)

// ── 状态载体：View 宿主与两个 ComposeView 之间共享 ─────────────────

/**
 * 详情页 Compose 状态载体。
 *
 * 头部与信息行分属两个 `ComposeView`（XML 里头部在 `ll_content_bg` 之外，要让封面底图
 * 的模糊背景透出来；信息行在 `ll_content_bg` 之内，有不透明背景）。两者必须读同一份
 * 状态，否则一次 `showBook` 要写两遍、还容易漏。
 *
 * 用法：Activity 持有本类实例，`update { }` 改状态，两个 `setContent` 都读 [state]。
 * 回调单独存放（不放进 [BookInfoUiState]），因为 lambda 不参与相等性比较，混进 data class
 * 会让每次赋值都判定为「变了」而触发无谓重组。
 */
@Stable
class BookInfoComposeState {

    var state: BookInfoUiState by mutableStateOf(BookInfoUiState())
        private set

    /** 局部更新：只改需要的字段，其余保持原值 */
    fun update(block: BookInfoUiState.() -> BookInfoUiState) {
        state = state.block()
    }

    /** 整份替换（`showBook` 一次性拿到 Book 时用） */
    fun set(newState: BookInfoUiState) {
        state = newState
    }
}

// ── 预览（UI-ARCHITECTURE.md §10.1 强制）─────────────────────────

@Preview(name = "详情页头部 · 已入架", showBackground = true)
@Composable
private fun BookInfoHeaderPreview() {
    LegadoTheme {
        BookInfoHeader(
            state = BookInfoUiState(
                name = "剑来",
                author = "烽火戏诸侯",
                originName = "起点中文网",
                origin = "https://www.qidian.com",
                kinds = listOf("1234万字", "仙侠", "修真"),
                tags = listOf("养肥", "长期追"),
                groupNames = "追更中",
                inBookshelf = true,
                showReadRecord = true,
                readTimeMillis = 3_720_000L,
            ),
        )
    }
}

@Preview(name = "详情页头部 · 未入架（无标签行）", showBackground = true)
@Composable
private fun BookInfoHeaderNotInShelfPreview() {
    LegadoTheme {
        BookInfoHeader(
            state = BookInfoUiState(
                name = "诡秘之主",
                author = "爱潜水的乌贼",
                originName = "笔趣阁",
                kinds = listOf("450万字", "玄幻"),
                showReadRecord = false,
            ),
            showTags = false,
        )
    }
}

@Preview(name = "动作区 + 摘要区", showBackground = true)
@Composable
private fun BookInfoActionsSummaryPreview() {
    LegadoTheme {
        Column {
            BookInfoActions(inBookshelf = true)
            BookInfoSummary(
                state = BookInfoUiState(
                    totalChapterNum = 1245,
                    durChapterTitle = "第 1024 章 雪中行",
                    latestChapterTitle = "第 1245 章 归山",
                    tocLoadFailed = false,
                ),
            )
        }
    }
}
