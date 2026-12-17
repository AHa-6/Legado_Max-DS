package io.legado.app.help.ai

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.BufferedSource
import okio.ByteString.Companion.toByteString

/** 一个完整 SSE 帧；id/retry 不参与生成重连。 */
internal data class AiSseEvent(val event: String, val data: String)

/** 按 SSE 的空行边界组合 data 行；EOF 中的半帧不能作为成功输出。 */
internal class AiSseDecoder {
    private var firstLine = true
    private var event = ""
    private val data = StringBuilder()
    private var hasData = false

    fun acceptLine(raw: String): AiSseEvent? {
        val line = if (firstLine) raw.removePrefix("\uFEFF") else raw
        firstLine = false
        if (line.isEmpty()) {
            val result = if (hasData) AiSseEvent(event, data.toString()) else null
            event = ""
            data.clear()
            hasData = false
            return result
        }
        if (line.startsWith(':')) return null
        val separator = line.indexOf(':')
        val field = if (separator < 0) line else line.substring(0, separator)
        val value = if (separator < 0) "" else line.substring(separator + 1).removePrefix(" ")
        when (field) {
            "event" -> event = value
            "data" -> {
                if (data.length.toLong() + value.length + 1 > MAX_EVENT_CHARS) {
                    throw AiProtocolException(AiResponseFailure.TOO_LARGE)
                }
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
        }
        return null
    }

    fun endOfInput() {
        if (hasData || event.isNotEmpty()) throw AiProtocolException(AiResponseFailure.INCOMPLETE)
    }

    private companion object {
        const val MAX_EVENT_CHARS = 2 * 1024 * 1024
    }
}

/** SSE 同时允许 LF、CRLF 和单独 CR；先按字节找行界，再整体解码 UTF-8。 */
internal class AiSseLines(private val source: BufferedSource) {
    private var skipLf = false

    suspend fun next(): String? {
        currentCoroutineContext().ensureActive()
        if (skipLf) {
            if (source.request(1) && source.buffer[0L] == 10.toByte()) source.skip(1)
            skipLf = false
        }
        var scanned = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val boundary = source.buffer.indexOfElement(DELIMITERS, scanned)
            if (boundary >= 0) {
                if (boundary > MAX_LINE_BYTES) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
                val text = source.readUtf8(boundary)
                skipLf = source.readByte() == 13.toByte()
                return text
            }
            if (source.buffer.size > MAX_LINE_BYTES) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
            scanned = source.buffer.size
            if (!source.request(scanned + 1)) {
                if (scanned == 0L) return null
                throw AiProtocolException(AiResponseFailure.INCOMPLETE)
            }
        }
    }

    private companion object {
        const val MAX_LINE_BYTES = 1024L * 1024
        val DELIMITERS = byteArrayOf(10, 13).toByteString()
    }
}

/**
 * 有界 UTF-8 SSE 读取器。按完整行解码，网络字节边界不会切开中文；每次 emit 挂起时
 * 停止继续读网，不使用无界队列。OpenAI/Anthropic 的终止帧可立即关闭连接，
 * Gemini 读到 EOF 后校验其 finishReason，保留终止响应后的 usage-only 帧。
 */
internal object AiStreamReader {
    private const val MAX_STREAM_BYTES = 32L * 1024 * 1024

    suspend fun read(
        protocol: AiApiProtocol,
        model: String,
        source: BufferedSource,
        onDelta: suspend (String) -> Unit,
    ): AiResult {
        val decoder = AiSseDecoder()
        val state = AiStreamState(protocol, model)
        val lines = AiSseLines(source)
        var received = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = lines.next() ?: break
            received += line.toByteArray(Charsets.UTF_8).size + 1L
            if (received > MAX_STREAM_BYTES) throw AiProtocolException(AiResponseFailure.TOO_LARGE)
            val event = decoder.acceptLine(line) ?: continue
            val delta = state.accept(event)
            if (delta.isNotEmpty()) onDelta(delta)
            if (state.isTerminal) break
        }
        currentCoroutineContext().ensureActive()
        decoder.endOfInput()
        return state.finish()
    }
}