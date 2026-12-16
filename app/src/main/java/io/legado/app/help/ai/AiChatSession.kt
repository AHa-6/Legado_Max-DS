package io.legado.app.help.ai

import com.google.gson.annotations.SerializedName
import io.legado.app.data.entities.ai.AiModelConfig
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.AiProviderConfig
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx
import java.util.UUID

/** 兼容原有偏好 JSON 的对话消息；状态为空表示历史版本的完整消息。 */
data class ChatMessage(
    @SerializedName("role")
    val role: String,
    @SerializedName("content")
    val content: String,
    @SerializedName("time")
    val time: Long = System.currentTimeMillis(),
    /** 出错时的标记，UI 用它把气泡显示成错误样式而不是普通回答 */
    @SerializedName("error")
    val error: Boolean = false,
    @SerializedName("id") val id: String? = null,
    @SerializedName("state") val state: String? = null,
    @SerializedName("failureMessage") val failureMessage: String? = null,
) {
    val incomplete: Boolean get() = state == STATE_PENDING || state == STATE_INTERRUPTED || state == STATE_FAILED

    companion object {
        const val STATE_PENDING = "pending"
        const val STATE_COMPLETE = "complete"
        const val STATE_INTERRUPTED = "interrupted"
        const val STATE_FAILED = "failed"
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_SYSTEM = "system"
    }
}

/** 一次对话会话。 */
data class ChatSession(
    @SerializedName("id")
    val id: String,
    @SerializedName("title")
    val title: String,
    @SerializedName("messages")
    val messages: List<ChatMessage> = emptyList(),
    @SerializedName("createdAt")
    val createdAt: Long = System.currentTimeMillis(),
    @SerializedName("updatedAt")
    val updatedAt: Long = System.currentTimeMillis(),
    @SerializedName("context") val context: String? = null,
    @SerializedName("includeContext") val includeContext: Boolean? = true,
) {
    val isEmpty: Boolean get() = messages.isEmpty()

    /** 取会话里第一条用户消息的前若干字作为标题 —— 让用户在列表里认得出这是哪次对话。 */
    fun derivedTitle(maxChars: Int = 20): String {
        if (title.isNotBlank()) return title
        val first = messages.firstOrNull { it.role == ChatMessage.ROLE_USER } ?: return "新对话"
        return first.content.replace('\n', ' ').take(maxChars)
    }
}

object ChatStore {

    private const val PREF_INDEX = "aiChatSessionIndex"
    private const val PREF_SESSION_PREFIX = "aiChatSession_"
    private const val MAX_SESSIONS = 50

    /** 会话索引（最近的在前）。 */
    private fun readIndex(): List<String> =
        GSON.fromJsonArray<String?>(appCtx.getPrefString(PREF_INDEX)).getOrNull().orEmpty()
            .filterNotNull().filter(String::isNotBlank).distinct()

    private fun writeIndex(ids: List<String>) {
        appCtx.putPrefString(PREF_INDEX, GSON.toJson(ids.take(MAX_SESSIONS)))
    }

    /** 全部会话，最近的在前。 */
    @Synchronized
    fun sessions(): List<ChatSession> {
        return readIndex().mapNotNull { load(it) }
    }

    /**
     * 最近一次会话。
     *
     * 单独开一个方法而不是 `sessions().firstOrNull()`：索引里可能有已被删除
     * 或反序列化失败的 id（`load` 返回 null），`sessions()` 会全部解码一遍。
     * 对话页首帧只需要最近一条，没必要为它解析几十份历史。
     */
    @Synchronized
    fun latestSession(): ChatSession? = readIndex().firstNotNullOfOrNull { load(it) }

    @Synchronized
    fun load(sessionId: String): ChatSession? {
        val json = appCtx.getPrefString("$PREF_SESSION_PREFIX$sessionId") ?: return null
        return decodeSession(json, sessionId)
    }

    // Gson 可能绕过 Kotlin 构造默认值；先以 nullable 存储结构解码，再构造可信域对象。
    private data class StoredSession(
        val title: String? = null,
        val messages: List<StoredMessage?>? = null,
        val createdAt: Long? = null,
        val updatedAt: Long? = null,
        val context: String? = null,
        val includeContext: Boolean? = null,
    )

    private data class StoredMessage(
        val role: String? = null,
        val content: String? = null,
        val time: Long? = null,
        val error: Boolean = false,
        val id: String? = null,
        val state: String? = null,
        val failureMessage: String? = null,
    )

