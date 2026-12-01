package io.legado.app.ui.book.info

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.ui.theme.LegadoTheme

/**
 * 悬浮 FAB 的内容让位高度。
 *
 * md3 是在 `LazyColumn(contentPadding = ...bottom + 88.dp)` 里留的，这里没有 LazyColumn，
 * 用一个固定高度的 Spacer 承担同一件事。88dp = FAB 本体 56dp + 上下各 16dp
 * （[io.legado.app.ui.book.info.BookInfoFabMargin]）。
 *
 * 之前这段占位是 XML 里的 `v_spacer_fab`，随正文区统一化一起搬进 Compose。
 */
private val BookInfoFabSpacer: Dp = 88.dp

/**
 * 详情页正文区（`activity_book_info.xml` 的 `compose_body` 的内容）。
 *
 * ## 为什么要有这个 Composable
 *
 * 2026-11-17 用户看到详情页是「半 Compose 半 View」的混合结构后要求「先统一」。统一前
 * 正文区是这样一层层套下来的：
 *
 * ```
 * ll_content_bg (View, 不透明底色)
 * ├── compose_actions      (ComposeView)
 * ├── ll_info              (View)
 * │   ├── compose_info_rows (ComposeView)
 * │   └── tv_intro_container (View, 简介宿主)
 * ├── ll_author_other_works (View)
 * ├── v_spacer_fab         (View)
 * └── v_spacer_bottom      (View, weight=1)
 * ```
 *
 * 三层 View 壳夹着四块 Compose 内容，带来三个实际后果：
 *
 * 1. **`MaterialTheme` 覆盖不完整**。每块 Compose 内容各自是一个 `ComposeView`，主题在
 *    四处分头生效；中间那些 View 壳的配色靠 Activity 逐个 `setBackgroundColor` 打补丁
 *    （原来 `onActivityCreated` 里有 5 行这类调用）。
 * 2. **「整页跟随封面取色」做不成**。用户主清单第 2 条要求 md3 的「颜色跟随书封面」，
 *    而 Compose 的 `colorScheme` 管不到 View 层 —— 只给头部上色会得到「上半泛封面色、
 *    下半仍是主题色」的割裂，所以此前只能把取色限制在头部
 *    （见 `BookInfoHeaderWithBackdrop` 的 `followCoverColor`）。
 * 3. **区块顺序被 XML 结构锁死**。调整顺序要改 XML 并连带改 N 处 `setBackgroundColor`。
 *
 * 现在整块正文是一个 `Column`，上述三件事同时解开：一个 `MaterialTheme` 管全页、
 * 取色可以直接提升到 `compose_body` 外层、区块顺序就是代码顺序。
 *
 * ## 保留为 View 的两块
 *
 * - **简介**（[introView]）：渲染有四个分支 —— `<useweb>`（池化 WebView +
 *   `loadDataWithBaseURL`）、`<usehtml>`（`setHtml` + `GlideImageGetter` + `TextViewTagHandler`）、
 *   `<md>`（Markwon 三个插件）、纯文本。这些全是成熟实现，用 `AndroidView` 挂进来，
 *   渲染逻辑一行未动。改成 Compose 文本需要重写图片加载、`<useweb>` 脚本沙箱与
 *   Markwon 的等价物，属第二步的独立任务。
 * - **作者其他作品**（[authorWorksView]）：复用 `SearchAdapter` + `item_search`
 *   搜索结果卡片，编排（标题、刷新按钮、状态文字、RecyclerView）都在
 *   `view_book_info_author_works.xml` 里。换成 `LazyRow` 要先把 `SearchAdapter` 的
 *   点击回调、书架状态徽标整套搬过去，同样是第二步的事。
 *
 * 两块都由 Activity 创建并持有（不是 Compose 侧 `remember`）：Activity 的
 * `showBookIntro` / `upAuthorOtherWorksVisibility` 需要在任意时刻直接操作它们，
 * 而 Compose 的组合与它们的生命周期不必严格对齐。
 *
 * @param modifier Modifier（§3.1：永远是第一个参数）
 * @param state 页面状态
 * @param introView 简介宿主（Activity 的 `introContainer`，内部装着 TextView 或池化 WebView）
 * @param authorWorksView 「作者其他作品」整块（`view_book_info_author_works.xml` 的根节点）
 * @param onShelfClick 动作区第一格：加入 / 移出书架
 * @param onTocClick 动作区第二格：打开目录
 * @param onGroupClick 动作区第三格点按：设置分组
 * @param onTagLongClick 动作区第三格长按：设置标签
 * @param onReadRecordClick 动作区第四格 / 头部阅读时长：打开阅读记录
 * @param followCoverColor 是否让正文配色跟随封面（md3 的「颜色跟随书封面」，用户主清单第 2 条）
 * @param onContentColorChange 取色结果回调。正文底色最终还要落在 View 层的
 *   `ll_content_bg` / `v_spacer_bottom` 上（它们是 `@color/background` 的不透明层），
 *   这里把算出来的 `surface` 回传给 Activity 去同步，否则 Compose 与 View 两层会撞出
 *   一条色阶缝 —— 那正是本次统一化要消灭的东西
 */
