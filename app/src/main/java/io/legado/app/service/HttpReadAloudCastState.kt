package io.legado.app.service

/** Main-thread generation guard for the HTTP player's chapter, preparation and media queue. */
internal class HttpReadAloudCastState {
    data class Token(val session: Long, val settings: Long)

    private var session = 0L
    private var settings = 0L
    private var queue = 0L
    private var running = false

    fun begin(): Token {
        session++
        settings++
        queue++
        running = true
        return Token(session, settings)
    }

    fun stop() {
        running = false
        session++
        settings++
        queue++
    }

    fun settingsChanged(): Token? {
        if (!running) return null
        return Token(session, ++settings)
    }

    fun newQueue(): Long = ++queue

    fun accepts(token: Token): Boolean = acceptsSession(token.session) && token.settings == settings

    fun acceptsSession(expected: Long): Boolean = running && session == expected

    fun acceptsQueue(expectedSession: Long, expectedQueue: Long): Boolean =
        acceptsSession(expectedSession) && queue == expectedQueue
}

/** Original paragraph coordinates; filtered speech text must never be used to cut a raw offset. */
internal data class HttpReadAloudCastCursor(val paragraphIndex: Int, val characterOffset: Int) {
    companion object {
        fun after(
            paragraphIndex: Int,
            charStart: Int,
            textLength: Int,
            paragraphEnd: Boolean,
            paragraphLengths: List<Int>,
        ): HttpReadAloudCastCursor? {
            val length = paragraphLengths.getOrNull(paragraphIndex) ?: return null
            if (!paragraphEnd) {
                return HttpReadAloudCastCursor(
                    paragraphIndex, (charStart.toLong() + textLength).coerceIn(0L, length.toLong()).toInt(),
                )
            }
            return if (paragraphIndex < paragraphLengths.lastIndex) {
                HttpReadAloudCastCursor(paragraphIndex + 1, 0)
            } else null
        }
    }
}

/** Pure media-id namespace, independently testable without the Android player or settings stores. */
internal class HttpReadAloudMediaNamespace(session: Long, generation: Long) {
    private val prefix = "http:$session:$generation:"
    fun mediaId(original: String): String = prefix + original
    fun originalId(mediaId: String?): String? = mediaId?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
}

