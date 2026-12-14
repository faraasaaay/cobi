// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.storage.FileMediaLibrary
import com.mocharealm.bell.data.youtube.StreamResolver
import com.mocharealm.bell.data.youtube.TrackLog
import com.mocharealm.bell.data.youtube.YouTubeMusicApi
import com.mocharealm.bell.data.youtube.toMaxKbps
import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.AppDebugLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer

class YouTubeStreamTest {
    private val guestSession =
        Session(
            server = "https://music.youtube.com",
            token = "guest",
            user = User(id = "yt:user:guest", name = "Guest"),
            deviceId = "test-device",
        )

    @BeforeTest
    @AfterTest
    fun resetState() {
        StreamResolver.clearCachesForTest()
    }

    @Test
    fun audioQualityToMaxKbpsPreventsThousandFoldBug() {
        assertEquals(96, AudioQuality.Low.toMaxKbps())
        assertEquals(160, AudioQuality.Medium.toMaxKbps())
        assertEquals(256, AudioQuality.High.toMaxKbps())
        assertEquals(Int.MAX_VALUE, AudioQuality.Original.toMaxKbps())

        val candidates = listOf(64 to "low-64", 128 to "med-128", 256 to "high-256")
        assertEquals("low-64", StreamResolver.selectUnderCeilingForTest(candidates, AudioQuality.Low.toMaxKbps()))
        assertEquals("med-128", StreamResolver.selectUnderCeilingForTest(candidates, AudioQuality.Medium.toMaxKbps()))
        assertEquals("high-256", StreamResolver.selectUnderCeilingForTest(candidates, AudioQuality.High.toMaxKbps()))
        assertEquals("high-256", StreamResolver.selectUnderCeilingForTest(candidates, AudioQuality.Original.toMaxKbps()))
    }

