package tv.arclight.data

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ReleasesTest {
    private fun release(tag: String) = requireNotNull(Release.parse(tag))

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
        val check = ReleaseCheck("0.9.0-debug", { now }) {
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
        val check = ReleaseCheck("local", { 0L }) { release("1.0.1") }
        check.check()
        assertTrue(check.failed)
        assertNull(check.update)
    }

    @Test fun failureHasShortBackoffAndCanBeRetried() = runBlocking {
        var now = 0L
        var attempts = 0
        val check = ReleaseCheck("1.0.0", { now }) {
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
        val check = ReleaseCheck("1.0.0", { 0L }) {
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
}
