package io.legado.app.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全局 Compose 尺寸令牌（theme-styles.md §7.2）。
 *
 * 这里是 Compose 侧所有 dp 值的唯一定义处：Composable 体内禁止再裸写 `12.dp` / `16.dp`。
 * 原先分散在各 Feature 的 `PageDimens`（精准管理、下载管理等页面就近定义）已并入此处，
 * 新增尺寸一律追加到本对象，不要再另起一个平行对象。
 *
 * 字号不在此定义：文本一律走 `MaterialTheme.typography` 语义样式（选档对照见 theme-styles.md §7.4，
 * 界面字体织入见 AppTypography.kt）。
 */
object AppDimens {

    // 阅读页目录浮窗
    const val CATALOG_SIDE_FRACTION = 0.75f
    const val CATALOG_SHEET_FRACTION = 0.80f
    const val CATALOG_SCRIM_ALPHA = 0.48f
    const val READ_SETTINGS_VALUE_FRACTION = 0.53f
    val catalogSideMaxWidth = 420.dp
    val catalogCurrentMarkWidth = 3.dp
    val catalogTouchTarget = 48.dp
    val catalogHandleWidth = 36.dp
    val catalogHandleHeight = 4.dp
    val catalogNormalRowHeight = 56.dp
    val catalogBookHeaderMinHeight = 90.dp
    val catalogBookCoverWidth = 46.dp
    val catalogBookCoverHeight = 64.dp
    val catalogBookHeaderHorizontalPadding = 14.dp
    val catalogBookHeaderSpacing = 14.dp
    val catalogBookTitleAuthorSpacing = 4.dp
    val catalogSmallIconSize = 16.dp
    val catalogBottomTabHeight = 52.dp
    val catalogCompactRowHeight = 52.dp
    val catalogChapterStart = 28.dp
    val catalogChapterEnd = 15.dp
    val catalogLockStart = 9.dp
    val catalogCompactRowVerticalPadding = 10.dp
    val catalogNormalRowHorizontalPadding = 18.dp
    val catalogNormalRowVerticalPadding = 15.dp
    val catalogBookmarkHorizontalPadding = 20.dp
    val catalogBookmarkBottomPadding = 12.dp
    val readSettingsGroupPadding = 15.dp
    val readSettingsShortcutIcon = 19.dp
    val readSettingsChevron = 17.dp
    val readSettingsRowMinHeight = 49.dp

    // ── 手动备份目标面板 ──
    val backupTargetCardMinHeight: Dp = 96.dp
    val backupTargetIconSize: Dp = 28.dp

    // ── 通用整页列表 ──

    /** 整页列表（精准管理、下载管理等）的四周内边距 */
    val screenPadding: Dp = 16.dp

    /** 整页列表中卡片之间的纵向间距 */
    val cardSpacing: Dp = 12.dp

    // ── 内嵌 Tab 页（主界面书架 / 发现 / 我的）──

    /** Tab 页分组面板的左右外边距，比整页列表窄，让面板更贴近屏幕边缘 */
    val panelHorizontalPadding: Dp = 12.dp

    /** 相邻分组面板之间的纵向间距 */
    val panelSpacing: Dp = 10.dp

    /** 分组面板首个面板距列表顶部的间距 */
    val panelTopPadding: Dp = 8.dp

    /** 面板行的最小高度，保证命中区不小于无障碍要求的 48dp；64dp 对齐 NG 设置项 */
    val panelRowMinHeight: Dp = 64.dp

    /** 面板行内容的水平内边距 */
    val panelRowHorizontalPadding: Dp = 16.dp

    /** 面板行内容的垂直内边距 */
    val panelRowVerticalPadding: Dp = 10.dp

    /** 行内图标尺寸（图标本身，不含圆角色块） */
    val panelRowIconSize: Dp = 20.dp

    /** 行内图标容器的尺寸，对应 NG `NgSettingsIcon` 的 36dp 色块 */
    val panelRowIconBoxSize: Dp = 36.dp

    /** 行内图标容器圆角，对应 NG `NgSettingsIcon` 的 RoundedCornerShape(14dp) */
    val panelRowIconBoxCornerRadius: Dp = 14.dp

    /** 图标在色块内的内边距，对应 NG `NgSettingsIcon` 的 padding(7dp) */
    val panelRowIconBoxPadding: Dp = 7.dp

    /** 行内图标与文本之间的间距 */
    val panelRowIconSpacing: Dp = 14.dp

    /** 行内标题与副标题之间的间距，对应 NG 设置项的 Arrangement.spacedBy(4dp) */
    val panelRowTitleSpacing: Dp = 4.dp

    /** 行内尾部控件与文本之间的间距（如开关） */
    val panelRowTrailingSpacing: Dp = 8.dp

    /** 分组标题的上内边距 */
    val panelTitleTopPadding: Dp = 12.dp

    /** 分组标题的下内边距 */
    val panelTitleBottomPadding: Dp = 6.dp

    /** 面板描边与行分隔线的粗细 */
    val dividerThickness: Dp = 1.dp

    /**
     * 面板行分隔线的粗细。
     *
     * 0.6dp 与 NG 的 `borderWidth = 0.6.dp` 同值：面板已经是「一层薄雾 + 一道细边」的轻材质，
     * 行内再用 1dp 的分隔线会显得比面板外框还重，层次会翻过来。
     */
    val panelRowDividerThickness: Dp = 0.6.dp

    // ── 缓存管理页 ──

    /** 缓存卡片的内边距 */
    val manageCardPadding: Dp = 12.dp

    /** 缓存卡片内各行的纵向间距 */
    val manageRowSpacing: Dp = 6.dp

    /** 卡片操作按钮的高度与最小宽度（48dp 同时满足无障碍最小命中区） */
    val manageActionHeight: Dp = 34.dp
    val manageActionMinWidth: Dp = 48.dp

    /** 卡片操作按钮之间的间距 */
    val manageActionSpacing: Dp = 8.dp

    /** 操作按钮的左右内边距 */
    val manageActionPaddingHorizontal: Dp = 10.dp

    /** 禁用状态文字的不透明度（卡片操作按钮与批量按钮共用） */
    const val DISABLED_CONTENT_ALPHA = 0.45f

    /** 缓存列表卡片封面的宽高（3:4） */
    val manageCoverWidth: Dp = 60.dp
    val manageCoverHeight: Dp = 80.dp

    /** 章节弹窗的章节行最小高度 */
    val manageChapterRowHeight: Dp = 52.dp

    /** 顶部 Tab 栏距列表的间距 */
    val manageTabTopPadding: Dp = 10.dp

    // ── 主题管理系列卡片（ConfigManageCard）──

    /** 卡片标题与摘要之间的间距 */
    val manageCardTitleSpacing: Dp = 4.dp

    /** 卡片描边粗细（沿用 XML 侧 0.5dp 的细描边观感） */
    val manageCardBorderWidth: Dp = 0.5.dp

    /** 卡片上胶囊标签的内边距 */
    val manageBadgePaddingHorizontal: Dp = 8.dp
    val manageBadgePaddingVertical: Dp = 1.dp
    /** 卡片标题右侧「已应用」纯标识圆点的直径（无文字，语义由无障碍描述承载） */
    val manageAppliedDotSize: Dp = 8.dp

    /** 配置编辑弹窗内容区最大高度，超出后内部滚动（避免长表单顶穿屏幕） */
    val dialogEditMaxHeight: Dp = 480.dp

    /** 配置列表条目左侧预览图的容器尺寸（气泡包等） */
    val managePreviewBoxSize: Dp = 44.dp

    // ── 书籍封面（AppBookCover）──

    /** 封面圆角，对齐 View 版 CoverImageView 的 12px 描边圆角 */
    val bookCoverCornerRadius: Dp = 4.dp

    // ── 经典详情页：Max 原生简介的默认留白与自然行高 ──
    val bookInfoClassicIntroInset: Dp = 8.dp
    val bookInfoClassicIntroMinHeight: Dp = 48.dp
    const val CLASSIC_INTRO_LINE_HEIGHT = 1.17f

