package io.legado.app.help.update

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName
import io.legado.app.exception.NoStackTraceException
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

private val timestampName = Regex(
    """dieshu-(\d{8}-\d{4})-[0-9a-f]{7,40}(?:[-_](?:arm64-v8a|armeabi-v7a|x86_64|x86|universal))?\.apk""",
    RegexOption.IGNORE_CASE,
)
private val utcStamp = DateTimeFormatter.ofPattern("uuuuMMdd-HHmm", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val displayTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
private val codeTime = DateTimeFormatter.ofPattern("yyDDDHHmm", Locale.ROOT)

// 文件名用 UTC 发布时刻，应用 versionCode 用 GMT+8 的 yyDDDHHmm，跨日也要先换算。
private fun releaseTime(name: String): LocalDateTime? {
    val stamp = timestampName.matchEntire(name)?.groupValues?.get(1) ?: return null
    return try {
        LocalDateTime.parse(stamp, utcStamp).plusHours(8)
    } catch (_: DateTimeParseException) {
        null
    }
}

data class AppReleaseInfo(
    val appVariant: AppVariant,
    val createdAt: Long,
    val note: String,
    val name: String,
    val downloadUrl: String,
    val assetUrl: String,
    val isDebug: Boolean = false,
    val size: Long = 0,
    val digest: String? = null,
) {
    private val releasedAt = releaseTime(name)
    val abi: String? = DieshuReleases.abiOf(name)
    val versionName: String = releasedAt?.format(displayTime) ?: extractVersionName(name)

    fun isNewerThan(currentVersionName: String, currentVersionCode: Long = 0): Boolean {
        if (releasedAt != null) {
            return currentVersionCode > 0 && releasedAt.format(codeTime).toLong() > currentVersionCode
        }
        return versionName.isNotBlank() && compareVersionName(versionName, currentVersionName) > 0
    }

    // 构建到发布有延迟，发布时间可能比同一个 APK 的 versionCode 晚几分钟。
    internal inline fun matchesInstalled(installedSize: Long, installedDigest: () -> String): Boolean =
        size > 0 && size == installedSize && digest?.startsWith("sha256:") == true &&
            digest.equals(installedDigest(), ignoreCase = true)
}

enum class AppVariant {
    OFFICIAL,
    BETA_LEGACY,    // 兼容版 - io.legado.app - 可覆盖原版
    BETA_COEXIST,   // 共存版 - io.legado.app.yuedu.a - 测试版的共存包
    BETA_RELEASE,   // 测试版 - io.legado.app.dieshu - 蝶书主包名（release 构建带 .release 后缀）
    UNKNOWN;

    fun isBeta(): Boolean {
        return this == BETA_RELEASE || this == BETA_LEGACY || this == BETA_COEXIST
    }

}

fun appVariantFromAssetName(name: String, preRelease: Boolean = false): AppVariant {
    return when {
        name.contains("releaseS", ignoreCase = true) || name.contains("正式版") -> AppVariant.BETA_COEXIST
        name.contains("legacy", ignoreCase = true) || name.contains("兼容版") -> AppVariant.BETA_LEGACY
        name.contains("release", ignoreCase = true) || name.contains("测试版") -> AppVariant.BETA_RELEASE
        preRelease -> AppVariant.BETA_RELEASE
        else -> AppVariant.OFFICIAL
    }
}

private fun extractVersionName(name: String): String {
    return Regex("""\d+(?:\.\d+)+""").find(name)?.value.orEmpty()
}

private fun compareVersionName(remoteVersionName: String, currentVersionName: String): Int {
    val remoteVersion = extractVersionName(remoteVersionName)
    val currentVersion = extractVersionName(currentVersionName)
    if (remoteVersion.isBlank() || currentVersion.isBlank()) {
        return remoteVersion.compareTo(currentVersion)
    }
    if (remoteVersion == currentVersion) {
        return 0
    }
    val remoteParts = remoteVersion.split(".")
    val currentParts = currentVersion.split(".")
    val maxSize = maxOf(remoteParts.size, currentParts.size)
    for (index in 0 until maxSize) {
        val remotePart = remoteParts.getOrElse(index) { "0" }
        val currentPart = currentParts.getOrElse(index) { "0" }
        val compare = comparePart(remotePart, currentPart)
        if (compare != 0) {
            return compare
        }
    }
    return 0
}

private fun comparePart(remote: String, current: String): Int {
    val remoteNum = remote.toLongOrNull()
    val currentNum = current.toLongOrNull()
    if (remoteNum != null && currentNum != null) {
        val maxLen = maxOf(remote.length, current.length)
        val isDateTimePart = maxLen > 5
        val remotePadded = if (isDateTimePart) remote.padEnd(maxLen, '0') else remote.padStart(maxLen, '0')
        val currentPadded = if (isDateTimePart) current.padEnd(maxLen, '0') else current.padStart(maxLen, '0')
        return remotePadded.compareTo(currentPadded)
    }
    return remote.compareTo(current)
}

private fun String?.epochMillisOrNull(): Long? {
    if (isNullOrBlank()) return null
    return try {
        Instant.parse(this).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}

private val debugTitle = Regex("""(?:^|[\s_(-])debug(?:$|[\s_.)-])""", RegexOption.IGNORE_CASE)
private val releaseTitle = Regex("""(?:^|\s)release(?:\s|$)""", RegexOption.IGNORE_CASE)

/** GitHub 的预发布标记描述发布渠道，构建类型由附件命名与发布标题判断。 */
@Keep
data class GithubRelease(
    val assets: List<Asset?>?,
    val body: String?,
    @SerializedName("prerelease")
    val isPreRelease: Boolean,
    @SerializedName("published_at")
    val publishedAt: String? = null,
    val draft: Boolean = false,
    @SerializedName("name")
    val title: String? = null,
) {
    fun gitReleaseToAppReleaseInfo(): List<AppReleaseInfo> = packages(requireComplete = false)

    /** 镜像缺损不能让旧版或另一架构掩盖更新。原站仍按单个附件过滤，草稿和说明文件不参与。 */
    internal fun packages(requireComplete: Boolean): List<AppReleaseInfo> {
        if (draft) return emptyList()
        if (requireComplete) requireNotNull(assets)
        val published = publishedAt.epochMillisOrNull()
        val buildDebug = when {
            debugTitle.containsMatchIn(title.orEmpty()) -> true
            releaseTitle.containsMatchIn(title.orEmpty()) -> false
            else -> null
        }
        return assets.orEmpty().mapNotNull { asset ->
            val pkg = asset?.toPackage(published, isPreRelease, buildDebug, body.orEmpty())
            if (requireComplete && pkg == null) {
                requireNotNull(asset)
                val candidates = listOfNotNull(asset.name, asset.apkUrl?.substringAfterLast('/'))
                require(candidates.none { timestampName.matches(it) || versionedApk.matches(it) })
            }
            pkg
        }
    }
}

@Keep
data class GiteeRelease(
    val assets: List<GiteeAsset>?,
    val body: String,
    @SerializedName("prerelease")
    val prerelease: Boolean,
) {
    fun gitReleaseToAppReleaseInfo(): List<AppReleaseInfo> {
        assets ?: throw NoStackTraceException("获取新版本出错")
        return assets
            .filter { it.isValid }
            .map { it.assetToAppReleaseInfo(prerelease, body) }
    }
}

private val versionedApk = Regex("""(?:legado|dieshu)[-_].*\d+\.\d+.*\.apk""", RegexOption.IGNORE_CASE)

@Keep
data class Asset(
    @SerializedName("browser_download_url")
    val apkUrl: String?,
    @SerializedName("content_type")
    val contentType: String?,
    @SerializedName("created_at")
    val createdAt: String? = null,
    val name: String?,
    val state: String?,
    val url: String? = null,
    val size: Long? = null,
    val digest: String? = null,
) {
    /** 优先使用整次发布的时间，避免后来补传的附件把旧版本排到最前面。 */
    internal fun toPackage(
        published: Long?,
        preRelease: Boolean,
        buildDebug: Boolean?,
        note: String,
    ): AppReleaseInfo? {
        if (state != "uploaded" || (size != null && size <= 0)) return null
        if (contentType != "application/vnd.android.package-archive" &&
            contentType != "application/octet-stream"
        ) return null
        val fileName = name ?: return null
        val download = apkUrl ?: return null
        if (!DieshuReleases.isDownload(download, fileName) || !UpdateMirror.isValidDigest(digest)) return null
        val time = published ?: createdAt.epochMillisOrNull() ?: return null
        val timestamped = timestampName.matches(fileName)
        if (!timestamped && !versionedApk.matches(fileName)) return null
        // 蝶书现有的时间戳包是 appMax debug。明确标注构建类型时优先采用发布信息。
        return AppReleaseInfo(
            appVariant = if (timestamped) AppVariant.BETA_RELEASE else appVariantFromAssetName(fileName, preRelease),
            createdAt = time,
            note = note,
            name = fileName,
            downloadUrl = download,
            assetUrl = url.orEmpty(),
            isDebug = fileName.contains("debug", ignoreCase = true) || (buildDebug ?: timestamped),
            size = size ?: 0L,
            digest = digest,
        ).takeIf { it.versionName.isNotBlank() }
    }
}

@Keep
data class GiteeAsset(
    @SerializedName("browser_download_url")
    val apkUrl: String,
    @SerializedName("name")
    val name: String
) {
    val isValid: Boolean
        get() = apkUrl.contains(".apk")

    fun assetToAppReleaseInfo(preRelease: Boolean, note: String): AppReleaseInfo {
        val appVariant = appVariantFromAssetName(name, preRelease)

        return AppReleaseInfo(appVariant, 0, note, name, apkUrl, "")
    }
}
