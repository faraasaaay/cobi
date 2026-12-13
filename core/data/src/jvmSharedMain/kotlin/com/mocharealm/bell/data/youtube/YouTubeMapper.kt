// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

import com.mocharealm.bell.data.youtube.model.ArtistPage
import com.mocharealm.bell.data.youtube.model.BrowseItem
import com.mocharealm.bell.data.youtube.model.BrowseType
import com.mocharealm.bell.data.youtube.model.HomeShelf
import com.mocharealm.bell.data.youtube.model.MoodGenre
import com.mocharealm.bell.data.youtube.model.SearchResult
import com.mocharealm.bell.data.youtube.model.ShelfItem
import com.mocharealm.bell.data.youtube.model.ShelfLayout
import com.mocharealm.bell.data.youtube.model.Song
import com.mocharealm.bell.data.youtube.model.artworkAt
import com.mocharealm.bell.data.youtube.model.durationMillis
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.NamedItem
import java.util.Locale

internal object YouTubeMapper {
    private const val TICKS_PER_MS = 10_000L

    private val TYPE_WORDS = setOf(
        "song",
        "video",
        "album",
        "single",
        "ep",
        "artist",
        "playlist",
        "podcast",
        "episode",
    )

    private val YEAR_REGEX = Regex("""^\d{4}$""")
    private val TALLY_REGEX = Regex(
        """^[\d.,]+\s*[KMB]?\s+(plays|views|likes|songs|tracks|subscribers|listeners|monthly\s+audience|hours?|minutes?|seconds?)\b.*""",
        RegexOption.IGNORE_CASE,
    )