    // ── 详情页：MD3 版式，视觉尺寸与触控尺寸分别定义 ──
    val bookInfoCoverWidth: Dp = 112.dp
    val bookInfoSpacing: Dp = 12.dp
    val bookInfoSmallSpacing: Dp = 4.dp
    val bookInfoSectionSpacing: Dp = 8.dp
    val bookInfoTagHorizontalPadding: Dp = 8.dp
    val bookInfoTagVerticalPadding: Dp = bookInfoSmallSpacing
    val bookInfoTouchTarget: Dp = 48.dp
    // MD3 Material Tonal：36dp 表面 / 20dp 图标；48dp 命中区不重叠。
    val bookInfoTopBarHeight: Dp = 64.dp
    val bookInfoTopBarButtonSize: Dp = 36.dp
    val bookInfoTopBarIconSize: Dp = 20.dp
    val bookInfoTopBarVisibleEdge: Dp = 16.dp
    val bookInfoTopBarTouchEdge: Dp = bookInfoTopBarVisibleEdge -
        (bookInfoTouchTarget - bookInfoTopBarButtonSize) / 2
    val bookInfoTopBarTouchGap: Dp = 0.dp
    val bookInfoActionMinHeight: Dp = 72.dp
    val bookInfoIconSize: Dp = 24.dp
    val bookInfoSourceIconSize: Dp = 14.dp
    val bookInfoFabIconSize: Dp = 18.dp
    val bookInfoFabSpacer: Dp = 88.dp
    /** 有标签时计入标签行触控区，无标签时只保留这段底距。 */
    val bookInfoHeaderBottomPadding: Dp = bookInfoSectionSpacing

    // ── 书架条目（列表 / 网格，尺寸对齐原 item_bookshelf_* 布局）──

    /** 标准列表条目：开启"显示外边框"时的内边距 */
    val shelfItemBorderPadding: Dp = 8.dp

    /** 条目默认内边距 */
    val shelfItemPadding: Dp = 4.dp

    /** 书架列表左右内边距（对齐原 RecyclerView 的 8dp padding） */
    val shelfContentHorizontalPadding: Dp = 8.dp

    /** 首个条目的额外上边距（对齐 View 侧 ItemDecoration 的首行补偿） */
    val shelfFirstItemExtraTop: Dp = 8.dp

    /** 条目外边框粗细 */
    val shelfItemBorderWidth: Dp = 0.8.dp

    /** 外边框填充透明度（对齐 View 侧 bookBorderBackground 的 0.41f） */
    const val SHELF_ITEM_BORDER_FILL_ALPHA = 0.41f

    /** 外边框描边与背景色的混合比例（对齐 View 侧 bookBorderBackground 的 0.22f） */
    const val SHELF_ITEM_BORDER_BLEND = 0.22f

    /** 标准列表封面宽度（高度按书本比例推导） */
    val shelfCoverWidth: Dp = 66.dp

    /** 紧凑列表封面宽度 */
    val shelfCoverWidthCompact: Dp = 48.dp

    /** 封面与文字列的间距 */
    val shelfCoverNameSpacing: Dp = 10.dp

    /** 书名相对文字列的起始内边距 */
    val shelfTitleStartPadding: Dp = 2.dp

    /** 书名与未读角标之间的间距 */
    val shelfBadgeRowSpacing: Dp = 8.dp

    /** 作者/阅读进度/最新章节行的图标尺寸（对齐 archive-main 的 14dp 小图标） */
    val shelfMetaIconSize: Dp = 14.dp

    /** meta 行图标与文字之间的间距 */
    val shelfMetaIconSpacing: Dp = 4.dp

    /** 书名行与首个 meta 行之间的间距（对齐 archive-main 的 6dp） */
    val shelfMetaFirstSpacing: Dp = 6.dp

    /**
     * meta 行之间的额外间距。
     *
     * 行高已显式压紧（见 BookshelfItemParts 的行高常量），行与行不再加 padding，
     * 观感对齐参考分支；紧凑列表的"作者 • 章节"分隔点仍复用它做左右留白。
     */
    val shelfMetaSpacing: Dp = 0.dp

    /** 阅读进度条与上一行、百分比的间距 */
    val shelfProgressSpacing: Dp = 2.dp

    /** 阅读进度条高度 */
    val shelfProgressThickness: Dp = 2.dp

    /** 阅读进度条的下内边距 */
    val shelfProgressVerticalPadding: Dp = 4.dp

    /** 阅读进度百分比与进度条的间距 */
    val shelfProgressPercentSpacing: Dp = 4.dp

    /**
     * 标签胶囊圆角。
     *
     * 对齐原 bg_tag 的 8dp 固定值，不走 composeActionShape：胶囊本体缩小后
     * 9dp 的主题圆角会让小胶囊接近半圆、显得更胖。
     */
    val shelfTagChipCornerRadius: Dp = 8.dp

    /**
     * 标签胶囊的水平内边距。
     *
     * 原 View 版 createTagView 写的是 setPadding(8,4,8,4)，单位是 px（约 2dp/1dp），
     * 这里取 4dp/2dp：比"px 当 dp 用"的原版稍宽松，但明显小于第一版误放的 8dp/4dp。
     */
    val shelfTagChipPaddingHorizontal: Dp = 4.dp

    /** 标签胶囊的垂直内边距 */
    val shelfTagChipPaddingVertical: Dp = 2.dp

    /** 标签胶囊描边粗细（对齐原 bg_tag 的 0.5dp） */
    val shelfTagChipBorderWidth: Dp = 0.5.dp

    /** 标签胶囊之间的水平间距（对齐原 Flexbox 子项 margin 4px×2 ≈ 2dp） */
    val shelfTagChipSpacing: Dp = 2.dp

    /** 标签胶囊换行时的垂直间距（对齐原 margin 2px×2 ≈ 1dp） */
    val shelfTagChipVerticalSpacing: Dp = 1.dp

    /** 标签区与上一行的间距 */
    val shelfTagRowsSpacing: Dp = 2.dp

    /** 简介与上一行的间距 */
    val shelfIntroSpacing: Dp = 4.dp

    /** 网格条目外内边距 */
    val shelfGridItemPadding: Dp = 4.dp

    /** 网格书名与封面之间的间距 */
    val shelfGridNameSpacing: Dp = 6.dp

    /** 列表样式文件夹封面的起始外边距 */
    val shelfFolderCoverStartMargin: Dp = 8.dp

    /** 列表样式文件夹封面的上外边距 */
    val shelfFolderCoverTopMargin: Dp = 8.dp

    /** 列表样式文件夹封面的下外边距 */
    val shelfFolderCoverBottomMargin: Dp = 12.dp

    /** 网格封面上的书名叠层内边距 */
    val shelfGridOverlayNamePadding: Dp = 4.dp

    /** 未读角标：字号以外的内边距 */
    val shelfBadgePaddingHorizontal: Dp = 4.dp

    /** 未读角标垂直内边距 */
    val shelfBadgePaddingVertical: Dp = 1.dp

    /** 未读角标最小尺寸 */
    val shelfBadgeMinSize: Dp = 14.dp

    /** 状态下标（角标 / 加载指示器）距条目边缘的间距 */
    val shelfBadgeMargin: Dp = 5.dp

    /** 列表条目加载指示器尺寸 */
    val shelfListLoadingSize: Dp = 26.dp

    /** 网格条目加载指示器尺寸 */
    val shelfGridLoadingSize: Dp = 22.dp

    /** 加载指示器线宽 */
    val shelfLoadingStrokeWidth: Dp = 2.dp

    /** 读取进度轨道的透明度（对齐 View 侧 25% 强调色轨道） */
    const val SHELF_PROGRESS_TRACK_ALPHA = 0.25f

    /** 封面宽高比：书本封面高度 = 宽度 × 该系数（对齐 CoverImageView 的 4/3） */
    const val BOOK_COVER_ASPECT = 4f / 3f

    // ── 发现页（书源列表 + 展开后的书源分类区）──

    /** 书源条目左右内边距（对齐原 item_find_book 根布局的 16dp） */
    val exploreRowHorizontalPadding: Dp = 16.dp

    /** 书源条目上内边距（对齐原根布局的 12dp；底部为 0，相邻条目间距就是这 12dp） */
    val exploreRowTopPadding: Dp = 12.dp

