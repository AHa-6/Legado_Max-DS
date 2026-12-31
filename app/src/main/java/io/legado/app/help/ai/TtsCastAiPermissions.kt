package io.legado.app.help.ai

import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.domain.model.TtsCastAiMode
import io.legado.app.domain.model.TtsCastAiPermission
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import splitties.init.appCtx

/** 只比较真实接收端；显示名和生成参数的变化不扩大授权。各字段按长度分隔。 */
internal fun castRecipient(ref: AiModelRef, provider: AiProviderConfig?): String {
    if (provider == null || provider.id != ref.providerId) return ""
    val model = provider.model(ref.modelId)?.takeIf { it.isUsable } ?: return ""
    return TtsCastFingerprint.chapter(listOf(ref.providerId, ref.modelId, provider.protocol.id,
        provider.baseUrl, provider.headers, model.modelId))
}

/** 旧角色配置用短哈希；授权单独使用完整指纹，绝不复用发生碰撞的角色键。 */
internal fun castAiPermissionKey(bookUrl: String) =
    PreferKey.ttsCastAiPermissionPrefix + TtsCastFingerprint.text(bookUrl)

/** 与供应商配置共用短锁。独立偏好不改变角色修订、换声撤销、播放输入或音频缓存。 */
internal val castAiPermissions = TtsCastAiPermissions(
    read = { key -> try { appCtx.getPrefString(key) } catch (_: ClassCastException) { null } },
    write = { key, value -> appCtx.putPrefString(key, value) },
    currentTarget = {
        val ref = AiConfigStore.castingModel()
        if (!AiConfigStore.isConfigured(ref)) "" else TtsCastFingerprint.chapter(listOf(
            castRecipient(ref, AiConfigStore.provider(ref.providerId)),
            appCtx.getPrefString(PreferKey.ttsCastAiRecipientVersion).orEmpty(),
        ))
    },
    lock = AiConfigStore,
)

/**
 * 单书听书角色授权。记录仅含模式、随机代次和书/目标/模式的组合指纹；没有记录一律拒绝。
 * 先登记可取消的子作用域再进入分析队列，撤销与登记不能交错。网络、解析和等待不持锁。
 */
internal class TtsCastAiPermissions(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
    private val currentTarget: () -> String,
    private val lock: Any = Any(),
) {
    private val jobs = mutableMapOf<String, MutableSet<Job>>()

    private fun encode(bookUrl: String, permission: TtsCastAiPermission): String {
        val mode = if (permission.mode == TtsCastAiMode.AUTO) "auto" else "manual"
        val id = permission.grantId
        val scope = TtsCastFingerprint.chapter(listOf(bookUrl, permission.targetId, mode, id))
        return "$mode:$id:$scope"
    }

    /** 旧配置不回填；不匹配的记录不能借由多人开关或模型配置生效。 */
    fun snapshot(bookUrl: String): TtsCastAiPermission = synchronized(lock) {
        if (bookUrl.isBlank()) return@synchronized TtsCastAiPermission()
        val off = TtsCastAiPermission(targetId = currentTarget())
        if (off.targetId.isBlank()) return@synchronized off
        val stored = read(castAiPermissionKey(bookUrl)) ?: return@synchronized off
        val fields = stored.split(':', limit = 3)
        if (fields.size != 3 || fields[1].length != 36) return@synchronized off
        val mode = when (fields[0]) {
            "manual" -> TtsCastAiMode.MANUAL
            "auto" -> TtsCastAiMode.AUTO
            else -> return@synchronized off
        }
        val grant = off.copy(mode = mode, grantId = fields[1])
        if (encode(bookUrl, grant) == stored) grant else off
    }

    /** 扩权必须与页面看到的快照一致。关闭即使未配置模型也可执行。 */
    fun select(bookUrl: String, mode: TtsCastAiMode, shown: TtsCastAiPermission): TtsCastAiPermission =
        synchronized(lock) {
            require(bookUrl.isNotBlank())
            val next = if (mode == TtsCastAiMode.OFF) null else {
                check(shown.targetId.isNotBlank() && shown == snapshot(bookUrl))
                if (shown.mode == mode) return@synchronized shown
                shown.copy(mode = mode, grantId = UUID.randomUUID().toString())
            }
            write(castAiPermissionKey(bookUrl), next?.let { encode(bookUrl, it) })
            jobs.remove(bookUrl)?.forEach { it.cancel() }
            next ?: TtsCastAiPermission(targetId = shown.targetId)
        }

    /** 比较完整代次，关闭后重新授权也不能复活旧任务。 */
    fun isCurrent(bookUrl: String, permission: TtsCastAiPermission): Boolean =
        permission.mode != TtsCastAiMode.OFF && permission == snapshot(bookUrl)

    /** 包含等待分析互斥锁的任务；只取消本次分析，不取消播放或其他书的任务。 */
    suspend fun <T> whileGranted(bookUrl: String, permission: TtsCastAiPermission, block: suspend () -> T): T? =
        coroutineScope {
            val job = coroutineContext.job
            synchronized(lock) {
                if (!isCurrent(bookUrl, permission)) return@coroutineScope null
                jobs.getOrPut(bookUrl) { mutableSetOf() }.add(job)
            }
            try {
                coroutineContext.ensureActive()
                block()
            } finally {
                synchronized(lock) {
                    val active = jobs[bookUrl]
                    if (active != null && active.remove(job) && active.isEmpty()) jobs.remove(bookUrl)
                }
            }
        }

    /** 角色模型的实际接收方改变后，所有旧接收方的任务失效。 */
    fun cancelAll() = synchronized(lock) {
        val previous = jobs.values.flatten()
        jobs.clear()
        previous.forEach { it.cancel() }
    }
}
