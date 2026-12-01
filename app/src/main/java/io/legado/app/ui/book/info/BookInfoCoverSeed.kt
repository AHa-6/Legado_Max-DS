package io.legado.app.ui.book.info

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
import com.bumptech.glide.request.RequestOptions
import io.legado.app.help.glide.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 封面取色（md3 详情页的「颜色跟随书封面」，用户主清单第 2 条）。
 *
 * md3 的实现依赖 `rememberImageSeedColor` + `rememberThemeOverride` +
 * `ProvideColorSchemeOverride` + `animateColorSchemeAsState` 四层自研设施，本仓**全都没有**
 * （已逐个 grep 核实），且本仓主题由 `ThemeStore` 的六个配置项驱动、经 `buildLegadoColorScheme`
 * 算出一份全局 `ColorScheme`，没有「运行时按图取色并覆盖局部色板」的机制。
 *
 * 因此这里不移植那套体系，改为在本文件内自建一条最小链路：
 * 1. [rememberCoverSeedColor]：用 Glide 取封面 Bitmap，采样量化后挑出「有代表性的主色」；
 * 2. [tintedColorScheme]：以本仓当前主题的 `ColorScheme` 为基底，把 `primary` /
 *    `primaryContainer` / `surface` / `surfaceContainer` 一族按主色微调，
 *    得到一份「跟随封面」但整体明暗关系不变的色板；
 * 3. 调用方把结果交给 `MaterialTheme(colorScheme = ...)` 局部包裹详情页头部，
 *    离开详情页即失效，不影响全局主题。
 *
 * 为什么不用 `androidx.palette`：本仓没有该依赖（`libs.versions.toml` 无 `palette`），
 * 为一次性取色新增依赖要重新下载并改动构建脚本；这里手写量化逻辑只要几十行，
 * 且能直接控制「跳过近白/近黑」这条对书籍封面很关键的规则（封面常有大片白底或黑边）。
 */

/** 取色时把颜色量化到这个位数（每通道），避免得到一堆肉眼无差的中间色 */
private const val QUANTIZE_BITS = 5

/** 低于这个亮度的颜色视为「黑边/暗部」，不参与主色评选 */
private const val MIN_LIGHTNESS = 0.12f

/** 高于这个亮度的颜色视为「白底/高光」，不参与主色评选 */
private const val MAX_LIGHTNESS = 0.92f

/** 低于这个饱和度的颜色视为「灰」，不参与主色评选（灰封面色相无意义） */
private const val MIN_SATURATION = 0.15f

/**
 * 取色主入口：观察一张封面并算出主色。
 *
 * @param coverPath 封面地址（`Book.coverPath`，可为 URL / 本地路径 / null）
 * @param enabled 是否启用。false 时直接返回 null 且不发起任何加载（
 *   例如用户关掉了「跟随封面取色」开关，或当前是墨水屏模式）
 * @return 主色状态。加载中或取色失败时 `value == null`，调用方据此回退到原色板
 */
@Composable
fun rememberCoverSeedColor(
    coverPath: String?,
    enabled: Boolean,
    sourceOrigin: String? = null,
): State<Color?> {
    val context = LocalContext.current
    val seed = remember(coverPath, enabled, sourceOrigin) { mutableStateOf<Color?>(null) }
    LaunchedEffect(coverPath, enabled, sourceOrigin) {
        if (!enabled || coverPath.isNullOrBlank()) {
            seed.value = null
            return@LaunchedEffect
        }
        seed.value = withContext(Dispatchers.IO) {
            loadSeedColor(context, coverPath, sourceOrigin)
        }
    }
    return seed
}

/**
 * 加载封面并算主色。整个过程跑在 IO 线程。
 *
 * 用 Glide 的 `loadBitmap` 而非 `load(Drawable)`：取色需要像素，Drawable 还要再转一次。
 * 请求尺寸压到 64×64 —— 取主色只需要整体色彩分布，缩小后颜色直方图几乎不变，
 * 但解码与遍历成本降两个数量级（书籍封面普遍是大图，原图遍历会明显卡顿）。
 */
