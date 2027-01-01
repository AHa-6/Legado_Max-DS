package io.legado.app.ui.book.info.compose

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import io.legado.app.ui.book.info.BookInfoHostedView
import io.legado.app.R
import io.legado.app.ui.book.info.BookInfoUiState
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailSectionKey
import io.legado.app.help.config.isSectionVisible
import io.legado.app.help.config.visibleKeys

/** 信息行组内的 section：连续出现时归入同一个信息块容器（分组容器与原布局同源） */
private val infoBlockKeys = setOf(
    DetailSectionKey.NAME,
    DetailSectionKey.KINDS,
    DetailSectionKey.AUTHOR,
    DetailSectionKey.SOURCE,
    DetailSectionKey.LASTED,
    DetailSectionKey.GROUP,
    DetailSectionKey.TAGS,
    DetailSectionKey.TOC,
    DetailSectionKey.READ_RECORD,
)

/** 竖屏滚动区里各 section 的分组结果 */
private sealed interface DetailBodyGroup {

    /** 弧形头部封面区 */
    data object Cover : DetailBodyGroup

    /** 信息块：连续的书名/标签条 + 信息行 */
    data class Info(val keys: List<DetailSectionKey>) : DetailBodyGroup

    /** 简介区 */
    data object Intro : DetailBodyGroup

    /** 作者其他作品区（仅竖屏） */
    data object AuthorWorks : DetailBodyGroup
}

/** 两个布局方向共享宿主 View；纯文本简介不再挂载旧 TextView。 */
internal class BookInfoClassicContent(val intro: View, val authorWorks: View)

/**
 * 书籍详情页 Compose 主体（View 体系迁移）。
 *
 * 布局与排版由详情页模板（[template]）驱动：可见 section 按模板
 * 顺序渲染、visible=false 不渲染、三档字号来自模板参数。底部操作栏（BottomBar）
 * 不在模板 keys 内，保持固定不定制。
 *
 * 竖屏：下拉刷新 + 弧形头部封面 + 信息块 + 简介 + 作者其他作品 + 底部操作栏，
 * 对应原 activity_book_info.xml；
 * 横屏：左栏（封面 + 信息）+ 竖分隔线 + 右栏（简介独立滚动 + 底部操作栏），
 * 对应原 layout-land/activity_book_info.xml，无下拉刷新、无弧形、无作者其他作品。
 * 纯文本简介跟随上游 Compose 排版，复杂简介及作者作品保留宿主的既有渲染链路。
 * 背景和原生 TitleBar 由宿主管理，不再共用 MD3 的悬浮顶栏。
 */
@Composable
internal fun BookInfoScreen(
    modifier: Modifier = Modifier,
    template: DetailPageTemplate,
    state: BookInfoUiState,
    content: BookInfoClassicContent,
    actions: BookInfoActions,
) {
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (isLandscape) {
        BookInfoScreenLandscape(
            template = template,
            state = state,
            content = content,
            actions = actions,
            modifier = modifier,
        )
    } else {
        BookInfoScreenPortrait(
            template = template,
            state = state,
            content = content,
            actions = actions,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookInfoScreenPortrait(
    modifier: Modifier = Modifier,
    template: DetailPageTemplate,
    state: BookInfoUiState,
    content: BookInfoClassicContent,
    actions: BookInfoActions,
) {
    val spec = bookInfoPortraitSpec(template)
    Column(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val scrollState = rememberScrollState()
            val scrollAreaHeight = maxHeight
            // 原版 SwipeRefreshLayout 的 onRefresh 回调里会立刻 isRefreshing = false，
            // 转圈的视觉反馈由目录行的"加载中"文案承担，这里保持同样的行为
            PullToRefreshBox(
                isRefreshing = false,
                onRefresh = actions.onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState),
                ) {
                    val visibleKeys = template.visibleKeys()
                    // 封面头部渲染在滚动列中它自己的模板位置上；默认模板（COVER 首位）
                    // 与原布局完全一致，头部以下维持原 fillViewport 撑满行为
                    val headerFirst = visibleKeys.firstOrNull() == DetailSectionKey.COVER
                    val bodyKeys = if (headerFirst) visibleKeys.drop(1) else visibleKeys
                    if (headerFirst) {
                        BookInfoHeaderSection(
                            spec = spec,
                            state = state,
                            onCoverClick = actions.onCoverClick,
                            onCoverLongClick = actions.onCoverLongClick,
                            modifier = Modifier.padding(bottom = template.sectionSpacing.dp),
                        )
                    }
                    val bodyGroups = remember(template) { groupBodySections(bodyKeys) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .heightIn(
                                min = if (headerFirst) {
                                    (scrollAreaHeight - bookInfoHeaderHeight(spec) - template.sectionSpacing.dp)
                                        .coerceAtLeast(0.dp)
                                } else {
                                    scrollAreaHeight
                                },
                            ),
                        verticalArrangement = Arrangement.spacedBy(template.sectionSpacing.dp),
                    ) {
                        bodyGroups.forEach { group ->
                            when (group) {
                                DetailBodyGroup.Cover -> BookInfoHeaderSection(
                                    spec = spec,
                                    state = state,
                                    onCoverClick = actions.onCoverClick,
                                    onCoverLongClick = actions.onCoverLongClick,
                                )
                                is DetailBodyGroup.Info -> DetailInfoBlock(
                                    keys = group.keys,
                                    template = template,
                                    spec = spec,
                                    state = state,
                                    actions = actions,
                                )
                                DetailBodyGroup.Intro -> BookInfoIntroSection(
                                    template = template,
                                    introText = state.introText,
                                    introView = content.intro,
                                )
                                DetailBodyGroup.AuthorWorks -> if (state.showAuthorOtherWorks) {
                                    BookInfoHostedView(content.authorWorks)
                                }
                            }
                        }
                    }
                }
            }
        }
        BookInfoBottomBar(state = state, actions = actions)
    }
}

