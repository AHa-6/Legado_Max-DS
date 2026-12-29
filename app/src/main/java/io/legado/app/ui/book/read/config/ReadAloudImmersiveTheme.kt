package io.legado.app.ui.book.read.config

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.legado.app.ui.book.info.rememberCoverSeedColor
import io.legado.app.ui.book.info.tintedColorScheme

/** 主播放器与听书窗口共用的封面语义色，跟随应用日夜主题。 */
@Immutable
internal data class ReadAloudImmersiveColors(
    val scheme: ColorScheme,
    val background: Color,
    val sheet: Color,
    val sheetRaised: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val onSurfaceSubtle: Color,
    val accent: Color,
    val onAccent: Color,
    val selectedContainer: Color,
    val onSelectedContainer: Color,
    val outline: Color,
    val track: Color,
    val glassTop: Color,
    val glassBottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
)

internal val LocalReadAloudImmersiveColors = staticCompositionLocalOf {
    // 仅供缺少主题包裹的内部预览兜底；正常页面由 ReadAloudImmersiveTheme 提供。
    val base = androidx.compose.material3.darkColorScheme()
    ReadAloudImmersiveColors(
        scheme = base,
        background = base.surfaceContainerLowest,
        sheet = base.surfaceContainerLow,
        sheetRaised = base.surfaceContainer,
        onSurface = base.onSurface,
        onSurfaceMuted = base.onSurfaceVariant,
        onSurfaceSubtle = base.onSurfaceVariant,
        accent = base.primary,
        onAccent = base.onPrimary,
        selectedContainer = base.primaryContainer,
        onSelectedContainer = base.onPrimaryContainer,
        outline = base.outlineVariant,
        track = base.primary.copy(alpha = 0.26f),
        glassTop = base.surfaceContainerHigh,
        glassBottom = base.surfaceContainerLow,
        glowPrimary = base.primary,
        glowSecondary = base.tertiary,
    )
}

/** 路径/书源定义主题身份；宿主补充书籍身份后可复用图集、模板与默认封面链路。 */
@Stable
internal class ReadAloudImmersiveContext(
    val coverPath: String?,
    val sourceOrigin: String?,
) {
    var request by mutableStateOf(ReadAloudCoverRequest(coverPath, sourceOrigin))
        private set

    var displayedPixels by mutableStateOf<IntArray?>(null)
        private set

    fun bindBook(playerState: ReadAloudPlayerState) {
        val nextRequest = ReadAloudCoverRequest(
            coverPath = coverPath,
            sourceOrigin = sourceOrigin,
            name = playerState.bookName,
            author = playerState.bookAuthor,
            galleryIdentity = playerState.bookUrl,
        )
        if (nextRequest != request) {
            displayedPixels = null
            request = nextRequest
        }
    }

    /** 旧页面淡出时的回报不能覆盖新书；相同像素不反复触发主题重组。 */
    fun reportDisplayedCover(requestKey: ReadAloudCoverRequest, pixels: IntArray?) {
        if (request != requestKey) return
        val current = displayedPixels
        if (current === pixels || (current != null && pixels != null && current.contentEquals(pixels))) return
        displayedPixels = pixels
    }
}

internal val LocalReadAloudImmersiveContext =
    staticCompositionLocalOf<ReadAloudImmersiveContext?> { null }

/**
 * 仅包裹听书播放器与其抽屉的局部沉浸主题，外层仍须是 LegadoTheme。
 *
 * 主代理应将本函数放在播放器、模式/人物/音色/参数/引擎抽屉的共同祖先；同路径与书源的
 * 嵌套调用复用现有上下文，不重发请求。Screen 会在 SideEffect 中补充书名/作者/图集身份。
 * 独立显示抽屉时也可用 LocalReadAloudImmersiveContext.current?.bindBook(playerState)
 * 在 SideEffect 中补充，未提供书籍身份时真实路径与默认封面仍可用，无法推导 HTML 模板变量。
 *
 * 量化沿用现有小像素快照与 Material HCT，按应用当前日夜主题生成色板；书页、按钮与声音窗口共用语义色。
 * 排版和 shapes 保留 LegadoTheme 的现有注入。
 */
@Composable
internal fun ReadAloudImmersiveTheme(
    coverPath: String?,
    sourceOrigin: String?,
    content: @Composable () -> Unit,
) {
    val inherited = LocalReadAloudImmersiveContext.current
    if (inherited != null && inherited.coverPath == coverPath && inherited.sourceOrigin == sourceOrigin) {
        content()
        return
    }
    val context = remember(coverPath, sourceOrigin) {
        ReadAloudImmersiveContext(coverPath, sourceOrigin)
    }
    val requestKey = context.request
    val artwork by rememberReadAloudCoverArtwork(requestKey)
    val base = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val shapes = MaterialTheme.shapes
    val displayedPixels = context.displayedPixels
    val seed by rememberCoverSeedColor(
        pixels = displayedPixels ?: artwork.pixels,
        enabled = true,
        fallback = base.primary,
    )
    val scheme = remember(base, seed) {
        tintedColorScheme(base, seed ?: base.primary, dark = base.surface.luminance() < 0.5f)
    }
    val colors = remember(scheme) {
        ReadAloudImmersiveColors(
            scheme = scheme,
            background = scheme.surfaceContainerLowest,
            sheet = scheme.surfaceContainerLow,
            sheetRaised = scheme.surfaceContainer,
            onSurface = scheme.onSurface,
            onSurfaceMuted = scheme.onSurfaceVariant,
            // 非当前段仍是正文；使用不透明次级色，不再把文字压成 36% 白色。
            onSurfaceSubtle = scheme.onSurfaceVariant,
            accent = scheme.primary,
            onAccent = scheme.onPrimary,
            selectedContainer = scheme.primaryContainer,
            onSelectedContainer = scheme.onPrimaryContainer,
            outline = scheme.outlineVariant,
            track = scheme.primary.copy(alpha = 0.26f),
            glassTop = scheme.surfaceContainerHigh,
            glassBottom = scheme.surfaceContainerLow,
            glowPrimary = scheme.primary,
            glowSecondary = scheme.tertiary,
        )
    }
    CompositionLocalProvider(
        LocalReadAloudImmersiveContext provides context,
        LocalReadAloudImmersiveColors provides colors,
        LocalReadAloudCoverArtwork provides artwork,
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes) {
            content()
        }
    }
}

/** 兼容原 Controls 的取色接口；Canvas 须先在组合阶段读取，再捕获到绘制闭包。 */
internal object ReadAloudPlayerColors {
    val onSurface: Color @Composable get() = LocalReadAloudImmersiveColors.current.onSurface
    val onSurfaceMuted: Color @Composable get() = LocalReadAloudImmersiveColors.current.onSurfaceMuted
    val onSurfaceSubtle: Color @Composable get() = LocalReadAloudImmersiveColors.current.onSurfaceSubtle
    val track: Color @Composable get() = LocalReadAloudImmersiveColors.current.track
    val accent: Color @Composable get() = LocalReadAloudImmersiveColors.current.accent
    val glowPrimary: Color @Composable get() = LocalReadAloudImmersiveColors.current.glowPrimary
    val glowSecondary: Color @Composable get() = LocalReadAloudImmersiveColors.current.glowSecondary
}
