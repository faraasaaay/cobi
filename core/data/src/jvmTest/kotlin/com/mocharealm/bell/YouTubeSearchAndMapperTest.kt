// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.youtube.Innertube
import com.mocharealm.bell.data.youtube.YouTubeIds
import com.mocharealm.bell.data.youtube.YouTubeMapper
import com.mocharealm.bell.data.youtube.YouTubeMapper.toBellItem
import com.mocharealm.bell.data.youtube.YouTubeMapper.toBellItems
import com.mocharealm.bell.data.youtube.YouTubeMusicApi
import com.mocharealm.bell.data.youtube.model.ArtistRef
import com.mocharealm.bell.data.youtube.model.HomeShelf
import com.mocharealm.bell.data.youtube.model.SearchFilter
import com.mocharealm.bell.data.youtube.model.ShelfItem
import com.mocharealm.bell.data.youtube.model.ShelfLayout
import com.mocharealm.bell.data.youtube.model.Song
import com.mocharealm.bell.data.youtube.repositories
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class YouTubeSearchAndMapperTest {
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

    private fun thumb(url: String, width: Int = 120, height: Int = 120): String =
        """
        "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
          { "url": "$url", "width": $width, "height": $height }
        ] } } }
        """.trimIndent()

    private fun searchFixtureJson(): String =
        """
        {
          "responseContext": { "visitorData": "Cgtabcdef1234567890" },
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicCardShelfRenderer": {
                            ${thumb("https://lh3.googleusercontent.com/instant=w120-h120")},
                            "title": { "runs": [{ "text": "Instant Crush" }] },
                            "subtitle": { "runs": [
                              { "text": "Song" },
                              { "text": " • " },
                              { "text": "Daft Punk", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_daftpunk1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                              { "text": " & " },
                              { "text": "Julian Casablancas", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_julian1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                              { "text": " • " },
                              { "text": "Random Access Memories", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_ram1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" } } } } },
                              { "text": " • " },
                              { "text": "5:37" }
                            ] },
                            "onTap": { "watchEndpoint": { "videoId": "a5uQMwRMHcs" } }
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Songs" }] },
                            "contents": [
                              {
                                "musicResponsiveListItemRenderer": {
                                  ${thumb("https://lh3.googleusercontent.com/lucky=w120-h120")},
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Get Lucky" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                                      { "text": "Song" },
                                      { "text": " • " },
                                      { "text": "Daft Punk", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_daftpunk1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                                      { "text": " & " },
                                      { "text": "Pharrell Williams", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_pharrell1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                                      { "text": " • " },
                                      { "text": "Random Access Memories", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_ram1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" } } } } },
                                      { "text": " • " },
                                      { "text": "4:08" }
                                    ] } } }
                                  ],
                                  "playlistItemData": { "videoId": "5NV6Rdv1a3I" }
                                }
                              },
                              {
                                "musicResponsiveListItemRenderer": {
                                  ${thumb("https://lh3.googleusercontent.com/omt=w120-h120")},
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "One More Time" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                                      { "text": "Song" },
                                      { "text": " • " },
                                      { "text": "Daft Punk", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_daftpunk1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                                      { "text": " • " },
                                      { "text": "Discovery", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_abc123", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" } } } } },
                                      { "text": " • " },
                                      { "text": "5:20" }
                                    ] } } }
                                  ],
                                  "playlistItemData": { "videoId": "FGBhQbmPwH8" }
                                }
                              },
                              {
                                "musicResponsiveListItemRenderer": {
                                  ${thumb("https://i.ytimg.com/vi/K0HSD_i2DvA/hqdefault.jpg", 400, 225)},
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Around the World (Official Video)" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                                      { "text": "Video" },
                                      { "text": " • " },
                                      { "text": "Daft Punk" },
                                      { "text": " • " },
                                      { "text": "400M views" },
                                      { "text": " • " },
                                      { "text": "3:47" }
                                    ] } } }
                                  ],
                                  "playlistItemData": { "videoId": "K0HSD_i2DvA" }
                                }
                              }
                            ]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Albums, Artists & Playlists" }] },
                            "contents": [
                              {
                                "musicResponsiveListItemRenderer": {
                                  ${thumb("https://lh3.googleusercontent.com/discovery=w120-h120")},
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Discovery" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album • Daft Punk • 2001" }] } } }
                                  ],
                                  "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_abc123", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" } } } }
                                }
                              },
                              {
                                "musicResponsiveListItemRenderer": {
                                  ${thumb("https://lh3.googleusercontent.com/artist=w120-h120")},
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Daft Punk" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist • 15M monthly audience" }] } } }
                                  ],
                                  "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_daftpunk1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } }
                                }
                              },
                              {
                                "musicResponsiveListItemRenderer": {
                                  ${thumb("https://lh3.googleusercontent.com/playlist=w120-h120")},
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Daft Punk Essentials" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Playlist • YouTube Music • 25 songs" }] } } }
                                  ],
                                  "navigationEndpoint": { "browseEndpoint": { "browseId": "VLPL_dp123", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" } } } }
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }]
            }
          }
        }
        """.trimIndent()

    @Test
    fun search_parsesFixtureAndPrintsMappedSongs() = runTest {
        var capturedPath: String? = null
        var capturedQuery: String? = null
        var capturedClientName: String? = null
        var capturedCookieHeader: String? = null

        val mockClient =
            HttpClient(
                MockEngine { request ->
                    capturedPath = request.url.encodedPath
                    capturedCookieHeader = request.headers[HttpHeaders.Cookie]
                    val body = (request.body as? TextContent)?.text.orEmpty()
                    val json = Json.parseToJsonElement(body).jsonObject
                    capturedQuery = json["query"]?.jsonPrimitive?.content
                    capturedClientName =
                        json["context"]
                            ?.jsonObject
                            ?.get("client")
                            ?.jsonObject
                            ?.get("clientName")
                            ?.jsonPrimitive
                            ?.content
                    respond(
                        content = searchFixtureJson(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        val results = api.search(guestSession, "Daft Punk", favorites = false)

        val songs = results.filter { it.type == "Audio" }
        songs.forEach { song ->
            println(
                "YouTube search song: id=${song.id}, name=${song.name}, artist=${song.artist}, album=${song.album}, durationMs=${song.durationMs}"
            )
        }

        assertEquals("/youtubei/v1/search", capturedPath)
        assertEquals("Daft Punk", capturedQuery)
        assertEquals("WEB_REMIX", capturedClientName)
        assertNull(capturedCookieHeader)

        // 3 songs + 1 album + 1 artist + 1 playlist; music video filtered out
        assertEquals(6, results.size)
        assertEquals(3, songs.size)

        val topTrack = songs[0]
        assertEquals("yt:video:a5uQMwRMHcs", topTrack.id)
        assertEquals("Instant Crush", topTrack.name)
        assertEquals(listOf("Daft Punk", "Julian Casablancas"), topTrack.artists)
        assertEquals("Random Access Memories", topTrack.album)
        assertEquals("yt:album:MPREb_ram1", topTrack.albumId)
        assertEquals(337_000L * 10_000L, topTrack.ticks)
        assertEquals(337_000L, topTrack.durationMs)
        assertEquals(
            "https://lh3.googleusercontent.com/instant=w500-h500",
            api.image(guestSession, topTrack, 500),
        )

        val getLucky = songs[1]
        assertEquals("yt:video:5NV6Rdv1a3I", getLucky.id)
        assertEquals(248_000L, getLucky.durationMs)
        assertEquals(2, getLucky.artistItems.size)
        assertEquals("yt:artist:UC_pharrell1", getLucky.artistItems[1].id)

        val album = results.first { it.type == "MusicAlbum" }
        assertEquals("yt:album:MPREb_abc123", album.id)
        assertEquals("Discovery", album.name)
        assertEquals(2001, album.year)
        assertEquals(listOf("Daft Punk"), album.artists)

        val artist = results.first { it.type == "MusicArtist" }
        assertEquals("yt:artist:UC_daftpunk1", artist.id)
        assertEquals("Daft Punk", artist.name)

        val playlist = results.first { it.type == "Playlist" }
        assertEquals("yt:playlist:VLPL_dp123", playlist.id)
        assertEquals("Daft Punk Essentials", playlist.name)
    }

    @Test
    fun search_favoritesUsesLibraryFilterAndRequiresSignIn() = runTest {
        val guestApi = YouTubeMusicApi()
        assertFailsWith<IllegalStateException> {
            guestApi.search(guestSession, "Daft Punk", favorites = true)
        }

        var capturedParams: String? = null
        var capturedCookie: String? = null
        var capturedAuth: String? = null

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
                        capturedCookie = request.headers[HttpHeaders.Cookie]
                        capturedAuth = request.headers[HttpHeaders.Authorization]
                        val body = (request.body as? TextContent)?.text.orEmpty()
                        capturedParams =
                            Json.parseToJsonElement(body).jsonObject["params"]?.jsonPrimitive?.content
                        respond(
                            content = searchFixtureJson(),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                }
            ) {
                Innertube.configureClient(this)
            }

        val api = YouTubeMusicApi(client = mockClient)
        val results = api.search(signedInSession, "Daft Punk", favorites = true)

        assertEquals(SearchFilter.LIBRARY.params, capturedParams)
        assertEquals("SAPISID=abc123; SID=xyz", capturedCookie)
        assertNotNull(capturedAuth)
        assertTrue(capturedAuth!!.startsWith("SAPISIDHASH "))
        assertEquals(6, results.size)
        Innertube.cookie = null
    }

    @Test
    fun idsAndMapper_roundTripPrefixesTicksAndShelves() = runTest {
        assertEquals("yt:video:abc", YouTubeIds.videoId("abc"))
        assertEquals("yt:video:abc", YouTubeIds.videoId("yt:video:abc"))
        assertEquals("yt:album:MPRE1", YouTubeIds.albumId("MPRE1"))
        assertEquals("yt:artist:UC1", YouTubeIds.artistId("UC1"))
        assertEquals("yt:playlist:VL1", YouTubeIds.playlistId("VL1"))
        assertEquals("yt:user:u1", YouTubeIds.userId("u1"))

        assertEquals(YouTubeIds.Kind.Video, YouTubeIds.parse("yt:video:abc")?.kind)
        assertEquals("abc", YouTubeIds.requireRaw("yt:video:abc", YouTubeIds.Kind.Video))
        assertFailsWith<IllegalArgumentException> {
            YouTubeIds.requireRaw("yt:album:MPRE1", YouTubeIds.Kind.Video)
        }
        assertFailsWith<IllegalArgumentException> {
            YouTubeIds.requireRaw("unprefixed")
        }

        assertEquals("yt:pref:pins", YouTubeIds.prefKey(LibraryPreferenceKey.Pins))
        assertEquals("yt:pref:searchHistory", YouTubeIds.prefKey(LibraryPreferenceKey.SearchHistory))
        assertEquals("yt:pref:librarySections", YouTubeIds.prefKey(LibraryPreferenceKey.LibrarySections))

        val songItem =
            Song(
                videoId = "xyz123",
                title = "Harder, Better, Faster, Stronger",
                artist = "Daft Punk",
                thumbnailUrl = "https://lh3.googleusercontent.com/cover=w120-h120",
                durationText = "3:44",
                artistId = "UC_daftpunk1",
                artists = listOf(ArtistRef("Daft Punk", "UC_daftpunk1")),
                albumId = "MPREb_abc123",
                albumName = "Discovery",
                trackNumber = 4,
            ).toBellItem()

        assertEquals("yt:video:xyz123", songItem.id)
        assertEquals(224_000L * 10_000L, songItem.ticks)
        assertEquals(224_000L, songItem.durationMs)
        assertEquals(4, songItem.number)
        assertEquals("yt:album:MPREb_abc123", songItem.albumId)

        val shelf =
            HomeShelf(
                title = "Quick picks",
                items =
                    listOf(
                        ShelfItem(
                            title = "Digital Love",
                            subtitle = "Song • Daft Punk",
                            thumbnailUrl = "https://lh3.googleusercontent.com/dl=w120-h120",
                            videoId = "FxzKO1D54eE",
                            browseId = null,
                        ),
                        ShelfItem(
                            title = "Discovery",
                            subtitle = "Album • Daft Punk",
                            thumbnailUrl = "https://lh3.googleusercontent.com/disc=w120-h120",
                            videoId = null,
                            browseId = "MPREb_abc123",
                        ),
                    ),
                layout = ShelfLayout.LIST,
            )
        val shelfItems = shelf.toBellItems()
        assertEquals(2, shelfItems.size)
        assertEquals("yt:video:FxzKO1D54eE", shelfItems[0].id)
        assertEquals("Daft Punk", shelfItems[0].artist)
        assertEquals("yt:album:MPREb_abc123", shelfItems[1].id)
        assertEquals("MusicAlbum", shelfItems[1].type)
        assertEquals(2, YouTubeMapper.mapShelfLayout(shelf.layout, shelf.items).size)

        val api = YouTubeMusicApi()
        val repos = api.repositories()
        assertSame(api, repos.search)
        assertSame(NoopSyncPlayRepository, NoopSyncPlayRepository)
        assertEquals(api.serverName(guestSession), "YouTube Music")
    }
}
