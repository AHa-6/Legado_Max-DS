package io.legado.app.ui.association

import android.content.Context
import android.net.Uri
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.ApplicationThemeManager
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.ThemeConfig
import io.legado.app.utils.externalFiles
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Confirms one detected type and delegates writes to the existing stores without applying it. */
internal suspend fun importSharedPackage(
    context: Context,
    preview: SharedImportPreview,
    options: ApplicationThemeManager.ImportOptions,
): String {
    val source = File(requireNotNull(Uri.parse(preview.source).path))
    // Confirm against the same private bytes again before the first persistent write.
    val checked = readSharedImportFile(source, preview.displayName)
    require(checked.type == preview.type && checked.itemCount == preview.itemCount)
    currentCoroutineContext().ensureActive()
    val count = when (preview.type) {
        SharedImportType.APPLICATION_THEME -> {
            ApplicationThemeManager.saveImportOptions(context, options)
            ApplicationThemeManager.importFile(source, options)
            1
        }
        SharedImportType.READING_THEME_PACKAGE -> {
            importSharedReadingTheme(context, source)
            1
        }
        SharedImportType.BUBBLE_PACKAGE -> {
            val imported = BubblePackageManager.importZip(source)
            if (imported.size != preview.itemCount) {
                // The store can skip a bad item; report actual partial writes instead of success.
                throw IllegalStateException(context.getString(R.string.shared_package_partial, imported.size, preview.itemCount))
            }
            imported.size
        }
        else -> throw IllegalArgumentException(context.getString(R.string.shared_package_unknown))
    }
    return context.getString(R.string.shared_package_done, count)
}

/**
 * This checkout has no ThemePackageManager ZIP importer. Convert the actual appearance theme
 * envelope into ThemeConfig.Config and use its existing writer. Only the referenced background
 * asset is copied; no active theme or application-theme record is created.
 */
private suspend fun importSharedReadingTheme(context: Context, source: File) {
    ZipFile(source).use { zip ->
        val marker = zip.entries().asSequence().single { !it.isDirectory && it.name.substringAfterLast('/') == "theme.json" }
        val data = zip.getInputStream(marker).use { readSharedObject(it, SharedImportPackageError.READING_THEME) }
        val config = readSharedThemeConfig(data)
        val background = config.backgroundImgPath?.takeIf { it.isNotBlank() }
        var copiedAsset: File? = null
        var saved = false
        try {
            if (background != null && !background.startsWith("https://", true) && !background.startsWith("http://", true)) {
                val prefix = marker.name.substringBeforeLast('/', "")
                val candidates = listOfNotNull(
                    zip.getEntry(if (prefix.isBlank()) background else "$prefix/$background"),
                    zip.getEntry(background),
                ).filterNot { it.isDirectory }.distinctBy { it.name }
                val asset = candidates.firstOrNull() ?: zip.entries().asSequence().filter {
                    !it.isDirectory && it.name.startsWith(if (prefix.isBlank()) "" else "$prefix/") &&
                        it.name.substringAfterLast('/') == background.substringAfterLast('/').substringAfterLast('\\')
                }.toList().singleOrNull() ?: throw SharedImportPackageException(SharedImportPackageError.READING_THEME)
                val directory = File(context.externalFiles, if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage)
                if (!directory.isDirectory && !directory.mkdirs()) throw IllegalStateException(context.getString(R.string.shared_import_cache_failed))
                val extension = asset.name.substringAfterLast('.', "img")
                    .takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) } ?: "img"
                val target = File(directory, "shared_theme_${UUID.randomUUID()}.$extension")
                copiedAsset = target
                zip.getInputStream(asset).use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val size = input.read(buffer)
                            if (size < 0) break
                            output.write(buffer, 0, size)
                        }
                    }
                }
                config.backgroundImgPath = target.absolutePath
            }
            currentCoroutineContext().ensureActive()
            ThemeConfig.addConfig(config)
            saved = true
        } finally {
            // Only remove a new unreferenced file created by this attempt, never an old user asset.
            if (!saved) copiedAsset?.delete()
        }
    }
}

internal fun sharedImportError(context: Context, error: Throwable): String {
    val reason = (error as? SharedImportPackageException)?.reason
    val resource = when (reason) {
        SharedImportPackageError.BINARY -> R.string.shared_package_binary
        SharedImportPackageError.DAMAGED -> R.string.shared_package_damaged
        SharedImportPackageError.MIXED -> R.string.shared_package_mixed
        SharedImportPackageError.VOLUMES -> R.string.shared_package_volumes
        SharedImportPackageError.LIMIT -> R.string.shared_package_limit
        SharedImportPackageError.APPLICATION_THEME -> R.string.shared_package_application_invalid
        SharedImportPackageError.READING_THEME -> R.string.shared_package_reading_invalid
        SharedImportPackageError.READING_CONFIG -> R.string.shared_package_reading_config_unsupported
        SharedImportPackageError.BUBBLE -> R.string.shared_package_bubble_invalid
        SharedImportPackageError.WELCOME -> R.string.shared_package_welcome_unsupported
        SharedImportPackageError.NAVIGATION -> R.string.shared_package_navigation_unsupported
        SharedImportPackageError.COMPONENT -> R.string.shared_package_component_unsupported
        SharedImportPackageError.UNKNOWN -> R.string.shared_package_unknown
        null -> null
    }
    val detail = resource?.let { context.getString(it) } ?: error.localizedMessage ?: context.getString(R.string.wrong_format)
    return context.getString(R.string.shared_import_failed, detail)
}