    fun Song.toBellItem(): Item {
        val creditNames =
            artists
                .map { it.name.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .ifEmpty { songArtistList(artist) }

        val mappedArtistItems =
            artists
                .filter { !it.browseId.isNullOrBlank() && it.name.isNotBlank() }
                .map { NamedItem(id = YouTubeIds.artistId(it.browseId!!), name = it.name) }
                .ifEmpty {
                    val id = artistId?.takeIf { it.isNotBlank() }
                    if (id != null && artist.isNotBlank()) {
                        listOf(NamedItem(id = YouTubeIds.artistId(id), name = artist))
                    } else {
                        emptyList()
                    }
                }

        val durationMs = durationMillis()
        return Item(
            id = YouTubeIds.videoId(videoId),
            name = title,
            type = "Audio",
            album = albumName,
            albumId = albumId?.takeIf { it.isNotBlank() }?.let(YouTubeIds::albumId),
            albumArtist = creditNames.firstOrNull(),
            artists = creditNames,
            ticks = durationMs * TICKS_PER_MS,
            number = trackNumber,
            imageTags = primaryImageTags(thumbnailUrl),
            artistItems = mappedArtistItems,
            primaryImageAspectRatio = if (isVideo) 16f / 9f else 1f,
            mediaType = "Audio",
        )
    }

    fun BrowseItem.toBellItem(): Item {
        val bellType =
            when (type) {
                BrowseType.ALBUM -> "MusicAlbum"
                BrowseType.ARTIST -> "MusicArtist"
                BrowseType.PLAYLIST -> "Playlist"
                BrowseType.OTHER -> YouTubeIds.browseTypeForRawId(browseId)
            }
        val parts =
            subtitle
                .split(" • ", " · ")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val year =
            if (bellType == "MusicAlbum") {
                parts.firstOrNull { YEAR_REGEX.matches(it) }?.toIntOrNull()
            } else {
                null
            }
        val artists =
            when (bellType) {
                "MusicArtist" -> listOf(title)
                "MusicAlbum" ->
                    parts.filter { part ->
                        part.lowercase(Locale.ROOT) !in TYPE_WORDS &&
                            !YEAR_REGEX.matches(part) &&
                            !TALLY_REGEX.matches(part)
                    }
                else ->
                    parts.filter { part ->
                        part.lowercase(Locale.ROOT) !in TYPE_WORDS &&
                            !YEAR_REGEX.matches(part) &&
                            !TALLY_REGEX.matches(part)
                    }
            }
        return Item(
            id = YouTubeIds.namespacedBrowseId(browseId, bellType),
            name = title,
            type = bellType,
            albumArtist = artists.firstOrNull(),
            artists = artists,
            year = year,
            imageTags = primaryImageTags(thumbnailUrl),
            overview = subtitle.takeIf { it.isNotBlank() },
            primaryImageAspectRatio = 1f,
            mediaType = bellType,
        )
    }

    fun SearchResult.toBellItem(): Item = when (this) {
        is SearchResult.TopTrack -> song.toBellItem()
        is SearchResult.Track -> song.toBellItem()
        is SearchResult.Browse -> item.toBellItem()
    }

    fun mapSearchResults(results: List<SearchResult>): List<Item> =
        results.map { it.toBellItem() }

    fun ShelfItem.toBellItem(): Item? {
        val rawVideoId = videoId?.takeIf { it.isNotBlank() }
        if (rawVideoId != null) {
            val artist = InnertubeParser.artistFromSubtitle(subtitle).takeIf { it.isNotBlank() }
            return Item(
                id = YouTubeIds.videoId(rawVideoId),
                name = title,
                type = "Audio",
                albumArtist = artist,
                artists = listOfNotNull(artist),
                imageTags = primaryImageTags(thumbnailUrl),
                primaryImageAspectRatio = if (isVideo) 16f / 9f else 1f,
                mediaType = "Audio",
            )
        }
        val rawBrowseId = browseId?.takeIf { it.isNotBlank() } ?: return null
        val bellType = YouTubeIds.browseTypeForRawId(rawBrowseId)
        val artist =
            if (bellType == "MusicArtist") listOf(title)
            else listOfNotNull(InnertubeParser.artistFromSubtitle(subtitle).takeIf { it.isNotBlank() })
        return Item(
            id = YouTubeIds.namespacedBrowseId(rawBrowseId, bellType),
            name = title,
            type = bellType,
            albumArtist = artist.firstOrNull(),
            artists = artist,
            imageTags = primaryImageTags(thumbnailUrl),
            overview = subtitle.takeIf { it.isNotBlank() },
            primaryImageAspectRatio = if (isVideo) 16f / 9f else 1f,
            mediaType = bellType,
        )
    }

    fun HomeShelf.toBellItems(): List<Item> = items.mapNotNull { it.toBellItem() }

    fun mapShelfLayout(layout: ShelfLayout, items: List<ShelfItem>): List<Item> =
        when (layout) {
            ShelfLayout.CARDS,
            ShelfLayout.LIST,
            ShelfLayout.VIDEO -> items.mapNotNull { it.toBellItem() }
        }

    fun MoodGenre.toBellItem(): Item =
        Item(
            id = YouTubeIds.genreId(browseId, params),
            name = title,
            type = "MusicGenre",
            imageTags = primaryImageTags(thumbnailUrl),
            primaryImageAspectRatio = 1f,
            mediaType = "MusicGenre",
        )

    fun ArtistPage.toBellItem(browseId: String): Item =
        Item(
            id = YouTubeIds.artistId(browseId),
            name = name.orEmpty().ifBlank { browseId },
            type = "MusicArtist",
            artists = listOfNotNull(name?.takeIf { it.isNotBlank() }),
            imageTags = primaryImageTags(thumbnailUrl),
            overview = description?.takeIf { it.isNotBlank() },
            primaryImageAspectRatio = 1f,
            mediaType = "MusicArtist",
        )

    fun browseHeaderToBellItem(
        browseId: String,
        bellType: String,
        header: InnertubeParser.BrowseHeader?,
        description: String? = null,
        tracks: List<Song> = emptyList(),
    ): Item {
        val subtitle = header?.subtitle.orEmpty()
        val parts =
            subtitle
                .split(" • ", " · ")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val year =
            if (bellType == "MusicAlbum") {
                parts.firstOrNull { YEAR_REGEX.matches(it) }?.toIntOrNull()
            } else {
                null
            }
        val headerArtists =
            parts
                .filter { part ->
                    part.lowercase(Locale.ROOT) !in TYPE_WORDS &&
                        !YEAR_REGEX.matches(part) &&
                        !TALLY_REGEX.matches(part)
                }
                .ifEmpty {
                    tracks
                        .flatMap { song ->
                            song.artists.map { it.name }.ifEmpty {
                                listOfNotNull(song.artist.takeIf { it.isNotBlank() && it != "Unknown artist" })
                            }
                        }
                        .distinct()
                }
        val cover = header?.thumbnailUrl ?: tracks.firstNotNullOfOrNull { it.thumbnailUrl }
        return Item(
            id = YouTubeIds.namespacedBrowseId(browseId, bellType),
            name = header?.title?.takeIf { it.isNotBlank() } ?: browseId,
            type = bellType,
            albumArtist = headerArtists.firstOrNull(),
            artists = headerArtists,
            year = year,
            imageTags = primaryImageTags(cover),
            overview = description?.takeIf { it.isNotBlank() } ?: subtitle.takeIf { it.isNotBlank() },
            primaryImageAspectRatio = 1f,
            mediaType = bellType,
        )
    }

    fun artworkUrl(item: Item, width: Int): String {
        val raw = item.imageTags["Primary"]?.takeIf { it.isNotBlank() } ?: return ""
        return raw.artworkAt(width.coerceAtLeast(1)) ?: raw
    }

    private fun songArtistList(artist: String): List<String> =
        artist
            .takeIf { it.isNotBlank() && it != "Unknown artist" }
            ?.let(::listOf)
            .orEmpty()

    private fun primaryImageTags(url: String?): Map<String, String> =
        url?.takeIf { it.isNotBlank() }?.let { mapOf("Primary" to it) } ?: emptyMap()
}
