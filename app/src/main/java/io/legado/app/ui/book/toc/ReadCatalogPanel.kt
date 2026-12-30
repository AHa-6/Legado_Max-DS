package io.legado.app.ui.book.toc

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.config.rememberReadMoreConfigColors
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionRadius
import io.legado.app.ui.theme.composePanelRadius
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.widget.components.AppBookCover
import io.legado.app.ui.widget.components.AppSearchBar
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** 侧栏和底部列表共用书籍信息、目录工具和底部页签。侧栏把横向拖动留给抽屉。 */
@Composable
internal fun ReadCatalogPanel(
    style: ReadCatalogStyle,
    state: TocScreenState,
    selectedIndex: Int,
    searchExpanded: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onSelect: (Int) -> Unit,
    onSearchToggle: () -> Unit,
    onAction: (TocScreenAction) -> Unit,
    menu: @Composable (onDismissRequest: () -> Unit) -> Unit,
    content: @Composable (descending: Boolean, locateRequest: Int) -> Unit,
) {
    var descending by rememberSaveable { mutableStateOf(false) }
    var locateRequest by remember { mutableIntStateOf(0) }
    val menuState = remember { CatalogMenuState() }
    val tabs = listOf(R.string.chapter_list, R.string.bookmark)
    val colors = rememberReadMoreConfigColors()
    // 只为阅读浮窗替换色板；保留 LegadoTheme 注入的字体、形状和墨水屏处理。
    val scheme = remember(colors) {
        val base = if (colors.isLight) lightColorScheme() else darkColorScheme()
        base.copy(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            secondary = colors.accent,
            primaryContainer = colors.selected,
            onPrimaryContainer = colors.content,
            secondaryContainer = colors.selected,
            background = colors.container,
            onBackground = colors.content,
            surface = colors.container,
            onSurface = colors.content,
            surfaceVariant = colors.group,
            surfaceContainer = colors.group,
            surfaceContainerHigh = colors.group,
            surfaceContainerHighest = colors.group,
            onSurfaceVariant = colors.secondary,
            outline = colors.secondary,
            outlineVariant = colors.divider,
            surfaceTint = colors.accent,
        )
    }
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { menuState.origin = it.positionInRoot() }) {
            CatalogFrame(style, searchExpanded, onDismiss = { onAction(TocScreenAction.Back) }) {
                Column(
                    Modifier.fillMaxSize().background(colors.gradient).windowInsetsPadding(WindowInsets.safeDrawing)
                        .onGloballyPositioned { menuState.contentBounds = it.boundsInRoot() },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AppDimens.catalogBookHeaderMinHeight)
                            .padding(
                                start = AppDimens.catalogBookHeaderHorizontalPadding,
                                end = AppDimens.panelRowTitleSpacing,
                                top = AppDimens.panelHorizontalPadding,
                                bottom = AppDimens.panelHorizontalPadding,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Crossfade(
                            targetState = searchExpanded,
                            modifier = Modifier.weight(1f),
                            animationSpec = tween(
                                durationMillis = if (AppConfig.isEInkMode) 0 else 300,
                                easing = FastOutSlowInEasing,
                            ),
                            label = "catalogSearch",
                        ) { searchVisible ->
                            if (searchVisible) {
                                AppSearchBar(
                                    query = state.query,
                                    onQueryChange = { onAction(TocScreenAction.QueryChanged(it)) },
                                    hint = stringResource(R.string.search),
                                    containerColor = colors.group,
                                    contentColor = colors.content,
                                    contentPadding = PaddingValues(),
                                    cornerRadius = composeActionRadius(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                val book = state.book
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .semantics(mergeDescendants = true) {},
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AppBookCover(
                                        modifier = Modifier.size(
                                            AppDimens.catalogBookCoverWidth,
                                            AppDimens.catalogBookCoverHeight,
                                        ),
                                        name = book?.name,
                                        author = book?.author,
                                        coverPath = book?.getDisplayCover(),
                                        galleryIdentity = book?.bookUrl,
                                        sourceOrigin = book?.origin,
                                        contentDescription = null,
                                    )
                                    Spacer(Modifier.width(AppDimens.catalogBookHeaderSpacing))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = book?.name.orEmpty(),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (!book?.author.isNullOrBlank()) {
                                            Spacer(Modifier.height(AppDimens.catalogBookTitleAuthorSpacing))
                                            Text(
                                                text = book?.author.orEmpty(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        IconButton(onClick = onSearchToggle) {
                            Icon(
                                if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                                stringResource(if (searchExpanded) R.string.close else R.string.search),
                                modifier = Modifier.size(AppDimens.panelRowIconSize),
                            )
                        }
                    }
                    HorizontalDivider()
                    CatalogTools(
                        modifier = Modifier.heightIn(min = AppDimens.catalogTouchTarget),
                        title = stringResource(tabs[selectedIndex]),
                        chapters = selectedIndex == 0,
                        descending = descending,
                        refreshing = refreshing,
                        onSort = { descending = !descending },
                        onRefresh = onRefresh,
                        onLocate = {
                            if (searchExpanded) onSearchToggle()
                            locateRequest++
                        },
                        menu = {
                            IconButton(
                                onClick = { menuState.expanded = true },
                                modifier = Modifier.onGloballyPositioned { menuState.anchor = it.boundsInRoot() },
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_tune),
                                    stringResource(R.string.setting),
                                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                                )
                            }
                        },
                    )
                    Box(Modifier.fillMaxWidth().weight(1f)) { content(descending, locateRequest) }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().selectableGroup(),
                    ) {
                        tabs.forEachIndexed { index, label ->
                            val selected = selectedIndex == index
                            Box(
                                modifier = Modifier.weight(1f)
                                    .heightIn(min = AppDimens.catalogBottomTabHeight)
                                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(label),
                                    style = lerp(MaterialTheme.typography.titleSmall, MaterialTheme.typography.titleMedium, 0.5f),
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) colors.accent else colors.content,
                                )
                            }
                        }
                    }
                }
            }
            // 后注册的返回处理优先于抽屉与搜索，避免关菜单时连带退出目录。
            BackHandler(enabled = menuState.expanded) { menuState.expanded = false }
            if (menuState.expanded) {
                // 菜单与遮挡层都留在目录窗口，避免独立 Popup 改变系统栏策略。
                Box(
                    Modifier.matchParentSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        // 透明遮挡层只负责关菜单，不显示覆盖整页的按压反馈。
                        indication = null,
                        onClickLabel = stringResource(R.string.close),
                        onClick = { menuState.expanded = false },
                    ),
                )
                val menuLabel = stringResource(R.string.setting)
                Layout(
                    modifier = Modifier.matchParentSize(),
                    content = {
                        Surface(
                            modifier = Modifier.semantics { paneTitle = menuLabel },
                            shape = composePanelShape(),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(AppDimens.dividerThickness, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                Modifier.width(IntrinsicSize.Max)
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = AppDimens.panelTopPadding),
                            ) {
                                menu { menuState.expanded = false }
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val bounds = menuState.contentBounds.translate(-menuState.origin)
                    val anchor = menuState.anchor.translate(-menuState.origin)
                    val left = bounds.left.roundToInt().coerceIn(0, constraints.maxWidth)
                    val right = bounds.right.roundToInt().coerceIn(left, constraints.maxWidth)
                    val top = bounds.top.roundToInt().coerceIn(0, constraints.maxHeight)
                    val bottom = bounds.bottom.roundToInt().coerceIn(top, constraints.maxHeight)
                    val below = (bottom - anchor.bottom.roundToInt()).coerceAtLeast(0)
                    val above = (anchor.top.roundToInt() - top).coerceAtLeast(0)
                    val availableHeight = maxOf(below, above)
                    val placeable = measurables.single().measure(
                        constraints.copy(
                            minWidth = 0,
                            minHeight = 0,
                            maxWidth = right - left,
                            maxHeight = availableHeight,
                        ),
                    )
                    val x = (anchor.right.roundToInt() - placeable.width)
                        .coerceIn(left, right - placeable.width)
                    val y = if (placeable.height <= below) {
                        anchor.bottom.roundToInt()
                    } else {
                        anchor.top.roundToInt() - placeable.height
                    }.coerceIn(top, bottom - placeable.height)
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(x, y)
                    }
                }
            }
        }
    }
}

