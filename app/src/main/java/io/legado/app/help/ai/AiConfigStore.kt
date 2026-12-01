package io.legado.app.help.ai

import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.utils.GSON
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
 * 所有读写都在主线程完成（SharedPreferences 有内存缓存），不做异步包装，
 * 免得调用点为了拿一个配置引用写 suspend。
 */
object AiConfigStore {

    /** 内存缓存。null 表示尚未从磁盘加载。 */
    private var cachedProviders: MutableList<AiProviderConfig>? = null

    private val providers: MutableList<AiProviderConfig>
        get() = cachedProviders ?: load().also { cachedProviders = it }

    private fun load(): MutableList<AiProviderConfig> {
        val json = appCtx.getPrefString(PreferKey.aiProviders)
        if (json.isNullOrBlank()) return mutableListOf()
        return GSON.fromJsonObject<List<AiProviderConfig>>(json)
            .getOrNull()
            ?.toMutableList()
            ?: mutableListOf()
    }

    private fun persist(list: List<AiProviderConfig>) {
        cachedProviders = list.toMutableList()
        appCtx.putPrefString(PreferKey.aiProviders, GSON.toJson(list))
    }

    /** 全部供应商（按用户排序）。 */
    fun all(): List<AiProviderConfig> = providers.toList()

    fun provider(providerId: String?): AiProviderConfig? {
        if (providerId.isNullOrBlank()) return null
        return providers.firstOrNull { it.id == providerId }
    }

    fun model(ref: AiModelRef): AiModelConfig? {
        return provider(ref.providerId)?.model(ref.modelId)
    }

    /** 新增供应商，自动分配 id。 */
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

    fun remove(providerId: String) {
        persist(providers.filterNot { it.id == providerId })
    }

    /** 供应商内部的增删改模型。 */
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

    fun removeModel(providerId: String, modelId: String) {
        val provider = provider(providerId) ?: return
        upsert(provider.copy(models = provider.models.filterNot { it.id == modelId }))
    }

    /**
     * 新增模型时给个默认 id；同一供应商内唯一即可，
     * 用 `modelId` 派生是为了让 JSON 看上去可读，冲突时加后缀。
     */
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
    fun invalidate() {
        cachedProviders = null
    }

    // ── 功能绑定 ───────────────────────────────────────────────
    // 每个 AI 功能单独记「用哪家的哪个模型」，不共享一个全局选择：
    // 净化用便宜快模型、分角色说话用有表现力的模型，是常见诉求。

    fun purifyModel(): AiModelRef = readRef(PreferKey.aiPurifyModel)

    fun setPurifyModel(ref: AiModelRef) = writeRef(PreferKey.aiPurifyModel, ref)

    fun castingModel(): AiModelRef = readRef(PreferKey.aiCastingModel)

    fun setCastingModel(ref: AiModelRef) = writeRef(PreferKey.aiCastingModel, ref)

    private fun readRef(key: String): AiModelRef {
        val json = appCtx.getPrefString(key)
        if (json.isNullOrBlank()) return AiModelRef.NONE
        return GSON.fromJsonObject<AiModelRef>(json).getOrNull() ?: AiModelRef.NONE
    }

    private fun writeRef(key: String, ref: AiModelRef) {
        appCtx.putPrefString(key, GSON.toJson(ref))
    }
}