private suspend fun loadSeedColor(
    context: android.content.Context,
    coverPath: String,
    sourceOrigin: String? = null,
): Color? {
    val pixels = runCatching {
        // sourceOrigin 必须带上（2026-12-01 修复「无 md3 取色」）：
        // 网文书源的封面 URL 普遍要求 Referer / Cookie 才返回图片，
        // 不带来源的请求会 403，`future.get()` 拿到失败 → seed 为 null →
        // 整页退回无色板，用户看到的就是「详情页完全不跟随封面变色」。
        // 这里与 `BookCover.load` / `loadBlur` 走同一个 option，行为保持一致。
        val originOptions = RequestOptions().centerCrop().let { base ->
            if (sourceOrigin.isNullOrBlank()) {
                base
            } else {
                base.set(io.legado.app.help.glide.OkHttpModelLoader.sourceOriginOption, sourceOrigin)
            }
        }
        ImageLoader.loadBitmap(context, coverPath)
            .apply(originOptions)
            .submit(64, 64)
            .let { future ->
                // Glide 的 FutureTarget 提供阻塞式 get，在 IO 线程里直接等即可；
                // 用 suspendCancellableCoroutine 包一层是为了能被协程取消（离开页面时立刻放弃）
                suspendCancellableCoroutine { cont ->
                    val done = AtomicBoolean(false)
                    cont.invokeOnCancellation {
                        if (done.compareAndSet(false, true)) {
                            runCatching { future.cancel(true) }
                        }
                    }
                    runCatching { future.get() }
                        .onSuccess { bmp ->
                            // 像素必须在这里**同步**拷走，跨过挂起点之后再读就来不及了。
                            //
                            // 这张 bitmap 的所有权不在本函数手上：它由 Glide 的 BitmapPool 分配，
                            // FutureTarget 一被 cancel/clear，Glide 就会把它 recycle 或归还进池子。
                            // 之后任何 getPixel 都会命中「Error, cannot access an invalid/free'd bitmap here!」
                            // 并被 libc 直接 abort —— 那是原生层信号，Java 层 try/catch 拦不住，
                            // 表现为进详情页闪退（实测 tombstone: dominantColorOf ← loadSeedColor）。
                            // 拷成 IntArray 后与 bitmap 生命周期彻底解耦，怎么回收都不影响。
                            val snapshot = bmp.copyPixelsOrNull()
                            if (done.compareAndSet(false, true)) {
                                cont.resume(snapshot)
                            }
                            // 注意：这里**不** recycle。bitmap 归 Glide 池所有，
                            // 手动回收等于把池里的内存毒化：下一次请求同一封面就会拿到已 free 的对象。
                        }
                        .onFailure {
                            if (done.compareAndSet(false, true)) {
                                cont.resume(null)
                            }
                        }
                }
            }
    }.getOrNull() ?: return null

    return runCatching { dominantColorOf(pixels) }.getOrNull()
}

/**
 * 一张已脱离 Bitmap 生命周期的像素快照。
 *
 * 取色只需要「整体色彩分布」，把像素拷进 [argb] 之后就不必再持有 Bitmap；
 * 这也让整个主色计算变成纯内存运算，不再受 Glide 池回收时机影响。
 */
private class BitmapPixels(
    val width: Int,
    val height: Int,
    val argb: IntArray,
)

/**
 * 把 Bitmap 的像素拷成 [BitmapPixels]，失败或被回收时返回 null。
 *
 * 调用方必须理解：返回后**不要**再去碰原 Bitmap（尤其不要 recycle，它不归我们所有）。
 */
private fun android.graphics.Bitmap.copyPixelsOrNull(): BitmapPixels? {
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return null
    // isRecycled 兜底：极端时序下（取消与完成同时发生）这张图可能已被回收，
    // 此时 getPixels 同样会把进程 abort 掉，必须先判。
    if (isRecycled) return null
    val buffer = IntArray(w * h)
    return runCatching {
        getPixels(buffer, 0, w, 0, 0, w, h)
        BitmapPixels(w, h, buffer)
    }.getOrNull()
}

