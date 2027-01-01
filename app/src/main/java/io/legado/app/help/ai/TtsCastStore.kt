package io.legado.app.help.ai

import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsCastSpeakerMatch
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.domain.model.TtsBookVoicePolicy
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
object TtsCastStore : TtsCastConfigStore(
    readConfig = { bookUrl ->
        val json = appCtx.getPrefString(prefKey(bookUrl))
        if (json.isNullOrBlank()) TtsCastConfig()
        else GSON.fromJsonObject<TtsCastConfig>(json).getOrNull() ?: TtsCastConfig()
    },
    writeConfig = { bookUrl, config ->
        appCtx.putPrefString(prefKey(bookUrl), GSON.toJson(config))
    },
)

private fun prefKey(bookUrl: String): String = PreferKey.ttsCastPrefix + bookUrl.hashCode()

/** 仅内存快照，不增加 TtsCastConfig 的 JSON 字段。 */
internal data class TtsCastVoiceSnapshot(val config: TtsCastConfig, val revision: Long)
internal data class TtsCastVoiceChange(
    val snapshot: TtsCastVoiceSnapshot,
    val engineKey: String,
    val previousVoiceId: String,
)
internal data class TtsCastSpeakerMergeUndo(
    val expectedRevision: Long,
    val source: TtsCastSpeaker,
    val targetBefore: TtsCastSpeaker,
    val mergedTarget: TtsCastSpeaker,
    val sourceIndex: Int,
    val targetIndex: Int,
)
internal data class TtsCastSpeakerMergeChange(val config: TtsCastConfig, val undo: TtsCastSpeakerMergeUndo)

/**
 * Store 的同步核心；生产单例与内存测试共用同一实现，持久化边界仅由构造参数提供。
 *
 * 锁始终是实际 Store 实例：TtsCastStore 的引擎切换与这里的 compare-and-set
 * 使用同一 monitor。分析取消修订和换声撤销修订分开，AI 连续分批合并不会自我失效。
 */
