@file:Suppress("RestrictedApi")

package io.legado.app.ui.book.info

import android.util.Log
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.Score
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val BookInfoTintDurationMillis = 400
private const val MAX_QUANTIZED_COLORS = 64
private const val TAG = "AppTag.BookInfoPalette"

/**
 * 只消费实际显示封面的独立像素快照；不再另发图片请求，也不在后台持有 Glide 的 Bitmap。
 * 单色图没有足够色度时沿用应用强调色，避免把灰色封面任意染成蓝色。
 */
@Composable
fun rememberCoverSeedColor(
    pixels: IntArray?,
    enabled: Boolean,
    fallback: Color,
): State<Color?> {
    val seed = remember(pixels, enabled, fallback) { mutableStateOf<Color?>(null) }
    LaunchedEffect(pixels, enabled, fallback) {
        seed.value = if (!enabled || pixels == null) null else {
            try {
                withContext(Dispatchers.Default) { dominantColorOf(pixels, fallback) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Cover quantization failed: ${error.javaClass.simpleName}")
                null
            }
        }
    }
    return seed
}

/** 与 MD3 一样交给 Material 自身评分；额外的 HSL 阈值会误丢低饱和封面的有效主色。 */
private fun dominantColorOf(pixels: IntArray, fallback: Color): Color? {
    val opaquePixels = pixels.filter { (it ushr 24) >= 128 }.toIntArray()
    if (opaquePixels.isEmpty()) return null
    val quantized = QuantizerCelebi.quantize(opaquePixels, MAX_QUANTIZED_COLORS)
    return Score.score(quantized, 1, fallback.toArgb(), true).firstOrNull()?.let { Color(it) }
}

/**
 * 复用已锁定的Material 1.13.0的HCT动态色板，替代RGB线性混色。
 * utilities 是已核实的 public、LIBRARY_GROUP API，限制只在本文件豁免；不新增依赖。
 */
fun tintedColorScheme(base: ColorScheme, seed: Color?, dark: Boolean): ColorScheme {
    if (seed == null) return base
    val dynamic = SchemeTonalSpot(Hct.fromInt(seed.toArgb()), dark, 0.0)
    return base.copy(
        primary = Color(dynamic.primary),
        onPrimary = Color(dynamic.onPrimary),
        primaryContainer = Color(dynamic.primaryContainer),
        onPrimaryContainer = Color(dynamic.onPrimaryContainer),
        inversePrimary = Color(dynamic.inversePrimary),
        secondary = Color(dynamic.secondary),
        onSecondary = Color(dynamic.onSecondary),
        secondaryContainer = Color(dynamic.secondaryContainer),
        onSecondaryContainer = Color(dynamic.onSecondaryContainer),
        tertiary = Color(dynamic.tertiary),
        onTertiary = Color(dynamic.onTertiary),
        tertiaryContainer = Color(dynamic.tertiaryContainer),
        onTertiaryContainer = Color(dynamic.onTertiaryContainer),
        background = Color(dynamic.background),
        onBackground = Color(dynamic.onBackground),
        surface = Color(dynamic.surface),
        onSurface = Color(dynamic.onSurface),
        surfaceVariant = Color(dynamic.surfaceVariant),
        onSurfaceVariant = Color(dynamic.onSurfaceVariant),
        surfaceTint = Color(dynamic.surfaceTint),
        inverseSurface = Color(dynamic.inverseSurface),
        inverseOnSurface = Color(dynamic.inverseOnSurface),
        outline = Color(dynamic.outline),
        outlineVariant = Color(dynamic.outlineVariant),
        error = Color(dynamic.error),
        onError = Color(dynamic.onError),
        errorContainer = Color(dynamic.errorContainer),
        onErrorContainer = Color(dynamic.onErrorContainer),
        scrim = Color(dynamic.scrim),
        surfaceBright = Color(dynamic.surfaceBright),
        surfaceDim = Color(dynamic.surfaceDim),
        surfaceContainerLowest = Color(dynamic.surfaceContainerLowest),
        surfaceContainerLow = Color(dynamic.surfaceContainerLow),
        surfaceContainer = Color(dynamic.surfaceContainer),
        surfaceContainerHigh = Color(dynamic.surfaceContainerHigh),
        surfaceContainerHighest = Color(dynamic.surfaceContainerHighest),
        primaryFixed = Color(dynamic.primaryFixed),
        primaryFixedDim = Color(dynamic.primaryFixedDim),
        onPrimaryFixed = Color(dynamic.onPrimaryFixed),
        onPrimaryFixedVariant = Color(dynamic.onPrimaryFixedVariant),
        secondaryFixed = Color(dynamic.secondaryFixed),
        secondaryFixedDim = Color(dynamic.secondaryFixedDim),
        onSecondaryFixed = Color(dynamic.onSecondaryFixed),
        onSecondaryFixedVariant = Color(dynamic.onSecondaryFixedVariant),
        tertiaryFixed = Color(dynamic.tertiaryFixed),
        tertiaryFixedDim = Color(dynamic.tertiaryFixedDim),
        onTertiaryFixed = Color(dynamic.onTertiaryFixed),
        onTertiaryFixedVariant = Color(dynamic.onTertiaryFixedVariant),
    )
}

/** 所有角色色都按实际目标色过渡，A 封面切 B 封面也会从当前帧继续动画。 */
@Composable
internal fun rememberAnimatedBookInfoColorScheme(target: ColorScheme): ColorScheme {
    val transition = updateTransition(targetState = target, label = "book_info_palette")
    @Composable
    fun animatedColor(label: String, color: ColorScheme.() -> Color): Color =
        transition.animateColor(
            transitionSpec = {
                tween(durationMillis = BookInfoTintDurationMillis, easing = FastOutSlowInEasing)
            },
            label = label,
        ) { scheme -> scheme.color() }.value

    return target.copy(
        primary = animatedColor("primary") { primary },
        onPrimary = animatedColor("onPrimary") { onPrimary },
        primaryContainer = animatedColor("primaryContainer") { primaryContainer },
        onPrimaryContainer = animatedColor("onPrimaryContainer") { onPrimaryContainer },
        inversePrimary = animatedColor("inversePrimary") { inversePrimary },
        secondary = animatedColor("secondary") { secondary },
        onSecondary = animatedColor("onSecondary") { onSecondary },
        secondaryContainer = animatedColor("secondaryContainer") { secondaryContainer },
        onSecondaryContainer = animatedColor("onSecondaryContainer") { onSecondaryContainer },
        tertiary = animatedColor("tertiary") { tertiary },
        onTertiary = animatedColor("onTertiary") { onTertiary },
        tertiaryContainer = animatedColor("tertiaryContainer") { tertiaryContainer },
        onTertiaryContainer = animatedColor("onTertiaryContainer") { onTertiaryContainer },
        background = animatedColor("background") { background },
        onBackground = animatedColor("onBackground") { onBackground },
        surface = animatedColor("surface") { surface },
        onSurface = animatedColor("onSurface") { onSurface },
        surfaceVariant = animatedColor("surfaceVariant") { surfaceVariant },
        onSurfaceVariant = animatedColor("onSurfaceVariant") { onSurfaceVariant },
        surfaceTint = animatedColor("surfaceTint") { surfaceTint },
        inverseSurface = animatedColor("inverseSurface") { inverseSurface },
        inverseOnSurface = animatedColor("inverseOnSurface") { inverseOnSurface },
        outline = animatedColor("outline") { outline },
        outlineVariant = animatedColor("outlineVariant") { outlineVariant },
        error = animatedColor("error") { error },
        onError = animatedColor("onError") { onError },
        errorContainer = animatedColor("errorContainer") { errorContainer },
        onErrorContainer = animatedColor("onErrorContainer") { onErrorContainer },
        scrim = animatedColor("scrim") { scrim },
        surfaceBright = animatedColor("surfaceBright") { surfaceBright },
        surfaceDim = animatedColor("surfaceDim") { surfaceDim },
        surfaceContainerLowest = animatedColor("surfaceContainerLowest") { surfaceContainerLowest },
        surfaceContainerLow = animatedColor("surfaceContainerLow") { surfaceContainerLow },
        surfaceContainer = animatedColor("surfaceContainer") { surfaceContainer },
        surfaceContainerHigh = animatedColor("surfaceContainerHigh") { surfaceContainerHigh },
        surfaceContainerHighest = animatedColor("surfaceContainerHighest") { surfaceContainerHighest },
        primaryFixed = animatedColor("primaryFixed") { primaryFixed },
        primaryFixedDim = animatedColor("primaryFixedDim") { primaryFixedDim },
        onPrimaryFixed = animatedColor("onPrimaryFixed") { onPrimaryFixed },
        onPrimaryFixedVariant = animatedColor("onPrimaryFixedVariant") { onPrimaryFixedVariant },
        secondaryFixed = animatedColor("secondaryFixed") { secondaryFixed },
        secondaryFixedDim = animatedColor("secondaryFixedDim") { secondaryFixedDim },
        onSecondaryFixed = animatedColor("onSecondaryFixed") { onSecondaryFixed },
        onSecondaryFixedVariant = animatedColor("onSecondaryFixedVariant") { onSecondaryFixedVariant },
        tertiaryFixed = animatedColor("tertiaryFixed") { tertiaryFixed },
        tertiaryFixedDim = animatedColor("tertiaryFixedDim") { tertiaryFixedDim },
        onTertiaryFixed = animatedColor("onTertiaryFixed") { onTertiaryFixed },
        onTertiaryFixedVariant = animatedColor("onTertiaryFixedVariant") { onTertiaryFixedVariant },
    )
}

/** 与 MD3 的封面色雾同式；关闭时由宿主将叠加色平滑淡出。 */
fun bookInfoSeedOverlay(base: ColorScheme, seed: Color?): Color? =
    seed?.let { lerp(base.secondaryContainer, it, 0.42f) }
