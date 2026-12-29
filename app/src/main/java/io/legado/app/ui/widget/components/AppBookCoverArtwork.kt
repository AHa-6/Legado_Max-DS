package io.legado.app.ui.widget.components

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.constant.EventBus
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.HtmlCoverRenderer
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.model.BookCover
import io.legado.app.utils.eventObservable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

// Compose 列表不会像 RecyclerView 重新绑定一样自动重试；为瞬时失败保留有界重试。
private const val COVER_LOAD_ATTEMPTS = 2
private const val COVER_LOAD_RETRY_DELAY_MS = 1500L
// 读流/解密异常可能不回调 Glide，以超时结束 pending 请求，再进入重试。
private const val COVER_LOAD_TIMEOUT_MS = 12_000L

/** 同一书籍/分组的来源身份；展示尺寸由消费方提供，不混入书籍身份。 */
@Immutable
internal data class AppBookCoverRequest(
    val coverPath: String?,
    val sourceOrigin: String? = null,
    val name: String? = null,
    val author: String? = null,
    val galleryIdentity: String? = null,
    val loadOnlyWifi: Boolean = false,
)

/** Drawable 留在主线程；后台取色只接收自有快照，不持有 Glide 的位图。 */
internal data class AppBookCoverArtwork(
    val drawable: Drawable?,
    val snapshot: CoverPixelSnapshot? = null,
    val drawTextOverlay: Boolean = false,
    val imageAspectRatio: Float? = null,
) {
    // 听书按全图取色，直接使用同一份数组，不复制也不改变像素顺序。
    val pixels: IntArray? get() = snapshot?.pixels
}

internal enum class AppBookCoverSourceKind { IMAGE, HTML, DEFAULT }

/** 先确定唯一来源，再决定加载及叠字；HTML 失败也不额外叠竖排文字。 */
internal data class AppBookCoverSource(
    val kind: AppBookCoverSourceKind,
    val path: String? = null,
    val fallbackPath: String? = null,
    val htmlConfigVersion: Int = 0,
) {
    fun drawsTextOverlay(loadFailed: Boolean): Boolean =
        kind != AppBookCoverSourceKind.HTML && (kind == AppBookCoverSourceKind.DEFAULT || loadFailed)
}

/** 图集优先于强制默认；仅无图时使用 HTML，图集损坏后仍可继续尝试原图。 */
internal fun resolveAppBookCoverSource(
    galleryCover: String?,
    coverPath: String?,
    forceDefault: Boolean,
    htmlApplicable: Boolean,
): AppBookCoverSource {
    val gallery = galleryCover?.takeIf { it.isNotBlank() }
    val original = coverPath?.takeIf { it.isNotBlank() }
    val path = gallery ?: original
    return when {
        path == null && htmlApplicable -> AppBookCoverSource(AppBookCoverSourceKind.HTML)
        (forceDefault && gallery == null) || path == null ->
            AppBookCoverSource(AppBookCoverSourceKind.DEFAULT)
        else -> AppBookCoverSource(
            kind = AppBookCoverSourceKind.IMAGE,
            path = path,
            fallbackPath = original?.takeIf { it != path },
        )
    }
}

/**
 * 每个图集身份/原路径只抽取一次（包括未命中）；配置变动仅重判来源，不重新随机图集。
 * 所有回调都在 IO 执行，避免 HTML 模板的首次文件读取进入组合主线程。
 */
internal class AppBookCoverSourceResolver(
    galleryIdentity: String?,
    private val coverPath: String?,
    getGalleryCover: (String?, String?) -> String? = BookCover::getGalleryDefaultCover,
    private val useDefaultCover: () -> Boolean = { AppConfig.useDefaultCover },
    private val isHtmlApplicable: (String?) -> Boolean = HtmlCoverRenderer::isApplicable,
) {
    // lazy 也保留 null；即使前一次配置判定取消，已完成的图集选择仍可复用。
    private val galleryCover by lazy { getGalleryCover(galleryIdentity, coverPath) }

    suspend fun resolve(name: String?, htmlConfigVersion: Int = 0): AppBookCoverSource =
        withContext(Dispatchers.IO) {
            val gallery = galleryCover
            val noImage = gallery.isNullOrBlank() && coverPath.isNullOrBlank()
            val source = resolveAppBookCoverSource(
                gallery, coverPath, useDefaultCover(),
                htmlApplicable = noImage && isHtmlApplicable(name),
            )
            // 非空模板切换仍是 HTML，但需要重新加载，不能被结构相等吞掉。
            if (source.kind == AppBookCoverSourceKind.HTML) {
                source.copy(htmlConfigVersion = htmlConfigVersion)
            } else source
        }
}