/**
 * 从 Bitmap 里挑主色。
 *
 * 算法：按 [QUANTIZE_BITS] 量化每个通道 → 统计频次 → 在「亮度 / 饱和度都在可接受区间」的
 * 桶里取「频次 × 饱和度权重」最高者。加饱和度权重是因为书籍封面常有整片浅灰背景，
 * 纯按频次会把主色选成背景灰；而用户预期「跟随封面」跟随的是画面里那块**有颜色的东西**。
 *
 * 如果一个合格桶都没有（纯黑白封面、灰度封面），返回 null —— 调用方回退原色板，
 * 好过给出一个和背景一样的灰、让「跟随封面」看起来毫无效果。
 */
private fun dominantColorOf(pixels: BitmapPixels): Color? {
    val width = pixels.width
    val height = pixels.height
    if (width <= 0 || height <= 0) return null
    if (pixels.argb.size < width * height) return null
    val shift = 8 - QUANTIZE_BITS
    val counts = HashMap<Int, Int>()
    val sumR = HashMap<Int, Long>()
    val sumG = HashMap<Int, Long>()
    val sumB = HashMap<Int, Long>()
    // 均匀采样：最多取 64×64 个点，超出按步长跳（封面细节对主色贡献很小）
    val stepX = maxOf(1, width / 64)
    val stepY = maxOf(1, height / 64)
    val hsl = FloatArray(3)
    var y = 0
    while (y < height) {
        var x = 0
        while (x < width) {
            // 从已拷贝的 IntArray 取色：不再触碰任何 Bitmap，
            // 因此 Glide 池何时回收这张封面都不会影响这里（原实现在此 getPixel 触发原生 abort）
            val argb = pixels.argb[y * width + x]
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF

            ColorUtils.RGBToHSL(r, g, b, hsl)
            val lightness = hsl[2] / 100f
            val saturation = hsl[1] / 100f
            if (lightness in MIN_LIGHTNESS..MAX_LIGHTNESS && saturation >= MIN_SATURATION) {
                val key = ((r shr shift) shl (QUANTIZE_BITS * 2)) or
                    ((g shr shift) shl QUANTIZE_BITS) or
                    (b shr shift)
                counts[key] = (counts[key] ?: 0) + 1
                sumR[key] = (sumR[key] ?: 0L) + r
                sumG[key] = (sumG[key] ?: 0L) + g
                sumB[key] = (sumB[key] ?: 0L) + b
            }
            x += stepX
        }
        y += stepY
    }
    if (counts.isEmpty()) return null

    val bestKey = counts.maxByOrNull { (key, count) ->
        val r = (sumR[key]!! / count).toInt()
        val g = (sumG[key]!! / count).toInt()
        val b = (sumB[key]!! / count).toInt()
        ColorUtils.RGBToHSL(r, g, b, hsl)
        // 频次 × (0.35 + 饱和度)：低频但鲜艳的颜色仍有机会胜出，纯背景色则被压低
        count.toFloat() * (0.35f + hsl[1] / 100f)
    }?.key ?: return null

    val count = counts[bestKey]!!
    val r = (sumR[bestKey]!! / count).toInt()
    val g = (sumG[bestKey]!! / count).toInt()
    val b = (sumB[bestKey]!! / count).toInt()
    return Color(r, g, b)
}

/**
 * 以 [base] 为基底、按 [seed] 微调出一份「跟随封面」的色板。
 *
 * 只改与「氛围」相关的一组：
 * - `primary` / `onPrimary`：取 seed 本身，作为强调色；
 * - `primaryContainer` / `onPrimaryContainer`：seed 与底色的浅混合，用于 FAB、选中态；
 * - `surface` / `surfaceContainer` 一族：底色与 seed 的极浅混合（8%~14%），
 *   让整页泛出封面的色调，但文字对比度不塌；
 *
 * 其余（`onSurface` / `outline` / `error` 等）全部沿用 [base]。刻意不动这些：
 * 它们的取值已由 `buildLegadoColorScheme` 按 `ThemeStore` 的明暗与文字色算好，
 * 跟着 seed 一起动会让正文对比度失控 —— 那正是 md3 KDoc 里承认的「插值期间每帧重建
 * ColorScheme 并强制布局，代价明确」的另一面。
 *
 * 浅色主题混合白色、深色主题混合黑色，保证结果不会偏离原主题的明暗。
 *
 * @param base 当前主题色板（`MaterialTheme.colorScheme`）
 * @param seed 封面主色，null 时直接返回 [base]（不改任何东西）
 * @param dark 是否深色主题。调用方传 `base.background.luminance() < 0.5f` 即可
 */