    /** 书源条目下内边距（原实现只有末项保留 12dp，这里并入列表的底部 contentPadding） */
    val exploreRowBottomPadding: Dp = 12.dp

    /** 书源标题行的左右内边距（对齐原 ll_title 的 10dp） */
    val exploreTitleHorizontalPadding: Dp = 10.dp

    /** 书源标题行的上下内边距（对齐原 ll_title 的 6dp） */
    val exploreTitleVerticalPadding: Dp = 6.dp

    /** 标题行尾部控件（加载圈 / 展开箭头）尺寸 */
    val exploreTitleIconSize: Dp = 20.dp

    /** 标题行尾部控件之间的间距（对齐原 rotate_loading 的 4dp marginRight） */
    val exploreTitleIconSpacing: Dp = 4.dp

    /** 展开加载指示器的线宽（对齐原 RotateLoading 的 1dp 细线） */
    val exploreTitleProgressStroke: Dp = 1.dp

    /** 书源分类区左右内边距（对齐原 8dp 容器 padding + 3dp flexbox padding） */
    val exploreKindsHorizontalPadding: Dp = 11.dp

    /** 分类区与标题行之间的间距（对齐原 flexbox 的 8dp marginTop + 3dp padding） */
    val exploreKindsTopSpacing: Dp = 11.dp

    /**
     * 分类项之间的间距。
     *
     * 对齐原 FlexboxLayout 的实际间隙：子项 margin 3dp×2 + divider 占位 8dp = 14dp。
     * 这个值直接决定断行组成（同一行能放下几个胶囊），不能凭观感取小值。
     *
     * 只用于分类区；「发现页管理」表单的项间距是另一套值，见
     * [exploreFormItemSpacingHorizontal]（参考分支 RowUiForm 的子项 margin 不同）。
     */
    val exploreKindSpacing: Dp = 14.dp

    /** 分类项左右内边距（原 item_fillet_* 的 12dp，收紧到 8dp 让胶囊内能显示更多文字） */
    val exploreKindHorizontalPadding: Dp = 8.dp

    /** 分类项上下内边距（对齐 item_fillet_* 的 4dp） */
    val exploreKindVerticalPadding: Dp = 4.dp

    /**
     * 下拉选择项里名称与当前值之间的间距。
     *
     * 参考实现是 Spinner（名称与值之间没有显式间距），这里收紧到 8dp：
     * 胶囊宽度由书源的 flexBasisPercent 决定且往往只有 1/3 行宽，间距越小值能显示的字越多。
     */
    val exploreSelectValueSpacing: Dp = 8.dp

    /**
     * 「发现页管理」表单的项间距（横向）。
     *
     * 对齐参考分支 RowUiForm.createRowLayoutParams 的子项 margin：4dp×2 = 8dp。
     * 与分类区的 [exploreKindSpacing]（14dp）不同源，不能混用。
     */
    val exploreFormItemSpacingHorizontal: Dp = 8.dp

    /** 「发现页管理」表单的项间距（纵向）：参考分支子项 margin 6dp×2 = 12dp */
    val exploreFormItemSpacingVertical: Dp = 12.dp

    /** usehtml 文本内容的内边距（对齐原 ScrollTextView 的 8dp） */
    val exploreHtmlContentPadding: Dp = 8.dp

    /** usehtml 文本内容的最小高度（对齐原 ScrollTextView 的 minHeight 48dp） */
    val exploreHtmlMinHeight: Dp = 48.dp

    /** usehtml 图片可用宽度在屏幕宽度上的扣减（对齐原实现减去的 48dp 左右留白） */
    val exploreHtmlImageMargin: Dp = 48.dp

    /** useweb 内容加载中的占位高度（对齐原 120dp 的 loading 高度） */
    val exploreWebLoadingHeight: Dp = 120.dp

    /** 标题行背景填充透明度（对齐 bg_find_book_group 的 transparent10 = 6%） */
    const val EXPLORE_TITLE_BG_ALPHA = 0.063f

    // ── 订阅页（RSS 源网格）──

    /** 网格单元的内边距（对齐原 item_rss 根布局的 16dp） */
    val rssGridItemPadding: Dp = 16.dp

    /**
     * 订阅源单元自身的左右内边距。
     *
     * 四列网格里每列只有 ~90dp，用 [rssGridItemPadding] 的 16dp 会把图标两侧吃掉 32dp。
     * NG 的 `RssTile` 是 horizontal 8dp / vertical 16dp，这里拆开照抄：横向收紧、纵向留足。
     */
    val rssGridCellPaddingHorizontal: Dp = 8.dp

    /** 订阅源单元自身的上下内边距（同 NG `RssTile` 的 vertical 16dp） */
    val rssGridCellPaddingVertical: Dp = 16.dp

    /** 订阅源图标尺寸（对齐原 iv_icon 的 50dp） */
    val rssGridIconSize: Dp = 50.dp

    /** 订阅源图标圆角（对齐原 FilletImageView 的 radius 12dp） */
    val rssGridIconCornerRadius: Dp = 12.dp

    /** 图标与名称之间的间距（NG `RssTile` 的 Spacer 12dp，比原布局的 16dp 紧一档） */
    val rssGridNameSpacing: Dp = 12.dp

    /** 名称区最小高度：两行 17dp 行高，单行名称的格子也占两行，网格行高因此整齐（同 NG） */
    val rssGridNameMinHeight: Dp = 34.dp

    /** 订阅源长按菜单的图标尺寸（Material 长按菜单的前置图标档位） */
    val rssGridMenuIconSize: Dp = 20.dp

    // ── 订阅页顶栏（对齐 NG RssTopBar 的紧凑横排）──
    /** 顶栏左右留白：与发现页紧凑顶栏 12dp 同档，四角留白靠它 */
    val rssTopBarHorizontalPadding: Dp = 12.dp
    /** 搜索框上下留白：36dp 输入框 + 上下各 10dp 撑满 56dp 顶栏高度 */
    val rssTopBarFieldVerticalPadding: Dp = 10.dp
    /** 搜索框与动作钮之间的间距：8dp 够分开两者又不浪费窄条宽度 */
    val rssTopBarActionSpacing: Dp = 8.dp
    /** 订阅首页 36dp 高的透明搜索框，描边和输入区使用相同的圆角。 */
    val rssTopBarCornerRadius: Dp = 16.dp
    /** 顶栏动作钮可见块尺寸（同 NG 的 36dp；外圈另留 48dp 命中区） */
    val rssTopBarActionSize: Dp = 36.dp

    // ── 顶栏菜单（逐项对齐 NG `NgExpandableActionMenu` 的 DROPDOWN 变体）──
    //
    // 2026-11-14 用户实机反馈：订阅页右上角弹出来的菜单「尺寸要模仿 NG，尤其是分组箭头太大」。
    // 此前这里用的是 Material3 `DropdownMenuItem` 的默认几何，它比 NG 整套大一圈：
    //
    //   项                | Material3 默认 | NG      | 差距
    //   ------------------|---------------|---------|------
    //   行最小高度         | 48dp          | 44dp    | -4dp
    //   正文字号           | bodyLarge 16sp| bodyMedium 14sp | -2sp
    //   前置图标           | 24dp          | 20dp    | -8dp 面积
    //   展开箭头           | 24dp          | 18dp    | 用户点名「太大」
    //   容器圆角           | 4dp           | 18dp    | 形状完全不同
    //   分隔线             | 通栏          | 左右各内缩 12dp |
    //
    // 数值来源是 NG 仓库 `ui/design/components/compose/NgExpandableActionMenu.kt`
    // 的 `NgExpandableActionMenuRow` 与 `NgExpandableActionMenu` 默认参数，不是估的。

    /** 菜单行最小高度：NG `rowMinHeight` 默认 44dp */
    val ngMenuRowMinHeight: Dp = 44.dp

    /** 菜单行左右内边距：NG 行 `padding(horizontal = 12.dp)` */
    val ngMenuRowHorizontalPadding: Dp = 12.dp

    /** 菜单前置图标尺寸：NG 图标与承载 Box 同为 20dp */
    val ngMenuIconSize: Dp = 20.dp