    @Test
    fun probeUrlValidatesRangesAndRejectsBadResponses() {
        val server = MockWebServer()
        server.start()
        try {
            val validBytes = Buffer().write(ByteArray(20 * 1024) { 0x55 })
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/webm")
                    .setBody(validBytes),
            )
            val okUrl = server.url("/videoplayback?c=ANDROID_VR&clen=2000000").toString()
            assertEquals(StreamResolver.Probe.OK, StreamResolver.probeUrl(okUrl))
            val okRequest = server.takeRequest()
            assertEquals("bytes=1048576-1999999", okRequest.getHeader("Range"))

            server.enqueue(
                MockResponse()
                    .setResponseCode(416)
                    .setHeader("Content-Type", "audio/mp4")
                    .setBody(Buffer().write(ByteArray(20 * 1024) { 0x33 })),
            )
            val range416Url = server.url("/videoplayback?c=WEB_REMIX").toString()
            assertEquals(StreamResolver.Probe.OK, StreamResolver.probeUrl(range416Url))
            assertEquals("bytes=0-", server.takeRequest().getHeader("Range"))

            server.enqueue(MockResponse().setResponseCode(403).setBody("forbidden"))
            assertEquals(StreamResolver.Probe.REFUSED, StreamResolver.probeUrl(server.url("/refused").toString()))
            server.takeRequest()

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody(Buffer().write(ByteArray(20 * 1024) { 0x41 })),
            )
            assertEquals(StreamResolver.Probe.REFUSED, StreamResolver.probeUrl(server.url("/html").toString()))
            server.takeRequest()

            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/webm")
                    .setBody(Buffer().write(ByteArray(4 * 1024) { 0x22 })),
            )
            assertEquals(StreamResolver.Probe.UNREACHABLE, StreamResolver.probeUrl(server.url("/short").toString()))
            server.takeRequest()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun streamResolverSkipsFailedProbeCoalescesAndIsolatesQualities() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val badUrl = server.url("/bad").toString()
            val lowUrl = server.url("/good-low").toString()
            val coalescedUrl = server.url("/coalesced").toString()

            server.enqueue(MockResponse().setResponseCode(403).setBody("denied"))
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/webm")
                    .setBody(Buffer().write(ByteArray(20 * 1024) { 0x11 })),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/mp4")
                    .setBody(Buffer().write(ByteArray(20 * 1024) { 0x12 })),
            )

            val calls = AtomicInteger(0)
            StreamResolver.testCandidateFetcher = { videoId, maxKbps ->
                calls.incrementAndGet()
                when (videoId) {
                    "vidA" -> listOf(
                        StreamResolver.Stream(badUrl, 96, "audio/webm"),
                        StreamResolver.Stream(lowUrl, 96, "audio/webm"),
                    )
                    "vidConcurrent" -> {
                        delay(80)
                        listOf(StreamResolver.Stream(coalescedUrl, maxKbps, "audio/mp4"))
                    }
                    else -> emptyList()
                }
            }

            assertEquals(lowUrl, StreamResolver.resolve("vidA", AudioQuality.Low.toMaxKbps()))
            assertEquals(1, calls.get())
            assertEquals(lowUrl, StreamResolver.peekCached("vidA", 96))
            assertNull(StreamResolver.peekCached("vidA", 256))

            // Second call at same quality hits cache without invoking candidate fetcher.
            assertEquals(lowUrl, StreamResolver.resolve("vidA", AudioQuality.Low.toMaxKbps()))
            assertEquals(1, calls.get())

            // Concurrent resolves for same (videoId, maxKbps) coalesce into a single walk.
            val concurrentCallsBefore = calls.get()
            val first = async { StreamResolver.resolve("vidConcurrent", 160) }
            val second = async { StreamResolver.resolve("vidConcurrent", 160) }
            assertEquals(coalescedUrl, first.await())
            assertEquals(coalescedUrl, second.await())
            assertEquals(concurrentCallsBefore + 1, calls.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun apiPreResolveAndBothStreamOverloadsWorkIndependently() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val lowUrl = server.url("/stream-low").toString()
            val origUrl = server.url("/stream-orig").toString()

            repeat(2) {
                server.enqueue(
                    MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Type", "audio/webm")
                        .setBody(Buffer().write(ByteArray(20 * 1024) { 0x24 })),
                )
            }

            StreamResolver.testCandidateFetcher = { _, maxKbps ->
                if (maxKbps <= 96) {
                    listOf(StreamResolver.Stream(lowUrl, 96, "audio/webm"))
                } else {
                    listOf(StreamResolver.Stream(origUrl, 256, "audio/webm"))
                }
            }

            val api = YouTubeMusicApi()
            assertFailsWith<IllegalStateException> { api.stream(guestSession, "yt:video:abc") }
            assertFailsWith<IllegalStateException> {
                api.stream(guestSession, "yt:video:abc", AudioQuality.Low)
            }

            api.preResolve(guestSession, "yt:video:abc", AudioQuality.Low)
            assertEquals(lowUrl, api.stream(guestSession, "yt:video:abc", AudioQuality.Low))
            assertFailsWith<IllegalStateException> { api.stream(guestSession, "yt:video:abc") }

            api.preResolve(guestSession, "yt:video:abc", AudioQuality.Original)
            assertEquals(origUrl, api.stream(guestSession, "yt:video:abc"))
            assertEquals(lowUrl, api.stream(guestSession, "yt:video:abc", AudioQuality.Low))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun fileMediaLibraryPreResolvesYouTubeStreamsBeforeCallingStream() = runTest {
        val server = MockWebServer()
        server.start()
        val tempRoot = Files.createTempDirectory("bell-yt-stream-test").toFile()
        try {
            val resolvedUrl = server.url("/library-orig").toString()
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/webm")
                    .setBody(Buffer().write(ByteArray(20 * 1024) { 0x44 })),
            )
            StreamResolver.testCandidateFetcher = { _, maxKbps ->
                listOf(StreamResolver.Stream(resolvedUrl, maxKbps.coerceAtMost(256), "audio/webm"))
            }

            val api = YouTubeMusicApi()
            val cache = StreamingAudioCache(tempRoot.resolve("cache"), HttpClient(MockEngine { respond("") }))
            val library = FileMediaLibrary(tempRoot, cache)
            library.setAudioDelivery(AudioDeliveryPolicy(cellular = AudioQuality.Low, wifi = AudioQuality.Original))

            val source =
                library.source(
                    streams = api,
                    session = guestSession,
                    item = Item(id = "yt:video:track1", name = "Track", type = "Audio"),
                )
            assertEquals(resolvedUrl, source.url)
        } finally {
            server.shutdown()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun configureClientAttachesGoogleVideoHeadersAndEvictsOn403() = runTest {
        val gvUrl = "https://rr1---sn-4g5e6nsz.googlevideo.com/videoplayback?c=ANDROID_VR&expire=9999999999"
        StreamResolver.rememberForTest("gvTrack", Int.MAX_VALUE, gvUrl)
        val expectedHeaders = StreamResolver.mediaHeadersFor(gvUrl)
        assertTrue(expectedHeaders.containsKey("User-Agent"))

        var observedUserAgent: String? = null
        val client =
            HttpClient(
                MockEngine { request ->
                    observedUserAgent = request.headers["User-Agent"]
                    respond(
                        content = "forbidden",
                        status = HttpStatusCode.Forbidden,
                        headers = headersOf("Content-Type", "text/plain"),
                    )
                },
            ) {
                configureClient(this)
            }
        try {
            assertFailsWith<ClientRequestException> { client.get(gvUrl) }
            assertEquals(expectedHeaders["User-Agent"], observedUserAgent)
            assertNull(StreamResolver.peekCached("gvTrack", Int.MAX_VALUE))
        } finally {
            client.close()
        }
    }

    @Test
    fun cellularGoogleVideoStreamsWithoutBlockingOnAwaitComplete() = runTest {
        val tempRoot = Files.createTempDirectory("bell-yt-cellular-test").toFile()
        val gvUrl =
            "https://rr2---sn-4g5e6nsz.googlevideo.com/videoplayback?c=ANDROID_VR&clen=500000"
        StreamResolver.rememberForTest("cellTrack", AudioQuality.High.toMaxKbps(), gvUrl)
        val api = YouTubeMusicApi()
        val cache =
            StreamingAudioCache(
                tempRoot.resolve("cache"),
                HttpClient(MockEngine { error("Cellular YouTube stream should not awaitComplete") }),
            )
        val library = FileMediaLibrary(tempRoot, cache, networkIsCellular = { true })
        try {
            library.setAudioDelivery(
                AudioDeliveryPolicy(cellular = AudioQuality.High, wifi = AudioQuality.Original)
            )
            val source =
                library.source(
                    streams = api,
                    session = guestSession,
                    item = Item(id = "yt:video:cellTrack", name = "Track", type = "Audio"),
                )
            assertEquals(gvUrl, source.url)
        } finally {
            library.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun appDebugLogCapturesTrackLogAndRedactsSecrets() {
        AppDebugLog.clear()
        TrackLog.d("TestTag", "fetching https://music.youtube.com/play?pot=SECRET_POT&sig=SECRET_SIG", about = "vid1")
        val dump = AppDebugLog.dump()
        assertTrue(dump.contains("[vid1]"))
        assertTrue(dump.contains("pot=<redacted>"))
        assertTrue(dump.contains("sig=<redacted>"))
        assertTrue(!dump.contains("SECRET_POT"))
        assertTrue(!dump.contains("SECRET_SIG"))
    }

    @Test
    fun appDebugLogSeedPrependsAndRedactsSecrets() {
        AppDebugLog.clear()
        AppDebugLog.d("LiveTag", "live line")
        AppDebugLog.seed(
            listOf(
                "0.000 E/Crash: IllegalStateException at https://example.com?token=CRASH_SECRET&sig=BAD_SIG",
            )
        )
        val dump = AppDebugLog.dump()
        val lines = dump.lines()
        assertTrue(lines.first().contains("token=<redacted>"))
        assertTrue(lines.first().contains("sig=<redacted>"))
        assertTrue(!dump.contains("CRASH_SECRET"))
        assertTrue(!dump.contains("BAD_SIG"))
        assertTrue(lines.last().contains("live line"))
    }

    @Test
    fun mediaHeadersForVisionOsSuppliesUserAgentFallback() {
        val visionUrl =
            "https://rr2---sn-4pcxg1vox-jjwl.googlevideo.com/videoplayback?c=VISIONOS&itag=251"
        val headers = StreamResolver.mediaHeadersFor(visionUrl)
        assertTrue(headers.isNotEmpty())
        assertTrue(headers.containsKey("User-Agent"))
        assertTrue(headers.getValue("User-Agent").isNotBlank())
    }
}
