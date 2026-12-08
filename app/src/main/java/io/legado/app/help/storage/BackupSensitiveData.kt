package io.legado.app.help.storage

import androidx.annotation.Keep
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Server
import io.legado.app.utils.GSON
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** 每个备份目标的敏感数据选择；默认全部包含，保持旧版本备份的内容。 */
data class BackupSensitiveSelection(
    val includeCredentials: Boolean = true,
    val includeSourceVariables: Boolean = true,
    val includeBookVariables: Boolean = true,
) {
    val selectedKeys: Set<String>
        get() = buildSet {
            if (includeCredentials) add(BackupSensitiveData.CREDENTIALS_KEY)
            if (includeSourceVariables) add(BackupSensitiveData.SOURCE_VARIABLES_KEY)
            if (includeBookVariables) add(BackupSensitiveData.BOOK_VARIABLES_KEY)
        }

    fun withSelection(key: String, selected: Boolean): BackupSensitiveSelection = when (key) {
        BackupSensitiveData.CREDENTIALS_KEY -> copy(includeCredentials = selected)
        BackupSensitiveData.SOURCE_VARIABLES_KEY -> copy(includeSourceVariables = selected)
        BackupSensitiveData.BOOK_VARIABLES_KEY -> copy(includeBookVariables = selected)
        else -> this
    }
}

/**
 * 可选的字段省略说明，附在 v2 manifest 中；不包含任何敏感值。
 *
 * omittedFields 使用「包内文件:字段/前缀」标识。空/缺失 metadata 表示旧包的完整导出语义，
 * 恢复端不能从 null、空串或空数组猜测用户关闭了哪类数据。
 */
@Keep
data class BackupSensitiveMetadata(
    val version: Int = 1,
    val omittedFields: List<String> = emptyList(),
)

/**
 * 备份敏感数据的导出过滤与恢复合并契约。
 *
 * 仅处理明确的存储位置：运行时缓存、书籍/章节 variable、WebDAV 偏好及服务器鉴权。
 * 不解析源规则的 header、url、登录脚本，也不承诺识别脚本中任意内嵌密钥。
 * 所有 JSON 修改发生于序列化副本或备份暂存文件；本对象不访问数据库或运行时缓存。
 * 恢复 helper 只返回合并结果，调用方须在删除旧行之前读取 existing，并负责事务和落库。
 */
object BackupSensitiveData {
    const val CREDENTIALS_KEY = "backup_sensitive_credentials"
    const val SOURCE_VARIABLES_KEY = "backup_sensitive_source_variables"
    const val BOOK_VARIABLES_KEY = "backup_sensitive_book_variables"

    val optionKeys: Set<String> = setOf(CREDENTIALS_KEY, SOURCE_VARIABLES_KEY, BOOK_VARIABLES_KEY)

    private val credentialCachePrefixes = listOf("userInfo_", "loginHeader_")
    private val variableCachePrefixes = listOf("sourceVariable_", "v_", "infoMap_")
    private val bookVariableFiles = listOf(
        "bookshelf.json", "bookCacheBooks.json", "bookChapter.json", "bookChapterCache.json"
    )
    private val credentialFields = credentialCachePrefixes.map { "runtimeSourceCache.json:$it*" } +
        listOf("config.xml:${PreferKey.webDavAccount}", "config.xml:${PreferKey.webDavPassword}",
            "servers.json:config.username", "servers.json:config.password")
    private val sourceVariableFields = variableCachePrefixes.map { "runtimeSourceCache.json:$it*" }
    private val bookVariableFields = bookVariableFiles.map { "$it:variable" } +
        "book_cache/*/cache_manifest.json:chapters.variable"

    /** 只记录省略字段；全包含时不附加 metadata，旧包/快照语义不变。 */
    fun metadata(selection: BackupSensitiveSelection): BackupSensitiveMetadata? {
        val omitted = buildList {
            if (!selection.includeCredentials) addAll(credentialFields)
            if (!selection.includeSourceVariables) addAll(sourceVariableFields)
            if (!selection.includeBookVariables) addAll(bookVariableFields)
        }
        return omitted.takeIf { it.isNotEmpty() }?.let { BackupSensitiveMetadata(omittedFields = it) }
    }

