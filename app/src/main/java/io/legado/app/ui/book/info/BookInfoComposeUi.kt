package io.legado.app.ui.book.info

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.fadingEdge
import io.legado.app.ui.widget.components.AppBookCover
import io.legado.app.ui.widget.components.CoverPixelSnapshot

private const val BookInfoCoverDefaultAspectRatio = 5f / 7f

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
    val colorEnabled = followCoverColor && !AppConfig.isEInkMode
    var coverPixels by remember(state.bookUrl, state.coverPath, state.origin, colorEnabled) {
        mutableStateOf<CoverPixelSnapshot?>(null)
    }
    val rawSeed by rememberBookInfoCoverSeed(coverPixels, colorEnabled)
    val targetScheme = remember(base, rawSeed) {
        bookInfoColorScheme(base, rawSeed)
    }
    val scheme = rememberAnimatedBookInfoColorScheme(targetScheme)
    val seed by animateColorAsState(
        targetValue = rawSeed ?: base.primary.copy(alpha = 0f),
        animationSpec = tween(BookInfoTintDurationMillis, easing = FastOutSlowInEasing),
        label = "book_info_seed",
    )
    val overlay = bookInfoSeedOverlay(scheme, seed)
    SideEffect {
        onColorSchemeChange(scheme)
        onSeedOverlayChange(overlay.toArgb())
    }
    MaterialTheme(colorScheme = scheme) {
        val mid = lerp(scheme.surface, seed, 0.08f * seed.alpha)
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
            onCoverPixelsChange = if (colorEnabled) { { coverPixels = it } } else null,
        )
    }
}

/** MD3 的左封面、右标题/作者/书源，保留蝶书的分类与自定义标签。 */
@OptIn(ExperimentalFoundationApi::class)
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
    onCoverPixelsChange: ((CoverPixelSnapshot?) -> Unit)? = null,
) {
    var coverRatio by remember(state.coverPath) { mutableStateOf(BookInfoCoverDefaultAspectRatio) }
    val coverHeight = bookInfoCoverHeightDp(coverRatio)
    Column(
        modifier = modifier.fillMaxWidth().padding(
            start = AppDimens.screenPadding,
            top = AppDimens.screenPadding,
            end = AppDimens.screenPadding,
        ),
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
                galleryIdentity = state.bookUrl.ifBlank { state.name },
                contentDescription = state.name,
                sourceOrigin = state.origin,
                cornerRadius = AppDimens.bookCoverCornerRadius,
                onImageAspectRatio = { coverRatio = it },
                onCoverPixelsChange = onCoverPixelsChange,
            )
            val hasAuthor = showAuthor && state.author.isNotBlank()
            val hasOrigin = showOrigin && state.originName.isNotBlank()
            Column(modifier = Modifier.weight(1f).align(Alignment.CenterVertically)) {
                Text(
                    text = state.name,
                    modifier = Modifier.bookInfoTextModifier(
                        alignment = if (hasAuthor || hasOrigin) Alignment.BottomStart else Alignment.CenterStart,
                        onClick = onNameClick,
                        onLongClick = onNameLongClick,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hasAuthor) {
                    Text(
                        text = state.author,
                        modifier = Modifier.bookInfoTextModifier(
                            alignment = if (hasOrigin) Alignment.CenterStart else Alignment.TopStart,
                            onClick = onAuthorClick,
                            onLongClick = onAuthorLongClick,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasOrigin) {
                    Text(
                        text = state.originName,
                        modifier = Modifier.bookInfoTextModifier(
                            alignment = Alignment.TopStart,
                            onClick = if (state.isLocal) null else onOriginClick,
                            onClickLabel = stringResource(R.string.edit_book_source),
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.isLocal) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val groupLabel = state.groupNames?.takeIf { it.isNotBlank() }?.let {
            stringResource(R.string.group_s, it)
        }
        // 用户自定义标签优先，同一横行保留分组与书源分类，避免额外一行把四按钮下推。
        val labels = remember(showTags, state.tags, groupLabel, state.kinds) {
            buildList {
                if (showTags) addAll(state.tags.map { it to null })
                groupLabel?.let { add(it to null) }
                addAll(state.kinds.map { it to it })
            }
        }
        if (labels.isNotEmpty()) {
            BookInfoTagRow(
                labels = labels,
                keyPrefix = "book-info-label",
                onClick = onKindClick,
                onLongClick = onKindLongClick,
            )
        } else {
            Spacer(Modifier.height(AppDimens.bookInfoHeaderBottomPadding))
        }
    }
}

/** 外层保留独立的触控范围，内层只在文字周围绘制反馈，首尾两行向中间靠拢。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.bookInfoTextModifier(
    alignment: Alignment,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val target = if (onClick == null) this else combinedClickable(
        interactionSource = interactions,
        indication = null,
        role = Role.Button,
        onClickLabel = onClickLabel,
        onClick = onClick,
        onLongClick = onLongClick,
    )
    return target
        .sizeIn(
            minWidth = AppDimens.bookInfoTouchTarget,
            minHeight = AppDimens.bookInfoTouchTarget,
        )
        .wrapContentSize(alignment)
        .clip(composeActionShape())
        .indication(interactions, ripple(bounded = false, color = MaterialTheme.colorScheme.onSurface))
        .padding(horizontal = AppDimens.bookInfoSmallSpacing, vertical = AppDimens.bookInfoSmallSpacing / 2)
}

/** 标签行把上下留白算进触控区，避免出现可点击分类时额外撑高。波纹只画在小卡片内。 */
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
    val shape = composePanelShape()
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth().fadingEdge(listState),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(labels, key = { index, label -> "$keyPrefix-$index-${label.first}" }) { _, item ->
            val (label, payload) = item
            val interactions = remember { MutableInteractionSource() }
            val action = if (payload != null && onClick != null) {
                Modifier.combinedClickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onClick = { onClick(payload) },
                    onLongClick = onLongClick?.let { callback -> { callback(payload) } },
                )
            } else Modifier
            Text(
                text = label,
                modifier = action
                    .sizeIn(
                        minWidth = AppDimens.bookInfoTouchTarget,
                        minHeight = AppDimens.bookInfoTouchTarget,
                    )
                    .wrapContentSize()
                    .padding(
                        top = AppDimens.bookInfoSpacing,
                        bottom = AppDimens.bookInfoHeaderBottomPadding,
                    )
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .indication(interactions, ripple(bounded = false, color = MaterialTheme.colorScheme.onSurface))
                    .padding(
                        horizontal = AppDimens.bookInfoTagHorizontalPadding,
                        vertical = AppDimens.bookInfoTagVerticalPadding,
                    ),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
