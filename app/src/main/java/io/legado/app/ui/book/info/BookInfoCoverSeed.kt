@file:Suppress("RestrictedApi")

package io.legado.app.ui.book.info

import android.graphics.Color as AndroidColor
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.Score
import io.legado.app.ui.widget.components.CoverPixelSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

internal const val BookInfoTintDurationMillis = 400
private const val MAX_QUANTIZED_COLORS = 64
private const val HUE_COUNT = 24
private const val TAG = "AppTag.BookInfoPalette"

/**
 * 听书沿用 Material 评分和应用强调色回退，不参与详情页的背景判断。
 */
@Composable
fun rememberCoverSeedColor(
    pixels: IntArray?,
    enabled: Boolean,
    fallback: Color,
): State<Color?> = rememberSeed(pixels, enabled, fallback) { dominantColorOf(it, fallback) }

/** 详情页保留采样位置，不用应用强调色代替灰色封面。 */
@Composable
internal fun rememberBookInfoCoverSeed(
    snapshot: CoverPixelSnapshot?,
    enabled: Boolean,
): State<Color?> = rememberSeed(snapshot, enabled, null, ::bookInfoSeedOf)

@Composable
private fun <T : Any> rememberSeed(
    source: T?,
    enabled: Boolean,
    fallback: Color?,
    select: (T) -> Color?,
): State<Color?> {
    val seed = remember(source, enabled, fallback) { mutableStateOf<Color?>(null) }
    LaunchedEffect(source, enabled, fallback) {
        seed.value = if (!enabled || source == null) null else {
            try {
                withContext(Dispatchers.Default) { select(source) }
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

/**
 * 用可见面积选背景。小快照最多 4096 点，直接在原网格分组，避免量化后丢失位置。
 * 面积票与空间证据分开；只有高一致的窄色带才允许查看内侧，渐变用受限色差连接。
 */
private fun bookInfoSeedOf(snapshot: CoverPixelSnapshot): Color? {
    val width = snapshot.width
    val height = snapshot.height
    val depth = minOf(width, height) / 12
    val groups = IntArray(snapshot.pixels.size) { -1 }
    val labs = DoubleArray(snapshot.pixels.size * 3) { Double.NaN }
    val weights = DoubleArray(snapshot.pixels.size)
    val votes = DoubleArray(HUE_COUNT + 2)
    val lab = DoubleArray(3)
    snapshot.pixels.forEachIndexed { index, pixel ->
        if ((pixel ushr 24) < 128) return@forEachIndexed
        ColorUtils.colorToLAB(pixel, lab)
        lab.copyInto(labs, index * 3)
        val chroma = hypot(lab[1], lab[2])
        val group = if (chroma < 7.0) {
            if (lab[0] >= 60.0) HUE_COUNT else HUE_COUNT + 1
        } else {
            val turns = 1.0 + atan2(lab[2], lab[1]) / (2.0 * PI)
            (turns * HUE_COUNT).roundToInt() % HUE_COUNT
        }
        groups[index] = group
        val x = index % width
        val y = index / width
        // 可疑色带仍保留面积票，不把金色或某个平台的封面从图中裁掉。
        val edge = minOf(minOf(x, width - 1 - x), minOf(y, height - 1 - y))
        val area = if (edge < depth / 2) 0.5 else 1.0
        val weight = area * (1.0 + chroma.coerceAtMost(48.0) / 400.0)
        weights[index] = weight
        for (candidate in votes.indices) {
            if (matchesGroup(group, candidate)) votes[candidate] += weight
        }
    }
    // 起点、沿边步长、向内步长、边长；仅对这份真实网格作分析。
    val edges = arrayOf(
        intArrayOf(0, 1, width, width),
        intArrayOf((height - 1) * width, 1, -width, width),
        intArrayOf(0, width, 1, height),
        intArrayOf(width - 1, width, -1, height),
    )
    val inset = coverFrameInset(labs, edges, depth, minOf(width, height) / 10)
    val winner = votes.indices.maxBy { candidate ->
        if (votes[candidate] == 0.0) return@maxBy 0.0
        val evidence = coverEdgeEvidence(groups, labs, weights, candidate, edges, depth, inset)
        if (evidence.support == 0.0) return@maxBy votes[candidate]
        // 灰白到浅彩可能跨组，但连续条带不应丢票；取较大值而非相加，避免重复奖励。
        maxOf(votes[candidate], evidence.votes) * (1.0 + 2.5 * evidence.support * evidence.support)
    }
    if (votes[winner] == 0.0) return null

    var count = 0
    var red = 0
    var green = 0
    var blue = 0
    for (i in groups.indices) {
        if (!matchesGroup(groups[i], winner)) continue
        val pixel = snapshot.pixels[i]
        red += AndroidColor.red(pixel)
        green += AndroidColor.green(pixel)
        blue += AndroidColor.blue(pixel)
        count++
    }
    if (winner >= HUE_COUNT) {
        val gray = (red + green + blue) / (3 * count)
        return Color(gray, gray, gray)
    }
    return Color(red / count, green / count, blue / count)
}

private fun matchesGroup(group: Int, candidate: Int): Boolean {
    if (group < 0) return false
    if (group >= HUE_COUNT || candidate >= HUE_COUNT) return group == candidate
    val distance = abs(group - candidate)
    return minOf(distance, HUE_COUNT - distance) <= 2
}

/**
 * 只有窄、平稳、内侧突变且三边高度同宽的外圈，才允许在其内侧观察背景。
 * 这是可疑装饰的局部证据，不删除这圈像素；均匀留白也可能呈现同样结构。
 */
private fun coverFrameInset(labs: DoubleArray, edges: Array<IntArray>, depth: Int, maximum: Int): Int {
    if (depth < 2) return 0
    val coverage = Array(edges.size) { DoubleArray(maximum + 1) }
    edges.forEachIndexed { side, edge ->
        val (start, step, inward, length) = edge
        val cuts = IntArray(maximum + 1)
        for (i in depth until length - depth) {
            val begin = start + i * step
            for (bandWidth in 1..maximum) {
                val current = begin + bandWidth * inward
                val previous = current - inward
                if (labDistance(labs, previous, current) >= 18.0) {
                    cuts[bandWidth]++
                    break
                }
                if (!(labDistance(labs, begin, current) <= 6.0)) break
            }
        }
        for (bandWidth in 1..maximum) {
            coverage[side][bandWidth] = cuts[bandWidth].toDouble() / (length - 2 * depth)
        }
    }
    for (bandWidth in 1..maximum) {
        if (coverage.map { it[bandWidth] }.sorted()[1] >= 0.8) return bandWidth
    }
    return 0
}

private data class CoverEdgeEvidence(val support: Double, val votes: Double)

/**
 * 单步与距起点的色差同时受限，允许灰白到浅彩，不沿任意彩色图案无限漂移。
 * 角部让开整条探测带，四边不重复计票；第三高覆盖率继续要求至少三边有证据。
 */
private fun coverEdgeEvidence(
    groups: IntArray,
    labs: DoubleArray,
    weights: DoubleArray,
    candidate: Int,
    edges: Array<IntArray>,
    depth: Int,
    inset: Int,
): CoverEdgeEvidence {
    if (depth < 2) return CoverEdgeEvidence(0.0, 0.0)
    val probe = maxOf(2, depth - inset)
    val margin = probe + 1
    val sides = DoubleArray(edges.size)
    var bandVotes = 0.0
    edges.forEachIndexed { side, edge ->
        val (start, step, inward, length) = edge
        val from = start + inset * (step + inward)
        val count = length - 2 * inset
        var passed = 0
        for (i in margin until count - margin) {
            val begin = from + i * step
            if (!matchesGroup(groups[begin + probe * inward], candidate)) continue
            val continuous = (1..probe).all { offset ->
                val current = begin + offset * inward
                labDistance(labs, begin, current) <= 32.0 &&
                    labDistance(labs, current - inward, current) <= 14.0
            }
            if (!continuous) continue
            passed++
            bandVotes += (0..probe).sumOf { weights[begin + it * inward] }
        }
        sides[side] = passed.toDouble() / (count - 2 * margin)
    }
    sides.sort()
    return CoverEdgeEvidence(sides[1], bandVotes)
}

private fun labDistance(labs: DoubleArray, from: Int, to: Int): Double {
    val a = from * 3
    val b = to * 3
    return hypot(
        hypot(labs[a] - labs[b], labs[a + 1] - labs[b + 1]),
        labs[a + 2] - labs[b + 2],
    )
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
    return applyDynamicScheme(base, dynamic)
}

private fun applyDynamicScheme(base: ColorScheme, dynamic: DynamicScheme): ColorScheme {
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

/** 仅详情页保留主题的中性文字和图标；纯黑主题不因切换封面而抬亮底面。 */
internal fun bookInfoColorScheme(base: ColorScheme, seed: Color?): ColorScheme {
    if (seed == null) return base
    val dark = base.surface.luminance() < 0.5f
    // TonalSpot 会给白色也附上彩度，连带把整页色雾用的 secondaryContainer 染色。
    val scheme = if (seed.red == seed.green && seed.green == seed.blue) {
        applyDynamicScheme(base, SchemeMonochrome(Hct.fromInt(seed.toArgb()), dark, 0.0))
    } else tintedColorScheme(base, seed, dark)
    val pureBlack = base.surface == Color.Black
    return scheme.copy(
        onSurface = base.onSurface,
        onSurfaceVariant = base.onSurfaceVariant,
        background = if (pureBlack) base.background else scheme.background,
        surface = if (pureBlack) base.surface else scheme.surface,
        surfaceContainerLow = if (pureBlack) base.surfaceContainerLow else scheme.surfaceContainerLow,
        surfaceContainer = if (pureBlack) base.surfaceContainer else scheme.surfaceContainer,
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

/** 只给整页色雾混入容器色。淡出结束时传全透明零值，让宿主恢复无取色渐变。 */
internal fun bookInfoSeedOverlay(base: ColorScheme, seed: Color): Color =
    if (seed.alpha == 0f) Color.Transparent
    else lerp(base.secondaryContainer, seed, 0.42f).copy(alpha = seed.alpha)
