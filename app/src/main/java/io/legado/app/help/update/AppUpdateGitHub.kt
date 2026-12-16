package io.legado.app.help.update

import android.os.Build
import androidx.annotation.Keep
import androidx.annotation.StringRes
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** 一次请求得到的检查结果。列表只保留选包字段，避免把每个架构相同的长日志塞进 Fragment 参数。 */
internal sealed interface UpdateCheck {
    val variants: List<AppUpdate.UpdateInfo>

    data class Available(
        val update: AppUpdate.UpdateInfo,
        override val variants: List<AppUpdate.UpdateInfo>,
    ) : UpdateCheck

    enum class Reason { CURRENT, INCOMPATIBLE, EMPTY }

    data class NoUpdate(
        val reason: Reason,
        override val variants: List<AppUpdate.UpdateInfo>,
    ) : UpdateCheck {
        @get:StringRes
        val messageRes: Int
            get() = when (reason) {
                Reason.CURRENT -> R.string.update_apk_current
                Reason.INCOMPATIBLE -> R.string.update_apk_incompatible
                Reason.EMPTY -> R.string.update_apk_none
            }
    }
}

/** 启动检查、关于页与手动选包均从蝶书自己的 Releases 读取，保留已有版本偏好。 */
@Keep
object AppUpdateGitHub : AppUpdate.AppUpdateInterface {

    private val checkVariant: AppVariant
        get() = when (AppConfig.updateToVariant) {
            "official_version" -> AppVariant.OFFICIAL
            "beta_release_version" -> AppVariant.BETA_RELEASE
            "beta_legacy_version" -> AppVariant.BETA_LEGACY
            "beta_coexist_version", "beta_releaseS_version" -> AppVariant.BETA_COEXIST
            else -> AppConst.appInfo.appVariant
        }

    private const val CHECK_TIMEOUT_MS = 10_000L
    private const val MIRROR_TIMEOUT_MS = 4_500L
    private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024

