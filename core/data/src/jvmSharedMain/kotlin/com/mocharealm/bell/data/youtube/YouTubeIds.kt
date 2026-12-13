// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

import com.mocharealm.bell.domain.model.LibraryPreferenceKey

/**
 * Namespaced ID helpers for YouTube Music entities inside Bell's shared domain model.
 */
object YouTubeIds {
    const val VIDEO_PREFIX = "yt:video:"
    const val ALBUM_PREFIX = "yt:album:"
    const val ARTIST_PREFIX = "yt:artist:"
    const val PLAYLIST_PREFIX = "yt:playlist:"
    const val USER_PREFIX = "yt:user:"
    const val GENRE_PREFIX = "yt:genre:"
    const val PREF_PREFIX = "yt:pref:"

    enum class Kind(val prefix: String) {
        Video(VIDEO_PREFIX),
        Album(ALBUM_PREFIX),
        Artist(ARTIST_PREFIX),
        Playlist(PLAYLIST_PREFIX),
        User(USER_PREFIX),
        Genre(GENRE_PREFIX),
    }

    data class ParsedId(val kind: Kind, val rawId: String)

    fun videoId(raw: String): String {
        require(raw.isNotBlank()) { "YouTube videoId must not be blank" }
        return "$VIDEO_PREFIX${raw.removePrefix(VIDEO_PREFIX)}"
    }

    fun albumId(raw: String): String {
        require(raw.isNotBlank()) { "YouTube album browseId must not be blank" }
        return "$ALBUM_PREFIX${raw.removePrefix(ALBUM_PREFIX)}"
    }

    fun artistId(raw: String): String {
        require(raw.isNotBlank()) { "YouTube artist browseId must not be blank" }
        return "$ARTIST_PREFIX${raw.removePrefix(ARTIST_PREFIX)}"
    }

    fun playlistId(raw: String): String {
        require(raw.isNotBlank()) { "YouTube playlist browseId must not be blank" }
        return "$PLAYLIST_PREFIX${raw.removePrefix(PLAYLIST_PREFIX)}"
    }

    fun userId(raw: String): String {
        require(raw.isNotBlank()) { "YouTube user id must not be blank" }
        return "$USER_PREFIX${raw.removePrefix(USER_PREFIX)}"
    }

    fun genreId(browseId: String, params: String? = null): String {
        require(browseId.isNotBlank()) { "YouTube genre browseId must not be blank" }
        val cleanBrowseId = browseId.removePrefix(GENRE_PREFIX).substringBefore("::")
        val cleanParams = params?.takeIf { it.isNotBlank() }
        return if (cleanParams == null) "$GENRE_PREFIX$cleanBrowseId"
        else "$GENRE_PREFIX$cleanBrowseId::$cleanParams"
    }

    fun parseGenre(id: String): Pair<String, String?> {
        val raw = requireRaw(id, Kind.Genre)
        val browseId = raw.substringBefore("::")
        val params = raw.substringAfter("::", "").takeIf { it.isNotBlank() }
        return browseId to params
    }

    fun prefKey(key: LibraryPreferenceKey): String = "$PREF_PREFIX${key.value}"

    fun parse(id: String): ParsedId? {
        val kind = Kind.entries.firstOrNull { id.startsWith(it.prefix) } ?: return null
        val raw = id.removePrefix(kind.prefix)
        if (raw.isBlank()) return null
        return ParsedId(kind, raw)
    }

    fun requireRaw(id: String, expected: Kind? = null): String {
        val parsed = parse(id)
            ?: throw IllegalArgumentException("Expected prefixed YouTube id, got: $id")
        if (expected != null && parsed.kind != expected) {
            throw IllegalArgumentException("Expected ${expected.prefix} id, got: $id")
        }
        return parsed.rawId
    }

    fun browseTypeForRawId(browseId: String): String = when {
        browseId.startsWith("MPRE") -> "MusicAlbum"
        browseId.startsWith("UC") -> "MusicArtist"
        else -> "Playlist"
    }

    fun namespacedBrowseId(browseId: String, bellType: String = browseTypeForRawId(browseId)): String =
        when (bellType) {
            "MusicAlbum" -> albumId(browseId)
            "MusicArtist" -> artistId(browseId)
            else -> playlistId(browseId)
        }
}
