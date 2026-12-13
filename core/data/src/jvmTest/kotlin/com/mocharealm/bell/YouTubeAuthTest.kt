// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.youtube.CapturedGoogleSession
import com.mocharealm.bell.data.youtube.DesktopYouTubeConfigStore
import com.mocharealm.bell.data.youtube.InnerTubeXResolver
import com.mocharealm.bell.data.youtube.Innertube
import com.mocharealm.bell.data.youtube.StreamResolver
import com.mocharealm.bell.data.youtube.YouTubeIds
import com.mocharealm.bell.data.youtube.YouTubeMusicApi
import com.mocharealm.bell.data.youtube.hasYouTubeApiSid
import com.mocharealm.bell.domain.model.UserProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer

class YouTubeAuthTest {
    @BeforeTest
    @AfterTest
    fun resetSession() {
        Innertube.cookie = null
        StreamResolver.clearCachesForTest()
    }

    @Test
    fun hasYouTubeApiSidMatchesExactCookieNames() {
        assertTrue(hasYouTubeApiSid("SAPISID=abc123; SID=xyz"))
        assertTrue(hasYouTubeApiSid("SID=xyz; __Secure-3PAPISID=tok3"))
        assertTrue(hasYouTubeApiSid("__Secure-1PAPISID=tok1"))

        assertFalse(hasYouTubeApiSid("NOT_SAPISID=abc123; SID=xyz"))
        assertFalse(hasYouTubeApiSid("SAPISID=; SID=xyz"))
        assertFalse(hasYouTubeApiSid("SID=xyz; HSID=123"))
        assertFalse(hasYouTubeApiSid(""))
    }

