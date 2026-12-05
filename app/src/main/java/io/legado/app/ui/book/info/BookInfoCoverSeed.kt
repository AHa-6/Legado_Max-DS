@file:Suppress("RestrictedApi")

package io.legado.app.ui.book.info

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.Score
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private const val MIN_LIGHTNESS = 0.12f
private const val MAX_LIGHTNESS = 0.92f
private const val MIN_SATURATION = 0.15f

/** 仅头部发起一次封面取色，Glide 请求与像素快照的生命周期在主线程串行交接。 */
@Composable
fun rememberCoverSeedColor(
    coverPath: String?,
    enabled: Boolean,
    sourceOrigin: String? = null,
): State<Color?> {
    val context = LocalContext.current.applicationContext
    val seed = remember(coverPath, enabled, sourceOrigin) { mutableStateOf<Color?>(null) }
    LaunchedEffect(coverPath, enabled, sourceOrigin) {
        seed.value = if (!enabled || coverPath.isNullOrBlank()) null else {
            try {
                val pixels = loadSeedPixels(context, coverPath, sourceOrigin)
                withContext(Dispatchers.Default) { pixels?.let(::dominantColorOf) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
    return seed
}

/** 不跨协程传递 Glide 池内 Bitmap；复制64px缩略图后才能 clear target，取消也走同一清理口。 */
private suspend fun loadSeedPixels(
    context: android.content.Context,
    coverPath: String,
    sourceOrigin: String?,
): IntArray? = withContext(Dispatchers.Main.immediate) {
    var target: CustomTarget<Bitmap>? = null
    try {
        suspendCancellableCoroutine<IntArray?> { continuation ->
            val requestTarget = object : CustomTarget<Bitmap>(64, 64) {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    // 回调和 finally 都在主线程，clear 不会与 getPixels 并发回收同一块内存。
                    val snapshot = if (resource.isRecycled) null else runCatching {
                        IntArray(resource.width * resource.height).also {
                            resource.getPixels(it, 0, resource.width, 0, 0, resource.width, resource.height)
                        }
                    }.getOrNull()
                    if (continuation.isActive) continuation.resume(snapshot)
                }
                override fun onLoadFailed(errorDrawable: Drawable?) {
                    if (continuation.isActive) continuation.resume(null)
                }
                override fun onLoadCleared(placeholder: Drawable?) = Unit
            }
            target = requestTarget
            var options = RequestOptions().disallowHardwareConfig().fitCenter()
            if (!sourceOrigin.isNullOrBlank()) {
                options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
            }
            ImageLoader.loadBitmap(context, coverPath).apply(options).into(requestTarget)
        }
    } finally {
        target?.let { Glide.with(context).clear(it) }
    }
}

/** 使用 Material 与 MD3 同源的量化/评分，避免大片白底与黑边压过封面主色。 */
private fun dominantColorOf(pixels: IntArray): Color? {
    val hsl = FloatArray(3)
    val candidates = pixels.filter { pixel ->
        ColorUtils.colorToHSL(pixel, hsl)
        // AndroidX 的饱和度、亮度已经是0..1；再除100会让所有有色封面都被丢弃。
        val lightness = hsl[2]
        val saturation = hsl[1]
        (pixel ushr 24) >= 128 && lightness in MIN_LIGHTNESS..MAX_LIGHTNESS &&
            saturation >= MIN_SATURATION
    }.toIntArray()
    if (candidates.isEmpty()) return null
    return Score.score(QuantizerCelebi.quantize(candidates, 128), 1).firstOrNull()?.let { Color(it) }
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

/** 仅对已算好的两份色板做400ms插值，不在每帧重新构建HCT色板。 */
fun interpolateBookInfoColorScheme(base: ColorScheme, target: ColorScheme, weight: Float): ColorScheme {
    val fraction = weight.coerceIn(0f, 1f)
    if (fraction <= 0f) return base
    if (fraction >= 1f) return target
    return base.copy(
        primary = lerp(base.primary, target.primary, fraction),
        onPrimary = lerp(base.onPrimary, target.onPrimary, fraction),
        primaryContainer = lerp(base.primaryContainer, target.primaryContainer, fraction),
        onPrimaryContainer = lerp(base.onPrimaryContainer, target.onPrimaryContainer, fraction),
        inversePrimary = lerp(base.inversePrimary, target.inversePrimary, fraction),
        secondary = lerp(base.secondary, target.secondary, fraction),
        onSecondary = lerp(base.onSecondary, target.onSecondary, fraction),
        secondaryContainer = lerp(base.secondaryContainer, target.secondaryContainer, fraction),
        onSecondaryContainer = lerp(base.onSecondaryContainer, target.onSecondaryContainer, fraction),
        tertiary = lerp(base.tertiary, target.tertiary, fraction),
        onTertiary = lerp(base.onTertiary, target.onTertiary, fraction),
        tertiaryContainer = lerp(base.tertiaryContainer, target.tertiaryContainer, fraction),
        onTertiaryContainer = lerp(base.onTertiaryContainer, target.onTertiaryContainer, fraction),
        background = lerp(base.background, target.background, fraction),
        onBackground = lerp(base.onBackground, target.onBackground, fraction),
        surface = lerp(base.surface, target.surface, fraction),
        onSurface = lerp(base.onSurface, target.onSurface, fraction),
        surfaceVariant = lerp(base.surfaceVariant, target.surfaceVariant, fraction),
        onSurfaceVariant = lerp(base.onSurfaceVariant, target.onSurfaceVariant, fraction),
        surfaceTint = lerp(base.surfaceTint, target.surfaceTint, fraction),
        inverseSurface = lerp(base.inverseSurface, target.inverseSurface, fraction),
        inverseOnSurface = lerp(base.inverseOnSurface, target.inverseOnSurface, fraction),
        outline = lerp(base.outline, target.outline, fraction),
        outlineVariant = lerp(base.outlineVariant, target.outlineVariant, fraction),
        error = lerp(base.error, target.error, fraction),
        onError = lerp(base.onError, target.onError, fraction),
        errorContainer = lerp(base.errorContainer, target.errorContainer, fraction),
        onErrorContainer = lerp(base.onErrorContainer, target.onErrorContainer, fraction),
        scrim = lerp(base.scrim, target.scrim, fraction),
        surfaceBright = lerp(base.surfaceBright, target.surfaceBright, fraction),
        surfaceDim = lerp(base.surfaceDim, target.surfaceDim, fraction),
        surfaceContainerLowest = lerp(base.surfaceContainerLowest, target.surfaceContainerLowest, fraction),
        surfaceContainerLow = lerp(base.surfaceContainerLow, target.surfaceContainerLow, fraction),
        surfaceContainer = lerp(base.surfaceContainer, target.surfaceContainer, fraction),
        surfaceContainerHigh = lerp(base.surfaceContainerHigh, target.surfaceContainerHigh, fraction),
        surfaceContainerHighest = lerp(base.surfaceContainerHighest, target.surfaceContainerHighest, fraction),
        primaryFixed = lerp(base.primaryFixed, target.primaryFixed, fraction),
        primaryFixedDim = lerp(base.primaryFixedDim, target.primaryFixedDim, fraction),
        onPrimaryFixed = lerp(base.onPrimaryFixed, target.onPrimaryFixed, fraction),
        onPrimaryFixedVariant = lerp(base.onPrimaryFixedVariant, target.onPrimaryFixedVariant, fraction),
        secondaryFixed = lerp(base.secondaryFixed, target.secondaryFixed, fraction),
        secondaryFixedDim = lerp(base.secondaryFixedDim, target.secondaryFixedDim, fraction),
        onSecondaryFixed = lerp(base.onSecondaryFixed, target.onSecondaryFixed, fraction),
        onSecondaryFixedVariant = lerp(base.onSecondaryFixedVariant, target.onSecondaryFixedVariant, fraction),
        tertiaryFixed = lerp(base.tertiaryFixed, target.tertiaryFixed, fraction),
        tertiaryFixedDim = lerp(base.tertiaryFixedDim, target.tertiaryFixedDim, fraction),
        onTertiaryFixed = lerp(base.onTertiaryFixed, target.onTertiaryFixed, fraction),
        onTertiaryFixedVariant = lerp(base.onTertiaryFixedVariant, target.onTertiaryFixedVariant, fraction),
    )
}

/** 与MD3的封面雾层同式，关闭取色或取色失败时不产生叠加。 */
fun bookInfoSeedOverlay(base: ColorScheme, seed: Color?): Color? =
    seed?.let { lerp(base.secondaryContainer, it, 0.42f) }
