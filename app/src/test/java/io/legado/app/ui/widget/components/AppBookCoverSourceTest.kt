package io.legado.app.ui.widget.components

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 封面来源优先级的回归源；本轮只保存，不运行 JUnit。 */
class AppBookCoverSourceTest {
    @Test
    fun galleryStillWinsWhenDefaultCoverIsForced() {
        val source = resolveAppBookCoverSource("gallery", "original", true, true)

        assertEquals(AppBookCoverSourceKind.IMAGE, source.kind)
        assertEquals("gallery", source.path)
        assertEquals("original", source.fallbackPath)
        assertFalse(source.drawsTextOverlay(loadFailed = false))
    }

    @Test
    fun originalRemainsAvailableWhenGalleryImageFails() {
        val source = resolveAppBookCoverSource("missing-gallery", "original", false, false)

        assertEquals("original", source.fallbackPath)
        assertTrue(source.drawsTextOverlay(loadFailed = true))
    }

    @Test
    fun identicalGalleryAndOriginalAreNotRequestedTwice() {
        val source = resolveAppBookCoverSource("same", "same", false, false)

        assertNull(source.fallbackPath)
    }

    @Test
    fun htmlIsUsedOnlyWithoutAnImageAndPrecedesForcedDefault() {
        val source = resolveAppBookCoverSource(null, "  ", true, true)

        assertEquals(AppBookCoverSourceKind.HTML, source.kind)
        assertNull(source.path)
        assertFalse(source.drawsTextOverlay(loadFailed = false))
        // HTML 已包含排版；渲染失败回默认也不能再叠一层竖排书名。
        assertFalse(source.drawsTextOverlay(loadFailed = true))
    }

    @Test
    fun actualImagePrecedesHtmlWhenDefaultIsNotForced() {
        val source = resolveAppBookCoverSource(null, "original", false, true)

        assertEquals(AppBookCoverSourceKind.IMAGE, source.kind)
        assertEquals("original", source.path)
        assertNull(source.fallbackPath)
    }

    @Test
    fun forcedDefaultSuppressesOriginalWhenNoGalleryMatches() {
        val source = resolveAppBookCoverSource(null, "original", true, true)

        assertEquals(AppBookCoverSourceKind.DEFAULT, source.kind)
        assertTrue(source.drawsTextOverlay(loadFailed = false))
    }

    @Test
    fun missingImageWithoutHtmlUsesDefaultAndTextOverlay() {
        val source = resolveAppBookCoverSource(null, null, false, false)

        assertEquals(AppBookCoverSourceKind.DEFAULT, source.kind)
        assertTrue(source.drawsTextOverlay(loadFailed = false))
    }

    @Test
    fun htmlEnableAndDisableReclassifyTheSameRetainedResolver() = runTest {
        var enabled = false
        var galleryCalls = 0
        var htmlChecks = 0
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = null,
            getGalleryCover = { _, _ -> galleryCalls++; null },
            useDefaultCover = { false },
            isHtmlApplicable = { name -> htmlChecks++; enabled && !name.isNullOrBlank() },
        )

