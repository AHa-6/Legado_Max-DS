package io.legado.app.help.ai

import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

/**
 * 分角色配置仓库。
 *
 * 仍用 SharedPreferences 存 JSON（一本书一段），不建表：理由与 [AiConfigStore] 相同——
 * 这些数据没有查询需求，键就是 bookUrl 的哈希，读写都是整段进出。
 * 一本书的配置通常小于 8KB（几十个角色 + 几个音色），比一行数据库记录还小。
 */
object TtsCastStore {

    /** 内存缓存：书 URL → 配置。避免朗读时反复解析 JSON。 */
    private val cache = mutableMapOf<String, TtsCastConfig>()

    private fun prefKey(bookUrl: String): String = PreferKey.ttsCastPrefix + bookUrl.hashCode()

    @Synchronized
    fun get(bookUrl: String): TtsCastConfig {
        if (bookUrl.isBlank()) return TtsCastConfig()
        cache[bookUrl]?.let { return it }
        val json = appCtx.getPrefString(prefKey(bookUrl))
        val config = if (json.isNullOrBlank()) {
            TtsCastConfig()
        } else {
            GSON.fromJsonObject<TtsCastConfig>(json).getOrNull() ?: TtsCastConfig()
        }
        cache[bookUrl] = config
        return config
    }

    @Synchronized
    fun save(bookUrl: String, config: TtsCastConfig) {
        if (bookUrl.isBlank()) return
        cache[bookUrl] = config
        appCtx.putPrefString(prefKey(bookUrl), GSON.toJson(config))
    }

    /**
     * 合并一批新识别出的角色到已有配置。
     *
     * 保留用户已设置的音色与别名：AI 每章都会重新抽角色，
     * 如果直接覆盖，用户手动配好的音色会被立刻抹掉。
     */
    @Synchronized
    fun mergeSpeakers(bookUrl: String, incoming: List<TtsCastSpeaker>): TtsCastConfig {
        val current = get(bookUrl)
        if (incoming.isEmpty()) return current
        val merged = current.speakers.toMutableList()
        incoming.forEach { speaker ->
            val index = merged.indexOfFirst { it.name == speaker.name }
            if (index < 0) {
                merged.add(speaker)
            } else {
                val old = merged[index]
                merged[index] = old.copy(
                    // 用户已设的音色优先；别名取并集；性别以新证据为准（AI 后续看到更多上下文）
                    kind = if (speaker.kind == TtsSpeakerKind.UNKNOWN) old.kind else speaker.kind,
                    aliases = (old.aliases + speaker.aliases).distinct(),
                    occurrenceCount = old.occurrenceCount + speaker.occurrenceCount,
                )
            }
        }
        val next = current.copy(
            speakers = merged.sortedByDescending { it.occurrenceCount },
        )
        save(bookUrl, next)
        return next
    }

    /** 手工修正姓名或别名时保留音色；旧姓名成为别名以兼容已有对白归因。 */
    @Synchronized
    fun editSpeaker(bookUrl: String, oldName: String?, name: String, aliases: List<String>): TtsCastConfig {
        val cleanName = name.trim()
        require(cleanName.isNotBlank()) { "角色名称不能为空" }
        val current = get(bookUrl)
        require(current.speakers.none { it.name == cleanName && it.name != oldName }) { "角色名称已存在" }
        val previous = current.speakers.firstOrNull { it.name == oldName }
        val nextSpeaker = (previous ?: TtsCastSpeaker(name = cleanName)).copy(
            name = cleanName,
            aliases = (aliases + listOfNotNull(oldName?.takeIf { it != cleanName }))
                .map { it.trim() }.filter { it.isNotBlank() && it != cleanName }.distinct(),
        )
        val next = current.copy(speakers = if (previous == null) current.speakers + nextSpeaker
            else current.speakers.map { if (it.name == oldName) nextSpeaker else it })
        save(bookUrl, next)
        return next
    }

    @Synchronized
    fun setSpeakerVoice(bookUrl: String, speakerName: String, voiceId: String): TtsCastConfig {
        val current = get(bookUrl)
        val next = current.copy(
            speakers = current.speakers.map {
                if (it.name == speakerName) it.copy(voiceId = voiceId) else it
            },
        )
        save(bookUrl, next)
        return next
    }

    @Synchronized
    fun setEnabled(bookUrl: String, enabled: Boolean): TtsCastConfig {
        val next = get(bookUrl).copy(enabled = enabled)
        save(bookUrl, next)
        return next
    }

    /**
     * 设置某一类（旁白/男/女/未知）的兜底音色。
     *
     * 兜底音色是「用户只配了男女、没逐个配角色」时的第二道防线，
     * 所以它必须能独立设置，不能靠给每个角色挨个填。
     */
    @Synchronized
    fun setFallbackVoice(bookUrl: String, kind: TtsSpeakerKind, voiceId: String): TtsCastConfig {
        val current = get(bookUrl)
        val next = when (kind) {
            TtsSpeakerKind.NARRATOR -> current.copy(narratorVoiceId = voiceId)
            TtsSpeakerKind.MALE -> current.copy(maleVoiceId = voiceId)
            TtsSpeakerKind.FEMALE -> current.copy(femaleVoiceId = voiceId)
            TtsSpeakerKind.UNKNOWN -> current.copy(unknownVoiceId = voiceId)
        }
        save(bookUrl, next)
        return next
    }

    /**
     * 删掉一个角色。
     *
     * AI 会认错人（把「少年」当成人名、把两个人合成一个），
     * 用户得能手动清理，否则错的名字会永久留在名册里干扰归因。
     */
    @Synchronized
    fun removeSpeaker(bookUrl: String, speakerName: String): TtsCastConfig {
        val current = get(bookUrl)
        val next = current.copy(speakers = current.speakers.filterNot { it.name == speakerName })
        save(bookUrl, next)
        return next
    }

    /**
     * 手动改一个角色的类型（男女）。
     *
     * AI 判错性别的概率不低（尤其配角），而性别直接决定用哪条兜底音色，
     * 所以必须给用户一个改回来的入口。
     */
    @Synchronized
    fun setSpeakerKind(
        bookUrl: String,
        speakerName: String,
        kind: TtsSpeakerKind,
    ): TtsCastConfig {
        val current = get(bookUrl)
        val next = current.copy(
            speakers = current.speakers.map {
                if (it.name == speakerName) it.copy(kind = kind) else it
            },
        )
        save(bookUrl, next)
        return next
    }

    @Synchronized
    fun clear(bookUrl: String) {
        cache.remove(bookUrl)
        appCtx.putPrefString(prefKey(bookUrl), "")
    }

    /** 标记分析进度时重新读取最新配置，保留分析期间的手动音色修改。 */
    @Synchronized
    fun markChapterAnalyzed(bookUrl: String, chapterIndex: Int): TtsCastConfig {
        val next = get(bookUrl).withChapterAnalyzed(chapterIndex)
        save(bookUrl, next)
        return next
    }

    /** 备份恢复后清空内存缓存。 */
    @Synchronized
    fun invalidate() {
        cache.clear()
    }
}