@Composable
fun BookInfoBody(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    introView: View,
    authorWorksView: View,
    onShelfClick: () -> Unit = {},
    onTocClick: () -> Unit = {},
    onGroupClick: () -> Unit = {},
    onTagLongClick: () -> Unit = {},
    onReadRecordClick: () -> Unit = {},
    followCoverColor: Boolean = true,
    onContentColorChange: (Color) -> Unit = {},
) {
    val baseScheme = MaterialTheme.colorScheme
    val rawSeed by rememberCoverSeedColor(
        coverPath = state.coverPath,
        enabled = followCoverColor,
        sourceOrigin = state.origin,
    )
    // 与头部同一套 400ms 取色淡入，两处必须同参：头部与正文是两个 ComposeView，
    // 若只有一边做动画，交界处会先变色再追上，看起来像闪了一下。
    val tintProgress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (rawSeed != null) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 400),
        label = "book_info_body_tint",
    )
    val seed = rawSeed
    // 正文用 surface 而不是 background：`tintedColorScheme` 刻意不动 background
    // （那是正文对比度的兜底线），只让 surface 系列混 10%~16% 的种子色。
    // 拿 background 当正文底会得到「头部泛色、正文一点不泛」的割裂。
    val scheme = remember(baseScheme, seed, followCoverColor, tintProgress) {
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
    // 把最终底色回传给 View 层（ll_content_bg / v_spacer_bottom）。
    // 用 SideEffect 而不是直接在组合里写：组合可能因状态变化被跳过或丢弃，
    // 只有组合成功提交后才应该产生副作用。
    val contentColor = scheme.surface
    SideEffect { onContentColorChange(contentColor) }

    MaterialTheme(colorScheme = scheme) {
        Column(modifier = modifier.fillMaxWidth()) {
            // ① 四格动作区（md3 的 BookInfoActions）。自带 16dp 横向内边距与 8dp 纵向留白。
            BookInfoActions(
                inBookshelf = state.inBookshelf,
                onShelfClick = onShelfClick,
                onTocClick = onTocClick,
                onGroupClick = onGroupClick,
                onTagLongClick = onTagLongClick,
                onReadRecordClick = onReadRecordClick,
            )

            // ② 摘要区（md3 的 BookInfoSummary）：目录章 / 最新章 / 总章数｜已读进度。
            //
            // 2026-11-18 从 `BookInfoInfoRows` 换过来（问题 5 / 问题 6）：
            // - 旧 InfoRows 是「一行最新 + 一行目录：… 查看」+ 分组/标签两张独立卡片，
            //   分组在同一屏的头部胶囊里还有一份，属于重复；
            // - md3 的摘要区是「目录章 titleMedium Bold → 最新章 bodyMedium →
            //   共 N 章 ｜ 已读进度」三行，分组移进头部胶囊。现在与 md3 对齐。
            //
            // 这一块不再接收 onTocClick：md3 的摘要区是纯展示，进目录走动作区第二格
            // 与底部「阅读」FAB。分组 / 标签的编辑入口仍在动作区第三格。
            BookInfoSummary(state = state)

            // ③ 简介。
            // 只补 8dp 横向：`view_book_intro.xml` 里的 ScrollTextView 自带 paddingStart 8dp，
            // 叠起来正好等于原来 ll_info(8dp) + introTextView(8dp) = 16dp 的正文左边距，
            // 与上下两个区块（都用 BookInfoHorizontalPadding = 16dp）保持同一条基线。
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                factory = { introView },
            )

            // ④ 作者其他作品。整块是否渲染由状态决定（对应原来的 llAuthorOtherWorks
            // gone/visible），不渲染时连 View 都不进组合，也就不会占高度。
            // 内边距由 view_book_info_author_works.xml 自己带（8dp + 内部 8dp = 16dp）。
            if (state.showAuthorOtherWorks) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { authorWorksView },
                )
            }

            // ⑤ 给悬浮阅读按钮（右下角 FAB）让位。
            Spacer(modifier = Modifier.height(BookInfoFabSpacer))
        }
    }
}

/**
 * 详情页正文区的预览。
 *
 * `introView` / `authorWorksView` 传 `View(context)` 占位：预览环境里没有 Activity 的
 * 简介宿主与作者作品 View，真机上的排版不受影响 —— 这里校验的是区块顺序与间距。
 */
@androidx.compose.ui.tooling.preview.Preview(name = "正文区 · 已入架 + 作者作品", showBackground = true)
@Composable
private fun BookInfoBodyPreview() {
    LegadoTheme {
        val context = androidx.compose.ui.platform.LocalContext.current
        BookInfoBody(
            state = BookInfoUiState(
                inBookshelf = true,
                showTagRow = true,
                tags = listOf("养肥"),
                groupNames = "追更中",
                durChapterTitle = "第 1024 章 雪中行",
                latestChapterTitle = "第 1245 章 归山",
                totalChapterNum = 1245,
                showAuthorOtherWorks = true,
            ),
            introView = View(context),
            authorWorksView = View(context),
        )
    }
}