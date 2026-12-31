package io.legado.app.ui.book.info.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.cardview.widget.CardView
import android.widget.FrameLayout
import io.legado.app.R
import io.legado.app.ui.book.info.BookInfoUiState
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.utils.dpToPx

// 头部区尺寸，与原布局 activity_book_info.xml 的 RelativeLayout 保持同源
internal val BookInfoHeaderTopMargin: Dp = 8.dp
internal val BookInfoArcTopMargin: Dp = 90.dp
internal val BookInfoArcHeight: Dp = 78.dp
internal val BookInfoArcCurveHeight: Dp = 36.dp
internal val BookInfoHeaderTotalHeight: Dp =
    BookInfoHeaderTopMargin + BookInfoArcTopMargin + BookInfoArcHeight
internal val BookInfoCoverTopMargin: Dp = 3.dp
internal val BookInfoCoverWidth: Dp = 110.dp

/** 按封面宽度同步扩缩头部，避免大封面溢出固定弧形区域；默认高度仍为 176dp。 */
internal fun bookInfoHeaderHeight(spec: BookInfoLayoutSpec): Dp =
    BookInfoHeaderTopMargin + (BookInfoArcTopMargin + BookInfoArcHeight) *
        (spec.coverWidth / BookInfoCoverWidth)

/**
 * 头部封面区：透明底（露出模糊封面底图）+ 弧形背景 + 居中封面卡片。
 *
 * 弧形与原 ArcView（directionTop、arcHeight 36dp）同曲线：矩形 + quadTo 上弧；
 * 封面经 AndroidView 复用 CoverImageView（图集/HTML 模板/网络图/竖排文字兜底与
 * 墨水屏滤镜都在该控件内），卡片复用 CardView 保持圆角与阴影一致。
 * 经典副本可调封面宽度，弧形和头部总高度跟随同一比例；原默认尺寸不变。
 */
@Composable
internal fun BookInfoHeaderSection(
    spec: BookInfoLayoutSpec,
    state: BookInfoUiState,
    onCoverClick: () -> Unit,
    onCoverLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale = spec.coverWidth / BookInfoCoverWidth
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = BookInfoHeaderTopMargin)
            .height((BookInfoArcTopMargin + BookInfoArcHeight) * scale),
    ) {
        val backgroundColor = MaterialTheme.colorScheme.background
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = BookInfoArcTopMargin * scale)
                .fillMaxWidth()
                .height(BookInfoArcHeight * scale)
                .drawBehind {
                    val curve = BookInfoArcCurveHeight.toPx() * scale
                    drawRect(
                        color = backgroundColor,
                        topLeft = Offset(0f, curve),
                        size = Size(size.width, size.height - curve),
                    )
                    val path = Path().apply {
                        moveTo(0f, curve)
                        quadraticBezierTo(size.width / 2f, 0f, size.width, curve)
                    }
                    drawPath(path, backgroundColor)
                },
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                // 原 CardView layout_margin="3dp" 为四边边距
                .padding(BookInfoCoverTopMargin),
        ) {
            BookInfoCoverCard(
                spec = spec,
                state = state,
                onCoverClick = onCoverClick,
                onCoverLongClick = onCoverLongClick,
            )
        }
    }
}

@Composable
internal fun BookInfoCoverCard(
    spec: BookInfoLayoutSpec,
    state: BookInfoUiState,
    onCoverClick: () -> Unit,
    onCoverLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val hasShadow = AppConfig.bookCoverShadow
    // 原 Activity：卡片底色 = backgroundColor；bookCoverShadow 关闭时无阴影且底色透明
    val cardBackground = if (hasShadow) Color(context.backgroundColor) else Color.Transparent
    val coverWidthPx = with(LocalDensity.current) { spec.coverWidth.roundToPx() }
    var coverView by remember { mutableStateOf<CoverImageView?>(null) }
    AndroidView(
        modifier = Modifier.width(spec.coverWidth),
        factory = { ctx ->
            CardView(ctx).apply {
                radius = 5.dpToPx().toFloat()
                cardElevation = if (hasShadow) 8.dpToPx().toFloat() else 0f
                setCardBackgroundColor(cardBackground.toArgb())
                val cover = CoverImageView(ctx).apply {
                    contentDescription = ctx.getString(R.string.img_cover)
                    // CoverImageView.setLayoutParams 会把 height 换算为 width * 4/3
                    layoutParams = FrameLayout.LayoutParams(
                        coverWidthPx,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                    )
                    setOnClickListener { onCoverClick() }
                    setOnLongClickListener {
                        onCoverLongClick()
                        true
                    }
                }
                addView(cover)
                coverView = cover
            }
        },
        update = { card ->
            val cover = card.getChildAt(0) as CoverImageView
            if (cover.layoutParams.width != coverWidthPx) {
                cover.layoutParams = FrameLayout.LayoutParams(coverWidthPx, FrameLayout.LayoutParams.WRAP_CONTENT)
            }
        },
    )
    LaunchedEffect(coverView, coverWidthPx, state.bookUrl, state.coverPath, state.name, state.author, state.origin) {
        if (state.name.isNotBlank()) {
            coverView?.load(
                path = state.coverPath,
                name = state.name,
                author = state.author,
                sourceOrigin = state.origin,
                galleryIdentity = state.bookUrl,
            )
        }
    }
}
