package io.legado.app.help.tts.resource

import com.google.gson.annotations.SerializedName

/**
 * NG 资源中心的目录模型（只取蝶书用得到的部分）。
 *
 * ## NG 的机制
 *
 * 资源不在 `legado_NG` 仓库里，而在独立仓库 `joestar817/legado-resources`：
 * - 目录清单在 `catalog` 分支的 `resources/tts/index.json`
 * - 小脚本从 `raw.githubusercontent.com/<repo>/<sourceCommit>/<path>` 取
 * - 大文件（离线语音包）从 GitHub Release 附件取
 *
 * 每个条目都带 `sha256` 与体积，下载后必须校验——这是它区别于「随便给个 URL」的关键：
 * 资源是能执行脚本 / 装进朗读链路的，来源与完整性必须可验证。
 *
 * ## 蝶书这一版的范围
 *
 * 只做 `format = js` 的脚本引擎（可校验、体积小、无安装副作用）。
 * `zip` 离线语音包还需要模型解压和原生合成运行时；目录保留条目并显示能力限制。
 */
data class TtsResourceCatalog(
    @SerializedName("schemaVersion") val schemaVersion: Int = 0,
    @SerializedName("sourceCommit") val sourceCommit: String = "",
    @SerializedName("type") val type: String = "",
    @SerializedName("resources") val resources: List<TtsResourceEntry> = emptyList(),
    /**
     * 实际拉取用的仓库坐标。
     *
     * 目录 JSON 里没有这个字段（Gson 会忽略），由加载器填。
     * 作用是让「下载脚本」与「读目录」用同一个仓库，
     * 不受用户在下载过程中改设置影响。
     */
    @Transient val repository: String = TtsResourceProtocol.DEFAULT_REPOSITORY,
    @Transient val fromCache: Boolean = false,
)

data class TtsResourceEntry(
    val id: String = "",
    val name: String = "",
    val author: String = "",
    @SerializedName("versionName") val versionName: String = "",
    @SerializedName("versionCode") val versionCode: Int = 0,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val payload: TtsResourcePayload = TtsResourcePayload(),
) {
    /** 是否能在蝶书这一版里下载：只有 js 脚本。 */
    val installable: Boolean get() = payload.format == TtsResourceProtocol.FORMAT_JS && payload.path.isNotBlank()
}

data class TtsResourcePayload(
    val path: String = "",
    val format: String = "",
    val size: Long = 0,
    val sha256: String = "",
    /** 脚本引擎 id；下载后写进引擎头，避免与已有引擎撞名。 */
    val engineId: String = "",
    /** 有值时说明真正的文件在 GitHub Release 附件里，raw 地址只是元数据。 */
    val release: TtsResourceRelease? = null,
)

data class TtsResourceRelease(
    val tag: String = "",
    val asset: String = "",
)

/**
 * 资源库坐标。
 *
 * 默认与 NG 完全一致（`joestar817/legado-resources`），但**允许改成别的仓库**：
 * 那是一个个人仓库、没有 license、内容随作者变动（历史上已下架过 HTTP TTS 模板），
 * 作者改名或删库时用户仍应能指向自己的镜像继续用。
 *
 * 仓库坐标来自 `AppConfig.ttsResourceRepository`（空则用默认值），
 * 读取时统一过 [resolveRepository] 做合法性校验——拼 URL 前必须确认它是 `owner/repo`
 * 形态，否则一个手误就能让请求打到任意地址去。
 */
object TtsResourceProtocol {

    /** NG 作者的资源仓库，作为默认值。 */
    const val DEFAULT_REPOSITORY = "joestar817/legado-resources"

    /** 默认目录分支（NG 用 git 协议读 ref 拿 commit，这里直接读分支最新）。 */
    const val DEFAULT_CATALOG_BRANCH = "catalog"

    /** 兼容旧调用点：默认仓库坐标。 */
    const val REPOSITORY = DEFAULT_REPOSITORY

    const val FORMAT_JS = "js"

    /** 单个脚本上限，与 NG 的 MAX_PAYLOAD_BYTES 同量级，脚本不该有 64MB。 */
    const val MAX_SCRIPT_BYTES = 2L * 1024 * 1024

    /** 目录清单本身的上限。 */
    const val MAX_CATALOG_BYTES = 4L * 1024 * 1024

    val SHA256 = Regex("^[0-9a-f]{64}$")
    val COMMIT = Regex("^[0-9a-f]{40}$")

    /**
     * `owner/repo` 形态校验。
     *
     * 只允许字母数字与 `-_.`，两段，且不允许 `..`、不允许斜杠出现三次——
     * 与 NG 的 `identifier` 白名单同思路，避免通过仓库名注入路径或换主机。
     */
    private val REPO_PATTERN = Regex("^[A-Za-z0-9](?:[A-Za-z0-9._-]{0,38})/[A-Za-z0-9._-]{1,100}$")

    /** 分支名同样收紧：不允许 `..`、不允许以 `/` 开头、不允许空白。 */
    private val BRANCH_PATTERN = Regex("^[A-Za-z0-9._/-]{1,100}$")

    /** 当前配置的仓库坐标（已校验）；配置非法时回退到默认值。 */
    fun resolveRepository(): String {
        val raw = io.legado.app.help.config.AppConfig.ttsResourceRepository.trim()
        val candidate = raw.ifBlank { DEFAULT_REPOSITORY }
        return if (isValidRepository(candidate)) candidate else DEFAULT_REPOSITORY
    }

    /** 当前配置的目录分支（已校验）；配置非法时回退到默认值。 */
    fun resolveCatalogBranch(): String {
        val raw = io.legado.app.help.config.AppConfig.ttsResourceCatalogBranch.trim()
        val candidate = raw.ifBlank { DEFAULT_CATALOG_BRANCH }
        return if (isValidBranch(candidate)) candidate else DEFAULT_CATALOG_BRANCH
    }

    fun isValidRepository(value: String): Boolean =
        REPO_PATTERN.matches(value) && !value.contains("..")

    fun isValidBranch(value: String): Boolean =
        BRANCH_PATTERN.matches(value) && !value.contains("..") &&
            !value.startsWith("/") && !value.endsWith("/")

    fun catalogUrl(
        repository: String = resolveRepository(),
        branch: String = resolveCatalogBranch(),
    ): String = "https://api.github.com/repos/$repository/contents/resources/tts/index.json?ref=${encode(branch)}"

    fun payloadUrl(sourceCommit: String, path: String, repository: String = resolveRepository()): String =
        "https://api.github.com/repos/$repository/contents/${path.split('/').joinToString("/") { encode(it) }}?ref=${encode(sourceCommit)}"

    fun releaseUrl(tag: String, asset: String, repository: String = resolveRepository()): String =
        "https://github.com/$repository/releases/download/$tag/$asset"

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** 当前仓库的网页地址，用于界面上给出来源。 */
    fun repositoryUrl(repository: String = resolveRepository()): String =
        "https://github.com/$repository"
}