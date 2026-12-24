package io.legado.app.ui.association

import android.graphics.Color
import android.net.Uri
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.legado.app.help.config.ThemeConfig
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal enum class SharedImportPackageError {
    UNKNOWN, BINARY, DAMAGED, MIXED, VOLUMES, LIMIT,
    APPLICATION_THEME, READING_THEME, READING_CONFIG, BUBBLE, WELCOME, NAVIGATION, COMPONENT,
}

internal class SharedImportPackageException(
    val reason: SharedImportPackageError,
) : IllegalArgumentException(reason.name)

/**
 * Detects cached bytes before any text decoder or importer is used. ZIP names are only markers:
 * colliding manifests are distinguished by their structure and backup roots own their children.
 * Reading and CRC verification are streaming and cancellable; no archive is read as one String.
 */
internal suspend fun readSharedImportFile(file: File, displayName: String): SharedImportPreview {
    val header = file.inputStream().use { it.readHeader(8) }
    fun starts(vararg bytes: Int) = header.size >= bytes.size &&
        bytes.indices.all { header[it].toInt() and 0xff == bytes[it] }
    return when {
        starts(0x4c, 0x47, 0x42, 0x4b, 0x31) ->
            SharedImportPreview(SharedImportType.BACKUP, file.toURI().toString(), displayName)
        starts(0x50, 0x4b) -> inspectSharedZip(file, displayName)
        starts(0x52, 0x45, 0x44) -> {
            when {
                header.size >= 6 && header[4] == 0x50.toByte() && header[5] == 0x4b.toByte() -> {
                    val payload = File.createTempFile("red-payload-", ".zip", file.parentFile)
                    try {
                        file.inputStream().use { input ->
                            repeat(4) { input.read() }
                            payload.outputStream().use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val size = input.read(buffer)
                                    if (size < 0) break
                                    output.write(buffer, 0, size)
                                }
                            }
                        }
                        val preview = inspectSharedZip(payload, displayName)
                        if (preview.type != SharedImportType.APPLICATION_THEME) failPackage(SharedImportPackageError.APPLICATION_THEME)
                        preview.copy(source = file.toURI().toString())
                    } finally {
                        payload.delete()
                    }
                }
                header.size >= 6 && header[4] == 0x1f.toByte() && header[5] == 0x8b.toByte() ->
                    inspectSharedGzip(file, displayName, 4)
                else -> failPackage(SharedImportPackageError.APPLICATION_THEME)
            }
        }
        starts(0x1f, 0x8b) -> inspectSharedGzip(file, displayName, 0)
        else -> {
            // Validate the entire text stream: a binary trailer must not slip past a small probe.
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                java.io.InputStreamReader(file.inputStream(), decoder).use { reader ->
                    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = reader.read(buffer)
                        if (count < 0) break
                        for (index in 0 until count) {
                            val char = buffer[index]
                            if ((char.code < 0x20 || char.code in 0x7f..0x9f) && char != '\t' && char != '\n' && char != '\r') {
                                failPackage(SharedImportPackageError.BINARY)
                            }
                        }
                    }
                }
            } catch (_: java.nio.charset.CharacterCodingException) {
                failPackage(SharedImportPackageError.BINARY)
            }
            val type = file.bufferedReader().use { readSharedImportType(it) }
                ?: failPackage(SharedImportPackageError.UNKNOWN)
            SharedImportPreview(type, Uri.fromFile(file).toString(), displayName)
        }
    }
}

private const val SHARED_MANIFEST_LIMIT = 2 * 1024 * 1024
private const val SHARED_MAX_ENTRY_BYTES = 512L * 1024 * 1024
private const val SHARED_MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
private const val SHARED_MAX_ENTRIES = 100_000

private val backupFiles = setOf(
    "bookshelf.json", "bookmark.json", "bookGroup.json", "bookSource.json", "rssSources.json",
    "rssStar.json", "sourceSub.json", "webSearchEngines.json", "replaceRule.json", "highlightRule.json",
    "bookChapter.json", "readRecord.json", "readRecordDetail.json", "readRecordSession.json",
    "readRecordDaily.json", "searchHistory.json", "txtTocRule.json", "httpTTS.json", "keyboardAssists.json",
    "dictRule.json", "servers.json", "homepage.json", "runtimeSourceCache.json", "config.xml",
    "videoConfig.xml", "readConfig.json", "shareReadConfig.json", "themeConfig.json", "coverRule.json",
    "directLinkUploadRule.json", "bookCacheIndex.json", "bookCacheBooks.json", "bookChapterCache.json",
)
private val backupDirectories = setOf(
    "book_cache", "封面图集", "applicationThemes", "topBarPackages", "navigationBarIcons",
    "bubblePackages", "shareNoteTemplates", "welcomePackages", "bgImage", "bgImageN",
    "highlightRuleBg", "themePackages", "backgroundImage",
)
private val sharedImageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

