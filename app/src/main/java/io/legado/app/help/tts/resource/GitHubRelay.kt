package io.legado.app.help.tts.resource

import java.net.URI

/**
 * GitHub 公开镜像（与 NG `help/http/GitHubRelay.kt` 同一实现）。
 *
 * ## 为什么必须有这一层
 *
 * 资源仓库在 `raw.githubusercontent.com` / `github.com`，这两个域名在部分网络下**完全不可达**。
 * 实测（2026-12-06，手机移动网络）：
 * - 直连 `raw.githubusercontent.com` 的目录地址 → 读超时
 * - 走 `gh-proxy.com` 前缀 → 200，4881 字节，8.95 秒
 * - 直连脚本 → 读超时；走镜像 → 200，8808 字节，sha256 校验一致
 *
 * 也就是说：**只写直连等于这个功能在目标网络里 100% 不可用**。
 *
 * ## 顺序与安全
 *
 * API 内容接口先直连（目标网络已验证可达），再尝试对应 raw 镜像和 raw；
 * 其他 GitHub 地址保持镜像优先。候选均有独立超时。
 * 镜像只是把同一份 URL 转发，完整性由 sha256 保证（见 [TtsResourceRepository]），
 * 因此「镜像被投毒」会被校验挡住，不会执行到被篡改的脚本。
 *
 * 和 NG 一样对入参做白名单校验：只允许 https、只允许这三个已知 host、不允许端口/用户信息/片段，
 * 免得这个工具被当成任意 URL 的代理。
 */
internal object GitHubRelay {

    /** 默认镜像前缀（与 NG 同源）。 */
    const val DEFAULT_MIRROR_PREFIX = "https://gh-proxy.com/"

    /** 元数据请求的单次超时：直连走不通时要快速失败切下一个候选。 */
    const val METADATA_ATTEMPT_TIMEOUT_MS = 4_500L

    /** 脚本下载允许更慢（脚本体积小于 2MB，但镜像首次回源可能要几秒）。 */
    const val PAYLOAD_ATTEMPT_TIMEOUT_MS = 30_000L

    private val allowedHosts = setOf("github.com", "api.github.com", "raw.githubusercontent.com")

    /**
     * 镜像前缀校验：必须是 https、无查询串/片段、以 `/` 结尾。
     *
     * 要求以 `/` 结尾是硬性的：前缀是直接拼在原 URL 前面的字符串（`prefix + url`），
     * 少一个斜杠会把 `https://gh-proxy.comhttps://raw...` 拼成一个无效地址，
     * 而错误会表现为"镜像不可用"，很难查到真正原因。
     */
    fun isValidMirrorPrefix(value: String): Boolean {
        if (value.isBlank()) return true // 空 = 用默认
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme == "https" &&
            !uri.host.isNullOrBlank() &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            value.endsWith("/")
    }

    /** 当前生效的镜像前缀：配置合法就用它，否则回退默认。 */
    fun resolveMirrorPrefix(): String {
        val configured = io.legado.app.help.config.AppConfig.ttsResourceMirror.trim()
        return when {
            configured.isBlank() -> DEFAULT_MIRROR_PREFIX
            isValidMirrorPrefix(configured) -> configured
            else -> DEFAULT_MIRROR_PREFIX
        }
    }

    /**
     * 返回候选地址：API 优先；其他 GitHub 地址使用镜像优先。
     *
     * 入参不合法时抛 [IllegalArgumentException]，由调用方转成界面错误。
     */
    fun proxyFirst(url: String): List<String> {
        val uri = runCatching { URI(url) }.getOrNull()
        require(
            uri != null && uri.scheme == "https" && uri.host in allowedHosts &&
                uri.port == -1 && uri.userInfo == null && uri.rawFragment == null
        ) { "不支持的 GitHub 地址" }
        if (uri.host == "api.github.com") {
            val parts = uri.path.split('/').filter { it.isNotBlank() }
            val ref = uri.rawQuery?.substringAfter("ref=", "")
            if (parts.size > 4 && parts[0] == "repos" && parts[3] == "contents" && !ref.isNullOrBlank()) {
                val decodedRef = java.net.URLDecoder.decode(ref, "UTF-8")
                val raw = "https://raw.githubusercontent.com/${parts[1]}/${parts[2]}/$decodedRef/" + parts.drop(4).joinToString("/")
                return listOf(url, resolveMirrorPrefix() + raw, raw)
            }
            return listOf(url, resolveMirrorPrefix() + url)
        }
        return listOf(resolveMirrorPrefix() + url, url)
    }
}