    /** 图标（或勾选、箭头）与文字之间的间距：NG `Spacer(10.dp)` */
    val ngMenuIconSpacing: Dp = 10.dp

    /**
     * 展开箭头绘制尺寸：NG 把 18dp 的箭头画在 20dp 的 Box 里。
     *
     * 这一项是用户实机反馈里唯一被点名「太大」的：Material 会把 24dp 的
     * `ic_arrow_right` 原尺寸塞进 `trailingIcon` 槽，比行内文字还高。
     */
    val ngMenuChevronSize: Dp = 18.dp

    /** 菜单容器圆角：NG `NgTheme.shapes.largeDp` = 18dp */
    val ngMenuCornerRadius: Dp = 18.dp

    /** 菜单宽度下限：NG `rememberNgExpandableActionMenuContentWidth` 的 `minWidth` */
    val ngMenuMinWidth: Dp = 96.dp

    /** 菜单宽度上限：NG 内容测量后 `coerceAtMost(240.dp)` */
    val ngMenuMaxWidth: Dp = 240.dp

    /** 菜单分隔线左右内缩：NG `padding(horizontal = 12.dp, vertical = 3.dp)` */
    val ngMenuDividerHorizontal: Dp = 12.dp

    /** 菜单分隔线上下内缩：同上 */
    val ngMenuDividerVertical: Dp = 3.dp

    /** 菜单投影：NG `NgTheme.effects.overlayElevationDp` 默认 8 */
    val ngMenuShadowElevation: Dp = 8.dp

    // ── 阅读订阅源顶栏（对齐 NG `RssPageTopBar` 的通栏紧凑形态）──
    //
    // NG 这一页的顶栏不是列表页那种悬浮卡片，而是**通栏**一条：状态栏下方 44dp 行、
    // 左右 6dp、上下 2dp 内缩，标题 16sp 居中，右侧「第一个动作直显 + 网格菜单」。
    // 阅读页主体是通栏 WebView，顶栏若做成卡片会在上方露出一条页面底色，与网页内容断开。

    /** 阅读订阅源页顶栏行高：NG `RssPageTopBar` 的 `height(44.dp)` */
    val readRssTopBarHeight: Dp = 44.dp

    /** 顶栏行内左右留白：NG `padding(horizontal = 6.dp)` */
    val readRssTopBarHorizontalPadding: Dp = 6.dp

    /** 顶栏行内上下留白：NG `padding(vertical = 2.dp)`，44dp - 4dp = 40dp 正好放下动作槽 */
    val readRssTopBarVerticalPadding: Dp = 2.dp

    /** 动作槽边长：NG 用 `endActionSlotCount * 40dp`，标题让位量按它算 */
    val readRssTopBarActionSlot: Dp = 40.dp

    /** 标题两侧余量：NG `(endActionSlotCount * 40 + 4).dp` 里的那个 4dp */
    val readRssTopBarTitleGap: Dp = 4.dp

    // ── 发现列表页（ExploreShow，对齐原 View 布局）──

    /** 列表条目内边距（对齐 item_search 封面与文字列的 8dp margin） */
    val exploreShowItemPadding: Dp = 8.dp

    /** 列表条目封面尺寸（对齐 item_search 的 iv_cover 80x110dp） */
    val exploreShowListCoverWidth: Dp = 80.dp
    val exploreShowListCoverHeight: Dp = 110.dp

    /** 书架状态角标尺寸（对齐 iv_in_bookshelf 的 18dp） */
    val exploreShowShelfBadgeSize: Dp = 18.dp

    /** 书架状态角标到封面的间距与内边距（对齐 margin/padding 4dp/2dp） */
    val exploreShowShelfBadgeMargin: Dp = 4.dp
    val exploreShowShelfBadgePadding: Dp = 2.dp

    /** 书架状态角标背景圆角（对齐 bg_shelf_icon 的 4dp） */
    val exploreShowShelfBadgeCornerRadius: Dp = 4.dp

    /** 网格/瀑布流小绿点与书名的间距（对齐 marginEnd 3dp） */
    val exploreShowShelfDotSpacing: Dp = 3.dp

    /** 分类标签胶囊：内边距 / 圆角 / 间距（对齐 LabelsBar 的 3px padding、2px 圆角与 margin） */
    val exploreShowLabelPaddingHorizontal: Dp = 3.dp
    val exploreShowLabelCornerRadius: Dp = 2.dp
    val exploreShowLabelSpacing: Dp = 2.dp

    /** 左右滑动手势切换分类的最小水平距离 */
    val exploreShowMinSwipeDistance: Dp = 100.dp

    /** 屏蔽进度悬浮芯片的圆角与阴影（对齐原 Compose 芯片 16dp/4dp） */
    val exploreShowBlockChipCornerRadius: Dp = 16.dp
    val exploreShowBlockChipShadowElevation: Dp = 4.dp

    /** 分类网格选择弹窗：每行列数与容器透明度（对齐参考分支 tag picker 的 3 列磨砂观感） */
    const val TAG_DIALOG_COLUMNS = 3
    const val TAG_DIALOG_CONTAINER_ALPHA = 0.92f

    /** 顶栏高度：新版发现/订阅头部行自占的高度（对齐旧版 TitleBar 的 toolbar 56dp） */
    val topBarHeight: Dp = 56.dp

    // ── 紧凑顶栏（AppPageCompactTopBar，参考发现页窄条）──

    /** 紧凑顶栏行高：比 [topBarHeight] 矮 4dp，视觉更轻 */
    val compactTopBarHeight: Dp = 52.dp

    /** 紧凑顶栏卡片四角圆角 */
    val compactTopBarCornerRadius: Dp = 16.dp

    /** 紧凑顶栏卡片距屏幕左右边界的内缩 */
    val compactTopBarOuterHorizontal: Dp = 12.dp

    /** 紧凑顶栏卡片距状态栏的上边距（悬浮观感来源） */
    val compactTopBarOuterTop: Dp = 8.dp

    /** 紧凑顶栏卡片距内容区的下边距 */
    val compactTopBarOuterBottom: Dp = 6.dp

    /** 紧凑顶栏标题与返回键之间的水平留白 */
    val compactTopBarTitleSpacing: Dp = 4.dp

    /**
     * 紧凑顶栏图标按钮的命中区边长。
     *
     * 固定 48dp（theme-styles.md §15.3 强制下限）。52dp 行高容得下，不会溢出。
     * 曾经压到 40dp 想把宽度让给标题，但那等于把触控目标削到 40dp：IconButton 内部虽然调
     * minimumInteractiveComponentSize，外层 size(40dp) 会先把约束固定成 40dp，内部强制被
     * coerce 回 40dp，量出来就是 40dp 热区。§15.3 明确禁止靠缩小命中区换紧凑，视觉紧凑只能
     * 从字号、内缩、留白上省。
     */
    val compactTopBarIconTouchSize: Dp = 48.dp

    /**
     * 紧凑顶栏内页码芯片的水平内缩。
     *
     * Material3 TextButton 默认 minWidth 64dp + 左右各 12dp 内缩，在 52dp 的窄条里
     * 光一个"第 N 页"就吃掉约 90dp；压到 8dp 内缩后约省 20dp 给标题。
     */
    val compactTopBarChipPaddingHorizontal: Dp = 8.dp

    /**
     * 紧凑顶栏内页码芯片的高度。
     *
     * 取 48dp 而非更矮的胶囊：TextButton 不像 IconButton 那样自带
     * minimumInteractiveComponentSize（Button/Surface 路径里没有这道强制），写 34dp 就是实打实的
     * 34dp 热区。芯片只压缩水平内缩，不动垂直热区。
     */
    val compactTopBarChipHeight: Dp = 48.dp

    /** 紧凑顶栏刷新态转圈的直径 */
    val compactTopBarProgressSize: Dp = 18.dp

    /** 紧凑顶栏刷新态转圈的线宽 */
    val compactTopBarProgressStroke: Dp = 2.dp

    /** 书架状态小绿点尺寸（列表 8dp、网格/瀑布流 6dp，对齐 CircleImageView） */
    val exploreShowShelfDotSizeList: Dp = 8.dp
    val exploreShowShelfDotSizeSmall: Dp = 6.dp