/** Kept separate from Android for the archive-fixture regression seam. */
private suspend fun inspectSharedZip(file: File, displayName: String): SharedImportPreview {
    try {
        rejectSplitZip(file)
        ZipFile(file).use { zip ->
            val entries = mutableListOf<ZipEntry>()
            val seen = hashSetOf<String>()
            var total = 0L
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val iterator = zip.entries()
            while (iterator.hasMoreElements()) {
                currentCoroutineContext().ensureActive()
                val entry = iterator.nextElement()
                val name = entry.name
                val segments = name.removeSuffix("/").split('/')
                if (name.startsWith('/') || '\\' in name || ':' in name || '\u0000' in name ||
                    segments.any { it.isEmpty() || it == "." || it == ".." } || !seen.add(name.removeSuffix("/"))) {
                    failPackage(SharedImportPackageError.DAMAGED)
                }
                if (seen.size > SHARED_MAX_ENTRIES || entry.size > SHARED_MAX_ENTRY_BYTES) failPackage(SharedImportPackageError.LIMIT)
                if (entry.isDirectory) continue
                entries += entry
                val crc = CRC32()
                var actual = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        actual += count
                        total += count
                        if (actual > SHARED_MAX_ENTRY_BYTES || total > SHARED_MAX_TOTAL_BYTES) failPackage(SharedImportPackageError.LIMIT)
                        crc.update(buffer, 0, count)
                    }
                }
                if (actual != entry.size || crc.value != entry.crc) failPackage(SharedImportPackageError.DAMAGED)
            }
            if (entries.isEmpty()) failPackage(SharedImportPackageError.UNKNOWN)
            val byName = entries.associateBy { it.name }
            fun json(entry: ZipEntry, reason: SharedImportPackageError = SharedImportPackageError.DAMAGED): JsonObject =
                zip.getInputStream(entry).use { readSharedObject(it, reason) }
            val manifest = byName["manifest.json"]?.let { json(it) }
            if (manifest?.getAsJsonArrayOrNull("volumes")?.size()?.let { it > 0 } == true ||
                entries.any { it.name in setOf("db.zip", "config.zip", "cache.zip", "assets.zip") }) {
                failPackage(SharedImportPackageError.VOLUMES)
            }
            val isBackupManifest = manifest?.let { it.has("format") && it.get("entries")?.isJsonArray == true } == true
            val isMd3Manifest = manifest?.let { it.has("formatVersion") && it.get("config")?.isJsonObject == true } == true
            if (isBackupManifest && isMd3Manifest) failPackage(SharedImportPackageError.MIXED)
            if (manifest != null && !isBackupManifest && !isMd3Manifest) failPackage(SharedImportPackageError.DAMAGED)
            val readConfigEntry = byName["readConfig.json"]
            val hasOtherBackupRoots = entries.any { entry ->
                val root = entry.name.substringBefore('/')
                entry.name != "readConfig.json" && (entry.name in backupFiles || root in backupDirectories)
            }
            if (readConfigEntry != null && !hasOtherBackupRoots && manifest == null) {
                val readConfig = zip.getInputStream(readConfigEntry).use {
                    readSharedJsonValue(it, SharedImportPackageError.READING_CONFIG)
                }
                if (readConfig.isJsonObject) failPackage(SharedImportPackageError.READING_CONFIG)
            }
            val hasBackupRoots = entries.any { it.name in backupFiles || it.name.substringBefore('/') in backupDirectories }
            // Legacy zipped rule links often name their sole file bookSource.json/rssSources.json.
            // With no manifest and no assets, retain the existing source preview for those exports.
            if (manifest == null && entries.size == 1 && entries.single().name in setOf(
                    "bookSource.json", "rssSources.json", "replaceRule.json", "dictRule.json", "txtTocRule.json", "httpTTS.json")) {
                return readSharedSingleSourceZip(zip, entries.single(), file, displayName)
            }
            val isBackup = isBackupManifest || hasBackupRoots
            val independent = if (isBackup) entries.filterNot { it.name.substringBefore('/') in backupDirectories } else entries
            val themes = independent.filter { it.name.substringAfterLast('/') == "theme.json" }
            val native = byName["application_theme.json"]
            val kits = independent.filter { it.name.substringAfterLast('/') == "appearance_kit.json" }
            val bubbles = independent.filter { it.name.substringAfterLast('/') == "bubble.json" }
            val topBars = independent.filter { it.name.substringAfterLast('/') == "top_bar.json" }
            val templates = independent.filter { it.name.substringAfterLast('/').equals("template.html", true) }
            val welcome = independent.any { it.name.substringAfterLast('/') == "welcome.json" }
            val navigation = independent.any { it.name.substringAfterLast('/') in setOf("navigation.json", "navigation_bar.json") }
            val application = native != null || kits.isNotEmpty() || isMd3Manifest ||
                themes.any { it.name == "theme.json" && json(it, SharedImportPackageError.APPLICATION_THEME).has("light") }
            val reading = themes.isNotEmpty() && !application
            val families = listOf(isBackup, application, reading, bubbles.isNotEmpty(), topBars.isNotEmpty(), templates.isNotEmpty(), welcome, navigation).count { it }
            if (families > 1) failPackage(SharedImportPackageError.MIXED)
            fun preview(type: SharedImportType, names: List<String> = emptyList(), count: Int = 1) =
                SharedImportPreview(type, file.toURI().toString(), displayName, count,
                    names.take(6).map { it.take(96) }.joinToString("\n"))
            if (isBackup) {
                if (!hasBackupRoots || isMd3Manifest) failPackage(SharedImportPackageError.DAMAGED)
                if (isBackupManifest) {
                    if (manifest!!.get("format").asInt !in 1..2) failPackage(SharedImportPackageError.DAMAGED)
                    val declared = manifest.getAsJsonArray("entries").map { element ->
                        if (!element.isJsonObject) failPackage(SharedImportPackageError.DAMAGED)
                        element.asJsonObject.text("name")
                    }
                    if (declared.none { name -> name in backupFiles && name in byName ||
                            name in backupDirectories && entries.any { it.name.startsWith("$name/") } }) {
                        failPackage(SharedImportPackageError.DAMAGED)
                    }
                }
                return preview(SharedImportType.BACKUP)
            }
            if (application) {
                val formats = listOf(native != null, kits.isNotEmpty(), isMd3Manifest, themes.isNotEmpty()).count { it }
                if (formats != 1 || kits.size > 1 || themes.size > 1) failPackage(SharedImportPackageError.MIXED)
                val objectValue = when {
                    native != null -> json(native, SharedImportPackageError.APPLICATION_THEME).also {
                        if (it.get("version")?.asInt != 1 || it.get("config")?.isJsonObject != true) failPackage(SharedImportPackageError.APPLICATION_THEME)
                    }
                    kits.isNotEmpty() -> json(kits.single(), SharedImportPackageError.APPLICATION_THEME).also { kit ->
                        val components = kit.getAsJsonArrayOrNull("components") ?: failPackage(SharedImportPackageError.APPLICATION_THEME)
                        if (components.size() == 0) failPackage(SharedImportPackageError.APPLICATION_THEME)
                        components.forEach { item ->
                            if (!item.isJsonObject) failPackage(SharedImportPackageError.APPLICATION_THEME)
                            val component = item.asJsonObject
                            if (component.text("type").uppercase(Locale.ROOT) !in setOf("THEME", "TOP_BAR", "NAVIGATION_BAR", "COVER_COLLECTION")) failPackage(SharedImportPackageError.COMPONENT)
                            // The existing importer uses exact paths, not paths relative to the manifest.
                            if (component.text("path") !in byName) failPackage(SharedImportPackageError.APPLICATION_THEME)
                        }
                    }
                    isMd3Manifest -> manifest!!
                    else -> json(themes.single(), SharedImportPackageError.APPLICATION_THEME).also {
                        if (it.get("light")?.isJsonObject != true || it.get("dark")?.isJsonObject != true) failPackage(SharedImportPackageError.APPLICATION_THEME)
                    }
                }
                return preview(SharedImportType.APPLICATION_THEME, listOf(objectValue.text("name")))
            }
            if (reading) {
                if (themes.size != 1) failPackage(SharedImportPackageError.MIXED)
                val data = json(themes.single(), SharedImportPackageError.READING_THEME)
                readSharedThemeConfig(data)
                return preview(SharedImportType.READING_THEME_PACKAGE, listOf(data.text("name")))
            }
            if (bubbles.isNotEmpty()) {
                val names = bubbles.map { entry ->
                    val data = json(entry, SharedImportPackageError.BUBBLE)
                    if (data.text("svgTemplate").isBlank() || data.text("name").isBlank()) failPackage(SharedImportPackageError.BUBBLE)
                    data.text("name")
                }
                return preview(SharedImportType.BUBBLE_PACKAGE, names, bubbles.size)
            }
            // Standalone top bars and templates remain in their existing management screens.
            if (topBars.isNotEmpty() || templates.isNotEmpty()) failPackage(SharedImportPackageError.UNKNOWN)
            if (welcome) failPackage(SharedImportPackageError.WELCOME)
            if (navigation) failPackage(SharedImportPackageError.NAVIGATION)
            if (entries.all { it.name.substringAfterLast('.').lowercase(Locale.ROOT) in sharedImageExtensions }) {
                failPackage(SharedImportPackageError.UNKNOWN)
            }
            if (entries.size == 1) return readSharedSingleSourceZip(zip, entries.single(), file, displayName)
            failPackage(SharedImportPackageError.UNKNOWN)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: SharedImportPackageException) {
        throw error
    } catch (_: Exception) {
        failPackage(SharedImportPackageError.DAMAGED)
    }
}