fun tintedColorScheme(
    base: ColorScheme,
    seed: Color?,
    dark: Boolean,
    weight: Float = 1f,
): ColorScheme {
    if (seed == null || weight <= 0f) return base
    // weight 是「取色淡入」的进度（0→1）。
    //
    // 为什么不在 seed 上乘 alpha：`lerp(color, seed, fraction)` 只插值 RGB 与 alpha 通道，
    // 不会因为 seed 透明就减少它对结果的贡献 —— 用 `Color.Transparent`（RGB 全 0）当
    // 「还没取到色」会把整页先拉黑一帧，再淡回来。正确做法是把混合比例整体缩放：
    // weight=0 时所有 lerp 都退回 base，结果与「没有封面色」逐值相同。
    fun w(fraction: Float) = (fraction * weight).coerceIn(0f, 1f)

    val toward = if (dark) Color.Black else Color.White
    // 主色本身也做一次「向底色靠拢」：原始封面色可能过艳（尤其是网文封面的大红大紫），
    // 直接当 primary 会盖住正文。30% 混合既保留色相，又压住饱和度。
    //
    // 所有带色槽位都要经过 `lerp(base.xxx, 目标色, weight)`：
    // 只对 surface 一族乘权重、把 primary 直接赋成目标值，淡入过程会变成
    // 「底色慢慢泛色、按钮却已经跳到封面色」——半途反而比硬切更割裂。
    val primary = lerp(base.primary, lerp(seed, toward, 0.30f), weight)
    // primaryContainer 混合比例不能太高：它是 FAB 与选中态的容器色，混得太白会跟页面底色
    // 融为一体 —— 那正是用户主清单第 4 条抱怨过的问题（「按钮与背景融为一体」）。
    // 0.52 保证它仍是明显的带色块，同时亮到能用深色文字。
    val primaryContainer = lerp(base.primaryContainer, lerp(seed, toward, 0.52f), weight)

    // ── 问题 #17：md3 是「整套色板都从封面色重派生」（`rememberThemeOverride`
    // → `buildThemeOverrideState`，用 seed 走一遍 Material 动态取色），所以详情页里
    // 所有带色的地方（标签胶囊、按钮、选中态、页签指示线）都会跟着封面变。
    // 本仓没有动态取色库，只能用 lerp 手算，但**必须把手算的范围铺到同一片区域**，
    // 否则就是用户看到的「封面泛了点色、但按钮/标签还是紫的」——那不算跟随封面。
    //
    // secondary 系（标签胶囊、次级按钮）与 tertiary 系（点缀、进度环）在 md3 里
    // 是 seed 的互补相邻色相；这里用同色相不同混合量近似，色相统一就不会出现
    // 「一半跟封面、一半还是主题紫」的割裂。
    val secondary = lerp(base.secondary, lerp(seed, toward, 0.42f), weight)
    val secondaryContainer = lerp(base.secondaryContainer, lerp(seed, toward, 0.62f), weight)
    val tertiary = lerp(base.tertiary, lerp(seed, toward, 0.24f), weight)
    val tertiaryContainer = lerp(base.tertiaryContainer, lerp(seed, toward, 0.58f), weight)

    // surface 系列只混 10%~16%：正文大面积铺色，混太多会压掉文字对比度。
    // tinted 的 purpose 是「让页面底色轻微带封面气息」，不是染色纸。
    val surface = lerp(base.surface, seed, w(0.10f))
    val surfaceContainer = lerp(base.surfaceContainer, seed, w(0.14f))
    val surfaceContainerLow = lerp(base.surfaceContainerLow, seed, w(0.12f))
    val surfaceContainerHigh = lerp(base.surfaceContainerHigh, seed, w(0.16f))
    val surfaceContainerLowest = lerp(base.surfaceContainerLowest, seed, w(0.08f))
    val surfaceContainerHighest = lerp(base.surfaceContainerHighest, seed, w(0.18f))
    // surfaceVariant 是「次级面板底」（搜索框、更多菜单、未选中 chip 的底色），
    // 也是用户第 16 条抱怨「太灰」的地方之一，一并带上封面色相
    val surfaceVariant = lerp(base.surfaceVariant, seed, w(0.14f))

    // primaryFixed 类给的是「低饱和容器色」：md3 的标签胶囊、卡片选中底走它。
    // 只在 base 已经有该字段时跟随，避免破坏未显式定义这些槽位的旧色板。
    return base.copy(
        primary = primary,
        onPrimary = readableOn(primary),
        primaryContainer = primaryContainer,
        onPrimaryContainer = readableOn(primaryContainer),
        secondary = secondary,
        onSecondary = readableOn(secondary),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = readableOn(secondaryContainer),
        tertiary = tertiary,
        onTertiary = readableOn(tertiary),
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = readableOn(tertiaryContainer),
        surface = surface,
        onSurface = base.onSurface,
        surfaceVariant = surfaceVariant,
        surfaceContainer = surfaceContainer,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerLowest = surfaceContainerLowest,
        surfaceContainerHighest = surfaceContainerHighest,
        // 描边与分割线也带一点点色相，否则「内容跟色、线条还灰」会显得脏
        outlineVariant = lerp(base.outlineVariant, seed, w(0.10f)),
    )
}

