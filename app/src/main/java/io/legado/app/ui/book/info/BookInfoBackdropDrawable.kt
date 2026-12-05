package io.legado.app.ui.book.info

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * 详情页整页渐变蒙层（md3 `BookInfoBackdrop` 后两层的等价物）。
 *
 * **2026-11-18 用户要求「封面模糊和封面模糊上的那层都照抄 md3」，本类已按 md3 逐值对齐**，
 * 包括渐变的作用域：md3 的渐变是 `Modifier.fillMaxSize()`（整屏），不是「收口到头部底边」。
 * 此前本类把曲线归一化到头部底边（anchor），结果是渐变在头部范围内就走满 100%，
 * 头部下段被压成纯色、透不出模糊封面 —— 与 md3 的观感明显不同，故 anchor 机制整体移除。
 *
 * 移除 anchor **不会**重现 2026-11-14 修过的「衔接突兀」：头部自身那层
 * `bookInfoHeaderFade`（见 `BookInfoComposeUi.kt`）末站是**不透明 surface**，
 * 它在头部底边已把合成结果压到 100%；页级渐变在那里只有约 68% 也不会有色阶缝。
 * `ll_content_bg` 的底色由 `BookInfoBody.onContentColorChange` 运行时同步成同一个
 * surface，三者同源。
 *
 * 为什么自己画，而不是继续用 XML 的 `<gradient>` 或 `GradientDrawable`：
 *
 * 1. XML gradient 只有 start / center / end 三个色标，画不出 md3 的六段曲线
 *    （0 → 0 → 0.35 → 0.85 → 1 → 1 这种「先平后陡」），只能画成一条直上直下的线性带 ——
 *    那正是用户说的「额外铺了一层模糊遮罩」：色值均匀、整页像蒙了层磨砂。
 * 2. 静态 drawable 没有 night 变体。之前 `bg_book_info_scrim.xml` 是 `#8CFFFFFF → #EBFFFFFF`
 *    的白色渐变，深色主题下浅字压浅底直接不可读（详见
 *    `tools/reports/BOOKINFO_DARK_SCRIM_20261114.md`）。改成运行时用
 *    `ThemeStore.backgroundColor` 上色后，浅色主题拿白、深色主题拿深色，一份代码两种主题都对。
 * 3. 基色必须能跟着「整页跟随封面取色」实时变（[setBaseColor]），静态资源做不到。
 *
 * 顶部是**真透明**的（md3 的观感就来自这里：模糊封面在顶部不打折地露出来）。
 * 文字可读性不靠把顶部压白来换，改由头部文字自带的柔和光晕承担
 * （`BookInfoBackdropTextShadow`）。若实机发现暗封面上书名对比不足，
 * 应该调的是光晕，而不是把曲线顶部重新抬成一层白雾 —— 那样就又退回「铺了个磨砂遮罩」。
 *
 * @param baseColor 蒙层基色，传 `ThemeStore.backgroundColor`，与 `ll_content_bg` 同源
 */