    /** 列表条目内各行的纵向间距（对齐 name container 与文字列的 3dp 间距） */
    val exploreShowRowSpacing: Dp = 3.dp

    /** 分类 Tab 容器内边距（对齐 tabs_container 的 8/4dp） */
    val exploreShowTabsHorizontalPadding: Dp = 8.dp
    val exploreShowTabsVerticalPadding: Dp = 4.dp

    /** 分类 Tab 行之间的间距（对齐行 bottomMargin 2dp） */
    val exploreShowTabRowSpacing: Dp = 2.dp

    /** 分类 Tab 内边距（对齐 createTabView 的 12/6dp） */
    val exploreShowTabHorizontalPadding: Dp = 12.dp
    val exploreShowTabVerticalPadding: Dp = 6.dp

    /** 分类 Tab 之间的间距（对齐 marginEnd 6dp） */
    val exploreShowTabSpacing: Dp = 6.dp

    /** 分类 Tab 圆角与描边粗细（对齐 createTabBackground 的 16dp/1dp） */
    val exploreShowTabCornerRadius: Dp = 16.dp
    val exploreShowTabBorderWidth: Dp = 1.dp

    /** 选中 Tab 自动滚入视野时的边缘留白（对齐 ensureTabVisible 的 12dp） */
    val exploreShowTabVisiblePadding: Dp = 12.dp

    /** 网格/瀑布流的列间距 = clamp(列宽 * 5%, 2dp..80dp)，换算后按半份作条目边距 */
    const val EXPLORE_SHOW_COLUMN_SPACING_RATIO = 0.05f
    val exploreShowMinColumnSpacing: Dp = 2.dp
    val exploreShowMaxColumnSpacing: Dp = 80.dp

    /** 网格书名与封面的间距（对齐 item_explore_show_grid 的 4dp） */
    val exploreShowGridNameSpacing: Dp = 4.dp

    /** 瀑布流卡片内文字边距（对齐 6dp） */
    val exploreShowWaterfallPadding: Dp = 6.dp

    /** 瀑布流卡片边框粗细（对齐 card_border_background_no_radius 的 0.8dp） */
    val exploreShowWaterfallBorderWidth: Dp = 0.8.dp

    /** 瀑布流卡片背景填充透明度（对齐 card_bg_water #69 的 41%） */
    const val EXPLORE_SHOW_WATERFALL_FILL_ALPHA = 0.41f

    /** 瀑布流卡片边框透明度（对齐 card_border_water #39 的 22%） */
    const val EXPLORE_SHOW_WATERFALL_BORDER_ALPHA = 0.22f

    /** 加载更多 footer 的 spinner 尺寸与上下留白（对齐 view_load_more 的 36dp/6dp） */
    val exploreShowLoadMoreSize: Dp = 36.dp
    val exploreShowLoadMoreSpacing: Dp = 6.dp
    val exploreShowLoadMorePadding: Dp = 10.dp
    val exploreShowLoadMoreStrokeWidth: Dp = 2.dp

    /** 屏蔽进度悬浮芯片的内边距与外边距（对齐原 Compose 芯片 16/8dp） */
    val exploreShowBlockChipPaddingHorizontal: Dp = 16.dp
    val exploreShowBlockChipPaddingVertical: Dp = 8.dp
    val exploreShowBlockChipOuterHorizontal: Dp = 16.dp
    val exploreShowBlockChipOuterTop: Dp = 8.dp

    /** 新版发现分类区的最大高度（超高时内部滚动，保证内容列表可见） */
    val exploreShowKindsMaxHeight: Dp = 280.dp

    // ── 新版订阅文章布局（对齐 item_rss_article_1/4 的图高）──

    /** 单列大图条目的图片高度（对齐 item_rss_article_1 的 220dp） */
    val rssModernCardImageHeight: Dp = 220.dp

    /** 三列网格条目的图片高度（对齐 item_rss_article_4 的 182dp） */
    val rssModernCompactImageHeight: Dp = 182.dp

    // ── 弹窗 ──

    /** 单选列表弹窗的选项区最大高度，超出后滚动，避免弹窗顶穿屏幕 */
    val dialogOptionsMaxHeight: Dp = 320.dp

    /** 更新说明保留原有内边距和屏高上限，长日志交给 ScrollTextView 滚动。 */
    val updateNotesPadding: Dp = 12.dp
    const val UPDATE_NOTES_HEIGHT_FRACTION = 0.6f

    // ── 通用快速滚动条（VerticalScrollbar）──
    // 第一层提示进度，长按后展开第二层；视觉尺寸与命中区分开。

    /** 共享轨道允许事件透传；只有当前指示块附近的 48dp 命中框可激活。 */
    val scrollbarRailWidth: Dp = 48.dp
    val scrollbarTouchTarget: Dp = 48.dp
    val scrollbarIndicatorWidth: Dp = 3.dp
    val scrollbarIndicatorHeight: Dp = 36.dp
    val scrollbarEdgeInset: Dp = 2.dp
    const val SCROLLBAR_INDICATOR_BLEND = 0.12f
    const val SCROLLBAR_INDICATOR_ALPHA_LIGHT = 0.30f
    const val SCROLLBAR_INDICATOR_ALPHA_DARK = 0.48f

    /** 浮动拖柄宽度 */
    val scrollbarHandleWidth: Dp = 20.dp

    /** 浮动拖柄高度：能放下上下两个箭头 */
    val scrollbarHandleHeight: Dp = 44.dp

    /** 浮动拖柄圆角 */
    val scrollbarHandleCornerRadius: Dp = 10.dp

    /** 浮动拖柄描边粗细 */
    val scrollbarHandleBorderWidth: Dp = 0.5.dp

    /** 拖柄内箭头尺寸 */
    val scrollbarChevronSize: Dp = 14.dp

    /** 两个箭头之间的间距 */
    val scrollbarChevronSpacing: Dp = 1.dp

    /** 拖柄上下内缩：拖柄不会贴到列表首尾 */
    val scrollbarVerticalPadding: Dp = 8.dp

    /** 拖柄投阴影高度（墨水屏用 0） */
    val scrollbarHandleShadowElevation: Dp = 2.dp
    val scrollbarHandleShadowElevationEInk: Dp = 0.dp

    /** 拖柄底色掺入主题主色的比例（日间 / 夜间），让拖柄比纯容器色更"活"一点 */
    const val SCROLLBAR_HANDLE_BLEND_LIGHT = 0.06f
    const val SCROLLBAR_HANDLE_BLEND_DARK = 0.12f

    /** 拖柄整体透明度（日间 / 夜间；墨水屏不透明） */
    const val SCROLLBAR_HANDLE_ALPHA_LIGHT = 0.90f
    const val SCROLLBAR_HANDLE_ALPHA_DARK = 0.94f

    /** 拖柄描边色透明度（常规 / 墨水屏） */
    const val SCROLLBAR_HANDLE_BORDER_ALPHA = 0.14f
    const val SCROLLBAR_HANDLE_BORDER_ALPHA_EINK = 0.42f

    /** 拖柄阴影色透明度（日间 / 夜间） */
    const val SCROLLBAR_HANDLE_SHADOW_ALPHA_LIGHT = 0.12f
    const val SCROLLBAR_HANDLE_SHADOW_ALPHA_DARK = 0.28f

    /** 拖柄内箭头颜色相对主色的透明度 */
    const val SCROLLBAR_HANDLE_ICON_ALPHA = 0.86f

    // ── 文字操作菜单与划线操作区（TextActionMenu / TextHighlightPanel）──
    // 这一组原来散落在两个 Compose 文件的私有常量里（theme-styles.md §7.2）。
    // 圆角不在这里：一律经 composePanelShape() / composeActionShape() 从 lib/theme/UiCorner 取。

    /**
     * 菜单项图标的绘制边长（视觉尺寸，命中区由单元格宽高保证）。
     *
     * 与 NG 的 `ActionIcon(sizeDp = 20)` 同值（2026-11-14 核 NG 源码确认）。
     * 旧注释写「NG 同值 24dp」是错的：24dp 是本仓自己抬上去的，
     * 用户对照 NG 反馈「长按菜单太大」，这里回落到 NG 的 20dp。
     * 竖排「图标 20 + 2dp 间隙 + 11sp 标签」≈ 34dp，52dp 行高上下各留 9dp。
     */
    val textMenuIconSize: Dp = 20.dp

