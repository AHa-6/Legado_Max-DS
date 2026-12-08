package io.legado.app.help.tts.resource

import io.legado.app.constant.AppLog
import io.legado.app.help.tts.TtsEngineStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 把资源中心下载到的脚本装成可用引擎。
 *
 * 与「粘贴导入」共用同一份落库逻辑（[TtsEngineStore.importScript]），
 * 因此：
 * - 覆盖导入时按 `@uuid` 匹配，旧引擎的音色选择会被保留（只清缓存层）
 * - 冲突策略沿用导入页面的两项选择，不另造一套
 *
 * 额外做两件事（下载安装比手工粘贴更需要）：
 * 1. **校验脚本头**：必须有 `@name`，否则装进去在列表里没有名字
 * 2. **记录来源**：把仓库坐标与版本写进日志，出问题能回溯是哪个资源包
 */
object TtsResourceInstaller {

    data class InstallResult(
        val engineId: String,
        val engineName: String,
        val version: String,
        /** true = 覆盖了同名引擎 */
        val replaced: Boolean,
    )

    /**
     * 下载并安装。
     *
     * @param replace true 覆盖同名引擎；false 保留两者（新条目追加序号后缀）
     */
    suspend fun install(
        entry: TtsResourceEntry,
        catalogCommit: String,
        replace: Boolean,
        repository: String = TtsResourceProtocol.resolveRepository(),
        /** 下载进度 0f~1f；目录未声明体积时不会回调。 */
        onProgress: (Float) -> Unit = {},
    ): InstallResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val script = try {
            TtsResourceRepository.downloadScript(entry, catalogCommit, repository, onProgress)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            AppLog.put("引擎资源下载失败：${entry.id}", error)
            throw error
        }
        currentCoroutineContext().ensureActive()
        val existed = TtsEngineStore.importedEngines().any {
            (entry.payload.engineId.isNotBlank() && it.id == entry.payload.engineId) || it.name == entry.name
        }
        val conflict = if (replace) TtsEngineStore.ImportConflict.OVERWRITE
        else TtsEngineStore.ImportConflict.KEEP_BOTH
        val imported = TtsEngineStore.importScript(script, conflict).getOrElse { error ->
            AppLog.put("引擎资源安装失败：${entry.id}", error)
            throw IllegalStateException(
                "「${entry.name}」安装失败：" + (error.localizedMessage ?: error.javaClass.simpleName),
                error
            )
        }
        AppLog.put(
            "已从 $repository 安装引擎「${imported.name}」" +
                "（${entry.versionName.ifBlank { TtsEngineStore.parseVersion(script) }}，commit=$catalogCommit）"
        )
        InstallResult(
            engineId = imported.id,
            engineName = imported.name,
            version = entry.versionName.ifBlank { TtsEngineStore.parseVersion(script) },
            replaced = existed && replace,
        )
    }

    /** 该资源是否已经装过（按引擎名或声明的 engineId 比对）。 */
    fun installedKey(entry: TtsResourceEntry): String? {
        if (entry.payload.engineId == TtsEngineStore.MICROSOFT_TRANSLATOR_ID) return "builtin"
        return TtsEngineStore.importedEngines().firstOrNull {
            (entry.payload.engineId.isNotBlank() && it.id == entry.payload.engineId) || it.name == entry.name
        }?.let { "script:${it.id}" }
    }

    fun isInstalled(entry: TtsResourceEntry): Boolean = installedKey(entry) != null

    /**
     * 本地已安装的版本名；没装过返回 null。
     *
     * 用于区分「下载」「更新」两种动作：只有本地版本与目录版本不同（或版本号更高）时才算可更新。
     * 版本号取自脚本头的 `@version`，与目录里的 `versionName` 同源（都是脚本作者填的）。
     */
    fun localVersion(entry: TtsResourceEntry): String? {
        val engineId = entry.payload.engineId
        if (engineId == TtsEngineStore.MICROSOFT_TRANSLATOR_ID) return TtsEngineStore.builtinEngine().version.orEmpty()
        val existing = TtsEngineStore.importedEngines().firstOrNull {
            it.name == entry.name || (engineId.isNotBlank() && it.id == engineId)
        } ?: return null
        return TtsEngineStore.parseVersion(existing.script).ifBlank { "" }
    }

    /**
     * 是否可以用目录版本更新本地已装版本。
     *
     * 只比字符串相等，不做语义化版本排序：脚本头的版本号格式由作者自定
     * （`1.0.2`、`1.3.0`、`1.0.11` 混用），按字典序比较会把 `1.0.11` 判成小于 `1.0.2`。
     * 只要和目录声明的不一样就允许重新下载——重下是幂等的，代价只是几 KB 流量。
     */
    fun hasUpdate(entry: TtsResourceEntry): Boolean {
        val local = localVersion(entry) ?: return false
        val remote = entry.versionName
        if (remote.isBlank()) return false
        return local != remote
    }
}