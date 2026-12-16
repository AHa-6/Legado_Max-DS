package io.legado.app.help.update

import io.legado.app.help.config.AppConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

/** 应用更新使用独立镜像设置。保留 GitHub 地址，供版本检查与附件下载各自回退一次。 */
internal object UpdateMirror {
    private val githubHosts = setOf("github.com", "api.github.com")
    private val predefinedPrefixes = mapOf(
        "none" to "",
        "ghproxy" to "https://ghproxy.net/",
        "gh-proxy" to "https://gh-proxy.com/",
        "ghfast" to "https://ghfast.top/",
    )
    private val apkHeader = byteArrayOf(0x50, 0x4b, 0x03, 0x04)
    private val sha256Pattern = Regex("sha256:[0-9a-f]{64}", RegexOption.IGNORE_CASE)

    /** 兼容没有摘要的历史附件。已提供的摘要必须能完整核对。 */
    fun isValidDigest(value: String?): Boolean = value == null || sha256Pattern.matches(value)

    /** 空值表示直连。只支持把完整 GitHub URL 接到 HTTPS 前缀后的镜像。 */
    fun isValidPrefix(value: String): Boolean {
        if (value.isBlank()) return true
        if (value.length > 2048 || !value.endsWith('/')) return false
        val uri = httpsUri(value) ?: return false
        return uri.rawQuery == null
    }

    internal fun prefixForSite(site: String?, customPrefix: String): String = when (site) {
        "custom", null -> customPrefix.trim()
        else -> predefinedPrefixes[site].orEmpty()
    }

    fun resolvePrefix(): String {
        val configured = prefixForSite(AppConfig.updateMirrorSite, AppConfig.updateMirrorPrefix)
        return configured.takeIf { it.isNotBlank() && isValidPrefix(it) }.orEmpty()
    }

    /** 拼接时保留原始链接的路径转义和查询串，无需对整个地址再次编码。 */
    fun urlCandidates(url: String, prefix: String): List<String> {
        require(isGitHubUrl(url)) { "不支持的 GitHub 地址" }
        require(isValidPrefix(prefix)) { "无效的更新镜像前缀" }
        if (prefix.isBlank()) return listOf(url)
        return listOf("https://" + prefix.substringAfter("://") + url, url)
    }

    fun downloadUrl(url: String): String = urlCandidates(url, resolvePrefix()).first()

    /** 不依赖当前设置，校验任务入队时的镜像和来源是否匹配。直连任务不能再次回退。 */
    fun fallbackUrl(actual: String, source: String, name: String): String? {
        if (actual == source || !actual.endsWith(source) || !DieshuReleases.isDownload(source, name)) return null
        val prefix = actual.removeSuffix(source)
        return source.takeIf { prefix.isNotBlank() && isValidPrefix(prefix) }
    }

    internal fun isGitHubUrl(value: String): Boolean {
        val uri = httpsUri(value) ?: return false
        return uri.host.lowercase() in githubHosts
    }

    private fun httpsUri(value: String): URI? {
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!value.startsWith("https://", ignoreCase = true) || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawFragment != null || (uri.port != -1 && uri.port != 443) ||
            uri.rawAuthority.endsWith(':') || uri.path.any { it == '\\' || it.isISOControl() } ||
            uri.path.split('/').any { it == "." || it == ".." }
        ) return null
        return uri
    }

    /** 只检查是否匹配时同样执行完整的流式校验。 */
    suspend fun matchesApk(input: InputStream, expectedSize: Long, digest: String?): Boolean =
        inspectApk(input, expectedSize, digest) != null

    /** 校验发布信息并保留本次实际读取的指纹，供旧版无摘要附件下次打开时复核。 */
    suspend fun inspectApk(input: InputStream, expectedSize: Long, digest: String?): ApkFingerprint? {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (expectedSize < 0L || !isValidDigest(digest)) return null
        val sha256 = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            context.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (size < apkHeader.size) {
                val offset = size.toInt()
                for (i in 0 until minOf(count, apkHeader.size - offset)) {
                    if (buffer[i] != apkHeader[offset + i]) return null
                }
            }
            size += count
            if (expectedSize > 0 && size > expectedSize) return null
            sha256.update(buffer, 0, count)
        }
        context.ensureActive()
        if (size <= apkHeader.size || (expectedSize > 0 && size != expectedSize)) return null
        val actual = "sha256:" + sha256.digest().toHexString()
        if (digest != null && !digest.equals(actual, ignoreCase = true)) return null
        return ApkFingerprint(size, actual)
    }
}

/** 首次校验的本地文件指纹，不能替代发布方的身份验证。 */
data class ApkFingerprint(val size: Long, val digest: String)