    /**
     * 整排菜单的行高，与 NG 的 TEXT_SELECTION_TOOLBAR_HEIGHT_DP 同值。
     *
     * 图标在上、标签在下竖排后，行高就是「图标 + 间隙 + 标签」的总和（24 + 2 + 12 ≈ 38dp），
     * 52dp 给上下各留约 7dp 呼吸空间，同时仍高于 48dp 命中区下限。
     */
    val textMenuToolbarHeight: Dp = 52.dp

    /**
     * 单个菜单项格子的**标准宽度**，也是横向命中区下限（§15.3 的 48dp）。
     *
     * 取「固定格子宽」而不是按内容自适应：自适应时标签长短不一会让每项宽窄不齐，
     * 整排看起来比实际更臃肿（2026-11-05 反馈的「长按菜单太胖」）。
     *
     * 56dp 的来历：竖排后格子宽度由标签决定，`labelSmall`(11sp) 下四字标题
     * （「网页搜索」「删除划线」）约 44dp，加左右各 4dp 内边距是 52dp，
     * 56dp 留出余量又不浪费；NG 在 336dp 基础宽里给 5 个槽位，折算下来每格 60dp，同一量级。
     *
     * 一行放几格不写死：由 popup 实际可用宽度除以本值算出（见 TextActionMenu 的
     * menuRowMetrics），窄屏 / 分屏时自动少放一格，绝不让格子被挤到 48dp 以下。
     */
    val textMenuCellWidth: Dp = 56.dp

    /** 菜单项左右内边距。竖排后主要防标签贴边，不再是横向胖瘦的决定因素 */
    val textMenuCellHorizontalPadding: Dp = 4.dp

    /**
     * 「更多」纵向面板的最小宽度，与 NG 的 TEXT_SELECTION_MORE_PANEL_WIDTH_DP 同值。
     *
     * 用 widthIn(min) 而不是写死：面板里会出现系统文本处理菜单的第三方应用名
     * （「用 XX 搜索」），写死 156dp 会把它截成省略号，min 则让它按需撑开。
     */
    val textMenuMorePanelWidth: Dp = 156.dp

    /**
     * 「更多」面板里每个条目的行高。
     *
     * 「更多」面板里每个条目的行高，取 NG 的 TEXT_SELECTION_MORE_ACTION_HEIGHT_DP = 44dp。
     *
     * 旧值 48dp 是为了守住 accessibility.md §15.3 的 48dp 命中区下限而刻意不照抄 NG；
     * 用户已明确不再采用上游 UI 规范、并要求按 NG 的大小收敛，这里回到 NG 原值。
     * 条目仍是「图标 + 标题」整行可点，横向命中区由面板宽度保证。
     */
    val textMenuMoreItemHeight: Dp = 44.dp

    /**
     * 菜单卡片与屏幕左右边缘的最小距离。
     *
     * 用途不是给卡片加 padding，而是**反算一行能放几格**：popup 宽度不再由内容自适应
     * （自适应会让 7 个可见项折成两行，即 2026-11-05 反馈的「长按菜单太胖」），
     * 而是按「屏宽 - 两侧留白 - 卡片内边距」算出可用宽度，再除以
     * [textMenuCellWidth] 得到槽位数，以固定宽度一次排开。
     */
    val textMenuScreenMargin: Dp = 8.dp

    /**
     * 「更多」面板的最大高度。
     *
     * 面板条目来自系统文本处理菜单，第三方应用装得越多条目越多，上不封顶；
     * 不限高会把整张卡片顶出屏幕（popup 是 WRAP_CONTENT，超出部分直接看不见也点不到）。
     * 取值 = 6 条 × [textMenuMoreItemHeight] + 上下 [textMenuMorePanelVerticalPadding]，
     * 再高就交给面板内部滚动。
     */
    val textMenuMorePanelMaxHeight: Dp = 272.dp

    /**
     * 「更多」面板内容区的上下内边距，对齐 NG 的 MORE_PANEL_VERTICAL_PADDING_DP = 4dp。
     *
     * NG 的面板没有分隔线，全靠这圈留白把条目与窗口边缘分开；
     * 本仓旧实现用一条 divider 代替，两种做法都不留空隙时条目会贴着圆角裁切。
     */
    val textMenuMorePanelVerticalPadding: Dp = 4.dp

    /** 「更多」面板条目的左右内边距 */
    val textMenuMoreItemHorizontalPadding: Dp = 10.dp

    /** 「更多」面板条目里图标与标题的间隙。横排，所以是左右间隙 */
    val textMenuMoreItemIconGap: Dp = 8.dp

    /** 菜单项图标与标题之间的间隙（竖排，即上下间隙） */
    val textMenuCellIconGap: Dp = 2.dp

    /** 菜单卡片内边距 */
    val textMenuCardPadding: Dp = 10.dp

    /** 菜单卡片发丝描边宽度 */
    val textMenuCardBorderWidth: Dp = 1.dp

    /**
     * 「更多」按钮宽度，对齐 NG 的 TEXT_SELECTION_PAGE_BUTTON_WIDTH_DP = 36dp。
     *
     * 旧值 48dp 是按 48dp 命中区下限取的；用户已对照 NG 反馈「菜单太大」、
     * 并明确不再采用上游 UI 规范，这里回到 NG 原值。
     * 高度仍占满 52dp 工具条，纵向命中区不受影响。
     */
    val textMenuMoreTouchSize: Dp = 36.dp

    /** 「更多」图标绘制边长，对齐 NG 的 `ActionIcon(sizeDp = 20)` */
    val textMenuMoreIconSize: Dp = 20.dp

    /**
     * 划线样式条宽度。同时用于 popup 居中估算，两边必须同源。
     *
     * 296dp 是按 NG 的组件尺寸精确加出来的：
     * 4 个 36dp 按钮 + 3 个 4dp 间隙 + 4dp 色条前间距 = 160dp，
     * 5 个 26dp 色点 = 130dp，合计 290dp，留 6dp 余量。
     *
     * 旧值 284dp 是「按钮 40dp、色点触摸区 32dp」时代的值：色条可用宽只剩
     * 284 − (4×40 + 18) = 106dp，装不下 5×32dp 的色点，第 4、5 个颜色被裁到
     * 可视区之外（用户实测「颜色只有三个可选」）。组件尺寸改小后必须同步放宽本条，
     * 否则样式条仍会把色点裁掉；反过来，放宽后也不再有裁切。
     */
    val highlightStyleBarWidth: Dp = 296.dp

    /** 划线样式条高度，对齐 NG 的 TEXT_HIGHLIGHT_EDITOR_HEIGHT_DP = 40dp */
    val highlightStyleBarHeight: Dp = 40.dp

    /** 样式 / 备注按钮的边长，对齐 NG 的 36dp 圆形按钮 */
    val highlightChipTouchSize: Dp = 36.dp

    /** 样式按钮内图标的绘制边长，对齐 NG 的 23dp 图标框（内含 19sp 的「A」） */
    val highlightChipIconSize: Dp = 23.dp

    /** 样式条内各按钮之间的间隙。旧值 3dp，点起来像连体键 */
    val highlightChipSpacing: Dp = 4.dp

    /** 样式按钮与颜色条之间的分隔间距，对齐 NG 的 Spacer(4dp) */
    val highlightChipColorGap: Dp = 4.dp

    /** 颜色条高度，对齐 NG 的 36dp 胶囊 */
    val highlightColorBarHeight: Dp = 36.dp

    /**
     * 单个颜色圆点的命中区边长（**已不参与布局**）。
     *
     * 原实现给每个色点固定 26dp 命中区、再用 `SpaceEvenly` 排布；面板最小宽度
     * 220dp 时颜色条只剩约 100dp（三个 36dp 样式钮先吃掉 120dp），
     * 5 × 26dp = 130dp 放不下，五个色点互相压住、命中区交叠。
     * 现在改为 `Modifier.weight(1f)` 均分颜色条，整格（约 36dp 高 × 条宽/5）可点。
     *
     * 保留这个常量只作历史参照（NG 的 26dp），不要再接回布局。
     */
    val highlightColorDotTouchSize: Dp = 26.dp