    /** metadata 缺失时沿用完整导出语义；仅已知的明确省略字段改变恢复行为。 */
    fun selectionForRestore(manifest: BackupManifest?): BackupSensitiveSelection {
        val omitted = manifest?.sensitiveData?.omittedFields.orEmpty().toSet()
        return BackupSensitiveSelection(
            includeCredentials = credentialFields.none { it in omitted },
            includeSourceVariables = sourceVariableFields.none { it in omitted },
            includeBookVariables = bookVariableFields.none { it in omitted },
        )
    }

    /** 本机备份加密密码无论选项如何都不进入 config.xml。 */
    fun shouldExportPreference(key: String, selection: BackupSensitiveSelection): Boolean =
        key != PreferKey.backupPassword &&
            (selection.includeCredentials ||
                (key != PreferKey.webDavAccount && key != PreferKey.webDavPassword))

    private fun shouldExportRuntimeCache(key: String, selection: BackupSensitiveSelection): Boolean =
        when {
            credentialCachePrefixes.any { key.startsWith(it) } -> selection.includeCredentials
            variableCachePrefixes.any { key.startsWith(it) } -> selection.includeSourceVariables
            else -> true
        }

    /**
     * 对正常备份的暂存副本过滤，必须在所有 stage 完成之后、写 manifest 之前调用。
     * 不从 createSnapshot 调用；章节缓存的补充 JSON 同样纳入过滤。
     */
    suspend fun filterExportDirectory(root: File, selection: BackupSensitiveSelection) = withContext(IO) {
        try {
            if (!selection.includeBookVariables) {
                bookVariableFiles.forEach { name ->
                    currentCoroutineContext().ensureActive()
                    val file = File(root, name)
                    if (file.isFile) {
                        val rows = readArray(file)
                        rows.forEach { it.asJsonObject.remove("variable") }
                        file.writeText(GSON.toJson(rows))
                    }
                }
                filterCacheManifests(root)
            }
            if (!selection.includeCredentials || !selection.includeSourceVariables) {
                currentCoroutineContext().ensureActive()
                val file = File(root, "runtimeSourceCache.json")
                if (file.isFile) {
                    val filtered = JsonArray()
                    readArray(file).forEach { row ->
                        val key = row.asJsonObject.get("key")?.asString.orEmpty()
                        if (shouldExportRuntimeCache(key, selection)) filtered.add(row)
                    }
                    file.writeText(GSON.toJson(filtered))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 解析错误有时含有输入片段；只抛固定诊断，不把缓存值或变量带进错误日志。
            error("Invalid staged data for backup privacy filtering")
        }
    }

    private suspend fun filterCacheManifests(root: File) {
        val cacheRoot = File(root, "book_cache")
        if (!cacheRoot.isDirectory) return
        // 缓存目录是整体复制的，内部清单也保存章节 variable，不能只过滤根目录 JSON。
        cacheRoot.walkTopDown().forEach { file ->
            currentCoroutineContext().ensureActive()
            if (file.isFile && file.name == "cache_manifest.json") {
                val cachedBook = readJsonObject(file.readText())
                cachedBook.getAsJsonArray("chapters")?.forEach { chapter ->
                    chapter.asJsonObject.remove("variable")
                }
                file.writeText(GSON.toJson(cachedBook))
            }
        }
    }

    /** 服务器的 config 是嵌套 JSON 字符串；先过滤副本再交给原有 AES 导出。 */
    fun exportServers(servers: List<Server>, selection: BackupSensitiveSelection): String {
        if (selection.includeCredentials) return GSON.toJson(servers)
        val rows = GSON.toJsonTree(servers).asJsonArray
        rows.forEach { row ->
            val server = row.asJsonObject
            val value = server.get("config")
            if (value != null && !value.isJsonNull) {
                val config = readServerConfig(value.asString)
                // WebDavConfig 的两个字段不可为 null，保留空串占位让旧恢复端也能读取。
                config.addProperty("username", "")
                config.addProperty("password", "")
                server.addProperty("config", GSON.toJson(config))
            }
        }
        return GSON.toJson(rows)
    }

    /**
     * 用于 bookshelf.json 和 bookCacheBooks.json；existing 必须按 bookUrl 匹配。
     * 即使覆盖恢复，也应先保存旧 variable，再使用返回的新对象落库。
     */
    fun mergeBookForRestore(incoming: Book, existing: Book?, manifest: BackupManifest?): Book {
        if (selectionForRestore(manifest).includeBookVariables) return incoming
        require(existing == null || existing.bookUrl == incoming.bookUrl)
        return incoming.copy(variable = existing?.variable)
    }

    /** 用于两种章节 JSON；URL 重映射后按 (bookUrl, url) 匹配 existing。 */
    fun mergeChapterForRestore(
        incoming: BookChapter,
        existing: BookChapter?,
        manifest: BackupManifest?,
    ): BookChapter {
        if (selectionForRestore(manifest).includeBookVariables) return incoming
        require(existing == null || (existing.bookUrl == incoming.bookUrl && existing.url == incoming.url))
        return incoming.copy(variable = existing?.variable)
    }

    /** 同 id/type 的服务器保留本地鉴权，其他配置仍从包内读取；新服务器以空鉴权导入。 */
    fun mergeServerForRestore(incoming: Server, existing: Server?, manifest: BackupManifest?): Server {
        if (selectionForRestore(manifest).includeCredentials) return incoming
        require(existing == null || (existing.id == incoming.id && existing.type == incoming.type))
        val incomingText = incoming.config ?: return incoming.copy(config = existing?.config)
        val config = readServerConfig(incomingText)
        val localConfig = existing?.config?.let(::readServerConfig)
        listOf("username", "password").forEach { key ->
            val localValue = localConfig?.get(key)
            config.addProperty(key, localValue?.takeUnless { it.isJsonNull }?.asString.orEmpty())
        }
        return incoming.copy(config = GSON.toJson(config))
    }

    /**
     * 若恢复端复制缓存内部清单，写文件前合并本地章节变量；不做任何文件 IO。
     * incoming/existing 必须属于同一本书，URL 映射后再调用；新章节仍保持字段省略。
     */
    fun mergeCacheManifestForRestore(
        incoming: String,
        existing: String?,
        manifest: BackupManifest?,
    ): String {
        if (selectionForRestore(manifest).includeBookVariables) return incoming
        val cachedBook = readJsonObject(incoming)
        val localBook = existing?.let(::readJsonObject)
        require(localBook == null ||
            localBook.get("bookUrl")?.asString == cachedBook.get("bookUrl")?.asString)
        val localChapters = localBook?.getAsJsonArray("chapters")
            ?.associateBy { cacheChapterIdentity(it.asJsonObject) }.orEmpty()
        cachedBook.getAsJsonArray("chapters")?.forEach { chapter ->
            val fields = chapter.asJsonObject
            val localVariable = localChapters[cacheChapterIdentity(fields)]
                ?.asJsonObject?.get("variable")
            fields.remove("variable")
            if (localVariable != null && !localVariable.isJsonNull) {
                fields.add("variable", localVariable)
            }
        }
        return GSON.toJson(cachedBook)
    }

    private fun cacheChapterIdentity(chapter: JsonObject): String {
        val url = chapter.get("url")?.asString.orEmpty()
        // 兼容空 URL 的卷/旧清单，但不能把所有空 URL 的变量并成同一章。
        return url.ifEmpty { "index:${chapter.get("index")?.asInt}" }
    }

    /** 覆盖恢复只允许清理这些精确前缀；禁止再整体清空所有运行时源缓存/内存缓存。 */
    fun runtimeCachePrefixesForRestore(manifest: BackupManifest?): List<String> {
        val selection = selectionForRestore(manifest)
        return buildList {
            if (selection.includeCredentials) addAll(credentialCachePrefixes)
            if (selection.includeSourceVariables) addAll(variableCachePrefixes)
        }
    }

    /** 恢复读入也检查 metadata，防止省略类数据被意外写回。 */
    fun shouldRestoreRuntimeCache(key: String, manifest: BackupManifest?): Boolean =
        shouldExportRuntimeCache(key, selectionForRestore(manifest))

    /** 合并/覆盖偏好都跳过包内未导出的账号密码，并始终忽略本机备份加密密码。 */
    fun shouldRestorePreference(key: String, manifest: BackupManifest?): Boolean =
        shouldExportPreference(key, selectionForRestore(manifest))

    private fun readArray(file: File): JsonArray = file.bufferedReader().use {
        requireNotNull(GSON.fromJson(it, JsonArray::class.java))
    }

    private fun readServerConfig(text: String): JsonObject = readJsonObject(text)

    private fun readJsonObject(text: String): JsonObject =
        // 无法解析就终止导出，不能为兼容性把未过滤的敏感数据原样带进包内。
        runCatching { GSON.fromJson(text, JsonObject::class.java) }.getOrNull()
            ?: error("Invalid JSON object for backup privacy filtering")
}