/** 菜单仅存当前窗口内的展开与定位状态，不持有 Window、Activity 或目录数据。 */
private class CatalogMenuState {
    var expanded by mutableStateOf(false)
    var anchor by mutableStateOf(Rect.Zero)
    var contentBounds by mutableStateOf(Rect.Zero)
    var origin by mutableStateOf(Offset.Zero)
}

@Composable
private fun CatalogFrame(
    style: ReadCatalogStyle,
    searchExpanded: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val radius = composePanelRadius()
    if (style == ReadCatalogStyle.COMPACT_LIST) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(topStart = radius, topEnd = radius),
            color = MaterialTheme.colorScheme.surface,
            content = content,
        )
        return
    }
    val drawer = rememberDrawerState(initialValue = DrawerValue.Open)
    val scope = rememberCoroutineScope()
    LaunchedEffect(drawer.currentValue) {
        if (drawer.currentValue == DrawerValue.Closed) onDismiss()
    }
    BackHandler(enabled = !searchExpanded) { scope.launch { drawer.close() } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = minOf(maxWidth * AppDimens.CATALOG_SIDE_FRACTION, AppDimens.catalogSideMaxWidth)
        ModalNavigationDrawer(
            drawerState = drawer,
            scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = AppDimens.CATALOG_SCRIM_ALPHA),
            drawerContent = {
                Surface(
                    modifier = Modifier.width(width).fillMaxHeight(),
                    shape = RoundedCornerShape(topEnd = radius, bottomEnd = radius),
                    color = MaterialTheme.colorScheme.surface,
                    content = content,
                )
            },
        ) { Box(Modifier.fillMaxSize()) }
    }
}

