package io.legado.app.ui.book.read.config

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.IntSize
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppBookCoverArtwork
import io.legado.app.ui.widget.components.AppBookCoverRequest
import io.legado.app.ui.widget.components.rememberAppBookCoverArtwork

@Immutable
internal data class ReadAloudCoverRequest(
    val coverPath: String?,
    val sourceOrigin: String?,
    val name: String = "",
    val author: String = "",
    val galleryIdentity: String = "",
)

internal typealias ReadAloudCoverArtwork = AppBookCoverArtwork
internal val LocalReadAloudCoverArtwork = staticCompositionLocalOf { AppBookCoverArtwork(null, null, false) }

/** 封面和配色继续共享同一展示资源，保留图集、HTML 模板和默认封面。 */
@Composable
internal fun rememberReadAloudCoverArtwork(request: ReadAloudCoverRequest): State<ReadAloudCoverArtwork> {
    val width = AppDimens.PLAYER_BACKDROP_DECODE_WIDTH
    return rememberAppBookCoverArtwork(
        request = AppBookCoverRequest(coverPath = request.coverPath, sourceOrigin = request.sourceOrigin,
            name = request.name, author = request.author, galleryIdentity = request.galleryIdentity),
        requestSize = IntSize(width, (width / AppDimens.PLAYER_COVER_ASPECT).toInt()),
        samplePixels = true,
        boundedDecode = true,
    )
}

/** 封面取色形成纸面光晕，避免整张封面模糊后与正文和控件争抢层次。 */
@Composable
internal fun ReadAloudPlayerBackdrop(modifier: Modifier = Modifier) {
    val colors = LocalReadAloudImmersiveColors.current
    Canvas(modifier.fillMaxSize().background(colors.background)) {
        drawRect(Brush.radialGradient(
            colors = listOf(colors.glowPrimary.copy(alpha = AppDimens.PLAYER_PAGE_GLOW_ALPHA), colors.background),
            center = Offset(size.width, 0f), radius = size.maxDimension,
        ))
        drawCircle(color = colors.glowSecondary.copy(alpha = AppDimens.PLAYER_PAGE_SECONDARY_ALPHA),
            radius = size.width * AppDimens.PLAYER_PAGE_GLOW_RADIUS,
            center = Offset(0f, size.height))
    }
}