/** 桥接设置页现有刷新事件；不可见期间的变化由恢复信号补查，回调只使版本失效。 */
@Composable
private fun rememberAppBookCoverHtmlConfigVersion(): Int {
    val lifecycleOwner = LocalLifecycleOwner.current
    val version = remember { mutableStateOf(0) }
    // 与 rememberTopBarConfigVersion 相同的混合 View/Compose 配置桥接，离开组合即解绑。
    DisposableEffect(lifecycleOwner) {
        val lifecycle = lifecycleOwner.lifecycle
        val observable = eventObservable<String>(EventBus.BOOKSHELF_REFRESH)
        val observer = Observer<String> {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                version.value += 1
            }
        }
        val resumeObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) version.value += 1
        }
        observable.observe(lifecycleOwner, observer)
        lifecycle.addObserver(resumeObserver)
        onDispose {
            observable.removeObserver(observer)
            lifecycle.removeObserver(resumeObserver)
        }
    }
    return version.value
}

/**
 * AppBookCover 的唯一来源加载入口，亦供多处前景和模糊背景共享同一次解析结果。
 *
 * 图集查询和模板配置读取在 IO；HTML 渲染器自行切 Main 操作 WebView。成功的 Glide
 * target 一直持有到换书/尺寸变化/离开组合才 clear，避免显示中的位图被 Glide 回收。
 *
 * @param request 封面路径、图集身份、HTML 变量与书源选项
 * @param requestSize 实际显示尺寸，未完成测量时不发请求
 * @param samplePixels 为取色请求软件解码，并对最终展示 Drawable 生成小像素快照
 * @param boundedDecode 背景共享场景始终按 requestSize 限制解码，普通封面保留高清设置
 */
@Composable
internal fun rememberAppBookCoverArtwork(
    request: AppBookCoverRequest,
    requestSize: IntSize,
    samplePixels: Boolean = false,
    boundedDecode: Boolean = false,
): State<AppBookCoverArtwork> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val forceDefault = AppConfig.useDefaultCover
    val placeholder = defaultCoverDrawable()
    // 尺寸、取色、书名或 HTML 配置变化均不得重新抽取顺序/随机图集。
    val sourceResolver = remember(request.galleryIdentity, request.coverPath) {
        AppBookCoverSourceResolver(request.galleryIdentity, request.coverPath)
    }
    val htmlConfigVersion = rememberAppBookCoverHtmlConfigVersion()
    val resolvedSource = remember(sourceResolver, request.name, forceDefault) {
        mutableStateOf<AppBookCoverSource?>(null)
    }
    LaunchedEffect(resolvedSource, htmlConfigVersion) {
        resolvedSource.value = try {
            sourceResolver.resolve(request.name, htmlConfigVersion)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("AppTag.BookCover", "Cover source resolution failed", error)
            AppBookCoverSource(AppBookCoverSourceKind.DEFAULT)
        }
    }
    val source = resolvedSource.value
    val requestKey = listOf(request, requestSize, samplePixels, boundedDecode, forceDefault, placeholder, source)
    val artwork = remember(requestKey) {
        mutableStateOf(AppBookCoverArtwork(
            placeholder, drawTextOverlay = source?.drawsTextOverlay(loadFailed = false) ?: true,
        ))
    }
    DisposableEffect(context, requestKey) {
        val requestManager = Glide.with(context)
        val targets = mutableListOf<CustomTarget<Drawable>>()
        var active = true
        val job = scope.launch {
            val selected = source ?: return@launch
            if (requestSize.width <= 0 || requestSize.height <= 0) return@launch
            try {
                suspend fun loadImage(path: String): Drawable? = loadCoverDrawable(
                    context = context,
                    path = path,
                    sourceOrigin = request.sourceOrigin,
                    loadOnlyWifi = request.loadOnlyWifi,
                    requestSize = requestSize,
                    requireSoftware = samplePixels,
                    boundedDecode = boundedDecode,
                    onTarget = { targets.add(it) },
                )
                val loaded = when (selected.kind) {
                    AppBookCoverSourceKind.HTML -> withContext(Dispatchers.IO) {
                        htmlCoverDrawable(context, request.name.orEmpty(), request.author)
                    }
                    AppBookCoverSourceKind.DEFAULT -> placeholder
                    AppBookCoverSourceKind.IMAGE -> loadImage(requireNotNull(selected.path))
                        ?: selected.fallbackPath?.let { loadImage(it) }
                }
                ensureActive()
                if (!active) return@launch
                val shown = loaded ?: placeholder
                val ratio = loaded?.takeIf { selected.kind == AppBookCoverSourceKind.IMAGE }
                    ?.let { image ->
                        if (image.intrinsicWidth > 0 && image.intrinsicHeight > 0) {
                            image.intrinsicWidth.toFloat() / image.intrinsicHeight
                        } else null
                    }
                artwork.value = AppBookCoverArtwork(
                    drawable = shown,
                    snapshot = if (samplePixels) shown?.snapshotCoverPixels() else null,
                    drawTextOverlay = selected.drawsTextOverlay(loadFailed = loaded == null),
                    imageAspectRatio = ratio,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active) artwork.value = AppBookCoverArtwork(
                    drawable = placeholder,
                    snapshot = if (samplePixels) placeholder?.snapshotCoverPixels() else null,
                    drawTextOverlay = source?.drawsTextOverlay(loadFailed = true) ?: true,
                )
            }
        }
        onDispose {
            active = false
            job.cancel()
            targets.forEach { target -> runCatching { requestManager.clear(target) } }
        }
    }
    return artwork
}