@Composable
private fun CatalogTools(
    modifier: Modifier = Modifier,
    title: String,
    chapters: Boolean,
    descending: Boolean,
    refreshing: Boolean,
    onSort: () -> Unit,
    onRefresh: () -> Unit,
    onLocate: () -> Unit,
    menu: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = AppDimens.screenPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = lerp(MaterialTheme.typography.labelMedium, MaterialTheme.typography.labelLarge, 0.5f),
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (chapters) {
                Row(
                    modifier = Modifier
                        .padding(start = AppDimens.panelRowTitleSpacing)
                        .widthIn(min = AppDimens.catalogTouchTarget)
                        .heightIn(min = AppDimens.catalogTouchTarget)
                        .clickable(role = Role.Button, onClick = onSort)
                        .padding(horizontal = AppDimens.panelRowTitleSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_baseline_sort_24),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.size(AppDimens.catalogSmallIconSize).rotate(if (descending) 180f else 0f),
                    )
                    Spacer(Modifier.width(AppDimens.panelRowTitleSpacing))
                    Text(
                        stringResource(if (descending) R.string.read_catalog_descending else R.string.read_catalog_ascending),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (chapters) {
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                if (refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(AppDimens.panelRowIconSize))
                } else {
                    Icon(Icons.Default.Refresh, stringResource(R.string.update_toc), Modifier.size(AppDimens.panelRowIconSize))
                }
            }
            IconButton(onClick = onLocate) {
                Icon(Icons.Default.MyLocation, stringResource(R.string.read_catalog_locate), Modifier.size(AppDimens.panelRowIconSize))
            }
        }
        menu()
    }
}
