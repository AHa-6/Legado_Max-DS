package io.legado.app.service

/** A bounded, content-free timeline for measuring playback preparation and handoff. */
internal class ReadAloudDiagnostic(private val clockMs: () -> Long = {
    System.nanoTime() / 1_000_000L
}) {
    private var nextSessionId = 0L
    @Volatile
    var sessionId = 0L
        private set
    private val voices = mutableMapOf<Int, Int>()
    private var startedAtMs = 0L
    private var sequence = 0L
    private var active = false

    @Synchronized
    fun start(chapterIndex: Int): String {
        sessionId = ++nextSessionId
        startedAtMs = clockMs()
        voices.clear()
        sequence = 0L
        active = true
        return record(ReadAloudTraceEvent.SESSION_START, chapterIndex = chapterIndex).orEmpty()
    }

    @Synchronized
    fun record(
        event: ReadAloudTraceEvent,
        chapterIndex: Int? = null,
        paragraphIndex: Int? = null,
        characterOffset: Int? = null,
        textLength: Int? = null,
        itemCount: Int? = null,
        byteCount: Long? = null,
        expectedSession: Long? = null,
        engineCode: Int? = null,
        voiceRef: Int? = null,
    ): String? {
        if (!active || (expectedSession != null && sessionId != expectedSession)) return null
        val elapsed = (clockMs() - startedAtMs).coerceAtLeast(0L)
        val line = StringBuilder("ttsTrace sid=")
            .append(sessionId)
            .append(" seq=").append(++sequence)
            .append(" ms=").append(elapsed)
            .append(" event=").append(event.key)
        chapterIndex?.takeIf { it >= 0 }?.let { line.append(" chapter=").append(it) }
        paragraphIndex?.takeIf { it >= 0 }?.let { line.append(" para=").append(it) }
        characterOffset?.takeIf { it >= 0 }?.let { line.append(" offset=").append(it) }
        textLength?.takeIf { it >= 0 }?.let { line.append(" chars=").append(it) }
        itemCount?.takeIf { it >= 0 }?.let { line.append(" items=").append(it) }
        byteCount?.takeIf { it >= 0L }?.let { line.append(" bytes=").append(it) }
        engineCode?.let { line.append(" engine=").append(it) }
        voiceRef?.let { line.append(" voice=").append(voices.getOrPut(it) { voices.size + 1 }) }
        return line.toString()
    }

    @Synchronized
    fun finish(chapterIndex: Int? = null): String? {
        val line = record(ReadAloudTraceEvent.SESSION_STOP, chapterIndex = chapterIndex)
        active = false
        return line
    }

    @Synchronized
    fun isActive(): Boolean = active
}

/** Event names are a closed set; trace records never accept text, URLs, names, voices, or errors. */
internal enum class ReadAloudTraceEvent(val key: String) {
    SESSION_START("session_start"),
    SESSION_STOP("session_stop"),
    PLAY_REQUEST("play_request"),
    PLAY_STATE_ACTIVE("play_state_active"),
    PAUSE("pause"),
    RESUME("resume"),
    NEXT_CHAPTER_PREPARE_START("next_chapter_prepare_start"),
    NEXT_CHAPTER_PREPARE_READY("next_chapter_prepare_ready"),
    NEXT_CHAPTER_PREPARE_FAILED("next_chapter_prepare_failed"),
    CHAPTER_SWITCH_START("chapter_switch_start"),
    CHAPTER_READY("chapter_ready"),
    CHAPTER_SWITCH_FAILED("chapter_switch_failed"),
    QUEUE_SNAPSHOT_START("queue_snapshot_start"),
    QUEUE_SNAPSHOT_READY("queue_snapshot_ready"),
    QUEUE_SNAPSHOT_FAILED("queue_snapshot_failed"),
    QUEUE_REBUILT("queue_rebuilt"),
    TEMP_CACHE_HIT("temp_cache_hit"),
    MEDIA_CACHE_HIT("media_cache_hit"),
    SPEECH_CACHE_HIT("speech_cache_hit"),
    SPEECH_CACHE_MISS("speech_cache_miss"),
    SPEECH_CACHE_BYPASS("speech_cache_bypass"),
    OPENING_PREPARED("opening_prepared"),
    OPENING_FAILED("opening_failed"),
    WAIT_TEXT("wait_text"),
    WAIT_AUDIO("wait_audio"),
    WAIT_PLAYER("wait_player"),
    CHAPTER_TIMER_STOP("chapter_timer_stop"),
    SYNTHESIS_START("synthesis_start"),
    AUDIO_READY("audio_ready"),
    PLAYER_READY("player_ready"),
    PLAYER_STARTED("player_started"),
    MEDIA_TRANSITION("media_transition"),
    MEDIA_COMPLETED("media_completed"),
    CHAPTER_HANDOFF("chapter_handoff"),
    PLAYBACK_FAILED("playback_failed"),
}