class BookInfoBackdropDrawable(
    baseColor: Int,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * 整页 seedOverlay 叠加层专用画笔。
     *
     * 与 [paint] 分开是必须的：[paint] 挂着渐变 [Shader]，改它的 color 不会生效
     * （设置 shader 后 Paint 忽略 color）；而且它还要继续画曲线。
     */
    private val seedPaint = Paint()

    /**
     * 渐变基色。
     *
     * 之所以是可变的：详情页统一化后「整页跟随封面取色」会让内容区底色随封面变化，
     * 而本渐变最末段的色标必须与内容区底色**逐值相同**，否则页面下段会露一条旧色的缝。
     * 内容区底色变化时由 Activity 调 [setBaseColor] 同步过来。
     */
    private var baseColor: Int = baseColor

    private var shaderHeight: Int = -1
    private var shaderColor: Int = 0
    private var shaderSeedOverlay: Int = 0
    /** 上一帧 shader 实际用到的 seedOverlay 值，用于脏判断（-1 表示尚未构建） */
    private var seedColorCache: Int = -1

    /**
     * 更新渐变基色（内容区底色变化时调用）。
     *
     * 只 invalidateSelf 不 requestLayout：底色变化不改变任何尺寸。
     */
    fun setBaseColor(color: Int) {
        if (baseColor == color) return
        baseColor = color
        invalidateSelf()
    }

    /**
     * 设置种子叠加色（封面取色的 `seedOverlay`）。
     *
     * 2026-11-18 照抄 md3：md3 的 `BookInfoBackdrop` 在前 40% 用的是
     * `lerp(secondaryContainer, seedColor, 0.42f)` 这个**混了封面色**的色值，
     * 而不是纯底色 —— 所以它整页泛着封面主色。此前本类一律用 `baseColor`
     * 上色，渐变只是「背景色的不同透明度」，看起来像蒙了层灰。
     *
     * 传 `0` 表示关闭叠加（用户关掉「跟随封面取色」、取色失败、墨水屏），
     * 此时曲线退化为纯底色，即 2026-11-14 的旧行为。
     */
    fun setSeedOverlay(color: Int) {
        if (shaderSeedOverlay == color) return
        shaderSeedOverlay = color
        invalidateSelf()
    }


    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        ensureShader(bounds.height())
    }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        val height = bounds.height()
        if (height <= 0) return
        ensureShader(height)
        // md3 的第三层：整页压一层 34% 的 seedOverlay（`BookInfo.kt:1166`）。
        // 顺序不能反：这一层必须在渐变**之下**，否则会把曲线后段的底色也染上封面色，
        // 收口处又会和 ll_content_bg 撞出色阶。md3 的 Box 声明顺序同样是
        // 「封面 → seedOverlay → 渐变」，这里用绘制顺序表达同一件事。
        if (shaderSeedOverlay != 0) {
            seedPaint.color = withAlphaOf(shaderSeedOverlay, SEED_OVERLAY_ALPHA)
            canvas.drawRect(bounds, seedPaint)
        }
        canvas.drawRect(bounds, paint)
    }

    private fun ensureShader(height: Int) {
        if (height <= 0) return
        if (height == shaderHeight && baseColor == shaderColor &&
            shaderSeedOverlay == seedColorCache
        ) {
            return
        }
        shaderHeight = height
        shaderColor = baseColor
        seedColorCache = shaderSeedOverlay
        // md3 的曲线（`BookInfoBackdrop` 的 colorStops）直接作用在整屏上，
        // 这里逐值照抄，一个色标都不改：
        //   0f    -> Transparent
        //   0.20f -> seedOverlay alpha 0.10   （关叠加时为 Transparent）
        //   0.40f -> seedOverlay alpha 0.18   （关叠加时为 surface alpha 0.35）
        //   0.60f -> surface alpha 0.85
        //   0.80f -> surface
        //   1f    -> surface
        // surface 一律换成 baseColor：它是 `ll_content_bg` 的实际底色
        // （随封面取色运行时同步），这样末段与正文区逐值相同，不会露色阶缝。
        val colors = IntArray(CURVE_POSITIONS.size) { i ->
            when {
                // 0f：纯透明，模糊封面原样露出（md3 的 `0f to Color.Transparent`）
                CURVE_SEED_ALPHAS[i] == 0f && CURVE_FALLBACK_ALPHAS[i] == 0f ->
                    Color.TRANSPARENT
                // 0.20f / 0.40f：叠加层开启时用「混了封面主色」的 seedOverlay。
                // md3 这两站传的是 `seedOverlay.copy(alpha = 0.10f / 0.18f)`，
                // 是**混过封面主色**的色值，不是纯底色 —— 这是「整页泛封面色的雾」的来源。
                CURVE_SEED_ALPHAS[i] > 0f && seedColorCache != 0 ->
                    withAlphaOf(seedColorCache, CURVE_SEED_ALPHAS[i])
                // 叠加关闭（未取到色 / 用户关掉跟随封面取色）：走 md3 的 else 分支，
                // 0.20f 是**纯透明**、0.40f 才是 surface alpha 0.35。
                // 这里不能复用上面的 0.10/0.18 —— 那两个是 seedOverlay 专用的 alpha，
                // 拿来给底色用会让顶部凭空多一层灰雾（0.20f 本该完全透明）。
                CURVE_FALLBACK_ALPHAS[i] == 0f -> Color.TRANSPARENT
                else -> withAlpha(CURVE_FALLBACK_ALPHAS[i])
            }
        }
        paint.shader = LinearGradient(
            0f,
            0f,
            0f,
            height.toFloat(),
            colors,
            CURVE_POSITIONS,
            Shader.TileMode.CLAMP,
        )
    }

    private fun withAlpha(alpha: Float): Int = Color.argb(
        (alpha * 255f).toInt().coerceIn(0, 255),
        Color.red(baseColor),
        Color.green(baseColor),
        Color.blue(baseColor),
    )

    /** 同 [withAlpha]，但取指定基色 —— seedOverlay 段用封面主色，不能用 baseColor */
    private fun withAlphaOf(color: Int, alpha: Float): Int = Color.argb(
        (alpha * Color.alpha(color)).toInt().coerceIn(0, 255),
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        /** 曲线位置（md3 六段） */
        val CURVE_POSITIONS = floatArrayOf(0f, 0.20f, 0.40f, 0.60f, 0.80f, 1f)

        /**
         * 曲线各段的**后备**不透明度（`applySeedOverlay = false` 时使用），逐值取自 md3：
         *
         * ```
         * 0.20f to Color.Transparent              → 0f
         * 0.40f to surface.copy(alpha = 0.35f)    → 0.35f
         * 0.60f to surface.copy(alpha = 0.85f)    → 0.85f
         * 0.80f to surface                        → 1f
         * 1f    to surface                        → 1f
         * ```
         *
         * 注意 0.20f 是**纯透明**，不是 0.10f：0.10f/0.18f 是 seedOverlay 那一分支
         * 专用的 alpha（见 [CURVE_SEED_ALPHAS]），两者不可互换 —— 混用会让顶部
         * 凭空多出一层灰雾，正是「额外铺了一层模糊遮罩」那种观感。
         */
        val CURVE_FALLBACK_ALPHAS = floatArrayOf(0f, 0f, 0.35f, 0.85f, 1f, 1f)

        /**
         * 前段（0 ~ 0.40f）用 **seedOverlay（混了封面主色）** 的不透明度，值取自 md3：
         * `0.20f -> 0.10f`、`0.40f -> 0.18f`。
         *
         * 为什么必须单独一列而不是直接复用 [CURVE_FALLBACK_ALPHAS]：
         * md3 在前 40% 用的是 `lerp(secondaryContainer, seedColor, 0.42f)` 这个色，
         * 到 0.60f 才切换到 `surface`。也就是说**前段与后段的颜色本身不同**，
         * 不能只用一个基色配一套 alpha —— 那样整条渐变只会是「同一颜色的深浅」，
         * 观感就是蒙了层灰而不是泛着封面色的雾。
         *
         * 0f 处为 0（纯透明，让模糊封面原样露出）；0.60f 起交给底色。
         */
        val CURVE_SEED_ALPHAS = floatArrayOf(0f, 0.10f, 0.18f, 0f, 0f, 0f)

        /**
         * 整页 seedOverlay 叠加层的不透明度，取自 md3 `BookInfo.kt:1166` 的 `alpha = 0.34f`。
         *
         * 这一层是「整页泛封面色」的主要来源：曲线前段的那两个 alpha（0.10/0.18）太淡，
         * 只靠它们看不出色相；34% 的均匀底层才让整页的雾有了明确的颜色。
         * 关掉跟随封面取色时整层不画（[setSeedOverlay] 传 0），
         * 页面回到「只有背景色深浅」的旧观感，与 md3 的 `applySeedOverlay = false` 一致。
         */
        const val SEED_OVERLAY_ALPHA = 0.34f
    }
}
