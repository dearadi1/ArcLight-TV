package tv.arclight.data

import kotlinx.coroutines.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdatePackagesTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val release = requireNotNull(Release.parse("v1.2.3"))
    private val current = requireNotNull(Release.parse("1.2.2"))
    private val body = "synthetic-apk"
    private val digest = MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).toHexString()
    private val asset = ReleaseAsset(release, digest)
    private val html = """<li><a href="${asset.url.toHttpUrl().encodedPath}">APK</a><span>sha256:$digest</span></li>"""
    private val partial get() = File(folder.root, "${asset.name}.part")
    private val ready get() = File(folder.root, "ready/${asset.name}.apk")
    private var freeBytes = Long.MAX_VALUE
    private val transfer by lazy {
        UpdateTransfer(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val local = server.url(request.url.encodedPath)
            chain.proceed(request.newBuilder().url(local).build())
        }.build()) { freeBytes }
    }
    private var inspections = 0
    private val packages by lazy {
        UpdatePackages(folder.root, transfer, systemApi = 24) { file, version ->
            assertEquals(body, file.readText())
            assertEquals(release, version)
            inspections++
        }
    }

    @Before fun start() { server.start() }
    @After fun stop() { server.close() }

    private fun respond(data: String) {
        server.enqueue(MockResponse.Builder().body(data).build())
    }

    private fun redirect(location: String) {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", location).build())
    }

    private suspend fun expectFailure(block: suspend () -> Unit) {
        try {
            block()
            fail("不应接受无效安装包")
        } catch (_: IOException) {
            assertFalse(ready.exists())
        }
    }

    private val latestJson = """{"tag_name":"v1.2.3","html_url":"${release.page}","draft":false,"prerelease":false}"""

    @Test fun latestUsesFreshGetWithoutFollowingTheRedirect() = runBlocking {
        redirect(release.page)
        assertEquals(release, transfer.latest())
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/dearadi1/ArcLight-TV/releases/latest", request.url.encodedPath)
        assertEquals("no-cache", request.headers["Cache-Control"])
        assertEquals(1, server.requestCount)
    }

    @Test fun unavailableWebOrUnexpectedRedirectFallsBackToTheOfficialApi() = runBlocking {
        for (web in listOf(
            MockResponse.Builder().code(405).build(),
            MockResponse.Builder().body("login").build(),
            MockResponse.Builder().code(302).addHeader("Location", "https://example.org/tag/v1.2.3").build(),
        )) {
            server.enqueue(web)
            respond(latestJson)
            assertEquals(release, transfer.latest())
            server.takeRequest()
            val api = server.takeRequest()
            assertEquals("/repos/dearadi1/ArcLight-TV/releases/latest", api.url.encodedPath)
            assertEquals("application/vnd.github+json", api.headers["Accept"])
            assertNull(api.headers["Authorization"])
            assertNull(api.headers["Cookie"])
        }
    }

    @Test fun apiCannotSupplyDraftsPreviewsOrMismatchedPages() = runBlocking {
        for (invalid in listOf(
            latestJson.replace("draft\":false", "draft\":true"),
            latestJson.replace("prerelease\":false", "prerelease\":true"),
            latestJson.replace("v1.2.3", "v1.2.3-rc.1"),
            latestJson.replaceFirst("v1.2.3", "v9.9.9"),
            latestJson.replace("dearadi1", "other"),
            latestJson.replace("https:", "http:"),
            latestJson.replace("draft", "unknown"),
            "x".repeat(256 * 1024 + 1), "not json",
        )) {
            respond("")
            respond(invalid)
            assertNull(transfer.latest())
        }
        respond("")
        server.enqueue(MockResponse.Builder().code(403).body(latestJson).build())
        assertNull(transfer.latest())
    }

    @Test fun notesOnlyContainTheSelectedReleaseBody() {
        val page = """
            <h1>导航</h1><div data-test-selector="body-content" class="markdown-body">
            <p>下载 <strong><a href="/test">ArcLight-TV-v1.2.3.apk</a></strong>，安装指南</p>
            <h2>本次更新</h2>
            <ul><li>支持 <strong>字幕</strong> &amp; 音轨</li><li>修复 &lt; 按键 &#x1F3AC;</li></ul>
            <div class="note"><p>更多 <a href="https://example.org/">说明</a></p></div>
            <p>重启后生效<br>保留历史</p><p>APK SHA-256</p><p>$digest</p></div>
            <footer>其他版本</footer>
        """.trimIndent()
        assertEquals("本次更新\n• 支持 字幕 & 音轨\n• 修复 < 按键 🎬\n更多 说明\n重启后生效\n保留历史",
            release.notesFromPage(page))
        assertNull(release.notesFromPage("<div>导航</div>"))
        assertNull(release.notesFromPage("""<div data-test-selector="body-content">没有结束"""))
        assertNull(release.notesFromPage("""<div data-test-selector="body-content"><img src="unused"></div>"""))
    }

    @Test fun notesAreBoundedAndDoNotFollowRedirects() = runBlocking {
        redirect("https://example.org/release")
        assertNull(transfer.notes(release))
        assertEquals(1, server.requestCount)
        val page = """<div data-test-selector="body-content">${"正文".repeat(8_000)}</div>"""
        respond(page)
        val notes = requireNotNull(transfer.notes(release))
        assertEquals(12_001, notes.length)
        assertTrue(notes.endsWith("…"))
        val rows = """<div data-test-selector="body-content">${"<li>短行</li>".repeat(900)}</div>"""
        val bounded = requireNotNull(release.notesFromPage(rows))
        assertEquals(160, bounded.lines().count { it == "• 短行" })
        assertTrue(bounded.endsWith("…"))
    }

    @Test fun notesSurviveAnOfflineRestartAndAreCleanedAfterInstall() = runBlocking {
        respond("""<div data-test-selector="body-content"><p>支持离线字幕</p></div>""")
        assertEquals("支持离线字幕", packages.notes(release))
        assertEquals("/dearadi1/ArcLight-TV/releases/tag/v1.2.3", server.takeRequest().url.encodedPath)
        packages.cleanup(current)
        val restarted = UpdatePackages(folder.root, transfer, systemApi = 24) { _, _ -> }
        assertEquals("支持离线字幕", restarted.notes(release))
        assertEquals(1, server.requestCount)
        val unrelated = File(folder.root, "other.notes").apply { writeText("保留") }
        val future = File(folder.root, "v1.3.0.notes").apply { writeText("下次更新") }
        packages.cleanup(release)
        assertFalse(File(folder.root, "v1.2.3.notes").exists())
        assertTrue(unrelated.exists())
        assertTrue(future.exists())
    }

    @Test fun onlyMatchingAssetCanSupplyDigest() {
        assertEquals(asset, ReleaseAsset.parse(release, html))
        assertNull(ReleaseAsset.parse(release, html.replace("1.2.3", "1.2.4")))
        assertNull(ReleaseAsset.parse(release, html.replace("dearadi1", "other")))
        assertNull(ReleaseAsset.parse(release, html.replace(".apk", ".zip")))
        assertNull(ReleaseAsset.parse(release, html.replace(digest, "") + "<li>sha256:$digest</li>"))
        assertNull(ReleaseAsset.parse(release, html.replace(digest, "short")))
    }

    @Test fun redirectPolicyRejectsUntrustedTargetsBeforeConnecting() = runBlocking {
        val host = "release-assets.githubusercontent.com"
        listOf("http://$host/file", "https://$host:8443/file", "https://$host.example.com/file",
            "https://user@$host/file", "https://example.org/file", "/other/project").forEach { target ->
            redirect(target)
            expectFailure { transfer.download(asset, partial) {} }
        }
        assertEquals(6, server.requestCount)
        assertFalse(partial.exists())
    }

    @Test fun verifiedPackageIsSharedOnlyAfterSuccessAndReusedWithoutNetwork() = runBlocking {
        respond(html)
        redirect("https://release-assets.githubusercontent.com/file")
        respond(body)
        val percentages = mutableListOf<Int>()
        packages.prepare(release) { percentages.add(it) }
        assertEquals(100, percentages.last())
        assertTrue(ready.exists())
        assertFalse(partial.exists())
        assertEquals(1, inspections)
        packages.prepare(release) {}
        assertEquals(release, packages.restore(current))
        assertEquals(ready, packages.forInstall(release))
        assertEquals(3, server.requestCount)
        assertEquals(4, inspections)
        ready.appendText("modified")
        assertNull(packages.forInstall(release))
        assertFalse(ready.exists())
    }

    @Test fun damagedAndIncompatiblePackagesAreNeverPublished() = runBlocking {
        respond(html)
        respond("wrong")
        expectFailure { packages.prepare(release) {} }
        assertEquals(0, inspections)
        assertFalse(partial.exists())
        respond(html)
        respond(body)
        val wrongKey = UpdatePackages(folder.root, transfer, systemApi = 24) { _, _ -> throw UpdateProblem("签名不符") }
        expectFailure { wrongKey.prepare(release) {} }
        assertFalse(partial.exists())
    }

    @Test fun unchangedIncompatibleBuildIsNotFetchedAgainUntilManualRetry() = runBlocking {
        val incompatible = UpdatePackages(folder.root, transfer, systemApi = 24) { _, _ ->
            throw UpdateProblem("签名不符", incompatible = true)
        }
        respond(html)
        respond(body)
        expectFailure { incompatible.prepare(release) {} }
        assertFalse(partial.exists())
        respond(html)
        expectFailure { packages.prepare(release) {} }
        assertEquals(3, server.requestCount)
        respond(html)
        respond(body)
        packages.prepare(release, manual = true) {}
        assertTrue(ready.isFile)
        assertFalse(File(folder.root, "${asset.name}.rejected").exists())
    }

    @Test fun unsupportedApkCanBeDownloadedAgainAfterSystemUpgrade() = runBlocking {
        fun onSystem(api: Int) = UpdatePackages(folder.root, transfer, api) { _, _ ->
            verifyUpdateSdk(minimum = 26, current = api)
        }
        respond(html)
        respond(body)
        expectFailure { onSystem(24).prepare(release) {} }
        respond(html)
        expectFailure { onSystem(24).prepare(release) {} }
        assertEquals(3, server.requestCount)
        respond(html)
        respond(body)
        onSystem(26).prepare(release) {}
        assertTrue(ready.isFile)
        assertEquals(5, server.requestCount)
    }

    @Test fun interruptedTransferResumesUsingOnlyTheMissingBytes() = runBlocking {
        partial.writeText(body.take(4))
        respond(html)
        server.enqueue(MockResponse.Builder().code(206)
            .addHeader("Content-Range", "bytes 4-${body.lastIndex}/${body.length}").body(body.drop(4)).build())
        packages.prepare(release) {}
        assertEquals(body, ready.readText())
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("bytes=4-", request.headers["Range"])
        assertEquals("identity", request.headers["Accept-Encoding"])
    }

    @Test fun shiftedRangeIsRefusedAndFullResponseRestartsRatherThanAppending() = runBlocking {
        partial.writeText(body.take(4))
        server.enqueue(MockResponse.Builder().code(206)
            .addHeader("Content-Range", "bytes 3-${body.lastIndex}/${body.length}").body(body.drop(3)).build())
        expectFailure { transfer.download(asset, partial) {} }
        assertEquals(body.take(4), partial.readText())
        respond(body)
        transfer.download(asset, partial) {}
        assertEquals(body, partial.readText())
    }

    @Test fun lowDiskSpaceLeavesThePartialIntactAndNeverOffersInstall() = runBlocking {
        partial.writeText(body.take(4))
        freeBytes = 1024
        respond(html)
        respond(body)
        expectFailure { packages.prepare(release) {} }
        assertEquals(body.take(4), partial.readText())
        assertEquals(0, inspections)
    }

    @Test fun oversizedOrUnsatisfiableResponsesAreNotWritten() = runBlocking {
        server.enqueue(MockResponse.Builder().body("x").setHeader("Content-Length", MAX_APK_BYTES + 1).build())
        expectFailure { transfer.download(asset, partial) {} }
        assertFalse(partial.exists())
        partial.writeText("old")
        server.enqueue(MockResponse.Builder().code(416).build())
        expectFailure { transfer.download(asset, partial) {} }
        assertFalse(partial.exists())
    }

    @Test fun cancellationStopsTheWriterBeforeTheNextAttempt() = runBlocking {
        val started = CompletableDeferred<Unit>()
        server.enqueue(MockResponse.Builder().body("x".repeat(64 * 1024))
            .throttleBody(4096, 300, TimeUnit.MILLISECONDS).build())
        val job = launch { transfer.download(asset, partial) { started.complete(Unit) } }
        withTimeout(5_000) { started.await() }
        withTimeout(2_000) { job.cancelAndJoin() }
        assertTrue(partial.length() in 1 until 64L * 1024)
        respond(body)
        transfer.download(asset, partial) {}
        assertEquals(body, partial.readText())
    }

    @Test fun cleanupLeavesUnrelatedFilesAndNewerVersionsAlone() = runBlocking {
        ready.parentFile!!.mkdirs()
        val other = File(ready.parentFile, "other.apk").apply { writeText("other") }
        val future = File(folder.root, "v1.3.0-$digest.part").apply { writeText("newer") }
        val old = File(ready.parentFile, "v1.0.0-$digest.apk").apply { writeText("old") }
        partial.writeText("partial")
        ready.writeText(body)
        packages.cleanup(current)
        assertFalse(old.exists())
        assertTrue(ready.exists())
        assertTrue(partial.exists())
        packages.cleanup(release)
        packages.cleanup(release)
        assertFalse(ready.exists())
        assertFalse(partial.exists())
        assertTrue(other.exists())
        assertTrue(future.exists())
    }
}
