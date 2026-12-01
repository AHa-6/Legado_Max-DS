package io.legado.app.help.ai

import com.google.gson.annotations.SerializedName
import io.legado.app.constant.AppLog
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

/**
 * AI 对话会话（F1 对话层的数据与逻辑核心）。
 *
 * ## 为什么对话历史不进数据库
 *
 * 蝶书的 `AppDatabase` 每加一张表都要动迁移与 schema 导出，而对话历史是**纯 App 私有、
 * 可丢弃**的数据：用户不会因为换了设备就抱怨聊天记录没了，也不会做跨设备同步。
 * 放进 SharedPreferences（按 `sessionId` 分键，索引单独存）足够，而且失败面小得多。
 *
 * 什么时候该升级成 Room：当对话要支持搜索、按书/按章节关联、或导出时。那时
 * [ChatSession] 已经是干净的数据类，迁移成本可控。
 *
 * ## 上下文裁剪
 *
 * LLM 的上下文是有限资源。这里用最朴素也最可预测的策略：**保留 system + 最近 N 轮**。
 * 不做摘要压缩（那要再调一次模型，延迟与费用都翻倍），也不做 token 精确计数
 * （不同模型的分词器不同，估算反而误导）。超出就从头丢，丢到装得下为止。
 *
 * 这个取舍的代价是：很早之前提过的内容会被忘掉。对「问这段剧情」「这段话什么意思」
 * 这类即时问答完全够用；要做长期记忆属于 Agent 范畴，不在这一层。
 */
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
) {
    companion object {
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
        GSON.fromJsonArray<String>(appCtx.getPrefString(PREF_INDEX)).getOrDefault(emptyList())

    private fun writeIndex(ids: List<String>) {
        appCtx.putPrefString(PREF_INDEX, GSON.toJson(ids.take(MAX_SESSIONS)))
    }

    /** 全部会话，最近的在前。 */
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
    fun latestSession(): ChatSession? = readIndex().firstOrNull()?.let { load(it) }

    fun load(sessionId: String): ChatSession? {
        val json = appCtx.getPrefString("$PREF_SESSION_PREFIX$sessionId") ?: return null
        return GSON.fromJsonObject<ChatSession>(json).getOrNull()
    }

    fun save(session: ChatSession) {
        val stamped = session.copy(updatedAt = System.currentTimeMillis())
        appCtx.putPrefString("$PREF_SESSION_PREFIX${session.id}", GSON.toJson(stamped))
        val index = readIndex().toMutableList()
        index.remove(session.id)
        index.add(0, session.id)
        writeIndex(index)
    }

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
    fun clearAll() {
        readIndex().forEach { appCtx.putPrefString("$PREF_SESSION_PREFIX$it", "") }
        writeIndex(emptyList())
    }
}

/**
 * 对话编排：发消息、拿回答、维护历史。
 *
 * 与 [AiChatService] 的分工：这一层管「聊什么、记得多少」，下层只管「发出去、拿回来」。
 * 把它单独拎出来而不是塞进 ViewModel，是因为「读页面选中文字提问」也需要同一套编排，
 * 那时没有 ViewModel。
 */
object ChatEngine {

    /** 送给模型的最大历史轮数（一问一答算一轮）。 */
    private const val MAX_HISTORY_ROUNDS = 8

    /** 单次回答的字数上限，防止模型输出过长把界面撑爆。 */
    private const val MAX_OUTPUT_TOKENS = 2048

    data class Reply(
        val session: ChatSession,
        val answer: String,
        val error: String? = null,
    )

    /**
     * 发一条消息并返回新会话。
     *
     * 失败时不抛异常而是把错误塞进 [Reply.error] 并把一条 `error = true` 的消息写进历史。
     * 这样做的理由：对话界面里「失败」本身也是一条要显示给用户的信息，
     * 用异常表达会迫使 UI 在 catch 里重复一遍「追加消息」的逻辑。
     *
     * @param sysPrompt 系统提示词，用于给对话设定角色（例如「你是阅读助手」）
     * @param context 额外上下文（例如当前书的书名、选中的原文）
     */
    suspend fun send(
        session: ChatSession,
        userText: String,
        ref: AiModelRef,
        sysPrompt: String? = null,
        context: String? = null,
    ): Reply {
        val trimmed = userText.trim()
        if (trimmed.isEmpty()) return Reply(session, "", "消息为空")

        val withUser = session.copy(
            messages = session.messages + ChatMessage(ChatMessage.ROLE_USER, trimmed),
        )

        val messages = buildMessages(withUser, sysPrompt, context)
        return try {
            val result = AiChatService.generateText(
                ref = ref,
                messages = messages,
                maxTokens = MAX_OUTPUT_TOKENS,
                temperature = 0.7f,
            )
            val answer = result.content.trim()
            if (answer.isEmpty()) {
                val errored = withUser.copy(
                    messages = withUser.messages + ChatMessage(
                        ChatMessage.ROLE_ASSISTANT,
                        "模型返回了空内容",
                        error = true,
                    ),
                )
                ChatStore.save(errored)
                Reply(errored, "", "模型返回了空内容")
            } else {
                val done = withUser.copy(
                    messages = withUser.messages + ChatMessage(
                        ChatMessage.ROLE_ASSISTANT,
                        answer,
                    ),
                )
                ChatStore.save(done)
                Reply(done, answer)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            val message = (e as? AiChatException)?.message
                ?: e.message
                ?: e.javaClass.simpleName
            AppLog.put("AI 对话失败", e)
            val errored = withUser.copy(
                messages = withUser.messages + ChatMessage(
                    ChatMessage.ROLE_ASSISTANT,
                    message,
                    error = true,
                ),
            )
            ChatStore.save(errored)
            Reply(errored, "", message)
        }
    }

    /**
     * 组装发给模型的消息列表。
     *
     * 顺序固定为：system → （书本上下文）→ 最近 N 轮。
     * 上下文也放在 system 里而不是单独一条 user：很多模型对「多条 system」的处理不一致，
     * 而紧跟 system 的伪 user 消息又容易被当成真实提问。
     */
    internal fun buildMessages(
        session: ChatSession,
        sysPrompt: String?,
        context: String?,
    ): List<AiMessage> {
        val out = mutableListOf<AiMessage>()
        val system = buildString {
            append(sysPrompt?.takeIf { it.isNotBlank() } ?: DEFAULT_SYSTEM_PROMPT)
            if (!context.isNullOrBlank()) {
                append("\n\n【当前上下文】\n")
                append(context.trim())
            }
        }
        out.add(AiMessage(AiMessage.Role.SYSTEM, system))

        // 只取最近 N 轮；再从末尾往前收集，保证「刚刚说的话」一定在里面
        val recent = session.messages
            .filter { it.role != ChatMessage.ROLE_SYSTEM && !it.error }
            .takeLast(MAX_HISTORY_ROUNDS * 2)
        recent.forEach { msg ->
            val role = if (msg.role == ChatMessage.ROLE_ASSISTANT) {
                AiMessage.Role.ASSISTANT
            } else {
                AiMessage.Role.USER
            }
            out.add(AiMessage(role, msg.content))
        }
        return out
    }

    /** 默认系统提示词。刻意简短：角色设定留给调用方按场景覆盖。 */
    const val DEFAULT_SYSTEM_PROMPT =
        "你是一个阅读助手，帮助用户理解小说内容。回答简洁准确，直接给结论，" +
            "不要复述用户的问题，不要输出思考过程。"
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
        val providers = AiConfigStore.providers
        // 1) 用户显式指定的对话模型
        val boundJson = appCtx.getPrefString(PREF_CHAT_MODEL)
        if (!boundJson.isNullOrBlank()) {
            val ref = GSON.fromJsonObject<AiModelRef>(boundJson)
                .getOrNull()
            if (ref != null && ref.isConfigured) {
                val provider = AiConfigStore.provider(ref.providerId)
                val model: AiModelConfig? = provider?.model(ref.modelId)
                if (provider != null && model != null) return ref
            }
        }
        // 2) 没配置就用第一个可用供应商的第一个模型
        val provider: AiProviderConfig? = providers.firstOrNull {
            it.baseUrl.isNotBlank() && it.models.isNotEmpty()
        }
        if (provider != null) {
            val model = provider.models.first()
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