package tv.arclight.data

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class SiteTest {
    private val sample = """
        {"http":true,"sites":[
          {"key":"a","type":1,"name":"甲","api":"https://site.invalid/v/?p=%2B&wd=old&pagesize=100&pg=8","timeout":15},
          {"key":"b","type":"1","name":"乙","api":"http://host.invalid./api","quickSearch":0,"timeout":100,
            "header":{"User-Agent":"Demo","Host":"host.invalid","Cookie":"private","Connection":"x","bad":"a\nb"}},
          {"key":"a","type":1,"name":"丙","api":"https://another.invalid"},
          {"key":"d","type":1,"name":"丁","api":"http://host.invalid./api"},
          {"key":"e","type":3,"name":"戊","api":"https://unknown.invalid"},
          {"key":"f","type":1,"name":"己","api":"file:///etc/passwd"}
        ]}
    """.trimIndent()

    @Test fun previewDoesNotSilentlyOptIntoPlaintext() {
        val p = SiteParser.preview(sample)
        assertEquals(2, p.sites.size)
        assertEquals(2, p.duplicate)
        assertEquals(2, p.ignored)
        assertEquals(1, p.plainCount)
        assertEquals("甲", p.accepted(false).single().name)
        val b = p.sites.last()
        assertEquals(60, b.timeout)
        assertEquals(setOf("Host", "Cookie", "User-Agent"), b.headers.keys)
        assertFalse(b.toString().contains("private"))
        val s = Settings(p.sites, true)
        assertEquals(s, SiteParser.saved(s.serialize()))
    }

    @Test fun originalParametersAndUtf8SearchSurvive() {
        val site = SiteParser.preview(sample).sites.first()
        val url = site.queryUrl(term = "黑 & +星")
        assertEquals("+", url.queryParameter("p"))
        assertEquals("100", url.queryParameter("pagesize"))
        assertEquals(listOf("黑 & +星"), url.queryParameterValues("wd"))
        assertEquals("1", url.queryParameter("pg"))
        assertEquals("id+2", site.queryUrl(id = "id+2").queryParameter("ids"))
        assertNull(site.queryUrl(id = "a").queryParameter("wd"))
    }

    @Test fun exportedFileImportsAllSitesInOrderWithoutLocalSettings() {
        val sites = SiteParser.preview(sample).sites.mapIndexed { i, site ->
            if (i == 0) site.copy(enabled = false, searchable = false, changeable = false) else site
        }
        val settings = Settings(sites, allowHttp = true, canUndo = true, automatic = false,
            reducedMotion = true, wallpaper = Wallpaper.DEVICE, wallpaperFile = "private.jpg", phoneRemote = true,
            wallpaperFiles = listOf("private.jpg", "second.jpg"))
        val bytes = settings.exportSites()
        val raw = bytes.inputStream().use { it.readBounded() }
        assertEquals(setOf("sites"), JSONObject(raw).keys().asSequence().toSet())
        val preview = SiteParser.preview(raw)
        assertEquals(Preview(sites), preview)
        assertEquals(1, preview.plainCount)
        assertEquals(listOf(sites.first()), preview.accepted(false))
        assertEquals(sites, preview.accepted(true))
        assertTrue(Settings(preview.sites).active.isEmpty())
        assertArrayEquals(bytes, Settings(sites).exportSites())
    }

    @Test fun emptyAndOversizedExportsCannotProduceUnusableFiles() {
        assertThrows(IllegalArgumentException::class.java) { Settings().exportSites() }
        val headers = (1..32).associate { "X-$it" to "x".repeat(4096) }
        val sites = (1..16).map { Site("s$it", "片源 $it", "https://site.invalid/$it".toHttpUrl(), headers) }
        assertThrows(IllegalArgumentException::class.java) { Settings(sites).exportSites() }
    }

    @Test fun flagsAndPerSourceDisableAreRespected() {
        val sites = SiteParser.preview(sample).sites
        val s = Settings(sites, true)
        assertEquals(2, s.searchSites(SearchMode.MANUAL).size)
        assertEquals("甲", s.searchSites(SearchMode.FALLBACK).single().name)
        assertTrue(Settings(listOf(sites.first().copy(changeable = false))).searchSites(SearchMode.FALLBACK).isEmpty())
        assertTrue(Settings(listOf(sites.first().copy(searchable = false))).searchSites(SearchMode.MANUAL).isEmpty())
        assertTrue(Settings(listOf(sites.first().copy(enabled = false))).active.isEmpty())
    }

    @Test fun strictBoundsAndCredentialFiltering() {
        assertThrows(IllegalArgumentException::class.java) { "abcd".byteInputStream().readBounded(3) }
        assertNull(webUrl("https://user:secret@host.invalid"))
        assertNull(webUrl("javascript:alert(1)"))
        assertFalse(SiteParser.preview(sample.replace("\"Host\":\"host.invalid\"", "\"Host\":\"mismatch.invalid\""))
            .sites.last().headers.containsKey("Host"))
    }

    @Test fun headersNeverFollowRedirectToDifferentOrigin() {
        MockWebServer().use { a ->
            MockWebServer().use { b ->
                a.start()
                b.start()
                val site = Site("a", "A", a.url("/api"), mapOf("Cookie" to "private",
                    "Authorization" to "Bearer private", "X-Key" to "secret", "Referer" to "https://local.invalid/"))
                val network = Network { Settings(listOf(site), allowHttp = true) }
                a.enqueue(MockResponse.Builder().code(302).addHeader("Location", b.url("/next")).build())
                b.enqueue(MockResponse.Builder().body("ok").build())
                network.client(site).newCall(Request.Builder().url(site.api).build()).execute().use {
                    assertEquals("ok", it.body.string())
                }
                val request1 = a.takeRequest()
                val request2 = b.takeRequest()
                site.headers.forEach { (k, v) ->
                    assertEquals(v, request1.headers[k])
                    assertNull(request2.headers[k])
                }
            }
        }
    }

    @Test fun cleartextDeniedByDefault() {
        MockWebServer().use { server ->
            server.start()
            val client = Network { Settings() }.client()
            assertThrows(IOException::class.java) {
                client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun missingDetailFieldsKeepSearchMetadataAndDetailValuesWin() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val site = Site("a", "样片", server.url("/api"))
            val network = Network { Settings(listOf(site), allowHttp = true) }
            val film = Film(site.key, site.name, "1", "海岸", language = "国语", resolution = "720p", subtitle = "英文")
            val row = """{"vod_id":"1","vod_name":"海岸","vod_height":1080,"vod_play_url":"https://example.invalid/video.mp4"}"""
            server.enqueue(MockResponse.Builder().body("""{"list":[$row]}""").build())
            val details = network.details(film)
            assertEquals(MediaInfo(setOf(1080), setOf("en"), setOf("zh")), details.advertised())
            assertSame(details, network.details(details))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun fastSourcesAppearFirstAndBadResponsesDoNotCancelOthers() {
        MockWebServer().use { server ->
            server.start()
            val sites = listOf("slow", "fast", "bad").map { Site(it, it, server.url("/$it")) }
            val network = Network { Settings(sites, allowHttp = true) }
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    val key = request.url.encodedPath.removePrefix("/")
                    if (key == "bad") return MockResponse.Builder().code(503).build()
                    val result = MockResponse.Builder().body("""{"list":[{"vod_id":1,"vod_name":"云"}]}""")
                    if (key == "slow") result.bodyDelay(400, TimeUnit.MILLISECONDS)
                    return result.build()
                }
            }
            val result = runBlocking { network.search("云").toList() }
            assertEquals(listOf("fast", "slow"), result.filterNot { it.failed }.map { it.site.key })
            assertEquals("bad", result.single { it.failed }.site.key)
        }
    }
}
