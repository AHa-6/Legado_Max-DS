package io.legado.app.help.update

import android.os.Build
import androidx.annotation.Keep
import androidx.annotation.StringRes
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx
import java.io.File
import java.security.MessageDigest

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

    private suspend fun fetchPackages(): List<AppReleaseInfo> {
        val error = appCtx.getString(R.string.update_apk_error)
        val body = withTimeoutOrNull(10_000L) {
            okHttpClient.newCallResponse {
                url(DieshuReleases.API)
            }.use { response ->
                if (!response.isSuccessful) {
                    throw NoStackTraceException("$error (HTTP ${response.code})")
                }
                response.body.text()
            }
        }
        if (body.isNullOrBlank()) throw NoStackTraceException(error)
        val releases = GSON.fromJsonArray<GithubRelease>(body)
            .getOrElse { throw NoStackTraceException(error) }
        return DieshuReleases.latestPackages(releases)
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