/**
 * 给出一个与 [background] 对比度足够的前景色。
 *
 * 不直接用 `Color.White` / `Color.Black` 二选一，而是用统一的暗色（87% 黑）与亮色（97% 白），
 * 与 Material 的 `onPrimary` 惯例一致：纯黑纯白在大色块上会显得刺眼。
 */
private fun readableOn(background: Color): Color {
    val luminance = ColorUtils.calculateLuminance(background.toArgb())
    return if (luminance > 0.5) Color(0xDE000000) else Color(0xF2FFFFFF)
}

/**
 * 详情页底图的「种子叠加色」（md3 `BookInfoBackdrop` 的 `seedOverlay`）。
 *
 * md3 原式（`BookInfo.kt:1121-1125`）：
 * ```
 * val seedOverlay = lerp(
 *     LegadoTheme.colorScheme.secondaryContainer,
 *     LegadoTheme.seedColor,
 *     0.42f
 * )
 * ```
 * 也就是「主题的 secondaryContainer 与封面主色按 42% 混合」。它被用在三处：
 * 1. 整页叠加一层 `alpha = 0.34f`（md3 `BookInfo.kt:1166`）——整页因此泛着封面色；
 * 2. 渐变的 `0.20f` 站（`alpha = 0.10f`）与 `0.40f` 站（`alpha = 0.18f`）；
 * 3. 头部渐变里 `surface` 与 seedColor 的 8% 微混（`BookInfo.kt:1279`）。
 *
 * **本仓没有 `LegadoTheme.seedColor`**（全仓 grep 0 命中），
 * 但有 [rememberCoverSeedColor] 取出的封面主色，语义完全等价，直接代入。
 *
 * 为什么必须单独算这个色、不能直接用底色：
 * md3 的渐变**前段与后段颜色不同** —— 前 40% 是带封面色相的雾，后段才收到底色。
 * 只用底色做透明度梯度，整条渐变就退化成「同一颜色深浅」，
 * 观感是蒙了一层灰，而不是「封面颜色弥散进页面」。
 *
 * @param base 当前主题色板
 * @param seed 封面主色，null 时返回 null（调用方据此关闭叠加，退回纯底色）
 */
fun bookInfoSeedOverlay(
    base: ColorScheme,
    seed: Color?,
    weight: Float = 1f,
): Color? {
    if (seed == null || weight <= 0f) return null
    // 与 buildLegadoColorSchemeInternal 里的 w() 同义：把混合比例整体按取色进度缩放，
    // 避免用 Color.Transparent 插值导致首帧偏黑。
    val fraction = (0.42f * weight).coerceIn(0f, 1f)
    return lerp(base.secondaryContainer, seed, fraction)
}