open class TtsCastConfigStore internal constructor(
    private val readConfig: (String) -> TtsCastConfig,
    private val writeConfig: (String, TtsCastConfig) -> Unit,
) {

    /** 内存缓存：书 URL → 配置。避免朗读时反复解析 JSON。 */
    private val cache = mutableMapOf<String, TtsCastConfig>()
    private val revisions = mutableMapOf<String, Long>()
    private val voiceRevisions = mutableMapOf<String, Long>()

    private fun voiceEdited(bookUrl: String) {
        voiceRevisions[bookUrl] = (voiceRevisions[bookUrl] ?: 0L) + 1
    }

    private fun edited(bookUrl: String) { revisions[bookUrl] = (revisions[bookUrl] ?: 0) + 1 }

    @Synchronized
    internal fun analysisSnapshot(bookUrl: String) = TtsCastAnalysisSnapshot(get(bookUrl), revisions[bookUrl] ?: 0)

    @Synchronized
    internal fun isAnalysisCurrent(bookUrl: String, revision: Long): Boolean = (revisions[bookUrl] ?: 0) == revision

    @Synchronized
    internal fun mergeAnalysisSpeakers(bookUrl: String, revision: Long, incoming: List<TtsCastSpeaker>): TtsCastConfig? =
        if (isAnalysisCurrent(bookUrl, revision)) mergeSpeakers(bookUrl, incoming) else null

    @Synchronized
    fun get(bookUrl: String): TtsCastConfig {
        if (bookUrl.isBlank()) return TtsCastConfig()
        cache[bookUrl]?.let { return it }
        val config = readConfig(bookUrl)
        cache[bookUrl] = config
        return config
    }

    @Synchronized
    fun save(bookUrl: String, config: TtsCastConfig) {
        if (bookUrl.isBlank()) return
        // 先完成持久化边界，失败不能污染缓存或发出成功换声凭据。
        writeConfig(bookUrl, config)
        cache[bookUrl] = config
        voiceEdited(bookUrl)
    }

    @Synchronized
    internal fun voiceSnapshot(bookUrl: String): TtsCastVoiceSnapshot =
        TtsCastVoiceSnapshot(get(bookUrl), voiceRevisions.getOrPut(bookUrl) { 0L })

    /** 在同一锁内捕获真实旧音色、引擎与保存后的修订，供调用方构造撤销凭据。 */
    @Synchronized
    internal fun changeVoiceWithUndo(
        bookUrl: String,
        speakerName: String?,
        kind: TtsSpeakerKind?,
        voiceId: String,
        currentEngineKey: () -> String,
    ): TtsCastVoiceChange {
        require(bookUrl.isNotBlank()) { "书籍标识不能为空" }
        requireVoiceTarget(speakerName, kind)
        val current = get(bookUrl)
        val previous = requireNotNull(current.voiceAt(speakerName, kind)) { "角色已变更，请刷新后重试" }
        val engineKey = currentEngineKey()
        save(bookUrl, current.withVoice(speakerName, kind, voiceId))
        edited(bookUrl)
        return TtsCastVoiceChange(voiceSnapshot(bookUrl), engineKey, previous)
    }

    /**
     * 单人覆盖只属于指定实际引擎。路由与目录校验均在 Store 锁内，失败不保存。
     * validateVoice 由 Repository 提供真实引擎目录；内存测试可只验证存储原子性。
     */
    @Synchronized
    internal fun changeSingleVoiceWithUndo(
        bookUrl: String,
        engineKey: String,
        voiceId: String,
        currentEngineKey: () -> String,
    ): TtsCastVoiceChange = changeSingleVoiceWithUndo(bookUrl, engineKey, voiceId, currentEngineKey) { _, _ -> }

    @Synchronized
    internal fun changeSingleVoiceWithUndo(
        bookUrl: String,
        engineKey: String,
        voiceId: String,
        currentEngineKey: () -> String,
        validateVoice: (String, String) -> Unit,
    ): TtsCastVoiceChange {
        require(bookUrl.isNotBlank()) { "书籍标识不能为空" }
        require(TtsBookVoicePolicy.supportsEngine(engineKey)) { "当前引擎不支持本书声音" }
        check(currentEngineKey() == engineKey) { "引擎已更新，请刷新后重试" }
        validateVoice(engineKey, voiceId)
        val current = get(bookUrl)
        val previous = current.singleVoiceId(engineKey)
        save(bookUrl, current.withSingleVoice(engineKey, voiceId))
        edited(bookUrl)
        return TtsCastVoiceChange(voiceSnapshot(bookUrl), engineKey, previous)
    }

    /** 与 CAST 共用书级 voiceRevision 和 monitor；只恢复该实际引擎的覆盖。 */
    @Synchronized
    internal fun restoreSingleVoiceIfCurrent(
        bookUrl: String,
        expectedRevision: Long,
        expectedEngineKey: String,
        expectedVoiceId: String,
        previousVoiceId: String,
        currentEngineKey: () -> String,
    ): TtsCastVoiceSnapshot? {
        require(bookUrl.isNotBlank()) { "书籍标识不能为空" }
        if (!TtsBookVoicePolicy.supportsEngine(expectedEngineKey)) return null
        if ((voiceRevisions[bookUrl] ?: 0L) != expectedRevision) return null
        if (currentEngineKey() != expectedEngineKey) return null
        val current = get(bookUrl)
        if (current.singleVoiceId(expectedEngineKey) != expectedVoiceId) return null
        save(bookUrl, current.withSingleVoice(expectedEngineKey, previousVoiceId))
        edited(bookUrl)
        return voiceSnapshot(bookUrl)
    }

    /**
     * 原子检查书级修订、当前引擎与目标音色，只恢复该字段，不回写旧配置快照。
     *
     * currentEngineKey 必须在锁内读取真实路由，不能传 Repository 在锁外预读的值。
     * 同书任何后续保存（包括 AI 合并、分析进度）均保守拒绝，不声称目标细粒度。
     */
    @Synchronized
    internal fun restoreVoiceIfCurrent(
        bookUrl: String,
        expectedRevision: Long,
        expectedEngineKey: String,
        expectedVoiceId: String,
        previousVoiceId: String,
        speakerName: String?,
        kind: TtsSpeakerKind?,
        currentEngineKey: () -> String,
    ): TtsCastVoiceSnapshot? {
        require(bookUrl.isNotBlank()) { "书籍标识不能为空" }
        requireVoiceTarget(speakerName, kind)
        if ((voiceRevisions[bookUrl] ?: 0L) != expectedRevision) return null
        if (currentEngineKey() != expectedEngineKey) return null
        val current = get(bookUrl)
        if (current.voiceAt(speakerName, kind) != expectedVoiceId) return null
        save(bookUrl, current.withVoice(speakerName, kind, previousVoiceId))
        edited(bookUrl)
        return voiceSnapshot(bookUrl)
    }

    /** 引擎切换在同一 monitor 内调用；null 失效所有已观察书籍，包含切走后再切回。 */
    @Synchronized
    internal fun invalidateVoiceUndo(bookUrl: String?) {
        if (bookUrl == null) voiceRevisions.keys.toList().forEach(::voiceEdited)
        else if (bookUrl.isNotBlank()) voiceEdited(bookUrl)
    }

    private fun requireVoiceTarget(speakerName: String?, kind: TtsSpeakerKind?) {
        require((speakerName != null) != (kind != null)) { "换声目标必须是角色或兜底类型之一" }
    }

    private fun TtsCastConfig.voiceAt(speakerName: String?, kind: TtsSpeakerKind?): String? =
        if (speakerName != null) speakers.singleOrNull { it.name == speakerName }?.voiceId
        else fallbackVoice(requireNotNull(kind))

    private fun TtsCastConfig.withVoice(speakerName: String?, kind: TtsSpeakerKind?, voiceId: String): TtsCastConfig =
        if (speakerName != null) {
            require(speakers.count { it.name == speakerName } == 1) { "角色已变更，请刷新后重试" }
            copy(speakers = speakers.map {
                if (it.name == speakerName) it.copy(voiceId = voiceId) else it
            })
        } else when (requireNotNull(kind)) {
            TtsSpeakerKind.NARRATOR -> copy(narratorVoiceId = voiceId)
            TtsSpeakerKind.MALE -> copy(maleVoiceId = voiceId)
            TtsSpeakerKind.FEMALE -> copy(femaleVoiceId = voiceId)
            TtsSpeakerKind.UNKNOWN -> copy(unknownVoiceId = voiceId)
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
        val next = current.mergeAiSpeakers(incoming)
        save(bookUrl, next)
        return next
    }

    /**
     * 合并本地规则识别出的角色。
     *
     * 本地入口可以重复执行，不能像 AI 批次那样每次把同一章的出现次数继续相加。
     * 已有角色保留人工音色、别名和人工性别；只有原来未知的性别才接受本地规则的提示。
     */
    @Synchronized
    fun mergeLocalSpeakers(bookUrl: String, incoming: List<TtsCastSpeaker>): TtsCastConfig {
        if (incoming.isEmpty()) return get(bookUrl)
        val current = get(bookUrl)
        val merged = current.speakers.toMutableList()
        var changed = false
        incoming.forEach { candidate ->
            val index = when (val match = TtsCastConfig(speakers = merged).resolveSpeaker(candidate.name)) {
                is TtsCastSpeakerMatch.Unique -> merged.indexOfFirst { it.name == match.speaker.name }
                TtsCastSpeakerMatch.Ambiguous -> return@forEach
                TtsCastSpeakerMatch.None -> -1
            }
            if (index < 0) {
                merged += candidate.copy(voiceId = "", kindManuallySet = false)
                changed = true
                return@forEach
            }
            val old = merged[index]
            val guessedKind = if (!old.kindManuallySet && old.kind == TtsSpeakerKind.UNKNOWN &&
                candidate.kind != TtsSpeakerKind.UNKNOWN
            ) candidate.kind else old.kind
            val next = old.copy(
                kind = guessedKind,
                aliases = (old.aliases + candidate.aliases).distinct().filter { it != old.name },
                occurrenceCount = maxOf(old.occurrenceCount, candidate.occurrenceCount),
            )
            if (next != old) {
                merged[index] = next
                changed = true
            }
        }
        if (!changed) return current
        val next = current.copy(speakers = merged.sortedByDescending { it.occurrenceCount })
        save(bookUrl, next)
        // 持久化成功才让正在进行的 AI 分析放弃旧快照，避免迟到结果回写。
        edited(bookUrl)
        return next
    }

    /** 手工修正姓名或别名时保留音色；旧姓名成为别名以兼容已有对白归因。 */
    @Synchronized
    fun editSpeaker(bookUrl: String, oldName: String?, name: String, aliases: List<String>): TtsCastConfig {
        edited(bookUrl)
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

    /** 将同书来源角色并入目标角色；冲突先拒绝，成功后旧姓名通过别名继续解析。 */
    @Synchronized
    fun mergeSpeaker(bookUrl: String, sourceName: String, targetName: String): TtsCastConfig =
        mergeSpeakerWithUndo(bookUrl, sourceName, targetName).config

    /** 与合并同锁捕获恢复快照；修订用于拒绝覆盖后续编辑。 */
    @Synchronized
    internal fun mergeSpeakerWithUndo(
        bookUrl: String,
        sourceName: String,
        targetName: String,
    ): TtsCastSpeakerMergeChange {
        require(bookUrl.isNotBlank()) { "书籍标识不能为空" }
        require(sourceName.isNotBlank() && targetName.isNotBlank()) { "角色名称不能为空" }
        require(sourceName != targetName) { "来源角色与目标角色不能相同" }
        val current = get(bookUrl)
        val sourceIndex = current.speakers.indexOfFirst { it.name == sourceName }
        val targetIndex = current.speakers.indexOfFirst { it.name == targetName }
        val source = current.speakers.singleOrNull { it.name == sourceName }
            ?: throw IllegalArgumentException("来源角色不存在或不唯一")
        val target = current.speakers.singleOrNull { it.name == targetName }
            ?: throw IllegalArgumentException("目标角色不存在或不唯一")

        val transferredAliases = (listOf(source.name) + source.aliases)
            .filter { it.isNotBlank() && it != target.name }
            .distinct()
        val otherSpeakers = current.speakers.filter { it.name != source.name && it.name != target.name }
        require(transferredAliases.none { alias ->
            otherSpeakers.any { it.name == alias || alias in it.aliases }
        }) { "来源角色名称或别名与其他角色冲突" }
        require(source.voiceId.isBlank() || target.voiceId.isBlank() || source.voiceId == target.voiceId) {
            "角色固定音色冲突，无法合并"
        }
        require(!source.kindManuallySet || !target.kindManuallySet || source.kind == target.kind) {
            "角色手动类型冲突，无法合并"
        }

        val mergedTarget = target.copy(
            aliases = (target.aliases + transferredAliases).distinct().filter { it != target.name },
            kind = when {
                target.kindManuallySet -> target.kind
                source.kindManuallySet -> source.kind
                target.kind != TtsSpeakerKind.UNKNOWN -> target.kind
                else -> source.kind
            },
            voiceId = target.voiceId.takeIf { it.isNotBlank() } ?: source.voiceId,
            occurrenceCount = (target.occurrenceCount.toLong() + source.occurrenceCount)
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
            kindManuallySet = target.kindManuallySet || source.kindManuallySet,
        )
        val next = current.copy(speakers = current.speakers.mapNotNull { speaker ->
            when (speaker.name) {
                source.name -> null
                target.name -> mergedTarget
                else -> speaker
            }
        })
        save(bookUrl, next)
        // 成功后使正在进行的分析放弃旧名册；冲突路径不会更改修订或持久化。
        edited(bookUrl)
        return TtsCastSpeakerMergeChange(
            config = next,
            undo = TtsCastSpeakerMergeUndo(
                expectedRevision = voiceRevisions[bookUrl] ?: 0L,
                source = source,
                targetBefore = target,
                mergedTarget = mergedTarget,
                sourceIndex = sourceIndex,
                targetIndex = targetIndex,
            ),
        )
    }

    /** 仅当合并后没有其他保存时恢复原角色与排序；否则不覆盖新修改。 */
    @Synchronized
    internal fun restoreSpeakerMergeIfCurrent(
        bookUrl: String,
        undo: TtsCastSpeakerMergeUndo,
    ): TtsCastConfig? {
        require(bookUrl.isNotBlank()) { "书籍标识不能为空" }
        if ((voiceRevisions[bookUrl] ?: 0L) != undo.expectedRevision) return null
        val current = get(bookUrl)
        if (undo.source.name == undo.targetBefore.name || undo.mergedTarget.name != undo.targetBefore.name) return null
        if (undo.sourceIndex == undo.targetIndex ||
            undo.sourceIndex !in 0..current.speakers.size || undo.targetIndex !in 0..current.speakers.size
        ) return null
        if (current.speakers.any { it.name == undo.source.name }) return null
        if (current.speakers.singleOrNull { it.name == undo.mergedTarget.name } != undo.mergedTarget) return null

        val restoredSpeakers = current.speakers.filterNot { it.name == undo.mergedTarget.name }.toMutableList()
        listOf(
            undo.sourceIndex to undo.source,
            undo.targetIndex to undo.targetBefore,
        ).sortedBy { it.first }.forEach { (index, speaker) ->
            restoredSpeakers.add(index, speaker)
        }
        val next = current.copy(speakers = restoredSpeakers)
        save(bookUrl, next)
        edited(bookUrl)
        return next
    }

    @Synchronized
    fun setSpeakerVoice(bookUrl: String, speakerName: String, voiceId: String): TtsCastConfig {
        edited(bookUrl)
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
        edited(bookUrl)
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
        edited(bookUrl)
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
        edited(bookUrl)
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
        edited(bookUrl)
        val current = get(bookUrl)
        val next = current.copy(
            speakers = current.speakers.map {
                if (it.name == speakerName) it.copy(kind = kind, kindManuallySet = true) else it
            },
        )
        save(bookUrl, next)
        return next
    }

    @Synchronized
    fun clear(bookUrl: String) {
        edited(bookUrl)
        // 清空人物不是清空本书单人声音；二者在同一 JSON 中独立拥有字段。
        save(bookUrl, TtsCastConfig(attributionRevision = java.util.UUID.randomUUID().toString(),
            singleVoiceIds = get(bookUrl).singleVoiceIds))
    }

    @Synchronized
    internal fun markAnalysisComplete(bookUrl: String, revision: Long, chapterIndex: Int): TtsCastConfig? =
        if (isAnalysisCurrent(bookUrl, revision)) markChapterAnalyzed(bookUrl, chapterIndex) else null

    /** 标记分析进度时重新读取最新配置，保留分析期间的手动音色修改。 */
    @Synchronized
    fun markChapterAnalyzed(bookUrl: String, chapterIndex: Int): TtsCastConfig {
        val current = get(bookUrl)
        // 重分析同一章时没有配置变更，不做空保存使仍有效的书级撤销凭据失效。
        if (current.isChapterAnalyzed(chapterIndex)) return current
        val next = current.withChapterAnalyzed(chapterIndex)
        save(bookUrl, next)
        return next
    }

    /** 备份恢复后清空内存缓存。 */
    @Synchronized
    fun invalidate() {
        cache.keys.toList().forEach(::edited)
        voiceRevisions.keys.toList().forEach(::voiceEdited)
        cache.clear()
    }
}
