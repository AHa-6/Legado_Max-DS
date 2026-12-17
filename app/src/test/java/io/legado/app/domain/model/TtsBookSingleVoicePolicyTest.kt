package io.legado.app.domain.model

import org.junit.Assert.*
import org.junit.Test

class TtsBookSingleVoicePolicyTest {
    @Test fun `实际引擎支持且目录非空才允许保存空或非空覆盖`() {
        TtsBookVoicePolicy.requireAvailable("builtin", "", listOf("one"))
        TtsBookVoicePolicy.requireAvailable("script:two", "one", listOf("one"))
        listOf("system", "http:3", "script:").forEach { engine ->
            try { TtsBookVoicePolicy.requireAvailable(engine, "", listOf("one")); fail("unsupported") }
            catch (_: IllegalArgumentException) { }
        }
        try { TtsBookVoicePolicy.requireAvailable("builtin", "", emptyList()); fail("empty catalogue") }
        catch (_: IllegalArgumentException) { }
        try { TtsBookVoicePolicy.requireAvailable("builtin", "foreign", listOf("one")); fail("foreign voice") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun `单人撤销必须无角色无类型而CAST保持原有约束`() {
        TtsPickerVoiceUndo("b", 1, "builtin", "v", "", target = TtsPickerVoiceUndoTarget.SINGLE)
        val invalid = listOf<() -> Unit>(
            { TtsPickerVoiceUndo("b", 1, "builtin", "v", "") },
            { TtsPickerVoiceUndo("b", 1, "builtin", "v", "", speakerName = "role", target = TtsPickerVoiceUndoTarget.SINGLE) },
            { TtsPickerVoiceUndo("b", 1, "builtin", "v", "", kind = TtsPickerSpeakerKind.MALE, target = TtsPickerVoiceUndoTarget.SINGLE) },
        )
        invalid.forEach { construct ->
            try { construct(); fail("ambiguous target") } catch (_: IllegalArgumentException) { }
        }
    }
}