    // 更新检查使用系统证书和独立客户端，不继承书源的宽松 TLS 选项、Cookie 或跨协议跳转。
    private val updateClient by lazy {
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .callTimeout(CHECK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }
    private val releaseJson by lazy { GsonBuilder().setStrictness(Strictness.STRICT).create() }

    private suspend fun fetchPackages(): List<AppReleaseInfo> {
        val message = appCtx.getString(R.string.update_apk_error)
        return fetchPackages(UpdateMirror.resolvePrefix(), message) { url -> requestReleases(url, message) }
    }

    /** 解析和选包都在单次尝试中完成。镜像空列表交由 GitHub 确认，原站空列表仍是正常结果。 */
    internal suspend fun fetchPackages(
        prefix: String,
        message: String,
        request: suspend (String) -> String,
    ): List<AppReleaseInfo> {
        val candidates = UpdateMirror.urlCandidates(DieshuReleases.API, prefix)
        return withTimeoutOrNull(CHECK_TIMEOUT_MS) {
            for (candidate in candidates) {
                currentCoroutineContext().ensureActive()
                val direct = candidate == DieshuReleases.API
                try {
                    val packages = withTimeoutOrNull(if (direct) CHECK_TIMEOUT_MS else MIRROR_TIMEOUT_MS) {
                        val body = request(candidate)
                        currentCoroutineContext().ensureActive()
                        val releases = releaseJson.fromJsonArray<GithubRelease>(body).getOrThrow()
                        val parsed = DieshuReleases.latestPackages(releases, requireComplete = !direct)
                        currentCoroutineContext().ensureActive()
                        parsed
                    }
                    if (packages != null && (direct || packages.isNotEmpty())) {
                        return@withTimeoutOrNull packages
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (direct) throw (failure as? NoStackTraceException ?: NoStackTraceException(message))
                }
            }
            throw NoStackTraceException(message)
        } ?: throw NoStackTraceException(message)
    }

    /** 读完响应再恢复协程，读正文时取消也能立即关闭 Call。限制解压后的实际字节数。 */
    private suspend fun requestReleases(url: String, message: String): String =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url(url)
                .header("Accept", "application/vnd.github+json")
                .header("Cache-Control", "no-cache")
                .build()
            val call = updateClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (!it.isSuccessful) throw NoStackTraceException("$message (HTTP ${it.code})")
                            val source = it.body.source()
                            if (source.request(MAX_RESPONSE_BYTES + 1)) throw NoStackTraceException(message)
                            Result.success(source.readUtf8())
                        }
                    } catch (failure: Exception) {
                        Result.failure<String>(failure)
                    }
                    continuation.resumeWith(result)
                }
            })
        }

    private suspend fun checkReleases(): UpdateCheck = evaluate(
        packages = fetchPackages(),
        variant = checkVariant,
        debug = BuildConfig.DEBUG,
        supportedAbis = Build.SUPPORTED_ABIS.asList(),
        installed = AppConst.appInfo,
        isInstalled = { it.isInstalled() },
    )

    /** 仅启动检查沿用原 check 契约，只有新版本才能触发主界面的成功回调。 */
    override fun check(scope: CoroutineScope): Coroutine<AppUpdate.UpdateInfo> = Coroutine.async(scope) {
        when (val result = checkReleases()) {
            is UpdateCheck.Available -> result.update
            is UpdateCheck.NoUpdate -> throw NoStackTraceException(appCtx.getString(result.messageRes))
        }
    }

    /** 手动检查将已是最新、无匹配、无附件作为正常结果，网络与解析失败仍走 onError。 */
    internal fun checkForUser(scope: CoroutineScope): Coroutine<UpdateCheck> =
        Coroutine.async(scope) { checkReleases() }

    /** 只在版本较新时检查文件摘要。无匹配也保留同一次请求的其他可选附件。 */
    internal suspend fun evaluate(
        packages: List<AppReleaseInfo>,
        variant: AppVariant,
        debug: Boolean,
        supportedAbis: List<String>,
        installed: AppConst.AppInfo,
        isInstalled: suspend (AppReleaseInfo) -> Boolean,
    ): UpdateCheck {
        if (packages.isEmpty()) return UpdateCheck.NoUpdate(UpdateCheck.Reason.EMPTY, emptyList())
        val variants = packages.map { it.toUpdateInfo(includeNotes = false) }
        val apk = DieshuReleases.preferred(packages, variant, debug, supportedAbis)
            ?: return UpdateCheck.NoUpdate(UpdateCheck.Reason.INCOMPATIBLE, variants)
        if (!apk.isNewerThan(installed.versionName, installed.versionCode) || isInstalled(apk)) {
            return UpdateCheck.NoUpdate(UpdateCheck.Reason.CURRENT, variants)
        }
        return UpdateCheck.Available(apk.toUpdateInfo(), variants)
    }

    override fun getAllVariants(scope: CoroutineScope): Coroutine<List<AppUpdate.UpdateInfo>> =
        Coroutine.async(scope) { fetchPackages().map { it.toUpdateInfo(includeNotes = false) } }

    private fun AppReleaseInfo.toUpdateInfo(includeNotes: Boolean = true) = AppUpdate.UpdateInfo(
        tagName = versionName,
        updateLog = if (includeNotes) note else "",
        downloadUrl = downloadUrl,
        fileName = name,
        appVariant = appVariant,
        abi = abi,
        isDebug = isDebug,
        size = size,
        digest = digest,
    )

    /** 仅对版本时间较新、长度一致且提供摘要的附件，在检查协程的 IO 线程分块核对本地 APK。 */
    private suspend fun AppReleaseInfo.isInstalled(): Boolean {
        val installed = File(appCtx.applicationInfo.sourceDir)
        val context = currentCoroutineContext()
        return matchesInstalled(installed.length()) {
            val sha256 = MessageDigest.getInstance("SHA-256")
            installed.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    sha256.update(buffer, 0, count)
                }
            }
            "sha256:" + sha256.digest().toHexString()
        }
    }
}