/** 把可见 section key 序列切成竖屏滚动区的分组：信息块吸收连续的信息类 key */
private fun groupBodySections(keys: List<DetailSectionKey>): List<DetailBodyGroup> {
    val groups = mutableListOf<DetailBodyGroup>()
    val pending = mutableListOf<DetailSectionKey>()
    fun flushPending() {
        if (pending.isNotEmpty()) {
            groups.add(DetailBodyGroup.Info(pending.toList()))
            pending.clear()
        }
    }
    for (key in keys) {
        when {
            key in infoBlockKeys -> pending.add(key)
            key == DetailSectionKey.COVER -> {
                flushPending()
                groups.add(DetailBodyGroup.Cover)
            }
            key == DetailSectionKey.INTRO -> {
                flushPending()
                groups.add(DetailBodyGroup.Intro)
            }
            key == DetailSectionKey.AUTHOR_WORKS -> {
                flushPending()
                groups.add(DetailBodyGroup.AuthorWorks)
            }
        }
    }
    flushPending()
    return groups
}

@Composable
private fun BookInfoScreenLandscape(
    modifier: Modifier = Modifier,
    template: DetailPageTemplate,
    state: BookInfoUiState,
    content: BookInfoClassicContent,
    actions: BookInfoActions,
) {
    val spec = bookInfoLandscapeSpec(template)
    // 对应原 layout-land 布局：左栏封面+信息（可滚），1dp 竖分隔线，右栏简介+底部操作栏。
    // 旧版 upBgColorScheme 会 llInfo.setBackgroundColor(backgroundColor) 把标题栏以下整块
    // 铺成主题背景色（横屏下模糊底图不可见），这里在根容器铺同样的背景保持观感一致
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val visibleKeys = template.visibleKeys()
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(start = template.horizontalPadding?.dp ?: 8.dp, top = 8.dp,
                    end = template.horizontalPadding?.dp ?: 8.dp),
            verticalArrangement = Arrangement.spacedBy(template.sectionSpacing.dp),
        ) {
            // 封面卡片（居中，底边距 8dp）；横屏下封面固定在左栏顶部
            if (template.isSectionVisible(DetailSectionKey.COVER)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = spec.coverBottomPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    BookInfoCoverCard(
                        spec = spec,
                        state = state,
                        onCoverClick = actions.onCoverClick,
                        onCoverLongClick = actions.onCoverLongClick,
                    )
                }
            }
            Column(Modifier.fillMaxWidth().padding(
                horizontal = if (template.horizontalPadding == null) 8.dp else 0.dp,
                vertical = 8.dp,
            )) {
                visibleKeys.forEach { key ->
                    when (key) {
                        in infoBlockKeys -> DetailInfoLineRow(key, spec, state, actions)
                        else -> Unit
                    }
                }
            }
        }
        // 原 1dp 竖分隔线（marginVertical 16dp）
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(vertical = 16.dp)
                .width(1.dp)
                .background(colorResource(R.color.bg_divider_line)),
        )
        Column(
            modifier = Modifier
                .weight(1.5f)
                .fillMaxHeight(),
        ) {
            // 右栏简介独立滚动（原 scroll_view_r）
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                if (template.isSectionVisible(DetailSectionKey.INTRO)) {
                    BookInfoIntroSection(
                        template = template,
                        introText = state.introText,
                        introView = content.intro,
                        landscape = true,
                    )
                }
            }
            BookInfoBottomBar(state = state, actions = actions)
        }
    }
}