        assertEquals(AppBookCoverSourceKind.DEFAULT, resolver.resolve("书名").kind)
        enabled = true
        val html = resolver.resolve("书名")
        assertEquals(AppBookCoverSourceKind.HTML, html.kind)
        assertFalse(html.drawsTextOverlay(loadFailed = true))
        enabled = false
        val fallback = resolver.resolve("书名")
        assertEquals(AppBookCoverSourceKind.DEFAULT, fallback.kind)
        assertTrue(fallback.drawsTextOverlay(loadFailed = false))
        assertEquals(1, galleryCalls)
        assertEquals(3, htmlChecks)
    }

    @Test
    fun emptyAndNonemptyTemplateChangesReclassifyWithoutSelectingGalleryAgain() = runTest {
        var template = ""
        var galleryCalls = 0
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = "  ",
            getGalleryCover = { _, _ -> galleryCalls++; null },
            useDefaultCover = { true },
            isHtmlApplicable = { name -> !name.isNullOrBlank() && template.isNotBlank() },
        )

        assertEquals(AppBookCoverSourceKind.DEFAULT, resolver.resolve("书名").kind)
        template = "<main>{{bookName}}</main>"
        assertEquals(AppBookCoverSourceKind.HTML, resolver.resolve("书名").kind)
        template = "   "
        assertEquals(AppBookCoverSourceKind.DEFAULT, resolver.resolve("书名").kind)
        assertEquals(1, galleryCalls)
    }

    @Test
    fun nonemptyTemplateRefreshChangesOnlyTheHtmlRequestVersion() = runTest {
        var galleryCalls = 0
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = null,
            getGalleryCover = { _, _ -> galleryCalls++; null },
            useDefaultCover = { false },
            isHtmlApplicable = { true },
        )

        val first = resolver.resolve("书名", htmlConfigVersion = 1)
        val refreshed = resolver.resolve("书名", htmlConfigVersion = 2)
        assertEquals(AppBookCoverSourceKind.HTML, refreshed.kind)
        assertEquals(1, first.htmlConfigVersion)
        assertEquals(2, refreshed.htmlConfigVersion)
        assertFalse(first == refreshed)
        assertEquals(1, galleryCalls)
    }

    @Test
    fun repeatedResolutionAndNameOrDefaultChangesKeepTheFirstGallerySelection() = runTest {
        var galleryCalls = 0
        var forcedDefault = false
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = "original",
            getGalleryCover = { identity, path ->
                assertEquals("book", identity)
                assertEquals("original", path)
                galleryCalls++
                "gallery-$galleryCalls"
            },
            useDefaultCover = { forcedDefault },
            isHtmlApplicable = { error("An image must bypass HTML configuration") },
        )

        var firstSource: AppBookCoverSource? = null
        repeat(4) { index ->
            forcedDefault = index % 2 == 0
            val source = resolver.resolve("书名-$index", htmlConfigVersion = index)
            assertEquals(AppBookCoverSourceKind.IMAGE, source.kind)
            assertEquals("gallery-1", source.path)
            assertEquals("original", source.fallbackPath)
            if (index == 0) firstSource = source else assertEquals(firstSource, source)
        }
        assertEquals(1, galleryCalls)
    }

    @Test
    fun changedIdentityOrOriginalPathGetsItsOwnGallerySelection() = runTest {
        val requests = mutableListOf<Pair<String?, String?>>()
        val gallery: (String?, String?) -> String? = { identity, path ->
            requests.add(identity to path)
            null
        }
        suspend fun resolve(identity: String, path: String) {
            val resolver = AppBookCoverSourceResolver(
                galleryIdentity = identity,
                coverPath = path,
                getGalleryCover = gallery,
                useDefaultCover = { false },
                isHtmlApplicable = { error("Original image must bypass HTML configuration") },
            )
            assertEquals(path, resolver.resolve("书名").path)
        }

        resolve("first-book", "original")
        resolve("second-book", "original")
        resolve("second-book", "changed-original")
        assertEquals(listOf(
            "first-book" to "original",
            "second-book" to "original",
            "second-book" to "changed-original",
        ), requests)
    }

    @Test
    fun defaultPreferenceIsReadAgainWithoutChangingTheGallerySelection() = runTest {
        var forcedDefault = false
        var galleryCalls = 0
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = "original",
            getGalleryCover = { _, _ -> galleryCalls++; null },
            useDefaultCover = { forcedDefault },
            isHtmlApplicable = { error("Original image must bypass HTML configuration") },
        )

        assertEquals(AppBookCoverSourceKind.IMAGE, resolver.resolve("书名").kind)
        forcedDefault = true
        assertEquals(AppBookCoverSourceKind.DEFAULT, resolver.resolve("书名").kind)
        forcedDefault = false
        assertEquals(AppBookCoverSourceKind.IMAGE, resolver.resolve("书名").kind)
        assertEquals(1, galleryCalls)
    }

    @Test
    fun galleryAndConfigurationReadsDoNotRunOnTheCallingThread() = runTest {
        val callingThread = Thread.currentThread()
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = null,
            getGalleryCover = { _, _ ->
                assertFalse(Thread.currentThread() === callingThread)
                null
            },
            useDefaultCover = {
                assertFalse(Thread.currentThread() === callingThread)
                false
            },
            isHtmlApplicable = {
                assertFalse(Thread.currentThread() === callingThread)
                true
            },
        )

        assertEquals(AppBookCoverSourceKind.HTML, resolver.resolve("书名").kind)
    }

    @Test
    fun cancelledHtmlCheckPropagatesAndRetainsTheSelectedGallery() = runTest {
        var cancelled = true
        var galleryCalls = 0
        val resolver = AppBookCoverSourceResolver(
            galleryIdentity = "book",
            coverPath = null,
            getGalleryCover = { _, _ -> galleryCalls++; null },
            useDefaultCover = { false },
            isHtmlApplicable = {
                if (cancelled) throw CancellationException("HTML applicability cancelled")
                true
            },
        )

        try {
            resolver.resolve("书名")
            error("Cancellation must not turn into a default cover")
        } catch (_: CancellationException) {
            // 仅确认取消透传；下一次配置判定仍复用先前的空图集结果。
        }
        cancelled = false
        assertEquals(AppBookCoverSourceKind.HTML, resolver.resolve("书名").kind)
        assertEquals(1, galleryCalls)
    }

    @Test
    fun blankOriginalIsNotAnImageFallbackForGallery() {
        val source = resolveAppBookCoverSource("gallery", "  ", false, true)

        assertEquals(AppBookCoverSourceKind.IMAGE, source.kind)
        assertNull(source.fallbackPath)
    }
}