/**
 * 加载真实封面为 Drawable，保留 GIF/WebP 动画、WiFi/书源头、超时及失败重试。
 *
 * @param centerCrop 自由比例场景传 false，保持原图比例
 * @param requireSoftware 为后续主线程像素快照禁用硬件解码
 * @param boundedDecode 始终按 requestSize 降采样，否则保留用户的高清封面设置
 * @param onTarget 共享封面持有成功 target 到离开组合；取消仍由本函数 clear
 */
internal suspend fun loadCoverDrawable(
    context: Context,
    path: String,
    sourceOrigin: String?,
    loadOnlyWifi: Boolean,
    requestSize: IntSize,
    centerCrop: Boolean = true,
    requireSoftware: Boolean = false,
    boundedDecode: Boolean = false,
    onTarget: ((CustomTarget<Drawable>) -> Unit)? = null,
): Drawable? {
    repeat(COVER_LOAD_ATTEMPTS) { attempt ->
        val loaded = withTimeoutOrNull(COVER_LOAD_TIMEOUT_MS) {
            loadCoverDrawableOnce(context, path, sourceOrigin, loadOnlyWifi, requestSize,
                centerCrop, requireSoftware, boundedDecode, onTarget)
        }
        if (loaded != null) return loaded
        if (attempt < COVER_LOAD_ATTEMPTS - 1) delay(COVER_LOAD_RETRY_DELAY_MS)
    }
    return null
}

private suspend fun loadCoverDrawableOnce(
    context: Context,
    path: String,
    sourceOrigin: String?,
    loadOnlyWifi: Boolean,
    requestSize: IntSize,
    centerCrop: Boolean,
    requireSoftware: Boolean,
    boundedDecode: Boolean,
    onTarget: ((CustomTarget<Drawable>) -> Unit)?,
): Drawable? = suspendCancellableCoroutine { cont ->
    // 取消时 Activity 可能已销毁，必须使用请求创建时取得的 RequestManager。
    val requestManager = Glide.with(context)
    val resumed = AtomicBoolean(false)
    val target = object : CustomTarget<Drawable>() {
        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
            if (resumed.compareAndSet(false, true) && cont.isActive) cont.resume(resource)
        }
        override fun onLoadCleared(placeholder: Drawable?) = Unit
        override fun onLoadFailed(errorDrawable: Drawable?) {
            if (resumed.compareAndSet(false, true) && cont.isActive) cont.resume(null)
        }
    }
    onTarget?.invoke(target)
    cont.invokeOnCancellation { runCatching { requestManager.clear(target) } }
    var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
    if (requireSoftware) options = options.disallowHardwareConfig()
    if (sourceOrigin != null) options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
    var builder = ImageLoader.load(context, path).apply(options)
    if (centerCrop) builder = builder.centerCrop()
    if (boundedDecode || !AppConfig.loadCoverHighQuality) {
        builder = builder.override(requestSize.width, requestSize.height)
    }
    builder.into(target)
}

private fun defaultCoverDrawable(): Drawable? = runCatching { BookCover.defaultDrawable }.getOrNull()

private suspend fun htmlCoverDrawable(context: Context, name: String, author: String?): Drawable? =
    try {
        HtmlCoverRenderer.load(name, author)?.let { BitmapDrawable(context.resources, it) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("AppTag.BookCover", "HTML cover failed: ${error.javaClass.simpleName}")
        null
    }
