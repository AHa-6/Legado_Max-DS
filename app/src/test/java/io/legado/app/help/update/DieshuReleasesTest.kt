package io.legado.app.help.update

import com.google.gson.Gson
import io.legado.app.constant.AppConst
import io.legado.app.help.update.UpdateCheck.Reason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DieshuReleasesTest {
    private val url = "https://github.com/AHa-6/Legado_Max-DS/releases/download"
    private val debugName = "dieshu-20261209-0456-e789473.apk"
    private val arm = "legado_beta_3.26.120912_release_arm64-v8a.apk"
    private val arm32 = "legado_beta_3.26.120912_release_armeabi-v7a.apk"
    private val universal = "legado_beta_3.26.120912_release_universal.apk"

    private fun asset(name: String, tag: String = "v3.26.120912") = Asset(
        name = name,
        apkUrl = "$url/$tag/$name",
        contentType = "application/octet-stream",
        state = "uploaded",
    )

    private fun release(vararg names: String) = GithubRelease(
        assets = names.map { asset(it) },
        body = "说明",
        isPreRelease = true,
        publishedAt = "2026-12-09T04:56:32Z",
    )

    @Test
    fun `识别蝶书调试附件及空说明并按北京时间比较版本码`() = runTest {
        val json = """{
            "tag_name":"build-e789473", "name":"蝶书 debug e789473", "prerelease":true,
            "published_at":"2026-12-09T04:56:32Z", "body":null, "assets":[{
              "name":"$debugName", "state":"uploaded", "size":73748710,
              "content_type":"application/vnd.android.package-archive",
              "browser_download_url":"$url/build-e789473/$debugName"
            }]
        }"""
        val apk = Gson().fromJson(json, GithubRelease::class.java).gitReleaseToAppReleaseInfo().single()
        assertEquals(debugName, apk.name)
        assertEquals("", apk.note)
        assertEquals(AppVariant.BETA_RELEASE, apk.appVariant)
        assertTrue(apk.isDebug)
        assertEquals("2026-12-09 12:56", apk.versionName)
        assertTrue(apk.isNewerThan("3.26.120912debug", 263431220L))
        assertFalse(apk.isNewerThan("3.26.120912debug", 263431256L))
        assertFalse(apk.isNewerThan("3.26.120913debug", 263431300L))
    }

    @Test
    fun `蝶书五次同类预发布按发布时间只列最新附件并且不推断架构`() = runTest {
        assertEquals("https://github.com/AHa-6/Legado_Max-DS/releases", DieshuReleases.PAGE)
        assertEquals("https://api.github.com/repos/AHa-6/Legado_Max-DS/releases?per_page=20", DieshuReleases.API)
        val releases = listOf(
            "dieshu-20261202-0444-900a055.apk" to "2026-12-02T04:45:01Z",
            "dieshu-20261206-0408-5f3e31c.apk" to "2026-12-06T04:08:59Z",
            "dieshu-20261206-1602-86434c3.apk" to "2026-12-06T16:02:57Z",
            "dieshu-20261208-1308-5214e79.apk" to "2026-12-08T13:08:31Z",
            debugName to "2026-12-09T04:56:32Z",
        ).map { (name, published) ->
            val revision = name.substringAfterLast('-').removeSuffix(".apk")
            release().copy(
                title = "蝶书 debug $revision",
                publishedAt = published,
                assets = listOf(asset(name, "build-$revision")),
            )
        }
        assertTrue(releases.all { it.gitReleaseToAppReleaseInfo().size == 1 })
        val latest = DieshuReleases.latestPackages(releases).single()
        assertEquals(debugName, latest.name)
        assertEquals("$url/build-e789473/$debugName", latest.downloadUrl)
        assertNull(latest.abi)
        assertTrue(latest.isDebug)
    }

    @Test
    fun `跨日时间正确换算且同一二进制不重复提示`() = runTest {
        val name = "dieshu-20261206-1602-86434c3.apk"
        val digest = "sha256:" + "b".repeat(64)
        val apk = release().copy(assets = listOf(asset(name).copy(size = 100L, digest = digest)))
            .gitReleaseToAppReleaseInfo().single()
        assertEquals("2026-12-07 00:02", apk.versionName)
        assertTrue(apk.isNewerThan("3.26.120623debug", 263402358L))
        assertTrue(apk.matchesInstalled(100L) { digest })
        assertFalse(apk.matchesInstalled(100L) { "sha256:" + "c".repeat(64) })
        assertFalse(apk.matchesInstalled(99L) { error("different size, no need to hash") })
    }

    @Test
    fun `过滤草稿及无效或其他仓库的附件`() = runTest {
        val valid = asset(arm)
        val bad = listOf(
            null, asset("readme.md"), asset("notes.apk"), asset("dieshu-20260231-0001-abcdef1.apk"),
            valid.copy(state = "new"), valid.copy(contentType = "text/html"),
            valid.copy(apkUrl = valid.apkUrl!!.replace("Legado_Max-DS", "Another")),
            valid.copy(apkUrl = "$url/test/wrong.apk"), valid.copy(apkUrl = null),
        )
        assertTrue(release(arm).copy(draft = true).gitReleaseToAppReleaseInfo().isEmpty())
        assertTrue(release().copy(assets = null).gitReleaseToAppReleaseInfo().isEmpty())
        assertEquals(listOf(arm), release().copy(assets = bad + valid).gitReleaseToAppReleaseInfo().map { it.name })
    }

    @Test
    fun `每类采用最新一组架构且按设备优先级选包`() = runTest {
        val older = release("legado_beta_3.26.120811_release_universal.apk")
            .copy(publishedAt = "2026-12-08T03:10:00Z")
        val latest = release(arm32, universal, arm, arm)
        val packages = DieshuReleases.latestPackages(listOf(older, latest))
        assertEquals(listOf(arm32, universal, arm), packages.map { it.name })
        fun choose(abis: List<String>) = DieshuReleases.preferred(packages, AppVariant.BETA_RELEASE, false, abis)
        assertEquals(arm, choose(listOf("arm64-v8a", "armeabi-v7a"))?.name)
        assertEquals(arm32, choose(listOf("armeabi-v7a"))?.name)
        assertEquals(universal, choose(listOf("x86_64"))?.name)
        assertNull(DieshuReleases.preferred(packages, AppVariant.BETA_RELEASE, true, listOf("arm64-v8a")))
        assertNull(DieshuReleases.preferred(packages, AppVariant.BETA_LEGACY, false, listOf("arm64-v8a")))
        assertNull(DieshuReleases.preferred(release(arm).gitReleaseToAppReleaseInfo(), AppVariant.BETA_RELEASE, false, listOf("x86")))
    }

    @Test
    fun `支持中文编码的附件并按整次发布排序`() = runTest {
        val name = "legado_兼容版_3.26.120912_legacy_arm64-v8a.apk"
        val encoded = name.replace("兼容版", "%E5%85%BC%E5%AE%B9%E7%89%88")
        val apk = asset(name).copy(apkUrl = "$url/v3/$encoded", createdAt = "2026-12-11T00:00:00Z")
        val previous = release().copy(assets = listOf(apk), publishedAt = "2026-12-08T03:10:00Z")
        val current = release("legado_compat_3.26.120913_legacy_universal.apk", arm)
        val result = DieshuReleases.latestPackages(listOf(previous, current, release(debugName)))
        assertEquals(3, result.size)
        assertFalse(result.any { it.name == name })
        val fallback = previous.copy(publishedAt = null).gitReleaseToAppReleaseInfo().single()
        assertEquals(AppVariant.BETA_LEGACY, fallback.appVariant)
        assertEquals("arm64-v8a", fallback.abi)
        assertFalse(fallback.matchesInstalled(0L) { error("no digest") })
        assertTrue(previous.copy(publishedAt = null, assets = listOf(apk.copy(createdAt = "bad")))
            .gitReleaseToAppReleaseInfo().isEmpty())
    }

    @Test
    fun `读取明确的构建标记并核对规范化后的下载路径`() = runTest {
        val tagged = release(arm).copy(title = "蝶书 debug abcd123", isPreRelease = false)
        assertTrue(tagged.gitReleaseToAppReleaseInfo().single().isDebug)
        assertFalse(release(debugName).copy(title = "蝶书 release e789473")
            .gitReleaseToAppReleaseInfo().single().isDebug)
        assertFalse(DieshuReleases.isDownload("$url/../../../../other/repo/releases/download/v1/$arm", arm))
        assertFalse(DieshuReleases.isDownload("$url/v1/$arm", arm32))
        assertFalse(DieshuReleases.isDownload("$url/v1/../$arm", "../$arm"))
        assertTrue(release("unrelated_1.0.apk").gitReleaseToAppReleaseInfo().isEmpty())
    }

    @Test
    fun `手动检查已是最新或没有匹配项时仍能浏览可用安装包`() = runTest {
        val items = DieshuReleases.latestPackages(listOf(release(arm, universal, debugName)))
        val installed = AppConst.AppInfo(versionCode = 263431256L, versionName = "3.26.120912debug")
        suspend fun check(variant: AppVariant, packages: List<AppReleaseInfo> = items) =
            AppUpdateGitHub.evaluate(packages, variant, true, listOf("arm64-v8a"), installed) {
                error("Do not read the installed APK for an old, missing or incompatible build")
            } as UpdateCheck.NoUpdate

        val current = check(AppVariant.BETA_RELEASE)
        assertEquals(Reason.CURRENT, current.reason)
        assertEquals(listOf(arm, universal, debugName), current.variants.map { it.fileName })
        assertTrue(current.variants.all { it.updateLog.isEmpty() })
        val incompatible = check(AppVariant.BETA_LEGACY)
        assertEquals(Reason.INCOMPATIBLE, incompatible.reason)
        assertEquals(current.variants, incompatible.variants)
        val empty = check(AppVariant.BETA_RELEASE, emptyList())
        assertEquals(Reason.EMPTY, empty.reason)
        assertTrue(empty.variants.isEmpty())
    }

    @Test
    fun `仅更新且不同的安装包弹出含说明的详情`() = runTest {
        val items = DieshuReleases.latestPackages(listOf(release(debugName, arm)))
        val installed = AppConst.AppInfo(versionCode = 263431220L, versionName = "3.26.120912debug")
        suspend fun check(sameBinary: Boolean) = AppUpdateGitHub.evaluate(
            items, AppVariant.BETA_RELEASE, true, listOf("arm64-v8a"), installed,
        ) { sameBinary }

        val update = check(false) as UpdateCheck.Available
        assertEquals(debugName, update.update.fileName)
        assertEquals("说明", update.update.updateLog)
        assertEquals(listOf(debugName, arm), update.variants.map { it.fileName })
        val current = check(true) as UpdateCheck.NoUpdate
        assertEquals(Reason.CURRENT, current.reason)
        assertEquals(update.variants, current.variants)
    }

    @Test
    fun `检查摘要时取消请求会将原取消异常交给调用方`() = runTest {
        val cancelled = CancellationException("cancelled")
        val installed = AppConst.AppInfo(versionCode = 263431220L, versionName = "3.26.120912debug")
        try {
            AppUpdateGitHub.evaluate(
                release(debugName).gitReleaseToAppReleaseInfo(), AppVariant.BETA_RELEASE,
                true, listOf("arm64-v8a"), installed,
            ) { throw cancelled }
            error("Expected cancellation")
        } catch (e: CancellationException) {
            assertTrue(e === cancelled)
        }
    }

    @Test
    fun `同一发布保留不同包名且预发布与调试构建分开识别`() = runTest {
        val items = release(arm, "legado_compat_3.26.120912_legacy_universal.apk",
            "legado_plus_3.26.120912_releaseS_universal.apk", debugName).gitReleaseToAppReleaseInfo()
        assertEquals(listOf(AppVariant.BETA_RELEASE, AppVariant.BETA_LEGACY, AppVariant.BETA_COEXIST,
            AppVariant.BETA_RELEASE), items.map { it.appVariant })
        assertEquals(listOf(false, false, false, true), items.map { it.isDebug })
        assertTrue(items.first().isNewerThan("3.26.120911"))
        assertFalse(items.first().isNewerThan("3.26.120912"))
        assertEquals(debugName, DieshuReleases.preferred(items, AppVariant.BETA_RELEASE, true, listOf("arm64-v8a"))?.name)
    }
}
