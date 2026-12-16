package io.legado.app.help.update

import io.legado.app.exception.NoStackTraceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateMirrorTest {
    private val api = "https://api.github.com/repos/AHa-6/Legado_Max-DS/releases?per_page=20"
    private val apk = "https://github.com/AHa-6/Legado_Max-DS/releases/download/build-test/dieshu-test.apk"

    @Test
    fun `空前缀表示直连而配置前缀先镜像再回退`() {
        assertEquals(listOf(api), UpdateMirror.urlCandidates(api, ""))
        assertEquals(
            listOf("https://mirror.example/https://api.github.com/repos/AHa-6/Legado_Max-DS/releases?per_page=20", api),
            UpdateMirror.urlCandidates(api, "https://mirror.example/"),
        )
    }

    @Test
    fun `下载地址使用相同的自定义镜像前缀`() {
        assertEquals(
            "https://mirror.example/$apk",
            UpdateMirror.urlCandidates(apk, "https://mirror.example/").first(),
        )
    }

    @Test
    fun `仅接受安全的 HTTPS 镜像前缀`() {
        assertTrue(UpdateMirror.isValidPrefix(""))
        assertTrue(UpdateMirror.isValidPrefix("https://mirror.example/"))
        assertTrue(UpdateMirror.isValidPrefix("https://mirror.example/github/"))
        assertFalse(UpdateMirror.isValidPrefix("http://mirror.example/"))
        assertFalse(UpdateMirror.isValidPrefix("https://mirror.example"))
        assertFalse(UpdateMirror.isValidPrefix("https://user@mirror.example/"))
        assertFalse(UpdateMirror.isValidPrefix("https://mirror.example/?token=x"))
        assertFalse(UpdateMirror.isValidPrefix("https://mirror.example/#fragment"))
        assertFalse(UpdateMirror.isValidPrefix("https://mirror.example:8443/"))
    }

    private val prefix = "https://mirror.example/"
    private val name = "dieshu-20261209-0456-e789473.apk"
    private val fileUrl = "${DieshuReleases.PAGE}/download/build-e789473/$name"
    private val response = """[{
        "published_at":"2026-12-09T04:56:32Z", "assets":[{
          "name":"$name", "state":"uploaded", "content_type":"application/octet-stream",
          "size":8192, "digest":"sha256:${"a".repeat(64)}", "browser_download_url":"$fileUrl"
        }]
    }]"""

    @Test
    fun `有效镜像只请求一次且保留原始下载地址与校验字段`() = runTest {
        val calls = mutableListOf<String>()
        val result = AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
            calls += url
            response
        }
        assertEquals(listOf(prefix + api), calls)
        val pkg = result.single()
        assertEquals(fileUrl, pkg.downloadUrl)
        assertEquals(8192L, pkg.size)
        assertEquals("sha256:" + "a".repeat(64), pkg.digest)
    }

    @Test
    fun `镜像返回网页或无效附件时重新请求原站`() = runTest {
        for (invalid in listOf(
            "<html>login</html>", "", "[", "{}", "[null]", "[{}]", "[]",
            response.replace("github.com", "example.org"), response.replace(fileUrl, "$fileUrl#bad"),
        )) {
            val calls = mutableListOf<String>()
            val packages = AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                if (url == api) response else invalid
            }
            assertEquals(listOf(prefix + api, api), calls)
            assertEquals(name, packages.single().name)
        }
    }

    @Test
    fun `镜像提供异常摘要不能降级为无摘要下载`() = runTest {
        for (bad in listOf("sha256:abc", "sha256:" + "c".repeat(129), "md5:abcd")) {
            val calls = mutableListOf<String>()
            val packages = AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                if (url == api) response else response.replace("sha256:" + "a".repeat(64), bad)
            }
            assertEquals(listOf(prefix + api, api), calls)
            assertEquals("sha256:" + "a".repeat(64), packages.single().digest)
        }
    }

    @Test
    fun `镜像中的旧包或其他变体有效也不能掩盖损坏的候选包`() = runTest {
        val broken = response.replace("sha256:" + "a".repeat(64), "sha256:bad")
        val older = response.replace("20261209", "20261208").replace("2026-12-09", "2026-12-08")
        val other = response.replace(name, "legado_compat_3.26.120912_legacy_universal.apk")
        for (valid in listOf(older, other)) {
            val mixed = broken.dropLast(1) + "," + valid.drop(1)
            val calls = mutableListOf<String>()
            val packages = AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                if (url == api) response else mixed
            }
            assertEquals(listOf(prefix + api, api), calls)
            assertEquals(name, packages.single().name)
            val direct = AppUpdateGitHub.fetchPackages("", "error") { mixed }
            assertEquals(1, direct.size)
            assertFalse(direct.single().name == name)
        }
    }

    @Test
    fun `镜像混有说明文件或草稿仍可使用有效发布`() = runTest {
        val extra = """{"assets":[{"name":"notes.md"}]},{"draft":true,"assets":[{"name":"$name"}]}"""
        val calls = mutableListOf<String>()
        val packages = AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
            calls += url
            "[$extra," + response.drop(1)
        }
        assertEquals(listOf(prefix + api), calls)
        assertEquals(name, packages.single().name)
    }

    @Test
    fun `镜像超时或网络异常会回退且直连空列表仍表示无附件`() = runTest {
        for (timeout in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val packages = AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                if (url != api) {
                    if (timeout) delay(20_000L) else throw java.io.IOException("offline")
                }
                "[]"
            }
            assertEquals(listOf(prefix + api, api), calls)
            assertTrue(packages.isEmpty())
        }
    }

    @Test
    fun `未设镜像时保留原有十秒检查窗口`() = runTest {
        val calls = mutableListOf<String>()
        val packages = AppUpdateGitHub.fetchPackages("", "error") { url ->
            calls += url
            delay(6_000L)
            response
        }
        assertEquals(listOf(api), calls)
        assertEquals(name, packages.single().name)
    }

    @Test
    fun `调用方取消或超时不得触发下一次请求`() = runTest {
        val calls = mutableListOf<String>()
        val cancelled = CancellationException("user")
        try {
            AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                throw cancelled
            }
            error("Expected cancellation")
        } catch (e: CancellationException) {
            assertTrue(e === cancelled)
        }
        assertEquals(listOf(prefix + api), calls)
        calls.clear()
        val result = withTimeoutOrNull(10L) {
            AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                delay(500L)
                response
            }
        }
        assertNull(result)
        assertEquals(listOf(prefix + api), calls)
    }

    @Test
    fun `两次均解析失败只报一次错误`() = runTest {
        val calls = mutableListOf<String>()
        try {
            AppUpdateGitHub.fetchPackages(prefix, "error") { url ->
                calls += url
                "<html>not a release</html>"
            }
            error("Expected error")
        } catch (e: NoStackTraceException) {
            assertEquals("error", e.message)
        }
        assertEquals(listOf(prefix + api, api), calls)
    }

    @Test
    fun `拒绝带片段或查询的附件和不规范原始链接`() {
        for (link in listOf(
            "$fileUrl#fragment", "$fileUrl?ref=bad", " $fileUrl", fileUrl.replace("/download/", "/download/../download/"),
            fileUrl.replace("github.com", "other.example"), fileUrl.replace("build-e789473", "a%2Fb"),
        )) {
            assertFalse(link, DieshuReleases.isDownload(link, name))
        }
        assertTrue(DieshuReleases.isDownload(fileUrl.replace("github.com", "GITHUB.COM"), name))
        assertFalse(UpdateMirror.isValidPrefix("mirror.example/"))
        assertFalse(UpdateMirror.isValidPrefix("https://mirror.example/%2E%2E/"))
        assertFalse(UpdateMirror.isValidPrefix("https://mirror.example:0/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `不允许将任意主机交给更新镜像`() {
        UpdateMirror.urlCandidates("https://example.org/releases.apk", "https://mirror.example/")
    }
}
