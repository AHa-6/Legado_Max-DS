package io.legado.app.ui.association

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.htmlunit.corejs.javascript.CompilerEnvirons
import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.Parser
import org.htmlunit.corejs.javascript.ast.Name
import org.htmlunit.corejs.javascript.ast.StringLiteral
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Compatibility for zipped rule links: only one non-directory member, with no companion assets.
 * The archive is already path/size/CRC checked. Extract only that member, recognize its UTF-8
 * text and pass a private file URI to the original preview. JS is parsed, never evaluated here.
 */
internal suspend fun readSharedSingleSourceZip(
    zip: ZipFile,
    entry: ZipEntry,
    archive: File,
    displayName: String,
): SharedImportPreview {
    val extracted = File.createTempFile("rule-", ".txt", archive.parentFile)
    var retained = false
    try {
        zip.getInputStream(entry).use { input ->
            extracted.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        val firstBytes = extracted.inputStream().use { input -> ByteArray(5).let { header ->
            val count = input.read(header)
            header.take(count.coerceAtLeast(0)).map { it.toInt() and 0xff }
        } }
        if (firstBytes.take(2) in listOf(listOf(0x50, 0x4b), listOf(0x1f, 0x8b)) ||
            firstBytes.take(3) == listOf(0x52, 0x45, 0x44) || firstBytes == listOf(0x4c, 0x47, 0x42, 0x4b, 0x31)) {
            throw SharedImportPackageException(SharedImportPackageError.UNKNOWN)
        }
        val result = readSharedImportFile(extracted, displayName)
        if (result.type !in setOf(SharedImportType.BOOK_SOURCE, SharedImportType.RSS_SOURCE,
                SharedImportType.REPLACE_RULE, SharedImportType.THEME, SharedImportType.DICT_RULE,
                SharedImportType.TXT_TOC_RULE, SharedImportType.HTTP_TTS)) {
            throw SharedImportPackageException(SharedImportPackageError.UNKNOWN)
        }
        val first = extracted.bufferedReader().use { reader ->
            var char = reader.read()
            while (char != -1 && (char.toChar().isWhitespace() || char == 0xfeff)) char = reader.read()
            char
        }
        if (first != '['.code && first != '{'.code) {
            // JS's own limit belongs only here, after bytes have been recognized as JS text.
            if (extracted.length() > 1024 * 1024 || !recognizeSharedJsSource(extracted.readText())) {
                throw SharedImportPackageException(SharedImportPackageError.UNKNOWN)
            }
        }
        retained = true
        return result
    } catch (error: CancellationException) {
        throw error
    } catch (error: SharedImportPackageException) {
        throw error
    } catch (_: Exception) {
        throw SharedImportPackageException(SharedImportPackageError.UNKNOWN)
    } finally {
        if (!retained) extracted.delete()
    }
}

private fun recognizeSharedJsSource(script: String): Boolean {
    return try {
        val environment = CompilerEnvirons().apply {
            languageVersion = Context.VERSION_ES6
        }
        val ast = Parser(environment).parse(script, "shared-rule", 1)
        val names = mutableSetOf<String>()
        ast.visit { node ->
            when (node) {
                is Name -> names += node.identifier
                is StringLiteral -> names += node.value
            }
            true
        }
        // Only recognize syntax and name hints. Function bindings/assignments and dynamically
        // built config are validated by the existing source preview, never executed here.
        ("config" in names || "source" in names) &&
            "search" in names && ("getBookInfo" in names ||
            "getChapters" in names && "getContent" in names)
    } catch (_: Exception) {
        false
    }
}
