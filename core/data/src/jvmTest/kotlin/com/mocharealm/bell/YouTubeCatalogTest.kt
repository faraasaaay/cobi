// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.youtube.Innertube
import com.mocharealm.bell.data.youtube.YouTubeIds
import com.mocharealm.bell.data.youtube.YouTubeMusicApi
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class YouTubeCatalogTest {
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

    private val sampleArtworkBytes = byteArrayOf(1, 2, 3, 4, 5, 6)

    private fun thumb(url: String, width: Int = 120, height: Int = 120): String =
        """
        "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
          { "url": "$url", "width": $width, "height": $height }
        ] } } }
        """.trimIndent()

    private fun trackRow(
        videoId: String,
        title: String,
        artist: String,
        artistId: String,
        album: String,
        albumId: String,
        duration: String,
        setVideoId: String? = null,
    ): String {
        val playlistItemData =
            if (setVideoId != null) {
                """ "playlistItemData": { "videoId": "$videoId", "playlistSetVideoId": "$setVideoId" } """
            } else {
                """ "playlistItemData": { "videoId": "$videoId" } """
            }
        return """
        {
          "musicResponsiveListItemRenderer": {
            ${thumb("https://lh3.googleusercontent.com/$videoId=w120-h120")},
            "flexColumns": [
              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$title" }] } } },
              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                { "text": "$artist", "navigationEndpoint": { "browseEndpoint": { "browseId": "$artistId", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                { "text": " • " },
                { "text": "$album", "navigationEndpoint": { "browseEndpoint": { "browseId": "$albumId", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" } } } } },
                { "text": " • " },
                { "text": "$duration" }
              ] } } }
            ],
            $playlistItemData
          }
        }
        """.trimIndent()
    }

    private fun twoRowCard(
        title: String,
        subtitle: String,
        url: String,
        browseId: String? = null,
        videoId: String? = null,
    ): String {
        val nav =
            if (browseId != null) {
                """ "browseEndpoint": { "browseId": "$browseId" } """
            } else {
                """ "watchEndpoint": { "videoId": "$videoId" } """
            }
        return """
        {
          "musicTwoRowItemRenderer": {
            "title": { "runs": [{ "text": "$title" }] },
            "subtitle": { "runs": [{ "text": "$subtitle" }] },
            "thumbnailRenderer": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [
              { "url": "$url", "width": 226, "height": 226 }
            ] } } },
            "navigationEndpoint": { $nav }
          }
        }
        """.trimIndent()
    }

    private fun fixtureEngine(emptyHome: Boolean = false): Pair<YouTubeMusicApi, MutableList<String>> {
        val requests = mutableListOf<String>()
        val client =
            HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    if (path == "/cover.png") {
                        requests += "GET:$path"
                        return@MockEngine respond(
                            content = sampleArtworkBytes,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Image.PNG.toString()),
                        )
                    }
                    if (path == "/") {
                        requests += "GET:/"
                        return@MockEngine respond(
                            content = """<html>"LOGGED_IN":true,"INNERTUBE_CLIENT_VERSION":"1.20260707.12.00"</html>""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                        )
                    }
                    val bodyText = (request.body as? TextContent)?.text.orEmpty()
                    val bodyObj = Json.parseToJsonElement(bodyText).jsonObject
                    val browseId = bodyObj["browseId"]?.jsonPrimitive?.content
                    val params = bodyObj["params"]?.jsonPrimitive?.content
                    val videoId = bodyObj["videoId"]?.jsonPrimitive?.content
                    val playlistId = bodyObj["playlistId"]?.jsonPrimitive?.content
                    requests += "$path:${browseId ?: playlistId ?: videoId ?: ""}:${params ?: ""}"

                    val jsonResponse =
                        when (path) {
                            "/youtubei/v1/browse" ->
                                when (browseId) {
                                    "MPREb_ram1" ->
                                        """
                                        {
                                          "header": {
                                            "musicResponsiveHeaderRenderer": {
                                              "title": { "runs": [{ "text": "Random Access Memories" }] },
                                              "straplineTextOne": { "runs": [{ "text": "Daft Punk", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_daftpunk1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } }] },
                                              "subtitle": { "runs": [{ "text": "Album • 2013" }] },
                                              "buttons": [
                                                { "musicPlayButtonRenderer": { "playNavigationEndpoint": { "watchPlaylistEndpoint": { "playlistId": "OLAK5uy_ram" } } } }
                                              ],
                                              ${thumb("https://lh3.googleusercontent.com/ram=w120-h120")}
                                            }
                                          },
                                          "contents": {
                                            "twoColumnBrowseResultsRenderer": {
                                              "secondaryContents": {
                                                "sectionListRenderer": {
                                                  "contents": [{
                                                    "musicShelfRenderer": {
                                                      "contents": [
                                                        ${trackRow("track1", "Give Life Back to Music", "Daft Punk", "UC_daftpunk1", "Random Access Memories", "MPREb_ram1", "4:35")}
                                                      ]
                                                    }
                                                  }]
                                                }
                                              }
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "VLOLAK5uy_ram" ->
                                        """
                                        {
                                          "contents": {
                                            "twoColumnBrowseResultsRenderer": {
                                              "secondaryContents": {
                                                "musicPlaylistShelfRenderer": {
                                                  "contents": [
                                                    ${trackRow("track1", "Give Life Back to Music", "Daft Punk", "UC_daftpunk1", "Random Access Memories", "MPREb_ram1", "4:35", "sv1")},
                                                    ${trackRow("track2", "The Game of Love", "Daft Punk", "UC_daftpunk1", "Random Access Memories", "MPREb_ram1", "5:22", "sv2")}
                                                  ]
                                                }
                                              }
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "UC_daftpunk1" ->
                                        """
                                        {
                                          "header": {
                                            "musicImmersiveHeaderRenderer": {
                                              "title": { "runs": [{ "text": "Daft Punk" }] },
                                              "description": { "runs": [{ "text": "French electronic duo." }] },
                                              "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/dp_artist=w120-h120" }] } } },
                                              "startRadioButton": { "buttonRenderer": { "navigationEndpoint": { "watchEndpoint": { "videoId": "a5uQMwRMHcs", "playlistId": "RDEM_dp", "params": "wAEB" } } } }
                                            }
                                          },
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [
                                                        {
                                                          "musicShelfRenderer": {
                                                            "title": { "runs": [{ "text": "Top songs", "navigationEndpoint": { "browseEndpoint": { "browseId": "VLPL_dp_top" } } }] },
                                                            "contents": [
                                                              ${trackRow("a5uQMwRMHcs", "Instant Crush", "Daft Punk", "UC_daftpunk1", "Random Access Memories", "MPREb_ram1", "5:37")}
                                                            ]
                                                          }
                                                        },
                                                        {
                                                          "musicCarouselShelfRenderer": {
                                                            "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Albums" }] } } },
                                                            "contents": [
                                                              ${twoRowCard("Discovery", "Album • 2001", "https://lh3.googleusercontent.com/disc=w120-h120", browseId = "MPREb_abc123")}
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
                                    "VLPL_dp_top" ->
                                        """
                                        {
                                          "header": {
                                            "musicResponsiveHeaderRenderer": {
                                              "title": { "runs": [{ "text": "Daft Punk Top Songs" }] },
                                              "subtitle": { "runs": [{ "text": "Playlist • YouTube Music" }] },
                                              ${thumb("https://lh3.googleusercontent.com/top=w120-h120")}
                                            }
                                          },
                                          "contents": {
                                            "twoColumnBrowseResultsRenderer": {
                                              "secondaryContents": {
                                                "musicPlaylistShelfRenderer": {
                                                  "contents": [
                                                    ${trackRow("a5uQMwRMHcs", "Instant Crush", "Daft Punk", "UC_daftpunk1", "Random Access Memories", "MPREb_ram1", "5:37", "sv_top1")},
                                                    ${trackRow("5NV6Rdv1a3I", "Get Lucky", "Daft Punk", "UC_daftpunk1", "Random Access Memories", "MPREb_ram1", "4:08", "sv_top2")}
                                                  ]
                                                }
                                              }
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_home" ->
                                        if (emptyHome) {
                                            """{ "contents": { "singleColumnBrowseResultsRenderer": { "tabs": [{ "tabRenderer": { "content": { "sectionListRenderer": { "contents": [] } } } }] } } }"""
                                        } else {
                                            """
                                            {
                                              "contents": {
                                                "singleColumnBrowseResultsRenderer": {
                                                  "tabs": [{
                                                    "tabRenderer": {
                                                      "content": {
                                                        "sectionListRenderer": {
                                                          "contents": [{
                                                            "musicCarouselShelfRenderer": {
                                                              "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Recommended albums" }] } } },
                                                              "contents": [
                                                                ${twoRowCard("Discovery", "Album • Daft Punk", "https://lh3.googleusercontent.com/disc=w120-h120", browseId = "MPREb_abc123")},
                                                                ${twoRowCard("Digital Love", "Song • Daft Punk", "https://lh3.googleusercontent.com/dl=w120-h120", videoId = "FxzKO1D54eE")}
                                                              ]
                                                            }
                                                          }]
                                                        }
                                                      }
                                                    }
                                                  }]
                                                }
                                              }
                                            }
                                            """.trimIndent()
                                        }
                                    "FEmusic_explore",
                                    "FEmusic_new_releases" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "musicCarouselShelfRenderer": {
                                                          "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "New albums & singles" }] } } },
                                                          "contents": [
                                                            ${twoRowCard("Homework", "Album • Daft Punk", "https://lh3.googleusercontent.com/hw=w120-h120", browseId = "MPREb_hw1")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_moods_and_genres" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [
                                                        {
                                                          "gridRenderer": {
                                                            "header": { "gridHeaderRenderer": { "title": { "runs": [{ "text": "For you" }] } } },
                                                            "items": [
                                                              { "musicNavigationButtonRenderer": { "buttonText": { "runs": [{ "text": "Chill" }] }, "clickCommand": { "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "ggChill" } } } }
                                                            ]
                                                          }
                                                        },
                                                        {
                                                          "gridRenderer": {
                                                            "header": { "gridHeaderRenderer": { "title": { "runs": [{ "text": "Moods & moments" }] } } },
                                                            "items": [
                                                              { "musicNavigationButtonRenderer": { "buttonText": { "runs": [{ "text": "Chill" }] }, "clickCommand": { "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "ggChill" } } } },
                                                              { "musicNavigationButtonRenderer": { "buttonText": { "runs": [{ "text": "Electronic" }] }, "clickCommand": { "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "ggElec" } } } }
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
                                    "FEmusic_moods_and_genres_category" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "musicCarouselShelfRenderer": {
                                                          "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Playlists" }] } } },
                                                          "contents": [
                                                            ${twoRowCard("Synth Chill", "Playlist • YouTube Music", "https://lh3.googleusercontent.com/sc=w120-h120", browseId = "VLPL_chill")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_liked_albums" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "gridRenderer": {
                                                          "items": [
                                                            ${twoRowCard("Discovery", "Album • Daft Punk", "https://lh3.googleusercontent.com/disc=w120-h120", browseId = "MPREb_abc123")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_liked_playlists" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "gridRenderer": {
                                                          "items": [
                                                            ${twoRowCard("My Favorites", "Playlist • 12 songs", "https://lh3.googleusercontent.com/fav=w120-h120", browseId = "VLPL_myfav")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "VLLM" ->
                                        """
                                        {
                                          "contents": {
                                            "twoColumnBrowseResultsRenderer": {
                                              "secondaryContents": {
                                                "musicPlaylistShelfRenderer": {
                                                  "contents": [
                                                    ${trackRow("liked1", "Aerodynamic", "Daft Punk", "UC_daftpunk1", "Discovery", "MPREb_abc123", "3:27", "sv_l1")}
                                                  ]
                                                }
                                              }
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_liked_videos" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "musicShelfRenderer": {
                                                          "contents": [
                                                            ${trackRow("liked1", "Aerodynamic", "Daft Punk", "UC_daftpunk1", "Discovery", "MPREb_abc123", "3:27")},
                                                            ${trackRow("lib2", "Voyager", "Daft Punk", "UC_daftpunk1", "Discovery", "MPREb_abc123", "3:47")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_history" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "musicShelfRenderer": {
                                                          "contents": [
                                                            ${trackRow("hist1", "Veridis Quo", "Daft Punk", "UC_daftpunk1", "Discovery", "MPREb_abc123", "5:45")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_library_corpus_track_artists" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "gridRenderer": {
                                                          "items": [
                                                            ${twoRowCard("Daft Punk", "Artist", "https://lh3.googleusercontent.com/dp=w120-h120", browseId = "UC_daftpunk1")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "FEmusic_library_corpus_artists" ->
                                        """
                                        {
                                          "contents": {
                                            "singleColumnBrowseResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "sectionListRenderer": {
                                                      "contents": [{
                                                        "gridRenderer": {
                                                          "items": [
                                                            ${twoRowCard("Daft Punk", "Artist", "https://lh3.googleusercontent.com/dp=w120-h120", browseId = "UC_daftpunk1")},
                                                            ${twoRowCard("Justice", "Artist", "https://lh3.googleusercontent.com/j=w120-h120", browseId = "UC_justice1")}
                                                          ]
                                                        }
                                                      }]
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "MPTCa5uQMwRMHcs" ->
                                        """
                                        {
                                          "contents": {
                                            "sectionListRenderer": {
                                              "contents": [
                                                { "dismissableDialogContentSectionRenderer": { "title": { "runs": [{ "text": "Performed by" }] }, "subtitle": { "runs": [{ "text": "Daft Punk, Julian Casablancas" }] } } },
                                                { "dismissableDialogContentSectionRenderer": { "title": { "runs": [{ "text": "Written by" }] }, "subtitle": { "runs": [{ "text": "Thomas Bangalter, Guy-Manuel de Homem-Christo, Julian Casablancas" }] } } },
                                                { "dismissableDialogContentSectionRenderer": { "title": { "runs": [{ "text": "Produced by" }] }, "subtitle": { "runs": [{ "text": "Daft Punk" }] } } }
                                              ]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    "MPTC_fallback_vid" -> """{ "contents": {} }"""
                                    "MPTC_alt" ->
                                        """
                                        {
                                          "contents": {
                                            "sectionListRenderer": {
                                              "contents": [{
                                                "musicShelfRenderer": {
                                                  "contents": [
                                                    { "musicResponsiveListItemRenderer": { "flexColumns": [
                                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Vocals" }] } } },
                                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Pharrell Williams" }] } } }
                                                    ] } }
                                                  ]
                                                }
                                              }]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    else -> """{}"""
                                }
                            "/youtubei/v1/next" ->
                                if (videoId == "fallback_vid") {
                                    """
                                    {
                                      "contents": {
                                        "singleColumnMusicWatchNextResultsRenderer": {
                                          "tabbedRenderer": {
                                            "watchNextTabbedResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "musicQueueRenderer": {
                                                      "content": {
                                                        "playlistPanelRenderer": {
                                                          "contents": [{
                                                            "playlistPanelVideoRenderer": {
                                                              "videoId": "fallback_vid",
                                                              "title": { "runs": [{ "text": "Fallback Track" }] },
                                                              "longBylineText": { "runs": [{ "text": "Artist" }, { "text": " • " }, { "text": "Album" }] },
                                                              "lengthText": { "runs": [{ "text": "3:10" }] },
                                                              "menu": { "menuRenderer": { "items": [{ "menuNavigationItemRenderer": { "text": { "runs": [{ "text": "View song credits" }] }, "navigationEndpoint": { "browseEndpoint": { "browseId": "MPTC_alt", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_TRACK_CREDITS" } } } } } }] } }
                                                            }
                                                          }]
                                                        }
                                                      }
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                      }
                                    }
                                    """.trimIndent()
                                } else {
                                    val seed = videoId ?: "a5uQMwRMHcs"
                                    """
                                    {
                                      "contents": {
                                        "singleColumnMusicWatchNextResultsRenderer": {
                                          "tabbedRenderer": {
                                            "watchNextTabbedResultsRenderer": {
                                              "tabs": [{
                                                "tabRenderer": {
                                                  "content": {
                                                    "musicQueueRenderer": {
                                                      "content": {
                                                        "playlistPanelRenderer": {
                                                          "contents": [
                                                            {
                                                              "playlistPanelVideoRenderer": {
                                                                "videoId": "$seed",
                                                                "title": { "runs": [{ "text": "Instant Crush" }] },
                                                                "longBylineText": { "runs": [{ "text": "Daft Punk", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_daftpunk1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } }, { "text": " • " }, { "text": "Random Access Memories", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_ram1", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" } } } } }] },
                                                                "lengthText": { "runs": [{ "text": "5:37" }] },
                                                                "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/ic=w120-h120" }] }
                                                              }
                                                            },
                                                            {
                                                              "playlistPanelVideoRenderer": {
                                                                "videoId": "mix_next_1",
                                                                "title": { "runs": [{ "text": "Lose Yourself to Dance" }] },
                                                                "longBylineText": { "runs": [{ "text": "Daft Punk" }, { "text": " • " }, { "text": "Random Access Memories" }] },
                                                                "lengthText": { "runs": [{ "text": "5:53" }] },
                                                                "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/ly=w120-h120" }] }
                                                              }
                                                            }
                                                          ]
                                                        }
                                                      }
                                                    }
                                                  }
                                                }
                                              }]
                                            }
                                          }
                                        }
                                      }
                                    }
                                    """.trimIndent()
                                }
                            else -> "{}"
                        }
                    respond(
                        content = jsonResponse,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            ) {
                Innertube.configureClient(this)
            }
        return YouTubeMusicApi(client) to requests
    }

    @Test
    fun catalogItemsAndLibrary_handleParentAlbumAndSignedInLibrary() = runTest {
        val (api, _) = fixtureEngine()

        // Album tracks resolve through backing playlist VLOLAK5uy_ram (2 tracks instead of 1)
        val albumTracks = api.items(guestSession, "Audio", parent = "yt:album:MPREb_ram1")
        assertEquals(2, albumTracks.size)
        assertEquals("yt:video:track1", albumTracks[0].id)
        assertEquals("yt:video:track2", albumTracks[1].id)
        assertEquals(275_000L * 10_000L, albumTracks[0].ticks)
        assertEquals(1, albumTracks[0].number)
        assertEquals(2, albumTracks[1].number)

        // Guest library returns empty without throwing
        assertTrue(api.items(guestSession, "MusicAlbum").isEmpty())

        // Signed-in library feeds
        val albums = api.items(signedInSession, "MusicAlbum")
        assertEquals(listOf("yt:album:MPREb_abc123"), albums.map { it.id })

        val playlists = api.items(signedInSession, "Playlist")
        assertEquals(listOf("yt:playlist:VLPL_myfav"), playlists.map { it.id })

        val allSongs = api.items(signedInSession, "Audio")
        assertEquals(2, allSongs.size)
        assertTrue(allSongs.first { it.id == "yt:video:liked1" }.userData.favorite)
        assertEquals(false, allSongs.first { it.id == "yt:video:lib2" }.userData.favorite)

        val favSongs = api.items(signedInSession, "Audio", favorites = true)
        assertEquals(listOf("yt:video:liked1"), favSongs.map { it.id })
        Innertube.cookie = null
    }

    @Test
    fun catalogQuery_handlesGenreArtistNewReleasesAndHistory() = runTest {
        val (api, requests) = fixtureEngine()

        val genreId = YouTubeIds.genreId("FEmusic_moods_and_genres_category", "ggChill")
        val genreItems = api.query(guestSession, "Audio", extra = mapOf("GenreIds" to genreId))
        assertEquals(listOf("yt:playlist:VLPL_chill"), genreItems.map { it.id })
        assertTrue(requests.any { it == "/youtubei/v1/browse:FEmusic_moods_and_genres_category:ggChill" })

        val artistSongs =
            api.query(guestSession, "Audio", extra = mapOf("ArtistIds" to "yt:artist:UC_daftpunk1"))
        assertEquals(listOf("yt:video:a5uQMwRMHcs", "yt:video:5NV6Rdv1a3I"), artistSongs.map { it.id })

        val artistAlbums =
            api.query(guestSession, "MusicAlbum", extra = mapOf("ArtistIds" to "yt:artist:UC_daftpunk1"))
        assertEquals(listOf("yt:album:MPREb_abc123"), artistAlbums.map { it.id })

        val latest = api.query(guestSession, "MusicAlbum", sort = "DateCreated", descending = true)
        assertEquals(listOf("yt:album:MPREb_hw1"), latest.map { it.id })

        val history = api.query(signedInSession, "Audio", sort = "DatePlayed", descending = true)
        assertEquals(1, history.size)
        assertEquals("yt:video:hist1", history[0].id)
        assertTrue(history[0].userData.playCount > 0)
        assertNotNull(history[0].userData.lastPlayed)
        Innertube.cookie = null
    }

    @Test
    fun catalogRecommendationsGenresMixItemByIdsArtistsCreditsAndArtwork() = runTest {
        val (api, requests) = fixtureEngine()

        val recs = api.recommendations(guestSession)
        assertEquals(listOf("yt:album:MPREb_abc123", "yt:video:FxzKO1D54eE"), recs.map { it.id })

        val (fallbackApi, _) = fixtureEngine(emptyHome = true)
        val fallbackRecs = fallbackApi.recommendations(guestSession)
        assertEquals(listOf("yt:album:MPREb_hw1"), fallbackRecs.map { it.id })

        val genres = api.genres(guestSession)
        assertEquals(2, genres.size)
        assertEquals(
            "yt:genre:FEmusic_moods_and_genres_category::ggChill",
            genres[0].id,
        )
        assertEquals("MusicGenre", genres[0].type)

        val videoMix = api.mix(guestSession, "yt:video:a5uQMwRMHcs")
        assertEquals(2, videoMix.size)
        assertEquals("yt:video:mix_next_1", videoMix[1].id)

        val artistMix = api.mix(guestSession, "yt:artist:UC_daftpunk1")
        assertEquals(2, artistMix.size)
        assertTrue(requests.any { it.startsWith("/youtubei/v1/next:RDEM_dp:") })

        val singleSong = api.item(guestSession, "yt:video:a5uQMwRMHcs")
        assertEquals("Instant Crush", singleSong.name)
        assertEquals(337_000L, singleSong.durationMs)

        val singleAlbum = api.item(guestSession, "yt:album:MPREb_ram1")
        assertEquals("Random Access Memories", singleAlbum.name)
        assertEquals(2013, singleAlbum.year)

        val singleArtist = api.item(guestSession, "yt:artist:UC_daftpunk1")
        assertEquals("Daft Punk", singleArtist.name)
        assertEquals("French electronic duo.", singleArtist.overview)

        val byIds =
            api.byIds(
                guestSession,
                listOf("yt:video:a5uQMwRMHcs", "yt:album:MPREb_ram1", "yt:artist:UC_daftpunk1"),
            )
        assertEquals(3, byIds.size)

        val artists = api.artists(signedInSession)
        assertEquals(listOf("yt:artist:UC_daftpunk1", "yt:artist:UC_justice1"), artists.map { it.id })

        val credits = api.credits(guestSession, "yt:video:a5uQMwRMHcs")
        assertNotNull(credits)
        assertEquals("yt:video:a5uQMwRMHcs", credits.songId)
        assertEquals(
            listOf("performer", "composer-and-lyrics", "production-and-engineering"),
            credits.groups.map { it.kind },
        )
        assertEquals(listOf("Daft Punk", "Julian Casablancas"), credits.groups[0].people.map { it.name })

        val fallbackCredits = api.credits(guestSession, "yt:video:fallback_vid")
        assertNotNull(fallbackCredits)
        assertEquals("Pharrell Williams", fallbackCredits.groups[0].people[0].name)

        assertEquals(
            "https://lh3.googleusercontent.com/ic=w500-h500",
            api.image(guestSession, singleSong, 500),
        )
        assertContentEquals(sampleArtworkBytes, api.load("https://music.youtube.com/cover.png"))
        Innertube.cookie = null
    }
}
