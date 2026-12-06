package io.legado.app.help.tts.resource

import io.legado.app.constant.AppLog
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest

/**
 * 朗读引擎资源下载器。
 *
 * 对应 NG 的 `ResourceRepository` + `ResourceCatalogLoader`，但只保留蝶书需要的一条路径：
 * **从 legado-resources 下载 js 脚本引擎，校验 sha256 后交给 TtsEngineStore 导入**。
 *
 * 刻意不做的：
 * - 不做「latestCommit 用 git 协议探测」——NG 那样是为了拿到一个精确 commit 供缓存与校验，
 *   这里目录清单本身就带 `sourceCommit`，直接读分支上的 index.json 再按其中的
 *   `sourceCommit` 拼资源地址即可，少一次 git smart-http 交互。
 * - 不做目录磁盘缓存。清单只有几 KB，且「点开资源中心」本身就是要看最新状态；
 *   缓存反而会让刚发布的引擎看不到。失败时给明确错误比给一份过期清单好。
 */
object TtsResourceRepository {

    /**
     * 拉取资源目录。
     *
     * @return 解析后的目录；网络或格式问题抛异常，由调用方转成界面提示
     */
    suspend fun fetchCatalog(): TtsResourceCatalog = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        // 仓库与分支在此固化一次：后续下载必须用同一个仓库，
        // 否则用户在下载过程中改了设置，目录来自 A 仓库、脚本却从 B 仓库取。
        val repository = TtsResourceProtocol.resolveRepository()
        val branch = TtsResourceProtocol.resolveCatalogBranch()
        val url = TtsResourceProtocol.catalogUrl(repository, branch)
        // 镜像优先、直连兜底：直连在该网络下会读超时，必须靠镜像（实测见 GitHubRelay 注释）
        val text = fetchText(
            url = url,
            limit = TtsResourceProtocol.MAX_CATALOG_BYTES,
            attemptTimeoutMs = GitHubRelay.METADATA_ATTEMPT_TIMEOUT_MS,
            accept = "application/json",
            failurePrefix = "无法获取引擎目录",
        )
        val catalog = GSON.fromJsonObject<TtsResourceCatalog>(text).getOrElse { error ->
            throw IllegalStateException("引擎目录格式异常：" + error.localizedMessage, error)
        }
        if (catalog.schemaVersion != 1) {
            throw IllegalStateException("不支持的引擎目录版本：${catalog.schemaVersion}")
        }
        if (!TtsResourceProtocol.COMMIT.matches(catalog.sourceCommit)) {
            throw IllegalStateException("引擎目录缺少合法的 sourceCommit")
        }
        // 只保留可安装的脚本条目，界面上不显示「能看不能装」的项
        catalog.copy(
            resources = catalog.resources.filter { it.installable },
            // 记录实际使用的仓库，下载脚本时按它拼地址（不重复读 pref）
            repository = repository,
        )
    }

    /**
     * 下载一个脚本引擎并校验 sha256。
     *
     * @return 脚本文本。校验不通过直接抛异常，不落盘、不导入——
     *   资源是会被执行的东西，完整性失败必须当成硬错误。
     */
    suspend fun downloadScript(
        entry: TtsResourceEntry,
        catalogCommit: String,
        repository: String = TtsResourceProtocol.resolveRepository(),
        /** 0f~1f 的下载进度；目录里没声明体积时不会回调。 */
        onProgress: (Float) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val payload = entry.payload
        if (!entry.installable) {
            throw IllegalStateException("「${entry.name}」不是可安装的脚本引擎")
        }
        if (!TtsResourceProtocol.SHA256.matches(payload.sha256)) {
            throw IllegalStateException("「${entry.name}」缺少有效的 sha256，已拒绝下载")
        }
        if (payload.size > TtsResourceProtocol.MAX_SCRIPT_BYTES) {
            throw IllegalStateException("「${entry.name}」体积超出脚本上限")
        }
        // Release 附件优先：目录里给了 release 说明 raw 路径只是占位
        val url = payload.release?.takeIf { it.tag.isNotBlank() && it.asset.isNotBlank() }
            ?.let { TtsResourceProtocol.releaseUrl(it.tag, it.asset, repository) }
            ?: TtsResourceProtocol.payloadUrl(catalogCommit, payload.path, repository)
        val bytes = fetchBytes(
            url = url,
            limit = TtsResourceProtocol.MAX_SCRIPT_BYTES,
            attemptTimeoutMs = GitHubRelay.PAYLOAD_ATTEMPT_TIMEOUT_MS,
            failurePrefix = "下载「${entry.name}」失败",
            // 目录里声明了体积就按它算百分比；没声明时不显示进度而不是显示假的 0%
            expectedBytes = payload.size,
            onProgress = onProgress,
        )
        if (bytes.isEmpty()) {
            throw IllegalStateException("「${entry.name}」下载内容为空")
        }
        val actual = bytes.sha256()
        if (!actual.equals(payload.sha256, ignoreCase = true)) {
            AppLog.put("引擎资源校验失败：${entry.id} 期望 ${payload.sha256} 实际 $actual")
            throw IllegalStateException("「${entry.name}」校验失败，文件可能已被改动")
        }
        String(bytes, Charsets.UTF_8)
    }

    /**
     * 依次尝试「镜像 → 直连」取文本。
     *
     * 每个候选都带独立超时：直连不可达时要快速失败切镜像，而不是让用户干等 60 秒。
     * 全部失败时把最后一个错误包上可读前缀抛出。
     */
    private suspend fun fetchText(
        url: String,
        limit: Long,
        attemptTimeoutMs: Long,
        accept: String?,
        failurePrefix: String,
    ): String {
        val bytes = fetchBytes(url, limit, attemptTimeoutMs, failurePrefix, accept)
        return String(bytes, Charsets.UTF_8)
    }

    private suspend fun fetchBytes(
        url: String,
        limit: Long,
        attemptTimeoutMs: Long,
        failurePrefix: String,
        accept: String? = null,
        /** 预期总字节数；>0 时按已读字节回调进度。 */
        expectedBytes: Long = 0L,
        onProgress: (Float) -> Unit = {},
    ): ByteArray {
        val candidates = try {
            GitHubRelay.proxyFirst(url)
        } catch (error: IllegalArgumentException) {
            throw IllegalStateException("$failurePrefix：${error.message}", error)
        }
        var lastError: Throwable? = null
        for (candidate in candidates) {
            currentCoroutineContext().ensureActive()
            // 用 withTimeoutOrNull 而不是 try/catch CancellationException：
            // 超时抛的是 TimeoutCancellationException（CancellationException 的子类），
            // 直接 catch 会把"这次候选超时"当成"用户取消"而中断整条链路。
            // 返回 null 只代表这一路超时，继续试下一个候选。
            val result = try {
                withTimeoutOrNull(attemptTimeoutMs) {
                    okHttpClient.newCallResponseBody {
                        url(candidate)
                        header("User-Agent", "okhttp/4.5.0")
                        if (accept != null) header("Accept", accept)
                    }.use { response ->
                        readLimited(response.byteStream(), limit, expectedBytes, onProgress)
                    }
                }
            } catch (cancel: CancellationException) {
                // 真正的取消（页面关闭 / 切换条目）要继续向上传播
                currentCoroutineContext().ensureActive()
                throw cancel
            } catch (error: Throwable) {
                lastError = error
                null
            }
            if (result != null) return result
            // 超时不会抛错（withTimeoutOrNull 返回 null），单独记一笔，
            // 否则"全部候选都超时"会被报成含糊的"网络不可用"，排查时分不清是超时还是拒绝连接。
            if (lastError == null) {
                lastError = java.net.SocketTimeoutException(
                    "连接超时（${attemptTimeoutMs}ms）：$candidate"
                )
            }
        }
        throw IllegalStateException(
            "$failurePrefix：" + (lastError?.localizedMessage ?: "网络不可用"),
            lastError
        )
    }

    /** 限长读取；超限直接抛错，避免把超大响应读进内存。 */
    private fun readLimited(
        stream: java.io.InputStream,
        limit: Long,
        expectedBytes: Long = 0L,
        onProgress: (Float) -> Unit = {},
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        var lastPercent = -1
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw IllegalStateException("响应体超出大小上限（$limit 字节）")
            out.write(buffer, 0, read)
            if (expectedBytes > 0L) {
                // 按整数百分比节流：每读一块就回调会让 Compose 每 8KB 重组一次
                val percent = (total * 100 / expectedBytes).toInt().coerceIn(0, 100)
                if (percent != lastPercent) {
                    lastPercent = percent
                    onProgress(percent / 100f)
                }
            }
        }
        if (expectedBytes > 0L) onProgress(1f)
        return out.toByteArray()
    }

    private fun ByteArray.sha256(): String =
        MessageDigest.getInstance("SHA-256").digest(this)
            .joinToString("") { "%02x".format(it) }
}
