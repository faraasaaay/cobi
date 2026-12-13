// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicException
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.defaultMusicError
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamingAudioCacheTest {
    private val data = ByteArray(32768) { (it % 251).toByte() }

    private fun directory() =
        Files.createTempDirectory(
                File(System.getProperty("jellify.cacheDir", "D:/BellBuildCache"))
                    .apply { mkdirs() }
                    .toPath(),
                "stream-test-",
            )
            .toFile()

    @Test
    fun completePrefetchIsReusableAfterProcessRestartWithoutNetwork() = runBlocking {
        var requests = 0
        val client =
            HttpClient(
                MockEngine {
                    requests++
                    respond(
                        data,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, data.size.toString()),
                    )
                }
            )
        val root = directory()
        val cache = StreamingAudioCache(root, client)
        val source = PlaybackSource("http://cache.test/audio?api_key=fixture", "account/song")
        try {
            val file = cache.entry(source).awaitComplete()
            assertContentEquals(data, file.readBytes())
            assertEquals(1, requests)
            val restarted = StreamingAudioCache(root, client)
            try {
                assertContentEquals(
                    data,
                    restarted
                        .entry(source.copy(url = "http://cache.test/audio?api_key=renewed"))
                        .awaitComplete()
                        .readBytes(),
                )
                assertEquals(1, requests)
            } finally {
                restarted.close()
            }
            assertTrue(root.listFiles()!!.none { it.readText().contains("api_key") })
        } finally {
            cache.close()
            client.close()
        }
    }

    @Test
    fun interruptedStreamResumesAndItsPrefixIsReadableBeforeCompletion() = runBlocking {
        var calls = 0
        var resumed: String? = null
        val client =
            HttpClient(
                MockEngine { request ->
                    calls++
                    if (calls == 1) {
                        val channel = ByteChannel(autoFlush = true)
                        channel.writeFully(data, 0, 1024)
                        respond(
                            channel,
                            HttpStatusCode.OK,
                            headersOf(
                                HttpHeaders.ContentLength to listOf(data.size.toString()),
                                HttpHeaders.ETag to listOf("fixture-v1"),
                            ),
                        )
                    } else {
                        resumed = request.headers[HttpHeaders.Range]
                        assertEquals("fixture-v1", request.headers[HttpHeaders.IfRange])
                        respond(
                            data.copyOfRange(1024, data.size),
                            HttpStatusCode.PartialContent,
                            headersOf(
                                HttpHeaders.ContentRange to
                                    listOf("bytes 1024-${data.lastIndex}/${data.size}"),
                                HttpHeaders.ETag to listOf("fixture-v1"),
                            ),
                        )
                    }
                }
            )
        val root = directory()
        val source = PlaybackSource("http://cache.test/stream", "account/song")
        val first = StreamingAudioCache(root, client)
        try {
            val entry = first.entry(source)
            val worker = entry.start()
            val prefix = ByteArray(1024)
            withTimeout(3000) { while (entry.prefixRead(0, 1024, prefix) != 1024) delay(5) }
            assertContentEquals(data.copyOfRange(0, 1024), prefix)
            assertFalse(worker.isCompleted)
            first.close()
            runCatching { worker.await() }
            val second = StreamingAudioCache(root, client)
            try {
                assertContentEquals(data, second.entry(source).awaitComplete().readBytes())
                assertEquals("bytes=1024-", resumed)
            } finally {
                second.close()
            }
        } finally {
            first.close()
            client.close()
        }
    }

    @Test
    fun completePartialFileIsPromotedAfterACrashWithoutFetchingAgain() = runBlocking {
        val root = directory()
        val key = mediaHash("account/song")
        File(root, "$key.part").writeBytes(data)
        File(root, "$key.json").writeText("{\"length\":${data.size}}")
        val client =
            HttpClient(MockEngine { error("Complete prefix must not be downloaded again") })
        val cache = StreamingAudioCache(root, client)
        try {
            assertContentEquals(
                data,
                cache
                    .entry(PlaybackSource("http://cache.test/audio", "account/song"))
                    .awaitComplete()
                    .readBytes(),
            )
        } finally {
            cache.close()
            client.close()
        }
    }

    @Test
    fun cachedReadsAppendWithoutOverwritingEarlierBytes() = runBlocking {
        val root = directory()
        val client =
            HttpClient(
                MockEngine {
                    respond(
                        data,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, data.size.toString()),
                    )
                }
            )
        val cache = StreamingAudioCache(root, client)
        try {
            val entry = cache.entry(PlaybackSource("http://cache.test/audio", "account/offset"))
            entry.awaitComplete()
            val output = ByteArray(110) { 99 }
            assertEquals(100, entry.prefixRead(23, 100, output, 10))
            assertContentEquals(ByteArray(10) { 99 }, output.copyOfRange(0, 10))
            assertContentEquals(data.copyOfRange(23, 123), output.copyOfRange(10, 110))
        } finally {
            cache.close()
            client.close()
        }
    }

    @Test
    fun insufficientStorageIsTypedAndSurfacesThroughTheExistingErrorMapper() = runBlocking {
        val client =
            HttpClient(
                MockEngine {
                    respond(
                        data,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, data.size.toString()),
                    )
                }
            )
        val root = directory()
        val cache = StreamingAudioCache(root, client, availableSpace = { 0L })
        try {
            val failure =
                assertFailsWith<MusicException> {
                    cache
                        .entry(PlaybackSource("http://cache.test/audio", "account/full-disk"))
                        .awaitComplete()
                }

            assertEquals(MusicErrorKind.InsufficientStorage, failure.error.kind)
            assertEquals(MusicErrorKind.InsufficientStorage, defaultMusicError(failure).kind)
        } finally {
            cache.close()
            client.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun googleVideoDownloadsInBoundedRangeChunks() = runBlocking {
        val total = 1_200_000
        val payload = ByteArray(total) { (it % 239).toByte() }
        val observedRanges = mutableListOf<String>()
        val client =
            HttpClient(
                MockEngine { request ->
                    val rangeHeader = request.headers[HttpHeaders.Range]!!
                    observedRanges += rangeHeader
                    val spec = rangeHeader!!.removePrefix("bytes=")
                    val start = spec.substringBefore('-').toInt()
                    val end = spec.substringAfter('-').toInt()
                    respond(
                        payload.copyOfRange(start, end + 1),
                        HttpStatusCode.PartialContent,
                        headersOf(
                            HttpHeaders.ContentRange to listOf("bytes $start-$end/$total"),
                            HttpHeaders.ContentLength to listOf((end - start + 1).toString()),
                        ),
                    )
                }
            )
        val root = directory()
        val cache = StreamingAudioCache(root, client)
        try {
            val url =
                "https://rr1---sn-test.googlevideo.com/videoplayback?c=ANDROID_VR&clen=$total"
            val file =
                cache
                    .entry(PlaybackSource(url, "yt/chunked"))
                    .awaitComplete()
            assertContentEquals(payload, file.readBytes())
            assertEquals(
                listOf("bytes=0-524287", "bytes=524288-1048575", "bytes=1048576-1199999"),
                observedRanges,
            )
        } finally {
            cache.close()
            client.close()
            root.deleteRecursively()
        }
    }
}