    internal fun decodeSession(json: String, sessionId: String): ChatSession? {
        val stored = GSON.fromJsonObject<StoredSession>(json).getOrNull() ?: return null
        val usedIds = mutableSetOf<String>()
        val messages = stored.messages.orEmpty().mapIndexedNotNull { index, raw ->
            val message = raw ?: return@mapIndexedNotNull null
            val role = message.role?.takeIf { it == ChatMessage.ROLE_USER ||
                it == ChatMessage.ROLE_ASSISTANT || it == ChatMessage.ROLE_SYSTEM }
                ?: return@mapIndexedNotNull null
            val content = message.content ?: return@mapIndexedNotNull null
            var id = message.id?.takeIf(String::isNotBlank) ?: "$sessionId:legacy:$index"
            var duplicate = 0
            while (!usedIds.add(id)) id = "$sessionId:legacy:$index:${duplicate++}"
            ChatMessage(role, content, message.time ?: 0, message.error, id,
                if (message.state == ChatMessage.STATE_PENDING) ChatMessage.STATE_INTERRUPTED else message.state,
                message.failureMessage)
        }
        return ChatSession(sessionId, stored.title.orEmpty(), messages,
            stored.createdAt ?: 0, stored.updatedAt ?: stored.createdAt ?: 0,
            stored.context, stored.includeContext != false)
    }

    @Synchronized
    fun save(session: ChatSession) {
        val stamped = session.copy(updatedAt = System.currentTimeMillis())
        appCtx.putPrefString("$PREF_SESSION_PREFIX${session.id}", GSON.toJson(stamped))
        val index = readIndex().toMutableList()
        index.remove(session.id)
        index.add(0, session.id)
        writeIndex(index)
    }

    /** 合并上下文选项时保留同一会话的最新消息，避免异步保存覆盖生成终态。 */
    @Synchronized
    fun saveContext(session: ChatSession) {
        val latest = load(session.id) ?: session
        save(latest.copy(context = session.context, includeContext = session.includeContext))
    }

    @Synchronized
    fun delete(sessionId: String) {
        appCtx.putPrefString("$PREF_SESSION_PREFIX$sessionId", "")
        val index = readIndex().toMutableList()
        index.remove(sessionId)
        writeIndex(index)
    }

    fun newSession(): ChatSession = ChatSession(
        id = UUID.randomUUID().toString(),
        title = "",
    )

    /** 清空全部对话（设置里的「清除聊天记录」）。 */
    @Synchronized
    fun clearAll() {
        readIndex().forEach { appCtx.putPrefString("$PREF_SESSION_PREFIX$it", "") }
        writeIndex(emptyList())
    }
}

/**
 * 选择对话用的模型。
 *
 * 与净化、分角色各自的绑定解耦：对话用一个专门的口子，
 * 这样用户可以「净化用便宜模型、对话用强模型」，互不干扰。
 * 没单独配置时退回当前默认模型，保证开箱可用。
 */
object ChatModelPicker {

    fun resolve(): AiModelRef {
        val providers = AiConfigStore.all()
        // 1) 用户显式指定的对话模型
        val boundJson = appCtx.getPrefString(PREF_CHAT_MODEL)
        if (!boundJson.isNullOrBlank()) {
            val ref = GSON.fromJsonObject<AiModelRef>(boundJson)
                .getOrNull()
            if (ref != null && ref.isConfigured) {
                val provider = AiConfigStore.provider(ref.providerId)
                val model: AiModelConfig? = provider?.model(ref.modelId)
                if (provider != null && model?.isUsable == true) return ref
            }
        }
        // 2) 没配置就用第一个可用供应商的第一个模型
        val provider: AiProviderConfig? = providers.firstOrNull {
            it.baseUrl.isNotBlank() && it.models.any(AiModelConfig::isUsable)
        }
        if (provider != null) {
            val model = provider.models.first(AiModelConfig::isUsable)
            return AiModelRef(provider.id, model.id)
        }
        return AiModelRef.NONE
    }

    fun bind(ref: AiModelRef) {
        appCtx.putPrefString(PREF_CHAT_MODEL, GSON.toJson(ref))
    }

    /** SharedPreferences 键名。与 PreferKey 里其它 ai* 键同风格，但不占 PreferKey。 */
    private const val PREF_CHAT_MODEL = "aiChatModel"
}