package tv.arclight.data

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ReleasesTest {
    private fun release(tag: String) = requireNotNull(Release.parse(tag))
    private class Packages : UpdateSource {
        var stored: Release? = null
        var readNotes: suspend (Release) -> String? = { null }
        override suspend fun notes(release: Release) = readNotes(release)
        var downloads = 0
        var download: suspend () -> Unit = {}
        override suspend fun restore(current: Release) = stored?.takeIf { it > current }
        override suspend fun prepare(release: Release, manual: Boolean, progress: (Int) -> Unit) {
            downloads++
            progress(50)
            download()
            stored = release
        }
        override suspend fun forInstall(release: Release) = null
    }

    @Test fun stableVersionsUseNumericComponents() {
        assertTrue(release("v0.10.0") > release("0.9.15"))
        assertTrue(release("2.0.0") > release("1.99.99"))
        assertEquals(0, release("V1.2.3").compareTo(release("1.2.3")))
        listOf("", "v", "latest", "1.2", "v1.2.3-rc1", "1.2.3+dev", "1..0", "1.123456789123.3")
            .forEach { assertNull(it, Release.parse(it)) }
    }

    @Test fun onlyThisRepositoryCanSupplyAnUpdate() {
        val tag = "v1.12.3"
        val url = "$RELEASES/tag/$tag"
        assertEquals(url, Release.redirect(url)?.page)
        assertEquals(url, Release.redirect("/dearadi1/ArcLight-TV/releases/tag/$tag")?.page)
        listOf(null, "", "https://github.com.example.org/a/releases/tag/$tag",
            "https://github.com/other/ArcLight-TV/releases/tag/$tag", "$url?download=true", "$url#apk",
            "$url-rc1", "$RELEASES/download/$tag", url.replace("https:", "http:"))
            .forEach { assertNull(it, Release.redirect(it)) }
    }

    @Test fun manualRefreshBypassesIntervalAndAcknowledgementOnlyCoversOneVersion() = runBlocking {
        var calls = 0
        var now = 0L
        val check = ReleaseCheck("0.9.0-debug", { now }, Packages()) {
            release(listOf("0.8.9", "0.9.0", "0.10.0", "0.10.0", "0.10.1")[calls++])
        }
        check.check()
        assertNull(check.pending)
        now += CHECK_INTERVAL - 1
        check.check()
        assertEquals(1, calls)
        check.check(force = true)
        assertNull(check.update)
        check.check(force = true)
        assertEquals("0.10.0", check.pending?.version)
        check.dismiss(requireNotNull(check.pending))
        now += CHECK_INTERVAL
        check.check()
        assertNull(check.pending)
        assertEquals("0.10.0", check.update?.version)
        check.check(force = true)
        assertEquals("0.10.1", check.pending?.version)
    }

    @Test fun customBuildWithUnknownVersionCanStillStart() = runBlocking {
        val check = ReleaseCheck("local", { 0L }, Packages()) { release("1.0.1") }
        check.check()
        assertTrue(check.failed)
        assertNull(check.update)
    }

    @Test fun failureHasShortBackoffAndCanBeRetried() = runBlocking {
        var now = 0L
        var attempts = 0
        val check = ReleaseCheck("1.0.0", { now }, Packages()) {
            if (attempts++ == 0) throw IOException()
            release("1.0.1")
        }
        check.check()
        assertTrue(check.failed)
        assertNull(check.pending)
        assertTrue(check.delayMillis in 1 until CHECK_INTERVAL)
        check.check()
        assertEquals(1, attempts)
        now += check.delayMillis
        check.check()
        assertFalse(check.failed)
        assertEquals("1.0.1", check.update?.tag)
    }

    @Test fun cancellationAndConcurrentChecksDoNotProduceWarnings() = runBlocking {
        var attempts = 0
        val check = ReleaseCheck("1.0.0", { 0L }, Packages()) {
            if (attempts++ == 0) awaitCancellation()
            release("1.0.1")
        }
        val request = launch(start = CoroutineStart.UNDISPATCHED) { check.check() }
        assertTrue(check.checking)
        check.check(force = true)
        assertEquals(1, attempts)
        request.cancelAndJoin()
        assertFalse(check.checking)
        assertFalse(check.failed)
        check.check()
        assertNotNull(check.pending)
    }

    @Test fun verifiedUpdateIsReusedAndOnlyNewVersionResetsLater() = runBlocking {
        val packages = Packages()
        var tag = "v1.0.1"
        val check = ReleaseCheck("1.0.0", { 0L }, packages) { release(tag) }
        check.check()
        assertNull(check.ready)
        check.prepare()
        val first = requireNotNull(check.ready)
        check.dismiss(first)
        check.check(force = true)
        check.prepare()
        assertEquals(first, check.ready)
        assertNull(check.pending)
        assertEquals(1, packages.downloads)
        tag = "v1.0.2"
        check.check(force = true)
        assertNull(check.ready)
        assertEquals(tag, check.pending?.tag)
        check.prepare()
        assertEquals(tag, check.ready?.tag)
        assertEquals(2, packages.downloads)
    }

    @Test fun cancelledDownloadCanResumeImmediatelyAndOnlyOneRuns() = runBlocking {
        val packages = Packages().apply { download = { awaitCancellation() } }
        val check = ReleaseCheck("1.0.0", { 0L }, packages) { release("1.0.1") }
        check.check()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { check.prepare() }
        assertEquals(50, check.progress)
        check.prepare()
        assertEquals(1, packages.downloads)
        job.cancelAndJoin()
        assertEquals(-1, check.progress)
        assertNull(check.problem)
        assertEquals(0L, check.retryDelay)
        packages.download = {}
        check.prepare()
        assertEquals("1.0.1", check.ready?.version)
    }

    @Test fun retryDelayCanBeBypassedAndVanishedFileCannotInstall() = runBlocking {
        val packages = Packages().apply { download = { throw IOException("不显示网络细节") } }
        val check = ReleaseCheck("1.0.0", { 0L }, packages) { release("v1.0.1") }
        check.check()
        check.prepare()
        assertEquals("下载失败，请稍后重试", check.problem)
        assertNull(check.ready)
        check.prepare()
        assertEquals(1, packages.downloads)
        packages.download = {}
        check.requestDownload()
        check.prepare()
        assertEquals(2, packages.downloads)
        assertNull(check.problem)
        assertNull(check.forInstall(requireNotNull(check.ready)))
        assertNull(check.ready)
        assertNotNull(check.problem)
    }

    @Test fun lateNotesCannotReplaceTheCurrentVersion() = runBlocking {
        val waiting = CompletableDeferred<String>()
        val packages = Packages().apply { readNotes = { waiting.await() } }
        var tag = "v1.0.1"
        val check = ReleaseCheck("1.0.0", { 0L }, packages) { release(tag) }
        check.check()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { check.loadNotes(release(tag)) }
        tag = "v1.0.2"
        check.check(force = true)
        packages.readNotes = { "更新了选集" }
        check.loadNotes(release(tag))
        waiting.complete("上个版本")
        first.join()
        assertEquals("更新了选集", check.notes)
    }

    @Test fun unavailableNotesDoNotPreventInstallAndCanBeRetried() = runBlocking {
        val packages = Packages().apply { readNotes = { throw IOException() } }
        val found = release("v1.0.1")
        val check = ReleaseCheck("1.0.0", { 0L }, packages) { found }
        check.check()
        check.loadNotes(found)
        check.prepare()
        assertEquals("", check.notes)
        assertEquals(found, check.ready)
        assertNull(check.problem)
        packages.readNotes = { "已恢复" }
        check.check(force = true)
        check.loadNotes(found)
        assertEquals("已恢复", check.notes)
        assertEquals(1, packages.downloads)
    }

    @Test fun offlineRestartOffersOnlyNewerVerifiedPackages() = runBlocking {
        val packages = Packages().apply { stored = release("1.0.1") }
        val check = ReleaseCheck("1.0.0", { 0L }, packages) { null }
        check.check()
        assertEquals(packages.stored, check.ready)
        val installed = ReleaseCheck("1.0.1", { 0L }, packages) { null }
        installed.check()
        assertNull(installed.ready)
        assertEquals(0, packages.downloads)
    }
}
