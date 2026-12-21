package io.github.x1ao1uo.appupdate

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class HttpUpdateSourceTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun manifestJson(apkUrl: String = "https://example.com/app.apk") =
        """{"versionCode":2,"versionName":"0.2.0","apkUrl":"$apkUrl"}"""

    @Test
    fun okReturnsManifest() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson()))

        val manifest = HttpUpdateSource(server.url("/latest.json").toString(), timeoutMs = 2_000).fetch()

        assertNotNull(manifest)
        assertEquals(2L, manifest?.versionCode)
    }

    @Test
    fun badJsonReturnsNull() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>404</html>"))

        assertNull(HttpUpdateSource(server.url("/latest.json").toString(), timeoutMs = 2_000).fetch())
    }

    @Test
    fun oversizedBodyRejected() = runBlocking {
        val big = "{" + "a".repeat(64 * 1024 + 10) + "}"
        server.enqueue(MockResponse().setResponseCode(200).setBody(big))

        assertNull(HttpUpdateSource(server.url("/latest.json").toString(), timeoutMs = 2_000).fetch())
    }

    @Test
    fun slowDripTimesOut() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("a".repeat(200))
                .throttleBody(1, 50, TimeUnit.MILLISECONDS),
        )
        val source = HttpUpdateSource(server.url("/latest.json").toString(), timeoutMs = 300)

        val started = System.nanoTime()
        assertNull(source.fetch())
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("should give up near timeoutMs*4, took ${elapsedMs}ms", elapsedMs < 3_000)
    }

    @Test
    fun httpsToHttpRedirectRejected() {
        assertNull(
            HttpUpdateSource.resolveRedirect(
                "https://a.example/latest.json",
                "http://b.example/latest.json",
            ),
        )
        assertEquals(
            "https://b.example/latest.json",
            HttpUpdateSource.resolveRedirect("https://a.example/latest.json", "https://b.example/latest.json"),
        )
        assertEquals(
            "https://b.example/latest.json",
            HttpUpdateSource.resolveRedirect("http://a.example/latest.json", "https://b.example/latest.json"),
        )
        assertEquals(
            "http://b.example/latest.json",
            HttpUpdateSource.resolveRedirect("http://a.example/latest.json", "http://b.example/latest.json"),
        )
    }
}
