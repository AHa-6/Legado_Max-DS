package io.legado.app.ui.book.read.config

import androidx.compose.runtime.saveable.listSaver

/** 保存轻量编辑草稿；脚本正文和播放器资源不进入 Bundle。 */
internal data class TtsEnginePickerDraft(
    val route: String = "engines",
    val query: String = "",
    val engineKey: String = "",
    val voiceId: String = "",
    val voiceEdited: Boolean = false,
    val global: Boolean = false,
) {
    companion object {
        val Saver = listSaver<TtsEnginePickerDraft, Any>(
            save = { listOf(it.route, it.query, it.engineKey, it.voiceId, it.voiceEdited, it.global) },
            restore = { TtsEnginePickerDraft(it[0] as String, it[1] as String, it[2] as String,
                it[3] as String, it[4] as Boolean, it[5] as Boolean) },
        )
    }
}

internal data class TtsLibraryDraft(
    val query: String = "",
    val installedOnly: Boolean = false,
    val source: Boolean = false,
    val repository: String = "",
    val branch: String = "",
    val mirror: String = "",
    val sourceError: Boolean = false,
) {
    companion object {
        val Saver = listSaver<TtsLibraryDraft, Any>(
            save = { listOf(it.query, it.installedOnly, it.source, it.repository, it.branch, it.mirror, it.sourceError) },
            restore = { TtsLibraryDraft(it[0] as String, it[1] as Boolean, it[2] as Boolean,
                it[3] as String, it[4] as String, it[5] as String, it[6] as Boolean) },
        )
    }
}

internal data class TtsVoicePickerDraft(
    val query: String = "",
    val gender: String = "",
    val chineseOnly: Boolean = false,
    val showManual: Boolean = false,
    val sample: String = "",
    val manual: String = "",
    val language: String = "",
    val filtersExpanded: Boolean = false,
) {
    val hasFilters: Boolean
        get() = query.isNotBlank() || gender.isNotBlank() || chineseOnly || language.isNotBlank()

    /** 定位和返回只清筛选，不丢弃手填 ID、试听文本或编辑区状态。 */
    fun clearFilters(): TtsVoicePickerDraft = copy(query = "", gender = "", chineseOnly = false, language = "")

    /** 只搜索目录提供的元数据；不根据名称补造年龄、情感等标签。 */
    fun matches(voice: io.legado.app.domain.model.TtsPickerVoice): Boolean {
        if (gender.isNotBlank() && !voice.gender.equals(gender, ignoreCase = true)) return false
        if (language.isNotBlank() && !voice.language.equals(language, ignoreCase = true)) return false
        if (chineseOnly && voice.language?.startsWith("zh", ignoreCase = true) != true) return false
        val text = query.trim()
        return text.isEmpty() || listOf(
            voice.name, voice.id, voice.language.orEmpty(), voice.gender.orEmpty(),
            voice.style.orEmpty(), voice.tags.joinToString(" "),
        ).any { it.contains(text, ignoreCase = true) }
    }

    companion object {
        // 前六项位置保持不变；新条件只能追加，兼容旧窗口保存的草稿。
        val Saver = listSaver<TtsVoicePickerDraft, Any>(
            save = { listOf(it.query, it.gender, it.chineseOnly, it.showManual, it.sample, it.manual,
                it.language, it.filtersExpanded) },
            restore = { TtsVoicePickerDraft(
                query = it[0] as String,
                gender = it[1] as String,
                chineseOnly = it[2] as Boolean,
                showManual = it[3] as Boolean,
                sample = it[4] as String,
                manual = it[5] as String,
                language = it.getOrNull(6) as? String ?: "",
                filtersExpanded = it.getOrNull(7) as? Boolean ?: false,
            ) },
        )
    }
}
