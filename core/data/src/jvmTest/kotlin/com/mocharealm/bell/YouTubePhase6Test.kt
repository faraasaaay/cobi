// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.youtube.Innertube
import com.mocharealm.bell.data.youtube.YouTubeDesktopHooks
import com.mocharealm.bell.data.youtube.YouTubeMusicApi
import com.mocharealm.bell.data.youtube.repositories
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.NoopSyncPlayRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.security.MessageDigest
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class YouTubePhase6Test {
    private val guestSession =
        Session(
            server = "https://music.youtube.com",
            token = "guest",
            user = User(id = "yt:user:guest", name = "Guest"),
            deviceId = "test-device",
        )

    private val signedInSession =
        Session(
            server = "https://music.youtube.com",
            token = "SAPISID=abc123; SID=xyz",
            user = User(id = "yt:user:me", name = "Listener"),
            deviceId = "test-device",
        )

    @BeforeTest
    @AfterTest
    fun resetCookie() {
        Innertube.cookie = null
    }

    @Test
    fun lyricsParsesTimedTicksAndPlainUnsyncedFallback() = runTest {
        var useTimed = true
        val mockClient =
            HttpClient(
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/youtubei/v1/next" ->
                            respond(
                                content =
                                    """
                                    {
                                      "contents": {
                                        "singleColumnMusicWatchNextResultsRenderer": {
                                          "tabbedRenderer": {
                                            "watchNextTabbedResultsRenderer": {
                                              "tabs": [
                                                { "tabRenderer": { "title": "Up next" } },
                                                {
                                                  "tabRenderer": {
                                                    "title": "Lyrics",
                                                    "endpoint": { "browseEndpoint": { "browseId": "MPLYt_1", "params": "p1" } }
                                                  }
                                                }
                                              ]
                                            }
                                          }
                                        }
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        "/youtubei/v1/browse" -> {
                            val body = (request.body as? TextContent)?.text.orEmpty()
                            val clientName =
                                Json.parseToJsonElement(body).jsonObject["context"]
                                    ?.jsonObject?.get("client")
                                    ?.jsonObject?.get("clientName")
                                    ?.jsonPrimitive?.content
                            val json =
                                if (useTimed && clientName == "ANDROID_MUSIC") {
                                    """
                                    {
                                      "contents": {
                                        "elementRenderer": {
                                          "timedLyricsModel": {
                                            "timedLyricsData": [
                                              {
                                                "lyricLine": "First line",
                                                "cueRange": {
                                                  "startTimeMilliseconds": "1500",
                                                  "endTimeMilliseconds": "4250"
                                                }
                                              },
                                              {
                                                "lyricLine": "Second line",
                                                "cueRange": {
                                                  "startTimeMilliseconds": "5000",
                                                  "endTimeMilliseconds": "8000"
                                                }
                                              }
                                            ]
                                          }
                                        }
                                      }
                                    }
                                    """.trimIndent()
                                } else if (!useTimed && clientName == "WEB_REMIX") {
                                    """
                                    {
                                      "contents": {
                                        "sectionListRenderer": {
                                          "contents": [
                                            {
                                              "musicDescriptionShelfRenderer": {
                                                "description": { "runs": [ { "text": "Plain line 1\nPlain line 2" } ] }
                                              }
                                            }
                                          ]
                                        }
                                      }
                                    }
                                    """.trimIndent()
                                } else {
                                    "{}"
                                }
                            respond(
                                content = json,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }
                        else -> respond("{}", HttpStatusCode.NotFound)
                    }
                },
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        val timed = api.lyrics(guestSession, "yt:video:dQw4w9WgXcQ")
        assertEquals(1, timed.tracks.size)
        val timedLines = timed.tracks.single().lines
        assertEquals(2, timedLines.size)
        assertEquals("First line", timedLines[0].text)
        assertEquals(15_000_000L, timedLines[0].start)
        assertEquals(42_500_000L, timedLines[0].end)
        assertEquals(50_000_000L, timedLines[1].start)

        useTimed = false
        val plain = api.lyrics(guestSession, "yt:video:dQw4w9WgXcQ")
        val plainLines = plain.tracks.single().lines
        assertEquals(listOf("Plain line 1", "Plain line 2"), plainLines.map { it.text })
        assertNull(plainLines[0].start)
        assertNull(plainLines[0].end)
    }

    @Test
    fun playlistsHandleTracksInfoCreateEditRenameDeleteAndCoverError() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        val mockClient =
            HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    val body = (request.body as? TextContent)?.text.orEmpty()
                    requests += path to body
                    when (path) {
                        "/" ->
                            respond(
                                content = """<html>"LOGGED_IN":true,"INNERTUBE_CLIENT_VERSION":"1.20260707.12.00"</html>""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                            )
                        "/youtubei/v1/browse" ->
                            respond(
                                content =
                                    """
                                    {
                                      "header": {
                                        "musicEditablePlaylistDetailHeaderRenderer": {
                                          "header": {
                                            "musicResponsiveHeaderRenderer": {
                                              "title": { "runs": [ { "text": "Owned Mix" } ] },
                                              "subtitle": { "runs": [ { "text": "Listener" } ] }
                                            }
                                          }
                                        }
                                      },
                                      "contents": {
                                        "singleColumnBrowseResultsRenderer": {
                                          "tabs": [
                                            {
                                              "tabRenderer": {
                                                "content": {
                                                  "sectionListRenderer": {
                                                    "contents": [
                                                      {
                                                        "musicPlaylistShelfRenderer": {
                                                          "contents": [
                                                            {
                                                              "musicResponsiveListItemRenderer": {
                                                                "playlistItemData": { "videoId": "vid1", "playlistSetVideoId": "set1" },
                                                                "flexColumns": [
                                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Song One" } ] } } },
                                                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Artist A" } ] } } }
                                                                ]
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
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        "/youtubei/v1/playlist/create" ->
                            respond(
                                content = """{ "playlistId": "PLnew42" }""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        "/youtubei/v1/browse/edit_playlist" ->
                            respond(
                                content = """{ "status": "STATUS_SUCCEEDED" }""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        "/youtubei/v1/playlist/delete" ->
                            respond(
                                content = "{}",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        else -> respond("{}", HttpStatusCode.NotFound)
                    }
                },
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        val info = api.playlistInfo(signedInSession, "yt:playlist:VLPLold1")
        assertEquals("Owned Mix", info.name)
        assertTrue(info.canEdit)
        assertEquals(signedInSession.user.id, info.owner)

        val tracks = api.playlistTracks(signedInSession, "yt:playlist:PLold1")
        assertEquals(listOf("yt:video:vid1"), tracks.map { it.id })
        assertEquals(tracks, api.offlinePlaylistTracks(signedInSession, "yt:playlist:PLold1"))

        val playlistDoc = api.itemDocument(signedInSession, "yt:playlist:PLold1")
        val decodedPlaylist = wireJson.decodeFromJsonElement<Item>(playlistDoc)
        assertEquals("yt:playlist:PLold1", decodedPlaylist.id)
        assertEquals("Owned Mix", decodedPlaylist.name)

        val createdId = api.createPlaylist(signedInSession, "Roadtrip", listOf("yt:video:v1", "yt:video:v2"))
        assertEquals("yt:playlist:PLnew42", createdId)
        val createJson = Json.parseToJsonElement(requests.last { it.first == "/youtubei/v1/playlist/create" }.second).jsonObject
        assertEquals("Roadtrip", createJson["title"]?.jsonPrimitive?.content)
        assertEquals(listOf("v1", "v2"), createJson["videoIds"]?.jsonArray?.map { it.jsonPrimitive.content })

        api.addToPlaylist(signedInSession, createdId, listOf("yt:video:v3"))
        api.renamePlaylist(signedInSession, Item(id = createdId, name = "Roadtrip", type = "Playlist"), "Renamed")
        api.deleteItem(signedInSession, createdId)

        val editBodies = requests.filter { it.first == "/youtubei/v1/browse/edit_playlist" }.map { it.second }
        assertTrue(editBodies.any { "ACTION_ADD_VIDEO" in it && "\"addedVideoId\":\"v3\"" in it })
        assertTrue(editBodies.any { "ACTION_SET_PLAYLIST_NAME" in it && "\"playlistName\":\"Renamed\"" in it })
        val deleteBody = requests.last { it.first == "/youtubei/v1/playlist/delete" }.second
        assertTrue("\"playlistId\":\"PLnew42\"" in deleteBody)

        assertFailsWith<IllegalStateException> {
            api.setPlaylistCover(signedInSession, createdId, byteArrayOf(1, 2, 3))
        }
    }

    @Test
    fun favoriteAndSuggestLessDispatchByEntityKind() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val mockClient =
            HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    val body = (request.body as? TextContent)?.text.orEmpty()
                    calls += path to body
                    when (path) {
                        "/" ->
                            respond(
                                content = """<html>"LOGGED_IN":true,"INNERTUBE_CLIENT_VERSION":"1.20260707.12.00"</html>""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                            )
                        "/youtubei/v1/browse" ->
                            respond(
                                content =
                                    """
                                    {
                                      "header": {
                                        "musicResponsiveHeaderRenderer": {
                                          "buttons": [
                                            {
                                              "toggleButtonRenderer": {
                                                "defaultIcon": { "iconType": "BOOKMARK_BORDER" },
                                                "toggledIcon": { "iconType": "BOOKMARK" },
                                                "isToggled": false
                                              }
                                            },
                                            {
                                              "musicPlayButtonRenderer": {
                                                "playNavigationEndpoint": {
                                                  "watchPlaylistEndpoint": { "playlistId": "OLAK5uy_alb" }
                                                }
                                              }
                                            }
                                          ]
                                        }
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        else ->
                            respond(
                                content = """{ "actions": [] }""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                    }
                },
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        api.favorite(signedInSession, Item(id = "yt:video:v1", name = "Track", type = "Audio"), true)
        api.favorite(signedInSession, Item(id = "yt:video:v1", name = "Track", type = "Audio"), false)
        api.suggestLess(signedInSession, "yt:video:v1")
        api.favorite(signedInSession, Item(id = "yt:artist:UC123", name = "Artist", type = "MusicArtist"), true)
        api.favorite(signedInSession, Item(id = "yt:album:MPREb_1", name = "Album", type = "MusicAlbum"), true)

        assertEquals("/youtubei/v1/like/like", calls[1].first)
        assertTrue("\"videoId\":\"v1\"" in calls[1].second)
        assertEquals("/youtubei/v1/like/removelike", calls[2].first)
        assertEquals("/youtubei/v1/like/dislike", calls[3].first)
        assertEquals("/youtubei/v1/subscription/subscribe", calls[4].first)
        assertTrue("UC123" in calls[4].second)
        assertEquals("/youtubei/v1/browse", calls[5].first)
        assertEquals("/youtubei/v1/like/like", calls[6].first)
        assertTrue("\"playlistId\":\"OLAK5uy_alb\"" in calls[6].second)
    }

    @Test
    fun preferencesUseNamespacedKeysAndIsolateAccounts() = runTest {
        val originalRoot = YouTubeDesktopHooks.libraryPrefsRoot
        val testNode = Preferences.userRoot().node("com/mocharealm/bell/youtube/prefs-test-${UUID.randomUUID()}")
        YouTubeDesktopHooks.libraryPrefsRoot = testNode
        try {
            val api = YouTubeMusicApi()
            api.savePreferences(signedInSession, LibraryPreferenceKey.Pins, listOf("yt:album:a1", "yt:playlist:p2"))
            api.savePreferences(signedInSession, LibraryPreferenceKey.SearchHistory, listOf("daft punk"))
            api.savePreferences(signedInSession, LibraryPreferenceKey.LibrarySections, listOf("albums", "artists"))

            val loaded = api.preferences(signedInSession)
            assertEquals(listOf("yt:album:a1", "yt:playlist:p2"), loaded.pinIds)
            assertEquals(listOf("daft punk"), loaded.searchHistoryIds)
            assertEquals(listOf("albums", "artists"), loaded.librarySections)

            val accountNodeName =
                MessageDigest.getInstance("SHA-256")
                    .digest(signedInSession.user.id.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                    .take(32)
            val storedKeys = testNode.node(accountNodeName).keys().toSet()
            assertTrue("yt:pref:pins" in storedKeys)
            assertTrue("yt:pref:searchHistory" in storedKeys)
            assertTrue("yt:pref:librarySections" in storedKeys)

            val otherUser = signedInSession.copy(user = User(id = "yt:user:other", name = "Other"))
            val otherPrefs = api.preferences(otherUser)
            assertTrue(otherPrefs.pinIds.isEmpty())
            assertTrue(otherPrefs.searchHistoryIds.isEmpty())
            assertNull(otherPrefs.librarySections)
        } finally {
            YouTubeDesktopHooks.libraryPrefsRoot = originalRoot
            runCatching { testNode.removeNode() }
        }
    }

    @Test
    fun reportTracksPlaybackAtrWatchtimeFinalAndOfflineDocuments() = runTest {
        val pingPaths = mutableListOf<Pair<String, String>>()
        val mockClient =
            HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    pingPaths += path to request.url.toString()
                    when (path) {
                        "/" ->
                            respond(
                                content = """<html>"LOGGED_IN":true,"INNERTUBE_CLIENT_VERSION":"1.20260707.12.00"</html>""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                            )
                        "/youtubei/v1/player" -> {
                            val body = (request.body as? TextContent)?.text.orEmpty()
                            val sts =
                                Json.parseToJsonElement(body).jsonObject["playbackContext"]
                                    ?.jsonObject?.get("contentPlaybackContext")
                                    ?.jsonObject?.get("signatureTimestamp")
                                    ?.jsonPrimitive?.intOrNull
                            assertEquals(20500, sts)
                            respond(
                                content =
                                    """
                                    {
                                      "playbackTracking": {
                                        "videostatsPlaybackUrl": { "baseUrl": "https://s.youtube.com/api/stats/playback?el=detailpage" },
                                        "videostatsWatchtimeUrl": { "baseUrl": "https://s.youtube.com/api/stats/watchtime?el=detailpage" },
                                        "atrUrl": { "baseUrl": "https://s.youtube.com/api/stats/atr", "elapsedMediaTimeSeconds": "5" }
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }
                        "/youtubei/v1/next" ->
                            respond(
                                content =
                                    """
                                    {
                                      "contents": {
                                        "singleColumnMusicWatchNextResultsRenderer": {
                                          "tabbedRenderer": {
                                            "watchNextTabbedResultsRenderer": {
                                              "tabs": [
                                                { "tabRenderer": { "title": "Up next" } }
                                              ]
                                            }
                                          }
                                        }
                                      },
                                      "playerOverlays": {},
                                      "currentVideoEndpoint": { "watchEndpoint": { "videoId": "dQw4w9WgXcQ" } }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        else -> respond("{}", HttpStatusCode.OK)
                    }
                },
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        api.signatureTimestampForTest = { 20500 }
        val track = Item(id = "yt:video:dQw4w9WgXcQ", name = "Track", type = "Audio")

        // Guest sessions produce no history pings.
        api.report(guestSession, "", track, 0L, paused = false)
        assertTrue(pingPaths.isEmpty())

        api.report(signedInSession, "", track, 0L, paused = false)
        api.report(signedInSession, "/Progress", track, 10_000L, paused = false)
        api.report(signedInSession, "/Progress", track, 35_000L, paused = false)
        api.report(signedInSession, "/Stopped", track, 42_000L, paused = true)

        assertTrue(pingPaths.any { it.first == "/api/stats/playback" })
        assertTrue(pingPaths.any { it.first == "/api/stats/atr" })
        val watchtimes = pingPaths.filter { it.first == "/api/stats/watchtime" }.map { it.second }
        assertEquals(2, watchtimes.size)
        assertTrue("et=35" in watchtimes[0] && "final=1" !in watchtimes[0])
        assertTrue("et=42" in watchtimes[1] && "final=1" in watchtimes[1])

        // Empty lyrics response serializes and decodes back cleanly via Bell's wireJson.
        val lyricDoc = api.lyricDocument(guestSession, "yt:video:dQw4w9WgXcQ")
        val decodedLyric = wireJson.decodeFromJsonElement<LyricDocument>(lyricDoc)
        assertTrue(decodedLyric.tracks.isEmpty())

        assertSame(api, api.repositories().syncPlay)
        assertEquals(
            NoopSyncPlayRepository.serverTime(signedInSession),
            api.repositories().syncPlay.serverTime(signedInSession),
        )
        assertSame(api, api.repositories().preferences)
    }
}
