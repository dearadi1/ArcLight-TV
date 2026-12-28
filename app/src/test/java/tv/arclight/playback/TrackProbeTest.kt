package tv.arclight.playback

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TrackProbeTest {
    @Test fun ignoredSeekIsRejectedOnlyForProbesAndOnlyWithNonzeroOffset() {
        MockWebServer().use { server ->
            server.start()
            val normal = OkHttpClient()
            val probe = normal.forProbe()
            val request = Request.Builder().url(server.url("/movie.mp4")).header("Range", "bytes=8192-").build()
            repeat(3) { server.enqueue(MockResponse.Builder().code(200).body("whole").build()) }
            server.enqueue(MockResponse.Builder().code(206).body("part").build())

            assertThrows(IOException::class.java) { probe.newCall(request).execute().close() }
            assertEquals("whole", normal.newCall(request).execute().use { it.body.string() })
            val start = request.newBuilder().header("Range", "bytes=0-").build()
            assertEquals("whole", probe.newCall(start).execute().use { it.body.string() })
            assertEquals("part", probe.newCall(request).execute().use { it.body.string() })
        }
    }
}
