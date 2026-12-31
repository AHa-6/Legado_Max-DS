package io.legado.app.help.ai

import androidx.core.content.edit
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.utils.GSON
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx
import java.util.UUID

/**
 * AI 供应商/模型的配置仓库。
 *
 * 存储用 SharedPreferences 里的一整段 JSON，而不是建表：
 * - 配置项极少（通常 1~3 家供应商），不存在查询需求；
 * - 备份/恢复走现有 SharedPreferences 备份链路，不需要额外迁移代码；
 * - 免去 AppDatabase 版本号 + AutoMigration 的成本，避免和其它未提交改动抢版本号。
 *
 * SharedPreferences 自行异步持久化。配置也会被 IO 工作线程读取，公开操作以同一
 * 对象锁保护缓存和读改写；网络请求必须在锁外完成，避免阻塞其他配置访问。
 */
object AiConfigStore {

    /** 内存缓存。null 表示尚未从磁盘加载。 */
    private var cachedProviders: MutableList<AiProviderConfig>? = null

    private val providers: MutableList<AiProviderConfig>
        get() = cachedProviders ?: load().also { cachedProviders = it }

    private fun load(): MutableList<AiProviderConfig> {
        val json = appCtx.getPrefString(PreferKey.aiProviders)
        if (json.isNullOrBlank()) return mutableListOf()
        return AiProviderConfigCodec.decode(json, GSON).toMutableList()
    }

    private fun persist(list: List<AiProviderConfig>) {
        val ref = castingModel()
        val old = provider(ref.providerId)
        val next = list.firstOrNull { it.id == ref.providerId }
        val changed = castRecipient(ref, old) != castRecipient(ref, next) || old?.apiKey != next?.apiKey
        val json = GSON.toJson(list)
        cachedProviders = list.toMutableList()
        writeWithCastVersion(PreferKey.aiProviders, json, changed)
    }

    /** 与目标变更一次写入：即使切回原服务也不能恢复旧授权，不遍历或改写书库。 */
    private fun writeWithCastVersion(key: String, json: String, changed: Boolean) {
        appCtx.defaultSharedPreferences.edit {
            putString(key, json)
            if (changed) putString(PreferKey.ttsCastAiRecipientVersion, UUID.randomUUID().toString())
        }
        if (changed) castAiPermissions.cancelAll()
    }

    /** 全部供应商（按用户排序）。 */
    @Synchronized
    fun all(): List<AiProviderConfig> = providers.toList()

    @Synchronized
    fun provider(providerId: String?): AiProviderConfig? {
        if (providerId.isNullOrBlank()) return null
        return providers.firstOrNull { it.id == providerId }
    }

    @Synchronized
    fun model(ref: AiModelRef): AiModelConfig? {
        return provider(ref.providerId)?.model(ref.modelId)
    }

    /** 只校验本地配置；不表示服务端已认证或模型已经通过生成测试。 */
    @Synchronized
    fun isConfigured(ref: AiModelRef): Boolean {
        val provider = provider(ref.providerId) ?: return false
        if (provider.model(ref.modelId)?.isUsable != true) return false
        return runCatching { AiChatService.buildUrl(provider.baseUrl) }.isSuccess
    }

    /** 新增供应商，自动分配 id。 */
    @Synchronized
    fun add(provider: AiProviderConfig): AiProviderConfig {
        val withId = if (provider.id.isBlank()) {
            provider.copy(id = newId())
        } else {
            provider
        }
        persist(providers + withId)
        return withId
    }

    /** 覆盖已有供应商（按 id 匹配）；不存在则追加。 */
    @Synchronized
    fun upsert(provider: AiProviderConfig) {
        val index = providers.indexOfFirst { it.id == provider.id }
        val next = providers.toMutableList()
        if (index >= 0) {
            next[index] = provider
        } else {
            next.add(provider)
        }
        persist(next)
    }

    @Synchronized
    fun remove(providerId: String) {
        persist(providers.filterNot { it.id == providerId })
    }

