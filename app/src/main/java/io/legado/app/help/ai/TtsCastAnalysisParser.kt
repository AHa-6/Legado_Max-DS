package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsCastSpeakerMatch
import io.legado.app.data.entities.ai.TtsSpeakerKind

/** 校验模型行号与原文人名；纯 Gson 解析可在本地测试，无 Android JSON 依赖。 */
internal object TtsCastAnalysisParser {
    private val pronouns = setOf("我", "你", "他", "她", "它", "我们", "你们", "他们", "她们", "众人",
        "大家", "有人", "那人", "此人", "对方", "旁白", "未知", "不详", "无")
    private val gson = Gson()

    fun quoted(value: Any): String = gson.toJson(value)

    fun parse(raw: String, config: TtsCastConfig, questions: List<TtsCastQuestion>): TtsCastParsedAnalysis {
        val cleaned = AiChatService.stripReasoningBlocks(raw).trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        require(start >= 0 && end > start) { "Invalid role analysis format" }
        val element = try { JsonParser.parseString(cleaned.substring(start, end + 1)) }
            catch (_: Exception) { throw IllegalArgumentException("Invalid role analysis format") }
        require(element.isJsonObject) { "Invalid role analysis object" }
        val json = element.asJsonObject
        val speakerArray = json.get("speakers")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IllegalArgumentException("Missing speaker list")
        val lines = json.get("lines")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IllegalArgumentException("Missing line list")
        val candidates = mutableListOf<TtsCastSpeaker>()
        val declaredNames = mutableSetOf<String>()
        speakerArray.take(80).forEach { entry ->
            val item = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val name = item.text("name")?.trim().orEmpty()
            if (!validName(name) || (config.speaker(name) == null && questions.none { it.mentions(name) })) return@forEach
            if (!declaredNames.add(name)) return@forEach
            val aliases = item.get("aliases")?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
                .mapNotNull { alias -> alias.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.trim()?.takeIf { value -> validName(value) && value != name &&
                        questions.any { it.mentions(value) } } }.distinct()
            val kind = when (item.text("kind")?.lowercase()) {
                "male", "m", "男", "男性" -> TtsSpeakerKind.MALE
                "female", "f", "女", "女性" -> TtsSpeakerKind.FEMALE
                else -> guessKindFromName(name)
            }
            candidates += TtsCastSpeaker(name, aliases, kind, occurrenceCount = 1)
        }
        // 收齐正名后再审别名，先后顺序不能决定归属。已有称呼（含共享别名）保持原状。
        val aliasClaims = candidates.flatMap { it.aliases }.groupingBy { it }.eachCount()
        val speakers = candidates.map { candidate ->
            candidate.copy(aliases = candidate.aliases.filter {
                it !in declaredNames && aliasClaims[it] == 1 && config.resolveSpeaker(it) == TtsCastSpeakerMatch.None
            }.take(4))
        }
        val merged = config.mergeAiSpeakers(speakers)
        val byId = questions.associateBy { it.lineId }
        val entries = lines.mapNotNull { entry ->
            val line = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val number = line.get("i")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toDoubleOrNull() ?: return@mapNotNull null
            val id = number.toInt()
            if (!number.isFinite() || id.toDouble() != number || id !in byId) null else id to line
        }.groupBy({ it.first }, { it.second })
        val reviewed = mutableSetOf<TtsCastSegmentKey>()
        val assignments = mutableListOf<TtsCastLineAttribution>()
        for ((id, values) in entries) {
            if (values.size != 1) continue
            val question = byId.getValue(id)
            val line = values.single()
            if (line.has("speaker") && line.get("speaker").isJsonNull) {
                reviewed += question.key
                continue
            }
            val name = line.text("speaker")?.trim()?.takeUnless { it in pronouns } ?: continue
            val speaker = merged.matchSpeaker(name) ?: continue
            reviewed += question.key
            // 明确标签与建议冲突时只记已检查，不用本地猜测替模型作答或触发反复补查。
            val listener = question.addressee?.takeUnless { it in pronouns }?.let(merged::matchSpeaker)
            val conflict = listener?.name == speaker.name || question.speakerCues.any { cue ->
                if (cue in pronouns) return@any false
                when (val match = merged.resolveSpeaker(cue)) {
                    is TtsCastSpeakerMatch.Unique -> match.speaker.name != speaker.name
                    TtsCastSpeakerMatch.Ambiguous -> true
                    TtsCastSpeakerMatch.None -> question.hasPlainLabel
                }
            }
            // 存经验证的原称呼，回放时再用最新名册解析，不能把合并期间的正名永久写死。
            if (!conflict) assignments += TtsCastLineAttribution(question.key, name)
        }
        return TtsCastParsedAnalysis(speakers, assignments, reviewed.toList())
    }

    private fun JsonObject.text(name: String): String? = get(name)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun validName(name: String): Boolean = name.length in 1..20 && name !in pronouns &&
        name.none { it.isISOControl() } && name.any(Char::isLetter)
}
