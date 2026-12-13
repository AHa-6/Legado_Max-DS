package io.legado.app.help.update

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 蝶书的检查、选包和分享共用同一仓库。预发布也可能是 release 构建。 */
internal object DieshuReleases {
    private const val REPO = "AHa-6/Legado_Max-DS"
    const val PAGE = "https://github.com/$REPO/releases"
    const val API = "https://api.github.com/repos/$REPO/releases?per_page=20"

    private val abiSuffix = Regex("""[-_](arm64-v8a|armeabi-v7a|x86_64|x86|universal)\.apk$""", RegexOption.IGNORE_CASE)

    fun abiOf(name: String): String? = abiSuffix.find(name)?.groupValues?.get(1)?.lowercase()

    /** 同时检查来源与解码后的附件名，避免把说明文件、旧弹窗或别的仓库交给下载服务。 */
    fun isDownload(url: String, name: String): Boolean {
        if (!name.endsWith(".apk", ignoreCase = true) || name.any { it == '/' || it == '\\' || it.isISOControl() }) {
            return false
        }
        val parsed = url.toHttpUrlOrNull() ?: return false
        // 用规范化后的路径核对仓库，附件名则用解码后的值，以支持中文文件名。
        if (!parsed.toString().startsWith("$PAGE/download/", ignoreCase = true)) return false
        val path = parsed.pathSegments
        return path.size == 6 && path[4].isNotBlank() && path.last() == name
    }

    /** 先按整次发布排序，再按包名变体和构建类型取最新一组，保留同组的所有 ABI。 */
    fun latestPackages(releases: List<GithubRelease>): List<AppReleaseInfo> {
        val seen = mutableSetOf<Pair<AppVariant, Boolean>>()
        return releases.map { it.gitReleaseToAppReleaseInfo() }
            .filter { it.isNotEmpty() }
            .sortedByDescending { assets -> assets.maxOf { it.createdAt } }
            .flatMap { assets ->
                assets.groupBy { it.appVariant to it.isDebug }
                    .filterKeys { seen.add(it) }
                    .values.flatten()
            }
            .distinctBy { it.downloadUrl }
    }

    /** 直接下载只选相同构建类型的目标变体，按设备 ABI 优先级选包，其次使用通用包。 */
    fun preferred(
        packages: List<AppReleaseInfo>,
        variant: AppVariant,
        debug: Boolean,
        supportedAbis: List<String>,
    ): AppReleaseInfo? {
        val candidates = packages.filter { it.appVariant == variant && it.isDebug == debug }
        for (abi in supportedAbis) {
            candidates.firstOrNull { it.abi == abi }?.let { return it }
        }
        return candidates.firstOrNull { it.abi == "universal" }
            ?: candidates.firstOrNull { it.abi == null }
    }
}