private suspend fun inspectSharedGzip(file: File, displayName: String, offset: Int): SharedImportPreview {
    try {
        val data = file.inputStream().use { input ->
            repeat(offset) { input.read() }
            GZIPInputStream(input).use { readSharedObject(it, SharedImportPackageError.APPLICATION_THEME) }
        }
        val themes = data.getAsJsonArrayOrNull("data")
        if (data.text("type") != "theme" || themes == null || themes.size() != 1 ||
            !themes[0].isJsonObject || !themes[0].asJsonObject.has("light") || !themes[0].asJsonObject.has("dark")) {
            failPackage(SharedImportPackageError.APPLICATION_THEME)
        }
        return SharedImportPreview(SharedImportType.APPLICATION_THEME, file.toURI().toString(), displayName)
    } catch (error: CancellationException) {
        throw error
    } catch (error: SharedImportPackageException) {
        throw error
    } catch (_: Exception) {
        failPackage(SharedImportPackageError.APPLICATION_THEME)
    }
}

/** Validate the nine fields understood by this checkout before showing a theme confirmation. */
internal fun readSharedThemeConfig(data: JsonObject): ThemeConfig.Config {
    try {
        val value = data.get("config")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: failPackage(SharedImportPackageError.READING_THEME)
        val night = data.get("isNightTheme")?.takeIf {
            it.isJsonPrimitive && it.asJsonPrimitive.isBoolean
        }?.asBoolean ?: failPackage(SharedImportPackageError.READING_THEME)
        val name = value.text("themeName").ifBlank { data.text("name") }
        if (name.isBlank()) failPackage(SharedImportPackageError.READING_THEME)
        fun color(key: String): String = value.text(key).also { Color.parseColor(it) }
        val transparent = value.get("transparentNavBar")?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isBoolean) failPackage(SharedImportPackageError.READING_THEME)
            it.asBoolean
        } ?: false
        val background = value.get("backgroundImgPath")?.takeUnless { it.isJsonNull }?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isString) failPackage(SharedImportPackageError.READING_THEME)
            it.asString.takeIf(String::isNotBlank)
        }
        val blur = value.get("backgroundImgBlur")?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isNumber) failPackage(SharedImportPackageError.READING_THEME)
            it.asString.toIntOrNull() ?: failPackage(SharedImportPackageError.READING_THEME)
        } ?: 0
        return ThemeConfig.Config(
            themeName = name,
            isNightTheme = night,
            primaryColor = color("primaryColor"),
            accentColor = color("accentColor"),
            backgroundColor = color("backgroundColor"),
            bottomBackground = color("bottomBackground"),
            transparentNavBar = transparent,
            backgroundImgPath = background,
            backgroundImgBlur = blur,
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: SharedImportPackageException) {
        throw error
    } catch (_: Exception) {
        failPackage(SharedImportPackageError.READING_THEME)
    }
}