    @Test
    fun loginWithCookieAndProfileAuthenticateAgainstAccountMenu() = runTest {
        var menuCookie: String? = null
        var menuAuth: String? = null
        val mockClient =
            HttpClient(
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/" ->
                            respond(
                                content =
                                    """<html>"LOGGED_IN":true,"DELEGATED_SESSION_ID":"page-99",""" +
                                        """"DATASYNC_ID":"acc||page-99","SESSION_INDEX":"1",""" +
                                        """"VISITOR_DATA":"CgtVisitor1","INNERTUBE_CLIENT_VERSION":"1.20260707.12.00"</html>""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                            )
                        "/youtubei/v1/account/account_menu" -> {
                            menuCookie = request.headers[HttpHeaders.Cookie]
                            menuAuth = request.headers[HttpHeaders.Authorization]
                            respond(
                                content = accountMenuFixtureJson(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }
                        else ->
                            respond(
                                content = "{}",
                                status = HttpStatusCode.NotFound,
                            )
                    }
                },
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        val cookie = "__Secure-3PAPISID=secret987; SID=sidval"
        val session =
            api.login(
                server = "https://music.youtube.com/",
                username = "listener",
                password = cookie,
                deviceId = "dev-42",
            )

        assertEquals(cookie, menuCookie)
        assertNotNull(menuAuth)
        assertTrue(menuAuth!!.startsWith("SAPISIDHASH "))
        assertEquals("https://music.youtube.com", session.server)
        assertEquals(cookie, session.token)
        assertEquals("yt:user:listener@example.com", session.user.id)
        assertEquals("Test Listener", session.user.name)
        assertEquals("dev-42", session.deviceId)
        assertEquals("YouTube Music", session.serverName)

        val profile = api.profile(session)
        assertEquals("https://yt3.ggpht.com/avatar=s100", profile.imageTag)
        assertEquals("https://yt3.ggpht.com/avatar=s100", api.avatar(session, profile.imageTag))

        val capturedSession =
            api.loginWithCookie(
                cookie = cookie,
                deviceId = "dev-42",
                captured =
                    CapturedGoogleSession(
                        cookie = cookie,
                        pageId = "page-99",
                        dataSyncId = "page-99",
                        authUser = "1",
                        visitorData = "CgtVisitor1",
                        clientVersion = "1.20260707.12.00",
                        loggedIn = true,
                    ),
            )
        assertEquals(YouTubeIds.userId("page-99"), capturedSession.user.id)

        val guest = api.guestSession("dev-42")
        assertEquals(UserProfile(), api.profile(guest))
    }

    @Test
    fun signedInSearchAuthenticatesAndDesktopInteractiveLoginThrows() = runTest {
        var searchCookie: String? = null
        var searchAuth: String? = null
        val mockClient =
            HttpClient(
                MockEngine { request ->
                    if (request.url.encodedPath == "/") {
                        respond(
                            content = """<html>"LOGGED_IN":true,"INNERTUBE_CLIENT_VERSION":"1.20260707.12.00"</html>""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                        )
                    } else {
                        searchCookie = request.headers[HttpHeaders.Cookie]
                        searchAuth = request.headers[HttpHeaders.Authorization]
                        respond(
                            content = minimalSearchFixtureJson(),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                },
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        val signedIn =
            com.mocharealm.bell.domain.model.Session(
                server = "https://music.youtube.com",
                token = "SAPISID=abc123; SID=xyz",
                user = com.mocharealm.bell.domain.model.User(id = "yt:user:me", name = "Listener"),
                deviceId = "dev-1",
            )
        val results = api.search(signedIn, "Daft Punk", favorites = false)
        assertEquals(1, results.size)
        assertEquals("yt:video:a5uQMwRMHcs", results[0].id)
        assertEquals("SAPISID=abc123; SID=xyz", searchCookie)
        assertNotNull(searchAuth)
        assertTrue(searchAuth!!.startsWith("SAPISIDHASH "))

        // Interactive login on JVM/Desktop throws the explicit WebView requirement error.
        val desktopError =
            assertFailsWith<IllegalStateException> {
                YouTubeMusicApi().login("https://music.youtube.com", "user", "not-a-cookie", "dev-1")
            }
        assertTrue(desktopError.message.orEmpty().contains("requires Android WebView"))

        // Signed-out non-age-restricted resolution succeeds without any PoToken provider.
        val server = MockWebServer()
        server.start()
        try {
            val streamUrl = server.url("/signed-out-track").toString()
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "audio/webm")
                    .setBody(Buffer().write(ByteArray(20 * 1024) { 0x1A })),
            )
            StreamResolver.testCandidateFetcher = { _, _ ->
                listOf(StreamResolver.Stream(streamUrl, 128, "audio/webm"))
            }
            val guest = api.guestSession("dev-1")
            api.preResolve(guest, "yt:video:trackNoPoToken")
            assertEquals(streamUrl, api.stream(guest, "yt:video:trackNoPoToken"))
            assertNull(Innertube.cookie)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun desktopConfigStorePersistsFourMembersAndInitSupportsNullPoTokenProvider() {
        val nodeName = "com/mocharealm/bell/youtube/test-${UUID.randomUUID()}"
        val prefs = Preferences.userRoot().node(nodeName)
        val tempDir = Files.createTempDirectory("bell-yt-cfg-test").toFile()
        try {
            val store = DesktopYouTubeConfigStore(prefs)
            assertNull(store.getString("json"))
            assertNull(store.getLong("cached_at_ms"))

            store.putString("json", """{"clients":[]}""")
            store.putLong("cached_at_ms", 1_700_000_000_456L)
            store.putString("source_url", "https://example.com/config.json")
            store.putString("etag", "\"etag-1\"")

            assertEquals("""{"clients":[]}""", store.getString("json"))
            assertEquals(1_700_000_000_456L, store.getLong("cached_at_ms"))
            assertEquals("https://example.com/config.json", store.getString("source_url"))
            assertEquals("\"etag-1\"", store.getString("etag"))

            InnerTubeXResolver.init(
                filesDir = tempDir,
                store = store,
                poTokenProvider = null,
            )
            assertTrue(File(tempDir, "innertubex_players").isDirectory)
        } finally {
            runCatching { prefs.removeNode() }
            tempDir.deleteRecursively()
        }
    }

    private fun accountMenuFixtureJson(): String =
        """
        {
          "actions": [
            {
              "openPopupAction": {
                "popup": {
                  "multiPageMenuRenderer": {
                    "header": {
                      "activeAccountHeaderRenderer": {
                        "accountName": { "runs": [ { "text": "Test Listener" } ] },
                        "email": { "runs": [ { "text": "listener@example.com" } ] },
                        "accountPhoto": {
                          "thumbnails": [
                            { "url": "https://yt3.ggpht.com/avatar=s100", "width": 100, "height": 100 }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
          ]
        }
        """.trimIndent()

    private fun minimalSearchFixtureJson(): String =
        """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [
                {
                  "tabRenderer": {
                    "content": {
                      "sectionListRenderer": {
                        "contents": [
                          {
                            "musicShelfRenderer": {
                              "title": { "runs": [ { "text": "Songs" } ] },
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "a5uQMwRMHcs" },
                                    "flexColumns": [
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": { "runs": [ { "text": "Instant Crush" } ] }
                                        }
                                      },
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [
                                              { "text": "Daft Punk" },
                                              { "text": " • " },
                                              { "text": "3:37" }
                                            ]
                                          }
                                        }
                                      }
                                    ],
                                    "thumbnail": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": {
                                          "thumbnails": [
                                            { "url": "https://lh3.googleusercontent.com/instant=w120-h120", "width": 120, "height": 120 }
                                          ]
                                        }
                                      }
                                    }
                                  }
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()
}
