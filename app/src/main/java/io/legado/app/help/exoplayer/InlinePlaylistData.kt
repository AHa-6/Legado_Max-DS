package io.legado.app.help.exoplayer

import cn.hutool.core.codec.Base64
import java.net.URLDecoder

/** 识别有声书内联 HLS 清单；分片地址内的加号和转义必须保留一层。 */
internal object InlinePlaylistData {

    fun isPlaylist(uri: String): Boolean =
        uri.startsWith("data:", true) &&
            (uri.contains("mpegurl", true) || uri.contains(".m3u8", true))

    fun decode(uri: String): String? {
        if (!isPlaylist(uri)) return null
        val comma = uri.indexOf(',')
        if (comma <= 0) return null
        val metadata = uri.substring(0, comma)
        val payload = uri.substring(comma + 1).substringBefore('#')
        val decoded = try {
            if (metadata.contains("base64", true)) {
                Base64.decodeStr(payload)
            } else {
                URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8")
            }
        } catch (_: Exception) {
            return null
        }
        return decoded.takeIf { it.trimStart().startsWith("#EXTM3U") }
    }
}
