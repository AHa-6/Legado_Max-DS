package io.legado.app.ui.book.info

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.fadingEdge
import io.legado.app.ui.widget.components.AppBookCover

private const val BookInfoCoverDefaultAspectRatio = 5f / 7f
private const val BookInfoTintDurationMillis = 400
// 与 XML 末尾 72dp 渐变保持 8dp 的间距，避免主题取色后头部与正文露缝。
private val BookInfoHeaderBottomPadding = AppDimens.bookInfoHeaderBottomPadding

private fun bookInfoCoverHeightDp(aspectRatio: Float): Dp {
    val ratio = aspectRatio.takeIf { it.isFinite() && it > 0f }
        ?: BookInfoCoverDefaultAspectRatio
    val width = AppDimens.bookInfoCoverWidth.value
    return (width / ratio).coerceIn(80f * width / 72f, 140f * width / 72f).dp
}

/** 头部是封面色板的唯一生产者，宿主把同一份色板传给正文、FAB 和 View 渐变。 */
@Composable
fun BookInfoHeaderWithBackdrop(
    modifier: Modifier = Modifier,
    state: BookInfoUiState,
    showTags: Boolean = true,
    showOrigin: Boolean = true,
    showAuthor: Boolean = true,
    followCoverColor: Boolean = true,
    onCoverClick: () -> Unit = {},
    onCoverLongClick: (() -> Unit)? = null,
    onNameClick: () -> Unit = {},
    onNameLongClick: (() -> Unit)? = null,
    onAuthorClick: () -> Unit = {},
    onAuthorLongClick: (() -> Unit)? = null,
    onOriginClick: () -> Unit = {},
    onKindClick: (String) -> Unit = {},
    onKindLongClick: ((String) -> Unit)? = null,
    onSeedOverlayChange: (Int) -> Unit = {},
    onColorSchemeChange: (ColorScheme) -> Unit = {},
) {
    val base = MaterialTheme.colorScheme
    val rawSeed by rememberCoverSeedColor(
        coverPath = state.coverPath,
        enabled = followCoverColor && !AppConfig.isEInkMode,
        sourceOrigin = state.origin,
    )
    val progress by animateFloatAsState(
        targetValue = if (rawSeed != null) 1f else 0f,
        animationSpec = tween(BookInfoTintDurationMillis),
        label = "book_info_cover_palette",
    )
    val targetScheme = remember(base, rawSeed) {
        tintedColorScheme(base, rawSeed, base.surface.luminance() < 0.5f)
    }
    val scheme = remember(base, targetScheme, progress) {
        interpolateBookInfoColorScheme(base, targetScheme, progress)
    }
    val overlay = remember(scheme, rawSeed, progress) {
        bookInfoSeedOverlay(scheme, rawSeed)?.copy(alpha = progress)
    }
    SideEffect {
        onColorSchemeChange(scheme)
        onSeedOverlayChange(overlay?.toArgb() ?: 0)
    }
    MaterialTheme(colorScheme = scheme) {
        val mid = rawSeed?.let { lerp(scheme.surface, it, 0.08f * progress) }
            ?: scheme.surface
        BookInfoHeader(
            modifier = modifier.background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.5f to mid.copy(alpha = 0.5f),
                    1f to scheme.surface,
                )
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

/** MD3 的左封面、右标题/作者/书源，保留蝶书的分类与自定义标签。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun BookInfoHeader(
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
) {
    var coverRatio by remember(state.coverPath) { mutableStateOf(BookInfoCoverDefaultAspectRatio) }
    val coverHeight = bookInfoCoverHeightDp(coverRatio)
    Column(
        modifier = modifier.fillMaxWidth().padding(
            start = AppDimens.screenPadding,
            top = AppDimens.screenPadding,
            end = AppDimens.screenPadding,
            bottom = BookInfoHeaderBottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.screenPadding),
            verticalAlignment = Alignment.Top,
        ) {
            AppBookCover(
                modifier = Modifier
                    .width(AppDimens.bookInfoCoverWidth)
                    .height(coverHeight)
                    .combinedClickable(onClick = onCoverClick, onLongClick = onCoverLongClick),
                name = state.name,
                author = state.author,
                coverPath = state.coverPath,
                galleryIdentity = state.name,
                contentDescription = state.name,
                sourceOrigin = state.origin,
                cornerRadius = AppDimens.bookCoverCornerRadius,
                onImageAspectRatio = { coverRatio = it },
            )
            Column(
                modifier = Modifier.weight(1f).align(Alignment.CenterVertically),
                verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing),
            ) {
                Text(
                    text = state.name,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = AppDimens.bookInfoTouchTarget)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .combinedClickable(onClick = onNameClick, onLongClick = onNameLongClick),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showAuthor && state.author.isNotBlank()) {
                    Text(
                        text = state.author,
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = AppDimens.bookInfoTouchTarget)
                            .wrapContentHeight(Alignment.CenterVertically)
                            .combinedClickable(onClick = onAuthorClick, onLongClick = onAuthorLongClick),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showOrigin && state.originName.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = AppDimens.bookInfoTouchTarget)
                            .clickable(role = Role.Button,
                                onClickLabel = stringResource(R.string.change_origin), onClick = onOriginClick),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.originName,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(AppDimens.bookInfoSmallSpacing))
                        Icon(Icons.Default.SwapHoriz, null,
                            modifier = Modifier.size(AppDimens.bookInfoSourceIconSize),
                            tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        if (showTags && state.tags.isNotEmpty()) {
            BookInfoTagRow(labels = state.tags.map { it to null }, keyPrefix = "tag")
        }
        val groupLabel = state.groupNames?.takeIf { it.isNotBlank() }?.let {
            stringResource(R.string.group_s, it)
        }
        val labels = remember(groupLabel, state.kinds) {
            buildList {
                groupLabel?.let { add(it to null) }
                addAll(state.kinds.map { it to it })
            }
        }
        if (labels.isNotEmpty()) {
            BookInfoTagRow(labels = labels, keyPrefix = "kind",
                onClick = onKindClick, onLongClick = onKindLongClick)
        }
    }
}

/** MD3 TextCard 的 8×4dp 内边距；48dp 只约束文字命中层，不把胶囊表面撑高。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookInfoTagRow(
    modifier: Modifier = Modifier,
    labels: List<Pair<String, String?>>,
    keyPrefix: String,
    onClick: ((String) -> Unit)? = null,
    onLongClick: ((String) -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val shape = RoundedCornerShape(AppDimens.bookInfoTagCornerRadius)
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth().fadingEdge(listState),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(labels, key = { index, label -> "$keyPrefix-$index-${label.first}" }) { _, item ->
            val (label, payload) = item
            val action = if (payload != null && onClick != null) {
                Modifier.heightIn(min = AppDimens.bookInfoTouchTarget)
                    .widthIn(min = AppDimens.bookInfoTouchTarget)
                    .wrapContentHeight(Alignment.CenterVertically)
                    .combinedClickable(
                        role = Role.Button,
                        onClick = { onClick(payload) },
                        onLongClick = onLongClick?.let { callback -> { callback(payload) } },
                    )
            } else Modifier
            Text(
                text = label,
                modifier = action
                    .background(MaterialTheme.colorScheme.surfaceContainer, shape)
                    .padding(horizontal = AppDimens.bookInfoTagHorizontalPadding,
                        vertical = AppDimens.bookInfoTagVerticalPadding),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