/** Parse one JSON value with Gson's existing lenient grammar and reject trailing garbage or huge markers. */
internal fun readSharedJsonValue(input: InputStream, reason: SharedImportPackageError): JsonElement {
    try {
        val bytes = input.readHeader(SHARED_MANIFEST_LIMIT + 1)
        if (bytes.size > SHARED_MANIFEST_LIMIT) failPackage(reason)
        val reader = JsonReader(bytes.inputStream().reader(Charsets.UTF_8)).apply { strictness = Strictness.LENIENT }
        val value = JsonParser.parseReader(reader)
        if (reader.peek() != JsonToken.END_DOCUMENT) failPackage(reason)
        return value
    } catch (error: SharedImportPackageException) {
        throw error
    } catch (_: Exception) {
        failPackage(reason)
    }
}

/** Parse a JSON object marker with Gson's existing lenient grammar. */
internal fun readSharedObject(input: InputStream, reason: SharedImportPackageError): JsonObject {
    val value = readSharedJsonValue(input, reason)
    if (!value.isJsonObject) failPackage(reason)
    return value.asJsonObject
}

internal fun JsonObject.text(key: String): String = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
private fun JsonObject.getAsJsonArrayOrNull(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
private fun failPackage(reason: SharedImportPackageError): Nothing = throw SharedImportPackageException(reason)

private fun InputStream.readHeader(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(minOf(limit, 8192))
    while (output.size() < limit) {
        val count = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (count < 0) break
        if (count > 0) output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

/** Java's ZipFile can accept concatenated/split layouts; inspect the EOCD disk fields explicitly. */
private fun rejectSplitZip(file: File) {
    RandomAccessFile(file, "r").use { input ->
        val length = input.length()
        val count = minOf(length, 65557L).toInt()
        if (count < 22) failPackage(SharedImportPackageError.DAMAGED)
        val tail = ByteArray(count)
        input.seek(length - count)
        input.readFully(tail)
        fun u16(index: Int) = (tail[index].toInt() and 0xff) or ((tail[index + 1].toInt() and 0xff) shl 8)
        val end = (count - 22 downTo 0).firstOrNull { index ->
            tail[index] == 0x50.toByte() && tail[index + 1] == 0x4b.toByte() &&
                tail[index + 2] == 5.toByte() && tail[index + 3] == 6.toByte() &&
                index + 22 + u16(index + 20) == count
        } ?: failPackage(SharedImportPackageError.DAMAGED)
        if (u16(end + 4) != 0 || u16(end + 6) != 0 || u16(end + 8) != u16(end + 10)) failPackage(SharedImportPackageError.VOLUMES)
        // ZIP64 uses a locator with disk number and total disk count before the EOCD.
        if (end >= 20 && tail[end - 20] == 0x50.toByte() && tail[end - 19] == 0x4b.toByte() && tail[end - 18] == 6.toByte() && tail[end - 17] == 7.toByte()) {
            fun u32(index: Int) = (0..3).fold(0L) { value, shift -> value or ((tail[index + shift].toLong() and 0xff) shl (shift * 8)) }
            if (u32(end - 16) != 0L || u32(end - 4) != 1L) failPackage(SharedImportPackageError.VOLUMES)
        }
    }
}

/** Encrypted LGBK1 is prepared by Restore first; validate its plaintext roots before showing selection. */
internal suspend fun validateSharedPreparedBackup(directory: File) {
    currentCoroutineContext().ensureActive()
    val roots = directory.listFiles().orEmpty()
    if (roots.none { it.isFile && it.name in backupFiles || it.isDirectory && it.name in backupDirectories }) {
        failPackage(SharedImportPackageError.UNKNOWN)
    }
    val manifestFile = File(directory, "manifest.json")
    if (manifestFile.isFile) {
        val manifest = manifestFile.inputStream().use { readSharedObject(it, SharedImportPackageError.DAMAGED) }
        if (manifest.getAsJsonArrayOrNull("volumes")?.size()?.let { it > 0 } == true) failPackage(SharedImportPackageError.VOLUMES)
        if (manifest.has("formatVersion") || manifest.get("entries")?.isJsonArray != true ||
            (manifest.get("format")?.asInt ?: -1) !in 1..2) failPackage(SharedImportPackageError.DAMAGED)
        val names = manifest.getAsJsonArray("entries").map { item ->
            if (!item.isJsonObject) failPackage(SharedImportPackageError.DAMAGED)
            item.asJsonObject.text("name")
        }
        if (names.none { name -> name in backupFiles && File(directory, name).isFile ||
                name in backupDirectories && File(directory, name).isDirectory }) failPackage(SharedImportPackageError.DAMAGED)
    }
    if (roots.any { it.name in setOf("db.zip", "config.zip", "cache.zip", "assets.zip") }) failPackage(SharedImportPackageError.VOLUMES)
    val independentMarkers = setOf("application_theme.json", "appearance_kit.json", "theme.json", "bubble.json", "top_bar.json", "welcome.json", "navigation.json", "navigation_bar.json", "template.html")
    roots.filterNot { it.name in backupDirectories }.forEach { root ->
        root.walkTopDown().forEach { file ->
            currentCoroutineContext().ensureActive()
            if (file.isFile && file.name in independentMarkers) failPackage(SharedImportPackageError.MIXED)
        }
    }
}
