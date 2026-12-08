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
) {
    companion object {
        val Saver = listSaver<TtsVoicePickerDraft, Any>(
            save = { listOf(it.query, it.gender, it.chineseOnly, it.showManual, it.sample, it.manual) },
            restore = { TtsVoicePickerDraft(it[0] as String, it[1] as String, it[2] as Boolean,
                it[3] as Boolean, it[4] as String, it[5] as String) },
        )
    }
}
