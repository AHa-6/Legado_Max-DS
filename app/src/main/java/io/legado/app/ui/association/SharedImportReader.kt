package io.legado.app.ui.association

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.Reader

internal enum class SharedImportType {
    BOOK_SOURCE, RSS_SOURCE, REPLACE_RULE, THEME, DICT_RULE, TXT_TOC_RULE, HTTP_TTS,
    BACKUP, APPLICATION_THEME, READING_THEME_PACKAGE, BUBBLE_PACKAGE,
}

internal data class SharedImportPreview(
    val type: SharedImportType,
    val source: String,
    val displayName: String = "",
    val itemCount: Int = 1,
    val summary: String = "",
)

/**
 * 只识别顶层格式，校验和保存仍由原导入预览负责。
 * JSON 合集只扫描第一项的顶层键，不展开数组或脚本正文，嵌套的 sourceUrl 不影响类型。
 */
internal suspend fun readSharedImportType(input: Reader): SharedImportType? {
    val reader = input.buffered()
    var first: Int
    do {
        currentCoroutineContext().ensureActive()
        reader.mark(1)
        first = reader.read()
    } while (first != -1 && (first.toChar().isWhitespace() || first == 0xfeff))
    if (first == -1) return null
    reader.reset()
    // 和现有书源解析器一致：非 JSON 正文交给单文件 JS 书源校验，不在分发层执行脚本。
    if (first != '['.code && first != '{'.code) {
        // This function only receives text after readSharedImportFile has rejected binary bytes.
        return SharedImportType.BOOK_SOURCE
    }
    val json = JsonReader(reader).apply { strictness = Strictness.LENIENT }
    if (json.peek() == JsonToken.BEGIN_ARRAY) json.beginArray()
    if (json.peek() != JsonToken.BEGIN_OBJECT) return null
    val keys = mutableSetOf<String>()
    json.beginObject()
    while (json.hasNext()) {
        currentCoroutineContext().ensureActive()
        keys += json.nextName()
        json.skipValue()
    }
    json.endObject()
    return when {
        "bookSourceUrl" in keys -> SharedImportType.BOOK_SOURCE
        "sourceUrl" in keys -> SharedImportType.RSS_SOURCE
        "pattern" in keys -> SharedImportType.REPLACE_RULE
        "themeName" in keys -> SharedImportType.THEME
        "showRule" in keys -> SharedImportType.DICT_RULE
        "name" in keys && "rule" in keys -> SharedImportType.TXT_TOC_RULE
        "name" in keys && "url" in keys -> SharedImportType.HTTP_TTS
        else -> null
    }
}