    /**
     * 色点直径（选中 / 未选中），对齐 NG 的 24dp / 21dp。
     *
     * 旧值 14 / 12dp 放在划线段里几乎是一粒米，NG 的色点本身就是主视觉。
     */
    val highlightColorDotSizeSelected: Dp = 24.dp
    val highlightColorDotSize: Dp = 21.dp

    /**
     * 选中色点内的对勾图标边长，对齐 NG 的 15dp。
     *
     * NG 用「24dp 色点 + 15dp 深色对勾」表达选中，本仓旧实现是
     * 「14dp 色点 + 20dp 外环」。色点放大到 24dp 后在 26dp 命中区里已放不下外环，
     * 改为同款对勾。
     */
    val highlightColorDotCheckSize: Dp = 15.dp

    /** 备注输入框卡片本体高度（不含顶部三角指针），对齐 NG 的 50dp */
    val highlightNoteCardHeight: Dp = 50.dp

    /** 备注输入框卡片的左右内边距 */
    val highlightNoteCardPadding: Dp = 12.dp

    /** 备注输入框卡片描边宽度 */
    val highlightNoteCardBorderWidth: Dp = 1.dp

    /** 备注输入框的最小 / 最大高度（长备注时向上长，超过则内部滚动） */
    val highlightNoteEditorMinHeight: Dp = 56.dp
    val highlightNoteEditorMaxHeight: Dp = 148.dp

    /** 备注确认圆钮的直径与图标边长 */
    val highlightNoteConfirmSize: Dp = 36.dp
    val highlightNoteConfirmIconSize: Dp = 20.dp

    /**
     * 备注框顶部三角指针的宽 / 高 / 水平内缩。
     *
     * 宽高对齐 NG 的 14×8dp；内缩取 NG 的 13dp（旧值 16dp 没有出处）。
     */
    val highlightNotePointerWidth: Dp = 14.dp
    val highlightNotePointerHeight: Dp = 8.dp
    val highlightNotePointerInset: Dp = 13.dp

    /** 面板最大 / 最小宽度 */
    val highlightPanelMaxWidth: Dp = 320.dp
    val highlightPanelMinWidth: Dp = 220.dp

    /**
     * 面板各段之间的竖向间距，对齐 NG 的 TEXT_HIGHLIGHT_EDITOR_GAP_DP = 4dp。
     *
     * 旧值 10dp 让拆块后的菜单看起来仍挤在「一大坨」里：NG 的块与块之间只留一条缝，
     * 卡片边界本身就完成分层，间距不需要再帮忙分隔。
     */
    val highlightSectionGap: Dp = 4.dp

    /** 备注框与样式条之间的额外间距，对齐 NG 的 TEXT_HIGHLIGHT_NOTE_EDITOR_GAP_DP = 4dp */
    val highlightNoteEditorGap: Dp = 4.dp

    /** 备注摘要行的内边距与图标边长 */
    val highlightNoteSummaryHorizontalPadding: Dp = 10.dp
    val highlightNoteSummaryVerticalPadding: Dp = 7.dp
    val highlightNoteSummaryIconSize: Dp = 13.dp

    // ── 备注预览卡（有备注的划线点开时先显示这一屏）──
    // 对应 NG 的 TEXT_HIGHLIGHT_NOTE_PREVIEW_* 一组常量。
    //
    // 为什么预览卡与工具条是两个形态、而不是同屏两段：备注可能很长，
    // 和样式条叠在一起会把卡片顶到遮住正文；先给一整块可滚动的备注区，
    // 想看样式再点右上角进工具条，这与 NG 的 TextHighlightPopupMode 两步流一致。

    /** 预览卡最小宽度（NG 176dp）。再窄时一行只放得下七八个字，读备注要不停滚动 */
    val highlightNotePreviewMinWidth: Dp = 176.dp

    /**
     * 预览卡最小高度。
     *
     * 不是为文本留的——一行备注加上下内边距只有 48dp 出头，而是为右上角那个按钮留的：
     * 按钮命中区 [highlightNotePreviewActionTouchSize] 从卡片上沿内缩
     * [highlightNotePreviewActionInset] 起算，卡片比 52dp 还矮时按钮会溢出圆角之外。
     */
    val highlightNotePreviewMinHeight: Dp = 56.dp

    /**
     * 预览卡最大高度，超出部分卡片内部滚动。
     *
     * 取 NG 的 `TEXT_HIGHLIGHT_NOTE_PREVIEW_MAX_HEIGHT_FLOOR_DP` = 180dp（第 11 项）。
     *
     * 旧值是 240dp，理由是「比例算出来的高度要在 showAtLocation 前估准、拿不到 inset」。
     * 那个理由只否掉了 NG 的 `可用高 × 0.4` 浮动项，不该连带把固定上界也抬高：
     * 240dp 在 440dpi 的竖屏上占屏高 20% 以上，一条两行备注也会撑出一大块空白卡片，
     * 用户实测反馈「备注预览太大」（NG 观感合适）。这里只取 NG 的固定 floor，不引入比例项。
     */
    val highlightNotePreviewMaxHeight: Dp = 180.dp

    /** 预览卡备注文本的上 / 下内边距 */
    val highlightNotePreviewTextPaddingVertical: Dp = 14.dp

    /** 预览卡备注文本的左内边距 */
    val highlightNotePreviewTextPaddingStart: Dp = 16.dp

    /**
     * 预览卡备注文本的右内边距。
     *
     * 刻意远大于左边：右上角要留出「进入工具条」按钮的位置，正文若贴着右边写，
     * 长备注的第一行会被按钮压住。
     *
     * 取 NG 的 `TEXT_HIGHLIGHT_NOTE_PREVIEW_TEXT_HORIZONTAL_SPACE_DP`（74dp）减去
     * [highlightNotePreviewTextPaddingStart]（16dp）= 58dp，两边留白口径一致（第 11 项）。
     */
    val highlightNotePreviewTextPaddingEnd: Dp = 58.dp

    /**
     * 预览卡右上角按钮的命中区边长。
     *
     * NG 取 44dp，这里**刻意不照抄**：accessibility.md §15.3 的 48dp 下限是硬规则，
     * 「追求紧凑布局时不得牺牲可点击区域」。按钮视觉尺寸仍由
     * [highlightNotePreviewActionBadgeSize] 的圆形底板决定，只有透明命中区放大到 48dp。
     */
    val highlightNotePreviewActionTouchSize: Dp = 48.dp

    /** 预览卡右上角按钮内层圆形底板的边长（视觉尺寸） */
    val highlightNotePreviewActionBadgeSize: Dp = 30.dp

    /** 预览卡右上角按钮图标边长 */
    val highlightNotePreviewActionIconSize: Dp = 18.dp

    /** 预览卡右上角按钮距卡片上 / 右沿的距离 */
    val highlightNotePreviewActionInset: Dp = 2.dp

    // ── 听书播放器（ReadAloudPlayer）──
    //
    // 这一组对齐 NG `ui/book/read/aloud/ReadAloudPlayerScreen.kt` 的实测几何。
    // 2026-12-06 用户反馈「听书 UI 被改得太难看」：旧实现把模式选择、场景、控制平铺成纵向堆叠，
    // 看起来像设置表单。NG 的做法是「模糊封面铺满背景 + 封面页/正文页切换 + 半透明控制坞」，
    // 尺寸全部来自 NG 源码，不是估的。

    /** 内容区左右留白（NG `padding(horizontal = 28.dp)`；蝶书收到 24dp 给窄屏正文多留一点） */
    val playerContentHorizontalPadding: Dp = 24.dp

    /** 顶部圆形按钮的视觉直径（NG `size(38.dp)`） */
    val playerTopBarButtonSize: Dp = 38.dp

    /**
     * 顶部圆形按钮的命中区。
     *
     * 视觉圆仍是 [playerTopBarButtonSize]，但外层保留 48dp 命中区：
     * 用户明确要求「紧凑不得牺牲点击区域」，NG 的 38dp 圆点直接当热区在单手操作时太难点中。
     */
    val playerTopBarTouchSize: Dp = 48.dp