    /** 供应商内部的增删改模型。 */
    @Synchronized
    fun upsertModel(providerId: String, model: AiModelConfig) {
        val provider = provider(providerId) ?: return
        val models = provider.models.toMutableList()
        val index = models.indexOfFirst { it.id == model.id }
        if (index >= 0) {
            models[index] = model
        } else {
            models.add(model)
        }
        upsert(provider.copy(models = models))
    }

    /**
     * 追加发现的模型，保留已有模型的稳定 id、手工参数与功能引用。
     * 请求期间供应商可能被编辑或删除，返回后必须比较连接配置再落盘。
     * 调用方在主线程串行合并，网络请求不持有配置仓库。
     * @return 新增数；null 表示请求对应的供应商配置已过期
     */
    @Synchronized
    fun mergeDiscoveredModels(request: AiProviderConfig, modelIds: List<String>): Int? {
        val current = provider(request.id) ?: return null
        if (current.baseUrl != request.baseUrl || current.apiKey != request.apiKey ||
            current.headers != request.headers || current.protocol != request.protocol ||
            current.requestTimeoutSeconds != request.requestTimeoutSeconds
        ) return null
        val models = current.models.toMutableList()
        val known = models.mapTo(mutableSetOf()) { it.modelId }
        val usedIds = models.mapTo(mutableSetOf()) { it.id }
        for (modelId in modelIds.map(String::trim).filter(String::isNotEmpty).distinct()) {
            if (!known.add(modelId)) continue
            val base = modelId.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "model" }
            var id = base
            var suffix = 2
            while (!usedIds.add(id)) id = "$base-${suffix++}"
            models += AiModelConfig(id = id, modelId = modelId)
        }
        val added = models.size - current.models.size
        if (added > 0) upsert(current.copy(models = models))
        return added
    }

    @Synchronized
    fun removeModel(providerId: String, modelId: String) {
        val provider = provider(providerId) ?: return
        upsert(provider.copy(models = provider.models.filterNot { it.id == modelId }))
    }

    /**
     * 新增模型时给个默认 id；同一供应商内唯一即可，
     * 用 `modelId` 派生是为了让 JSON 看上去可读，冲突时加后缀。
     */
    @Synchronized
    fun newModelId(providerId: String, modelId: String): String {
        val provider = provider(providerId)
        val base = modelId.ifBlank { "model" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        if (provider == null) return base
        if (provider.models.none { it.id == base }) return base
        var suffix = 2
        while (provider.models.any { it.id == "$base-$suffix" }) {
            suffix++
        }
        return "$base-$suffix"
    }

    private fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

    /** 配置变化后清空缓存，强制下次读取重新解析（备份恢复场景用）。 */
    @Synchronized
    fun invalidate() {
        cachedProviders = null
    }

    // ── 功能绑定 ───────────────────────────────────────────────
    // 每个 AI 功能单独记「用哪家的哪个模型」，不共享一个全局选择：
    // 净化用便宜快模型、分角色说话用有表现力的模型，是常见诉求。

    @Synchronized
    fun purifyModel(): AiModelRef = readRef(PreferKey.aiPurifyModel)

    @Synchronized
    fun setPurifyModel(ref: AiModelRef) = writeRef(PreferKey.aiPurifyModel, ref)

    @Synchronized
    fun castingModel(): AiModelRef = readRef(PreferKey.aiCastingModel)

    /** 不允许沿用上一个接收方的书级授权，其他 AI 功能的绑定不受影响。 */
    @Synchronized
    fun setCastingModel(ref: AiModelRef) =
        writeWithCastVersion(PreferKey.aiCastingModel, GSON.toJson(ref), ref != castingModel())

    private fun readRef(key: String): AiModelRef {
        val json = appCtx.getPrefString(key)
        if (json.isNullOrBlank()) return AiModelRef.NONE
        return GSON.fromJsonObject<AiModelRef>(json).getOrNull() ?: AiModelRef.NONE
    }

    private fun writeRef(key: String, ref: AiModelRef) {
        appCtx.putPrefString(key, GSON.toJson(ref))
    }
}