// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.network.StreamPreResolver
import com.mocharealm.bell.data.network.YouTubeAccountProvider
import com.mocharealm.bell.data.network.YouTubeChannelInfo
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.youtube.YouTubeMapper.toBellItem
import com.mocharealm.bell.data.youtube.YouTubeMapper.toBellItems
import com.mocharealm.bell.data.youtube.model.LikeStatus
import com.mocharealm.bell.data.youtube.model.PlaylistPrivacy
import com.mocharealm.bell.data.youtube.model.SearchFilter
import com.mocharealm.bell.data.youtube.model.ShelfItem
import com.mocharealm.bell.data.youtube.model.Song
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.model.UserData
import com.mocharealm.bell.domain.model.UserPolicy
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LyricsRepository
import com.mocharealm.bell.domain.repository.NoopSyncPlayRepository
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.UserDataRepository
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement

class YouTubeMusicApi(private val client: HttpClient? = null) :
    AccountRepository,
    CatalogRepository,
    SearchRepository,
    LyricsRepository,
    PlaylistRepository,
    LibraryPreferencesRepository,
    UserDataRepository,
    PlaybackRepository,
    OfflineMediaSource,
    StreamPreResolver,
    YouTubeAccountProvider,
    SyncPlayRepository by NoopSyncPlayRepository {

    /**
     * Authenticates a YouTube Music session.
     *
     * Accepts a cookie header carrying `SAPISID` / `__Secure-3PAPISID` / `__Secure-1PAPISID` when
     * supplied directly in [password]; otherwise launches [YouTubeWebAuth.captureSession] (Android
     * WebView sign-in; throws `"requires Android WebView"` on Desktop).
     */
    override suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        val candidateCookie = password.trim()
        if (hasYouTubeApiSid(candidateCookie)) {
            return loginWithCookie(
                cookie = candidateCookie,
                deviceId = deviceId,
                server = server,
            )
        }
        val captured = YouTubeWebAuth.captureSession(clearCookies = false)
        return loginWithCookie(
            cookie = captured.cookie,
            deviceId = deviceId,
            server = server,
            captured = captured,
        )
    }

    override suspend fun signInFresh(deviceId: String): Session {
        val captured = YouTubeWebAuth.captureSession(clearCookies = true)
        return loginWithCookie(
            cookie = captured.cookie,
            deviceId = deviceId,
            server = YOUTUBE_MUSIC_ORIGIN,
            captured = captured,
        )
    }

    override suspend fun switchGoogleAccount(session: Session): Session {
        val captured = YouTubeWebAuth.captureSession(clearCookies = true)
        return loginWithCookie(
            cookie = captured.cookie,
            deviceId = session.deviceId,
            server = session.server,
            captured = captured,
        )
    }

    /**
     * Validates a captured Google [cookie] against `account/account_menu` and constructs a Bell
     * [Session].
     *
     * Note (§3.5): [Session.token] stores the opaque cookie; rotating or refreshing the cookie changes
     * `Session.token`, which invalidates Bell's Coil artwork caches and
     * `PersistentActiveSessionRepository`'s token/address deduplication.
     */
    suspend fun loginWithCookie(
        cookie: String,
        deviceId: String,
        server: String = YOUTUBE_MUSIC_ORIGIN,
        captured: CapturedGoogleSession? = null,
    ): Session {
        val trimmed = cookie.trim()
        require(hasYouTubeApiSid(trimmed)) {
            "YouTube Music cookie is missing SAPISID / __Secure-3PAPISID / __Secure-1PAPISID"
        }
        if (Innertube.cookie != trimmed) {
            Innertube.cookie = trimmed
            StreamResolver.onSessionChanged()
        }
        if (captured != null) {
            Innertube.adoptSessionScope(
                pageId = captured.pageId,
                dataSyncId = captured.dataSyncId,
                authUser = captured.authUser,
                visitorData = captured.visitorData,
                clientVersion = captured.clientVersion,
                loggedIn = captured.loggedIn,
            )
            Innertube.selectChannel(captured.pageId, captured.dataSyncId, captured.authUser)
        } else {
            Innertube.selectChannel(null, null, null)
        }
        val menu = accountMenu()
        val account = InnertubeParser.parseAccount(menu)
            ?: error("YouTube Music rejected the session cookie (no signed-in account header)")
        val userKey =
            captured?.pageId
                ?: captured?.dataSyncId
                ?: account.email.takeIf { it.isNotBlank() }
                ?: account.name
        return Session(
            server = normalizeServer(server),
            token = trimmed,
            user = User(id = YouTubeIds.userId(userKey), name = account.name),
            deviceId = deviceId,
            serverName = YOUTUBE_SERVER_NAME,
            serverId = YOUTUBE_SERVER_ID,
            pageId = captured?.pageId,
            dataSyncId = captured?.dataSyncId,
            authUser = captured?.authUser,
        )
    }

    fun guestSession(
        deviceId: String,
        server: String,
    ): Session =
        Session(
            server = normalizeServer(server),
            token = GUEST_TOKEN,
            user = User(id = YouTubeIds.userId(GUEST_TOKEN), name = "Guest"),
            deviceId = deviceId,
            serverName = YOUTUBE_SERVER_NAME,
            serverId = YOUTUBE_SERVER_ID,
        )

    override fun guestSession(deviceId: String): Session =
        guestSession(deviceId = deviceId, server = YOUTUBE_MUSIC_ORIGIN)

    override suspend fun switchChannel(session: Session): Session {
        val cookie = syncCookie(session)
            ?: return login(YOUTUBE_MUSIC_ORIGIN, "", "", session.deviceId)
        val captured = YouTubeWebAuth.captureSession(initialCookie = cookie, clearCookies = false)
        return loginWithCookie(
            cookie = captured.cookie,
            deviceId = session.deviceId,
            server = session.server,
            captured = captured,
        )
    }

    override suspend fun availableChannels(session: Session): List<YouTubeChannelInfo> {
        syncCookie(session) ?: return emptyList()
        val raw = accountsList()
        return InnertubeParser.parseAccountChannels(raw).map { channel ->
            YouTubeChannelInfo(
                name = channel.name,
                subtitle = channel.subtitle,
                thumbnailUrl = channel.thumbnailUrl,
                pageId = channel.pageId,
                dataSyncId = channel.dataSyncId,
                activeOnWeb = channel.activeOnWeb,
            )
        }
    }

    override suspend fun selectChannel(session: Session, channel: YouTubeChannelInfo): Session {
        val cookie = syncCookie(session)
            ?: error("Sign in with Google before selecting a YouTube channel")
        Innertube.selectChannel(channel.pageId, channel.dataSyncId, session.authUser)
        StreamResolver.onSessionChanged()
        val menu = accountMenu()
        val account = InnertubeParser.parseAccount(menu)
            ?: error("YouTube Music rejected the selected channel")
        val userKey =
            channel.pageId
                ?: channel.dataSyncId
                ?: account.email.takeIf { it.isNotBlank() }
                ?: channel.name
        return session.copy(
            user = User(id = YouTubeIds.userId(userKey), name = channel.name.ifBlank { account.name }),
            pageId = channel.pageId,
            dataSyncId = channel.dataSyncId,
        )
    }

    override suspend fun changeServerAddress(session: Session, address: String): Session {
        if (isGuestSession(session)) return session
        val cookie = syncCookie(session)
            ?: error("Saved YouTube Music session has no cookie")
        val menu = accountMenu()
        val account = InnertubeParser.parseAccount(menu)
            ?: error("Saved Google session expired; sign in again")
        return session.copy(
            server = normalizeServer(address.ifBlank { session.server }),
            token = cookie,
            user = session.user.copy(name = account.name.ifBlank { session.user.name }),
        )
    }

    override fun isGuestSession(session: Session): Boolean =
        session.token.isBlank() || session.token == GUEST_TOKEN

    override fun isYouTubeSession(session: Session): Boolean =
        session.serverId == YOUTUBE_SERVER_ID

    override suspend fun serverName(session: Session): String = YOUTUBE_SERVER_NAME

    override suspend fun profile(session: Session): UserProfile {
        val cookie = syncCookie(session) ?: return UserProfile()
        check(hasYouTubeApiSid(cookie)) { "YouTube Music session cookie is invalid" }
        val account = InnertubeParser.parseAccount(accountMenu())
        return UserProfile(policy = UserPolicy(), imageTag = account?.thumbnailUrl)
    }

    override fun avatar(session: Session, tag: String?): String = tag.orEmpty()

    override suspend fun credits(session: Session, id: String): CreditDocument? {
        syncCookie(session)
        val videoId = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Video)
        val direct =
            try {
                YouTubeCreditsParser.parseCreditsPage(browse("MPTC$videoId"))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        val rawCredits =
            if (direct.isNotEmpty()) {
                direct
            } else {
                val nextResponse = next(videoId)
                val endpoint = YouTubeCreditsParser.findCreditsEndpoint(nextResponse, videoId)
                val browseId = (endpoint?.get("browseId") as? JsonPrimitive)?.contentOrNull
                if (browseId.isNullOrBlank()) {
                    emptyList()
                } else {
                    val params = (endpoint["params"] as? JsonPrimitive)?.contentOrNull
                    YouTubeCreditsParser.parseCreditsPage(browse(browseId, params))
                }
            }
        return YouTubeCreditsParser.toCreditDocument(id, rawCredits)
    }

    override suspend fun items(
        session: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> {
        val cookie = syncCookie(session)
        val requestedTypes =
            type
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()

        if (!search.isNullOrBlank()) {
            val hits = search(session, search, favorites)
            return if (requestedTypes.isEmpty()) hits else hits.filter { it.type in requestedTypes }
        }

        if (parent != null) {
            val parsed =
                YouTubeIds.parse(parent)
                    ?: throw IllegalArgumentException("Expected prefixed YouTube parent id: $parent")
            return when (parsed.kind) {
                YouTubeIds.Kind.Album -> albumTracks(parsed.rawId)
                YouTubeIds.Kind.Playlist -> songsPaged(parsed.rawId).map { it.toBellItem() }
                YouTubeIds.Kind.Artist -> {
                    val page = InnertubeParser.parseArtistPage(browse(parsed.rawId))
                    val songs =
                        page.moreSongsBrowseId
                            ?.let { playlistId ->
                                try {
                                    songsPaged(playlistId)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            ?.takeIf { it.isNotEmpty() }
                            ?: page.songs
                    songs.map { it.toBellItem() }
                }
                YouTubeIds.Kind.Genre -> query(session, type, extra = mapOf("GenreIds" to parent))
                YouTubeIds.Kind.Video,
                YouTubeIds.Kind.User ->
                    throw IllegalArgumentException("Unsupported YouTube parent id: $parent")
            }
        }

        if (cookie == null) return emptyList()

        val out = LinkedHashMap<String, Item>()
        for (itemType in requestedTypes) {
            when (itemType) {
                "MusicAlbum" ->
                    libraryItemsPaged(LIBRARY_ALBUMS)
                        .mapNotNull { it.toBellItem() }
                        .forEach { out.putIfAbsent(it.id, it) }
                "Playlist" ->
                    libraryItemsPaged(LIBRARY_PLAYLISTS)
                        .mapNotNull { it.toBellItem() }
                        .forEach { out.putIfAbsent(it.id, it) }
                "MusicArtist" -> artists(session).forEach { out.putIfAbsent(it.id, it) }
                "Audio" -> {
                    val liked = songsPaged(LIKED_MUSIC)
                    val likedIds = liked.mapTo(HashSet()) { it.videoId }
                    liked.forEach { song ->
                        val item = song.toBellItem()
                        out[item.id] = item.copy(userData = item.userData.copy(favorite = true))
                    }
                    if (!favorites) {
                        val added =
                            try {
                                songsPaged(LIBRARY_SONGS)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                emptyList()
                            }
                        added.forEach { song ->
                            val item = song.toBellItem()
                            out.putIfAbsent(
                                item.id,
                                item.copy(
                                    userData = item.userData.copy(favorite = song.videoId in likedIds)
                                ),
                            )
                        }
                    }
                }
            }
        }
        return out.values.toList()
    }

    override suspend fun query(
        session: Session,
        type: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ): List<Item> {
        val cookie = syncCookie(session)
        val boundedLimit = limit.coerceAtLeast(0)
        if (boundedLimit == 0) return emptyList()

        extra["Ids"]?.let { idsCsv ->
            val ids = idsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            return byIds(session, ids).take(boundedLimit)
        }

        extra["GenreIds"]?.let { genreId ->
            val (browseId, params) =
                when (YouTubeIds.parse(genreId)?.kind) {
                    YouTubeIds.Kind.Genre -> YouTubeIds.parseGenre(genreId)
                    YouTubeIds.Kind.Playlist ->
                        YouTubeIds.requireRaw(genreId, YouTubeIds.Kind.Playlist) to null
                    else ->
                        throw IllegalArgumentException("Expected YouTube genre id, got: $genreId")
                }
            val shelves = InnertubeParser.parseHome(browse(browseId, params))
            return shelves
                .flatMap { it.toBellItems() }
                .distinctBy { it.id }
                .take(boundedLimit)
        }

        extra["ArtistIds"]?.let { artistPrefixedId ->
            val artistId = YouTubeIds.requireRaw(artistPrefixedId, YouTubeIds.Kind.Artist)
            val page = InnertubeParser.parseArtistPage(browse(artistId))
            return if ("MusicAlbum" in type) {
                val releases =
                    page.sections
                        .flatMap { it.items }
                        .filter { !it.browseId.isNullOrBlank() }
                        .mapNotNull { it.toBellItem() }
                        .distinctBy { it.id }
                releases
                    .filter { it.type == "MusicAlbum" }
                    .ifEmpty { releases }
                    .take(boundedLimit)
            } else {
                val songs =
                    page.moreSongsBrowseId
                        ?.let { playlistId ->
                            try {
                                songsPaged(playlistId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        }
                        ?.takeIf { it.isNotEmpty() }
                        ?: page.songs
                songs.map { it.toBellItem() }.take(boundedLimit)
            }
        }

        if ("MusicAlbum" in type && sort == "DateCreated") {
            val shelves = InnertubeParser.parseHome(browse(NEW_RELEASES))
            return shelves
                .flatMap { it.toBellItems() }
                .filter { it.type == "MusicAlbum" }
                .distinctBy { it.id }
                .take(boundedLimit)
        }

        if ("Audio" in type && sort == "DatePlayed") {
            if (cookie == null) return emptyList()
            return InnertubeParser.collectSongsDeep(browse(HISTORY))
                .distinctBy { it.videoId }
                .map { song ->
                    val item = song.toBellItem()
                    item.copy(
                        userData =
                            item.userData.copy(
                                lastPlayed = "1970-01-01T00:00:00Z",
                                playCount = 1,
                            )
                    )
                }
                .take(boundedLimit)
        }

        val fallback =
            when {
                "MusicAlbum" in type ->
                    recommendations(session).filter { it.type == "MusicAlbum" }
                "Audio" in type ->
                    recommendations(session).filter { it.type == "Audio" }
                "Playlist" in type -> items(session, "Playlist")
                "MusicArtist" in type -> artists(session)
                else -> emptyList()
            }
        return fallback.take(boundedLimit)
    }

    override suspend fun recommendations(session: Session): List<Item> {
        syncCookie(session)
        val homeShelves =
            try {
                InnertubeParser.parseHome(browse(HOME))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        val shelves =
            homeShelves.ifEmpty { InnertubeParser.parseHome(browse(EXPLORE)) }
        return shelves
            .flatMap { it.toBellItems() }
            .distinctBy { it.id }
    }

    override suspend fun genres(session: Session): List<Item> {
        syncCookie(session)
        val sections = InnertubeParser.parseMoodAndGenres(browse(MOODS_AND_GENRES))
        return sections
            .flatMap { it.items }
            .map { it.toBellItem() }
            .distinctBy { it.id }
    }

    override suspend fun mix(session: Session, seed: String): List<Item> {
        syncCookie(session)
        val parsed =
            YouTubeIds.parse(seed)
                ?: throw IllegalArgumentException("Expected prefixed YouTube seed id: $seed")
        val response =
            when (parsed.kind) {
                YouTubeIds.Kind.Video -> next(parsed.rawId)
                YouTubeIds.Kind.Playlist -> nextPlaylist(parsed.rawId.removePrefix("VL"))
                YouTubeIds.Kind.Artist -> {
                    val page = InnertubeParser.parseArtistPage(browse(parsed.rawId))
                    val target = page.radio ?: page.shuffle
                    when {
                        target != null -> nextPlaylist(target.playlistId, target.videoId, target.params)
                        page.songs.isNotEmpty() -> next(page.songs.first().videoId)
                        else -> return emptyList()
                    }
                }
                YouTubeIds.Kind.Album -> {
                    val albumResp = browse(parsed.rawId)
                    val playlistId = InnertubeParser.parseAlbumPlaylistId(albumResp)
                    when {
                        playlistId != null -> nextPlaylist(playlistId.removePrefix("VL"))
                        else -> {
                            val firstSong = InnertubeParser.collectSongsDeep(albumResp).firstOrNull()
                                ?: return emptyList()
                            next(firstSong.videoId)
                        }
                    }
                }
                YouTubeIds.Kind.Genre,
                YouTubeIds.Kind.User ->
                    throw IllegalArgumentException("Unsupported YouTube mix seed id: $seed")
            }
        return InnertubeParser.parseWatchQueue(response, preferAudio = true)
            .filterNot { it.isVideo }
            .map { it.toBellItem() }
    }

    override suspend fun byIds(session: Session, ids: List<String>): List<Item> {
        syncCookie(session)
        return ids.distinct().mapNotNull { id ->
            try {
                item(session, id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    override suspend fun item(session: Session, id: String): Item {
        syncCookie(session)
        val parsed =
            YouTubeIds.parse(id)
                ?: throw IllegalArgumentException("Expected prefixed YouTube id: $id")
        return when (parsed.kind) {
            YouTubeIds.Kind.Video -> {
                val song =
                    InnertubeParser.parseWatchQueue(next(parsed.rawId))
                        .firstOrNull { it.videoId == parsed.rawId }
                        ?: throw NoSuchElementException("YouTube track not found: $id")
                song.toBellItem()
            }
            YouTubeIds.Kind.Album -> {
                val resp = browse(parsed.rawId)
                YouTubeMapper.browseHeaderToBellItem(
                    browseId = parsed.rawId,
                    bellType = "MusicAlbum",
                    header = InnertubeParser.parseBrowseHeader(resp),
                    description = InnertubeParser.parseDescription(resp),
                    tracks = InnertubeParser.collectSongsDeep(resp),
                )
            }
            YouTubeIds.Kind.Artist ->
                InnertubeParser.parseArtistPage(browse(parsed.rawId)).toBellItem(parsed.rawId)
            YouTubeIds.Kind.Playlist -> {
                val resp = browse(parsed.rawId)
                YouTubeMapper.browseHeaderToBellItem(
                    browseId = parsed.rawId,
                    bellType = "Playlist",
                    header = InnertubeParser.parseBrowseHeader(resp),
                    description = InnertubeParser.parseDescription(resp),
                    tracks = InnertubeParser.collectSongsDeep(resp),
                )
            }
            YouTubeIds.Kind.Genre -> {
                val (browseId, params) = YouTubeIds.parseGenre(id)
                val resp = browse(browseId, params)
                YouTubeMapper.browseHeaderToBellItem(
                        browseId = browseId,
                        bellType = "MusicGenre",
                        header = InnertubeParser.parseBrowseHeader(resp),
                        description = InnertubeParser.parseDescription(resp),
                    )
                    .copy(id = id)
            }
            YouTubeIds.Kind.User ->
                throw IllegalArgumentException("Unsupported YouTube item id: $id")
        }
    }

    override suspend fun artists(session: Session): List<Item> {
        val cookie = syncCookie(session) ?: return emptyList()
        check(cookie.isNotBlank())
        val trackArtists =
            try {
                libraryItemsPaged(LIBRARY_TRACK_ARTISTS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        val subscribed =
            try {
                libraryItemsPaged(LIBRARY_ARTISTS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        return (trackArtists + subscribed)
            .mapNotNull { shelfItem ->
                shelfItem.toBellItem()?.let { mapped ->
                    val artistId =
                        shelfItem.browseId?.let(YouTubeIds::artistId) ?: mapped.id
                    mapped.copy(id = artistId, type = "MusicArtist", mediaType = "MusicArtist")
                }
            }
            .distinctBy { it.id }
    }

    override fun image(session: Session, item: Item, width: Int): String =
        YouTubeMapper.artworkUrl(item, width)

    override suspend fun search(
        session: Session,
        term: String,
        favorites: Boolean,
    ): List<Item> {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return emptyList()
        val cookie = syncCookie(session)
        val response =
            if (favorites) {
                check(!cookie.isNullOrBlank()) {
                    "Sign in to YouTube Music to search library favorites"
                }
                if (client != null) {
                    Innertube.search(
                        query = trimmed,
                        params = SearchFilter.LIBRARY.params,
                        anonymous = false,
                        httpClient = client,
                    )
                } else {
                    Innertube.search(
                        query = trimmed,
                        params = SearchFilter.LIBRARY.params,
                        anonymous = false,
                    )
                }
            } else {
                val anonymous = cookie == null
                if (client != null) {
                    Innertube.search(
                        query = trimmed,
                        params = null,
                        anonymous = anonymous,
                        httpClient = client,
                    )
                } else {
                    Innertube.search(
                        query = trimmed,
                        params = null,
                        anonymous = anonymous,
                    )
                }
            }
        val page = InnertubeParser.parseSearchPage(response, includeVideos = false)
        return YouTubeMapper.mapSearchResults(page.rows)
    }

    override suspend fun lyrics(session: Session, id: String): LyricDocument {
        syncCookie(session)
        val videoId = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Video)
        return YouTubeLyricsParser.fetchLyrics(videoId, httpClient = client)
    }

    override suspend fun playlistTracks(session: Session, id: String): List<Item> {
        syncCookie(session)
        val raw = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Playlist)
        val browseId = "VL${raw.removePrefix("VL")}"
        return songsPaged(browseId).map { it.toBellItem() }
    }

    override suspend fun playlistInfo(session: Session, id: String): PlaylistInfo {
        syncCookie(session)
        val raw = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Playlist)
        val browseId = "VL${raw.removePrefix("VL")}"
        val response = browse(browseId)
        val header = InnertubeParser.parseBrowseHeader(response)
        val owned = InnertubeParser.parsePlaylistOwned(response) ?: false
        return PlaylistInfo(
            name = header?.title.orEmpty(),
            owner = if (owned) session.user.id else header?.subtitle.orEmpty(),
            canEdit = owned,
            public = false,
        )
    }

    override suspend fun addToPlaylist(session: Session, id: String, ids: List<String>) {
        syncCookie(session)
        val playlistId = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Playlist).removePrefix("VL")
        val videoIds = ids.map { YouTubeIds.requireRaw(it, YouTubeIds.Kind.Video) }
        if (videoIds.isEmpty()) return
        if (client != null) {
            Innertube.addToPlaylist(playlistId, videoIds, httpClient = client)
        } else {
            Innertube.addToPlaylist(playlistId, videoIds)
        }
    }

    override suspend fun createPlaylist(
        session: Session,
        name: String,
        ids: List<String>,
    ): String {
        syncCookie(session)
        val videoIds = ids.map { YouTubeIds.requireRaw(it, YouTubeIds.Kind.Video) }
        val rawId =
            if (client != null) {
                Innertube.createPlaylist(
                    title = name,
                    privacy = PlaylistPrivacy.PRIVATE,
                    videoIds = videoIds,
                    httpClient = client,
                )
            } else {
                Innertube.createPlaylist(
                    title = name,
                    privacy = PlaylistPrivacy.PRIVATE,
                    videoIds = videoIds,
                )
            }
        return YouTubeIds.playlistId(rawId)
    }

    override suspend fun setPlaylistCover(session: Session, id: String, jpeg: ByteArray) =
        error("YouTube Music playlist covers are not supported")

    override suspend fun renamePlaylist(session: Session, item: Item, name: String) {
        syncCookie(session)
        val playlistId = YouTubeIds.requireRaw(item.id, YouTubeIds.Kind.Playlist).removePrefix("VL")
        if (client != null) {
            Innertube.renamePlaylist(playlistId, name, httpClient = client)
        } else {
            Innertube.renamePlaylist(playlistId, name)
        }
    }

    override suspend fun deleteItem(session: Session, id: String) {
        syncCookie(session)
        val parsed =
            YouTubeIds.parse(id)
                ?: throw IllegalArgumentException("Expected prefixed YouTube id: $id")
        when (parsed.kind) {
            YouTubeIds.Kind.Playlist -> {
                val rawId = parsed.rawId.removePrefix("VL")
                if (client != null) Innertube.deletePlaylist(rawId, httpClient = client)
                else Innertube.deletePlaylist(rawId)
            }
            else -> error("YouTube Music only supports deleting playlists: $id")
        }
    }

    override suspend fun preferences(session: Session): LibraryPreferences {
        fun readStrings(key: LibraryPreferenceKey): List<String>? {
            val encoded =
                PlatformYouTubePreferences.read(session.user.id, YouTubeIds.prefKey(key))
                    ?: return null
            return runCatching { wireJson.decodeFromString<List<String>>(encoded) }
                .getOrDefault(emptyList())
        }
        return LibraryPreferences(
            pinIds = readStrings(LibraryPreferenceKey.Pins).orEmpty(),
            searchHistoryIds = readStrings(LibraryPreferenceKey.SearchHistory).orEmpty(),
            librarySections = readStrings(LibraryPreferenceKey.LibrarySections),
        )
    }

    override suspend fun savePreferences(
        session: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    ) {
        PlatformYouTubePreferences.write(
            userId = session.user.id,
            prefKey = YouTubeIds.prefKey(key),
            value = wireJson.encodeToString(values),
        )
    }

    override suspend fun suggestLess(session: Session, id: String) {
        syncCookie(session)
        val videoId = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Video)
        if (client != null) {
            Innertube.rate(videoId, LikeStatus.DISLIKE, httpClient = client)
        } else {
            Innertube.rate(videoId, LikeStatus.DISLIKE)
        }
    }

    override suspend fun favorite(session: Session, item: Item, value: Boolean) {
        syncCookie(session)
        val parsed =
            YouTubeIds.parse(item.id)
                ?: throw IllegalArgumentException("Expected prefixed YouTube id: ${item.id}")
        when (parsed.kind) {
            YouTubeIds.Kind.Video -> {
                val status = if (value) LikeStatus.LIKE else LikeStatus.INDIFFERENT
                if (client != null) Innertube.rate(parsed.rawId, status, httpClient = client)
                else Innertube.rate(parsed.rawId, status)
            }
            YouTubeIds.Kind.Artist -> {
                if (client != null) {
                    Innertube.setSubscribed(parsed.rawId, value, httpClient = client)
                } else {
                    Innertube.setSubscribed(parsed.rawId, value)
                }
            }
            YouTubeIds.Kind.Album,
            YouTubeIds.Kind.Playlist -> {
                val browseId =
                    if (parsed.kind == YouTubeIds.Kind.Playlist) {
                        "VL${parsed.rawId.removePrefix("VL")}"
                    } else {
                        parsed.rawId
                    }
                val page = browse(browseId)
                val targetPlaylistId =
                    InnertubeParser.parseLibraryState(page)?.playlistId
                        ?: InnertubeParser.parseAlbumPlaylistId(page)
                        ?: parsed.rawId.takeIf { parsed.kind == YouTubeIds.Kind.Playlist }?.removePrefix("VL")
                        ?: error("Cannot toggle favorite for ${item.id}: missing playlistId")
                if (client != null) {
                    Innertube.ratePlaylist(targetPlaylistId, value, httpClient = client)
                } else {
                    Innertube.ratePlaylist(targetPlaylistId, value)
                }
            }
            YouTubeIds.Kind.Genre,
            YouTubeIds.Kind.User ->
                error("Cannot favorite YouTube item: ${item.id}")
        }
    }

    @Volatile
    internal var signatureTimestampForTest: (suspend (String) -> Int?)? = null

    private val playbackTracker =
        YouTubePlaybackTracker(
            httpClient = client,
            signatureTimestampProvider = { videoId ->
                signatureTimestampForTest?.invoke(videoId)
                    ?: StreamResolver.signatureTimestamp(videoId)
            },
        )

    override suspend fun report(
        session: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
    ) {
        if (syncCookie(session) == null) return
        val parsed = YouTubeIds.parse(item.id)
        if (parsed?.kind != YouTubeIds.Kind.Video) return
        playbackTracker.report(
            event = event,
            videoId = parsed.rawId,
            positionMs = position,
            paused = paused,
        )
    }

    override suspend fun preResolve(
        session: Session,
        id: String,
        quality: AudioQuality,
    ) {
        syncCookie(session)
        if (StreamResolver.testCandidateFetcher == null) {
            PlatformYouTubeRuntime.ensureInitialized()
        }
        val videoId = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Video)
        StreamResolver.resolve(videoId, quality.toMaxKbps())
    }

    override fun stream(session: Session, id: String): String =
        cachedStreamUrl(id, AudioQuality.Original)

    override fun stream(session: Session, id: String, quality: AudioQuality): String =
        cachedStreamUrl(id, quality)

    private fun cachedStreamUrl(id: String, quality: AudioQuality): String {
        val videoId = YouTubeIds.requireRaw(id, YouTubeIds.Kind.Video)
        val maxKbps = quality.toMaxKbps()
        return StreamResolver.peekCached(videoId, maxKbps)
            ?: error(
                "YouTube stream URL for $id (maxKbps=$maxKbps) is not cached; " +
                    "preResolve() must complete before calling stream()",
            )
    }

    override suspend fun load(url: String): ByteArray {
        if (url.isBlank()) return byteArrayOf()
        return if (client != null) Innertube.readBytes(url, httpClient = client)
        else Innertube.readBytes(url)
    }

    override suspend fun itemDocument(session: Session, id: String): JsonObject =
        wireJson.encodeToJsonElement(item(session, id)) as JsonObject

    override suspend fun lyricDocument(session: Session, id: String): JsonObject =
        wireJson.encodeToJsonElement(lyrics(session, id)) as JsonObject

    override suspend fun offlineItems(
        session: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> = items(session, type, parent, search, favorites)

    override suspend fun offlinePlaylistTracks(session: Session, id: String): List<Item> =
        playlistTracks(session, id)

    override fun artworkUrl(session: Session, item: Item, width: Int): String =
        image(session, item, width)

    private suspend fun accountMenu(): JsonObject =
        if (client != null) Innertube.accountMenu(httpClient = client)
        else Innertube.accountMenu()

    private suspend fun accountsList(): JsonObject =
        if (client != null) Innertube.accountsList(httpClient = client)
        else Innertube.accountsList()

    private suspend fun browse(
        browseId: String,
        params: String? = null,
        language: String? = null,
    ): JsonObject =
        if (client != null) {
            Innertube.browse(browseId, params, language, httpClient = client)
        } else {
            Innertube.browse(browseId, params, language)
        }

    private suspend fun browseContinuation(token: String): JsonObject =
        if (client != null) {
            Innertube.browseContinuation(token, httpClient = client)
        } else {
            Innertube.browseContinuation(token)
        }

    private suspend fun next(videoId: String): JsonObject =
        if (client != null) Innertube.next(videoId, httpClient = client)
        else Innertube.next(videoId)

    private suspend fun nextPlaylist(
        playlistId: String,
        videoId: String? = null,
        params: String? = null,
    ): JsonObject =
        if (client != null) {
            Innertube.nextPlaylist(playlistId, videoId, params, httpClient = client)
        } else {
            Innertube.nextPlaylist(playlistId, videoId, params)
        }

    private suspend fun albumTracks(rawAlbumId: String): List<Item> {
        val albumResponse = browse(rawAlbumId)
        val header = InnertubeParser.parseBrowseHeader(albumResponse)
        val albumSongs = InnertubeParser.collectSongsDeep(albumResponse)
        val backingPlaylistId = InnertubeParser.parseAlbumPlaylistId(albumResponse)
        val songs =
            if (backingPlaylistId != null) {
                val backingBrowseId = "VL${backingPlaylistId.removePrefix("VL")}"
                val playlistSongs =
                    try {
                        val playlistResponse = browse(backingBrowseId)
                        val shelf = InnertubeParser.parsePlaylistShelf(playlistResponse)
                        val firstPage = shelf?.songs ?: InnertubeParser.collectSongsDeep(playlistResponse)
                        val token = shelf?.continuation ?: InnertubeParser.continuationToken(playlistResponse)
                        if (firstPage.size < albumSongs.size && token == null) {
                            null
                        } else if (token != null) {
                            collectContinuations(firstPage, token, InnertubeParser.podcastShow(playlistResponse))
                        } else {
                            firstPage
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                playlistSongs ?: albumSongs
            } else {
                albumSongs
            }

        val namespacedAlbumId = YouTubeIds.albumId(rawAlbumId)
        return songs.mapIndexed { index, song ->
            val mapped = song.toBellItem()
            mapped.copy(
                album = mapped.album ?: header?.title,
                albumId = mapped.albumId ?: namespacedAlbumId,
                number = mapped.number ?: (index + 1),
            )
        }
    }

    private suspend fun songsPaged(browseId: String, maxPages: Int = MAX_PAGES): List<Song> {
        val firstResponse = browse(browseId)
        val show = InnertubeParser.podcastShow(firstResponse)
        val firstShelf = InnertubeParser.parsePlaylistShelf(firstResponse)
        val firstSongs = firstShelf?.songs ?: InnertubeParser.collectSongsDeep(firstResponse, show)
        val firstToken = firstShelf?.continuation ?: InnertubeParser.continuationToken(firstResponse)
        return collectContinuations(firstSongs, firstToken, show, maxPages)
    }

    private suspend fun collectContinuations(
        initial: List<Song>,
        firstToken: String?,
        show: String?,
        maxPages: Int = MAX_PAGES,
    ): List<Song> {
        val out = LinkedHashMap<String, Song>()
        initial.forEach { out.putIfAbsent(it.videoId, it) }
        var token = firstToken
        var page = 1
        val seenTokens = HashSet<String>()
        while (token != null && page++ < maxPages && seenTokens.add(token)) {
            val response =
                try {
                    browseContinuation(token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    break
                }
            val shelf = InnertubeParser.parsePlaylistShelf(response)
            val rows = shelf?.songs ?: InnertubeParser.collectSongsDeep(response, show)
            rows.forEach { out.putIfAbsent(it.videoId, it) }
            token = shelf?.continuation ?: InnertubeParser.continuationToken(response)
        }
        return out.values.toList()
    }

    private suspend fun libraryItemsPaged(
        browseId: String,
        params: String? = null,
        maxPages: Int = MAX_PAGES,
    ): List<ShelfItem> {
        val out = LinkedHashMap<String, ShelfItem>()
        var response = browse(browseId, params)
        var page = 1
        val seenTokens = HashSet<String>()
        while (true) {
            val parsed = InnertubeParser.parseLibraryItemPage(response)
            parsed.items.forEach { item ->
                val key = item.browseId ?: item.videoId ?: "${item.title}\n${item.subtitle}"
                out.putIfAbsent(key, item)
            }
            val token = parsed.continuation ?: break
            if (page++ >= maxPages || !seenTokens.add(token)) break
            response =
                try {
                    browseContinuation(token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    break
                }
        }
        return out.values.toList()
    }

    @Volatile
    private var syncedChannelScope: Triple<String?, String?, String?> = Triple(null, null, null)

    private fun syncCookie(session: Session): String? {
        val cookie = session.token.takeIf { it.isNotBlank() && it != GUEST_TOKEN }
        val channelScope = Triple(session.pageId, session.dataSyncId, session.authUser)
        val cookieChanged = Innertube.cookie != cookie
        val scopeChanged = syncedChannelScope != channelScope
        if (cookieChanged || scopeChanged) {
            Innertube.cookie = cookie
            syncedChannelScope = channelScope
            if (cookie != null) {
                Innertube.selectChannel(session.pageId, session.dataSyncId, session.authUser)
            } else {
                Innertube.selectChannel(null, null, null)
            }
            StreamResolver.onSessionChanged()
        }
        return cookie
    }

    private fun normalizeServer(server: String): String =
        server.trim().trimEnd('/').ifBlank { YOUTUBE_MUSIC_ORIGIN }

    private companion object {
        const val YOUTUBE_MUSIC_ORIGIN = "https://music.youtube.com"
        const val YOUTUBE_SERVER_NAME = "YouTube Music"
        const val YOUTUBE_SERVER_ID = "youtube-music"
        const val GUEST_TOKEN = "guest"
        const val MAX_PAGES = 5
        const val HOME = "FEmusic_home"
        const val EXPLORE = "FEmusic_explore"
        const val NEW_RELEASES = "FEmusic_new_releases"
        const val MOODS_AND_GENRES = "FEmusic_moods_and_genres"
        const val HISTORY = "FEmusic_history"
        const val LIKED_MUSIC = "VLLM"
        const val LIBRARY_SONGS = "FEmusic_liked_videos"
        const val LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
        const val LIBRARY_ALBUMS = "FEmusic_liked_albums"
        const val LIBRARY_TRACK_ARTISTS = "FEmusic_library_corpus_track_artists"
        const val LIBRARY_ARTISTS = "FEmusic_library_corpus_artists"
    }
}

fun AudioQuality.toMaxKbps(): Int =
    bitrate?.let { it / 1000 } ?: Int.MAX_VALUE

internal fun hasYouTubeApiSid(cookieHeader: String): Boolean =
    cookieHeader.split(';').any { entry ->
        val name = entry.substringBefore('=').trim()
        val value = entry.substringAfter('=', "").trim()
        (name == "SAPISID" || name == "__Secure-3PAPISID" || name == "__Secure-1PAPISID") &&
            value.isNotEmpty()
    }

fun YouTubeMusicApi.repositories(): BellRepositories =
    BellRepositories(
        account = this,
        catalog = this,
        search = this,
        lyrics = this,
        playlists = this,
        preferences = this,
        userData = this,
        playback = this,
        streams = this,
        artwork = this,
        syncPlay = this,
    )