    /** 顶部圆形按钮内的图标边长（NG 22dp） */
    val playerTopBarIconSize: Dp = 22.dp

    /** 顶栏左右留白 */
    val playerTopBarHorizontalPadding: Dp = 16.dp

    /** 顶栏上留白（状态栏之外再加一档，让圆钮不贴住状态栏） */
    val playerTopBarTopPadding: Dp = 4.dp

    /** 页面指示器：选中胶囊宽度（NG 24dp） */
    val playerPageIndicatorWidthSelected: Dp = 24.dp

    /** 页面指示器：未选中胶囊宽度（NG 6dp） */
    val playerPageIndicatorWidth: Dp = 6.dp

    /** 页面指示器胶囊高度（NG 5dp） */
    val playerPageIndicatorHeight: Dp = 5.dp

    /** 页面指示器间距（NG `spacedBy(7.dp)`） */
    val playerPageIndicatorSpacing: Dp = 7.dp

    /** 封面宽高比（NG 152×216 ≈ 0.7037，即标准竖版书封） */
    const val PLAYER_COVER_ASPECT = 152f / 216f

    /** 封面最大宽度（NG 152dp）：实际尺寸按可用高度再缩，不超过它 */
    val playerCoverMaxWidth: Dp = 152.dp

    /** 封面最小宽度：再小封面内容就看不清了 */
    val playerCoverMinWidth: Dp = 92.dp

    /** 封面圆角（NG 10dp） */
    val playerCoverCornerRadius: Dp = 10.dp

    /** 快捷操作行的行高（NG `height(58.dp)`） */
    val playerQuickActionRowHeight: Dp = 58.dp

    /** 快捷操作的圆形底板尺寸（NG 34dp） */
    val playerQuickActionButtonSize: Dp = 34.dp

    /** 快捷操作图标边长（NG 22dp） */
    val playerQuickActionIconSize: Dp = 22.dp

    /** 快捷操作标签与圆形底板的间距（NG 5dp） */
    val playerQuickActionLabelSpacing: Dp = 5.dp

    /** 控制坞高度（NG `height(48.dp)`） */
    val playerDockHeight: Dp = 48.dp

    /** 控制坞圆角（NG 8dp） */
    val playerDockCornerRadius: Dp = 8.dp

    /** 控制坞中央播放键的图标边长 */
    val playerDockPlayIconSize: Dp = 24.dp

    /** 控制坞两侧带文字按钮的图标边长 */
    val playerDockSideIconSize: Dp = 18.dp

    /** 音色胶囊高度（NG 32dp） */
    val playerVoicePillHeight: Dp = 32.dp

    /** 音色胶囊的最小 / 最大宽度（NG 120dp / 190dp） */
    val playerVoicePillMinWidth: Dp = 120.dp
    val playerVoicePillMaxWidth: Dp = 190.dp

    /** 进度条拇指外径半径（NG 11dp） */
    val playerProgressThumbRadius: Dp = 11.dp

    /** 进度条拇指内芯半径（NG 7dp） */
    val playerProgressThumbInnerRadius: Dp = 7.dp

    /** 进度条轨道粗细（NG 6dp） */
    val playerProgressTrackHeight: Dp = 6.dp

    /** 进度条整条命中区高度（NG 48dp） */
    val playerProgressHeight: Dp = 48.dp

    /** 播放器半透明表面圆角（控制坞 / 快捷操作 / 音色胶囊共用，NG 8dp） */
    val playerGlassCornerRadius: Dp = 8.dp

    /** 章节卡内边距 */
    val playerInfoCardPaddingHorizontal: Dp = 18.dp
    val playerInfoCardPaddingVertical: Dp = 14.dp

    /** 三段上下文在封面内容区最多占一半高度，其余留给封面与书名。 */
    const val PLAYER_PREVIEW_HEIGHT_FRACTION: Float = 0.5f

    /** 封面页上下文面板最大高度；长段落保留全文并在面板内滚动。 */
    val playerInfoCardMaxHeight: Dp = 200.dp

    /** 章节卡最小高度：短屏也要放得下一行标题 + 一行正文 */
    val playerInfoCardMinHeight: Dp = 96.dp

    /**
     * 播放器背景的解码宽度。
     *
     * 位图模糊受 `Toolkit.blur` 半径上限 25 约束（见 [io.legado.app.model.BookCover]），
     * 无法像 NG 那样直接用 `Modifier.blur(8.dp)`（需要 API 31）。这里改成
     * 「小图模糊后放大」：解码宽度 × 模糊半径 决定最终观感强度，
     * 480px + radius 12 换算到 1080px 屏约等于 27px 半径，与 NG 的 8dp（≈24px）同档位。
     */
    const val PLAYER_BACKDROP_DECODE_WIDTH = 480

    /** 播放器背景的位图模糊半径（Toolkit 上限 25） */
    const val PLAYER_BACKDROP_BLUR_RADIUS = 12

    /** 播放器背景：模糊图整体透明度（NG 0.76f） */
    const val PLAYER_BACKDROP_ARTWORK_ALPHA = 0.76f

    /** 播放器背景：模糊图的轻微放大，避免边缘露出底色（NG scale 1.06） */
    const val PLAYER_BACKDROP_SCALE = 1.06f

    /** 半透明浮层（控制坞 / 音色胶囊）的不透明度（NG 0.46f / 0.42f） */
    const val PLAYER_GLASS_ALPHA = 0.46f
    const val PLAYER_GLASS_ALPHA_LIGHT = 0.42f

    /** 顶栏圆形按钮的不透明度（NG 0.54f） */
    const val PLAYER_TOPBAR_ALPHA = 0.54f

    /** 控制区各段之间的竖向间距（NG 用 4dp / 2dp 的 padding 收口） */
    val playerControlSectionSpacing: Dp = 4.dp

    /** 正文页顶部「小封面 + 书名 + 章节」那一行的高度（NG 72dp） */
    val playerTextHeaderHeight: Dp = 64.dp

    /** 正文列表底面的不透明度，保留既有玻璃面板观感。 */
    const val PLAYER_TEXT_SURFACE_ALPHA = 0.62f

    /** 正文档列表的段落间距（NG `spacedBy(24.dp)`） */
    val playerParagraphSpacing: Dp = 18.dp

    /** 正文档列表的内容内边距（NG horizontal 22dp / vertical 24dp） */
    val playerParagraphPaddingHorizontal: Dp = 18.dp
    val playerParagraphPaddingVertical: Dp = 18.dp

    /** 快捷操作圆底的投影（NG 2dp） */
    val playerQuickActionElevation: Dp = 2.dp

    /** 控制坞的投影（NG 5dp） */
    val playerDockElevation: Dp = 5.dp

    /** 音色胶囊的投影（NG 3dp） */
    val playerVoicePillElevation: Dp = 3.dp

    /** 控制坞内「模式 / 目录」两格图标的轻微上移，让图标与文字在 48dp 里居中得更好 */
    val playerDockSideIconOffset: Dp = 1.dp
    // ── 书籍缓存选择页 ──

    /** 紧凑列表保留完整触控尺寸；本组不调整其他页面的尺寸。 */
    val cacheSelectorTouchTarget: Dp = 48.dp
    val cacheSelectorHorizontalPadding: Dp = 16.dp
    val cacheSelectorItemPadding: Dp = 10.dp
    val cacheSelectorBarPadding: Dp = 8.dp
    val cacheSelectorSpacing: Dp = 8.dp
    val cacheSelectorTextSpacing: Dp = 2.dp
    val cacheSelectorZeroPadding: Dp = 0.dp
    val cacheSelectorBorderWidth: Dp = 0.5.dp
    val cacheSelectorCoverWidth: Dp = 42.dp
    val cacheSelectorCoverHeight: Dp = 56.dp
    val cacheSelectorEmptyPadding: Dp = 24.dp
    val cacheSelectorEmptyIconSize: Dp = 32.dp
    const val CACHE_SELECTOR_SELECTED_ALPHA = 0.08f

    // ── 书籍缓存选择页结束 ──
}