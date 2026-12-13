// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Authentication
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Items
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.SearchHints
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayCommandEvent
import com.mocharealm.bell.domain.model.SyncPlayEvent
import com.mocharealm.bell.domain.model.SyncPlayGroupEvent
import com.mocharealm.bell.domain.model.SyncPlayQueue
import com.mocharealm.bell.domain.model.SyncPlayQueueReason
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayResponse
import com.mocharealm.bell.domain.model.SyncPlayServerTime
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LyricsRepository
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.UserDataRepository
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.serialization.kotlinx.json.json
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

val wireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

fun configureClient(config: HttpClientConfig<*>) =
    with(config) {
        expectSuccess = true
        install(ContentNegotiation) { json(wireJson) }
        install(WebSockets)
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
        }
        configurePlatformMediaClient(this)
    }

class JellyfinApi(val client: HttpClient, private val deviceName: () -> String = { "Bell" }) :
    AccountRepository,
    CatalogRepository,
    SearchRepository,
    LyricsRepository,
    PlaylistRepository,
    LibraryPreferencesRepository,
    UserDataRepository,
    PlaybackRepository,
    OfflineMediaSource,
    SyncPlayRepository {
    override suspend fun credits(
        s: Session,
        id: String,
    ): com.mocharealm.bell.domain.model.CreditDocument? =
        try {
            val response = client.get("${s.server}/AppleMusic/Credits/$id") { authenticate(s) }
            if (response.status == HttpStatusCode.NoContent) null else response.body()
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.NotFound) null else throw e
        }

    override suspend fun users(s: Session): List<com.mocharealm.bell.domain.model.User> =
        client.get("${s.server}/Users") { authenticate(s) }.body()

    override suspend fun groups(s: Session): List<com.mocharealm.bell.domain.model.ListeningGroup> =
        client.get("${s.server}/SyncPlay/List") { authenticate(s) }.body()

    override suspend fun serverTime(s: Session): SyncPlayServerTime? {
        val response: JsonObject = client.get("${s.server}/GetUtcTime") { authenticate(s) }.body()
        fun epoch(name: String) =
            response[name]?.jsonPrimitive?.contentOrNull?.let { value ->
                runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrNull()
            }
        val received = epoch("RequestReceptionTime") ?: return null
        val sent = epoch("ResponseTransmissionTime") ?: return null
        return SyncPlayServerTime(received, sent)
    }

    override suspend fun serverName(s: Session): String =
        client
            .get("${s.server}/System/Info/Public") { authenticate(s) }
            .body<JsonObject>()["ServerName"]
            ?.jsonPrimitive
            ?.contentOrNull
            .orEmpty()

    override suspend fun request(s: Session, request: SyncPlayRequest): SyncPlayResponse {
        val response =
            client.post("${s.server}/SyncPlay/${request.action.wireName()}") {
                authenticate(s)
                contentType(ContentType.Application.Json)
                setBody(request.toWireBody())
            }
        if (response.status == HttpStatusCode.NoContent) return SyncPlayResponse()
        val body: JsonObject = response.body()
        val group =
            body
                .takeIf { "GroupId" in it }
                ?.let {
                    wireJson.decodeFromJsonElement<com.mocharealm.bell.domain.model.ListeningGroup>(
                        it
                    )
                }
        return SyncPlayResponse(group)
    }

    override fun events(s: Session) = flow {
        val url =
            URLBuilder(s.server)
                .apply {
                    protocol =
                        if (protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
                    appendPathSegments("socket")
                    parameters.append("deviceId", s.deviceId)
                }
                .buildString()
        client.webSocket(urlString = url, request = { authenticate(s) }) {
            emit(SyncPlayEvent.Connected)
            for (frame in incoming) if (frame is Frame.Text) {
                val message = wireJson.parseToJsonElement(frame.readText()).jsonObject
                when (message["MessageType"]?.jsonPrimitive?.contentOrNull) {
                    "ForceKeepAlive" -> send(Frame.Text("{\"MessageType\":\"KeepAlive\"}"))
                    "LibraryChanged" -> emit(SyncPlayEvent.LibraryChanged)
                    "UserDataChanged" -> emit(SyncPlayEvent.UserDataChanged)
                    "SyncPlayGroupUpdate" -> decodeGroupEvent(message)?.let { emit(it) }
                    "SyncPlayCommand" -> decodeCommandEvent(message)?.let { emit(it) }
                }
            }
        }
    }

    private fun JsonObject.epochMillis(name: String): Long? =
        this[name]?.jsonPrimitive?.contentOrNull?.let { value ->
            runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrNull()
        }

    private fun decodeGroupEvent(message: JsonObject): SyncPlayEvent.GroupChanged? {
        val data = message["Data"]?.jsonObject ?: return null
        val type = message["Type"]?.jsonPrimitive?.contentOrNull ?: return null
        val event =
            when (type) {
                "GroupJoined" -> SyncPlayGroupEvent.Joined(wireJson.decodeFromJsonElement(data))
                "UserJoined",
                "UserLeft" -> SyncPlayGroupEvent.MembershipChanged
                "GroupLeft",
                "NotInGroup" -> SyncPlayGroupEvent.Left
                "GroupDoesNotExist" -> SyncPlayGroupEvent.GroupUnavailable
                "LibraryAccessDenied" -> SyncPlayGroupEvent.AccessDenied
                "PlayQueue" -> {
                    val playlist = data["Playlist"]?.jsonArray ?: return null
                    val entries = playlist.map {
                        wireJson.decodeFromJsonElement<
                            com.mocharealm.bell.domain.model.ListeningEntry
                        >(
                            it
                        )
                    }
                    val queue =
                        SyncPlayQueue(
                            groupId =
                                message["GroupId"]?.jsonPrimitive?.contentOrNull ?: return null,
                            lastUpdateEpochMs = data.epochMillis("LastUpdate"),
                            entries = entries,
                            playingIndex =
                                data["PlayingItemIndex"]?.jsonPrimitive?.int ?: return null,
                            positionMs =
                                (data["StartPositionTicks"]?.jsonPrimitive?.longOrNull ?: 0) /
                                    10_000,
                            isPlaying = data["IsPlaying"]?.jsonPrimitive?.booleanOrNull ?: false,
                            shuffleMode =
                                if (data["ShuffleMode"]?.jsonPrimitive?.contentOrNull == "Shuffle")
                                    SyncPlayShuffleMode.Shuffle
                                else SyncPlayShuffleMode.Sorted,
                            repeatMode =
                                when (data["RepeatMode"]?.jsonPrimitive?.contentOrNull) {
                                    "RepeatAll" -> SyncPlayRepeatMode.RepeatAll
                                    "RepeatOne" -> SyncPlayRepeatMode.RepeatOne
                                    else -> SyncPlayRepeatMode.RepeatNone
                                },
                            reason =
                                when (data["Reason"]?.jsonPrimitive?.contentOrNull) {
                                    "NewPlaylist" -> SyncPlayQueueReason.NewPlaylist
                                    "SetCurrentItem" -> SyncPlayQueueReason.SetCurrentItem
                                    else -> SyncPlayQueueReason.Other
                                },
                        )
                    SyncPlayGroupEvent.QueueChanged(queue)
                }
                else -> return null
            }
        return SyncPlayEvent.GroupChanged(event)
    }

    private fun decodeCommandEvent(message: JsonObject): SyncPlayEvent.CommandScheduled? {
        val data = message["Data"]?.jsonObject ?: return null
        val action =
            data["Command"]?.jsonPrimitive?.contentOrNull?.let(::syncPlayAction) ?: return null
        return SyncPlayEvent.CommandScheduled(
            SyncPlayCommandEvent(
                groupId = data["GroupId"]?.jsonPrimitive?.contentOrNull ?: return null,
                playlistItemId =
                    data["PlaylistItemId"]?.jsonPrimitive?.contentOrNull ?: return null,
                emittedAtEpochMs = data.epochMillis("EmittedAt"),
                whenEpochMs = data.epochMillis("When") ?: return null,
                action = action,
                positionMs = (data["PositionTicks"]?.jsonPrimitive?.longOrNull)?.div(10_000),
            )
        )
    }

    private fun syncPlayAction(value: String): SyncPlayAction? =
        when (value) {
            "Pause" -> SyncPlayAction.Pause
            "Unpause" -> SyncPlayAction.Unpause
            "Seek" -> SyncPlayAction.Seek
            "Stop" -> SyncPlayAction.Stop
            "NextItem" -> SyncPlayAction.NextItem
            "PreviousItem" -> SyncPlayAction.PreviousItem
            else -> null
        }

    private fun SyncPlayAction.wireName(): String =
        when (this) {
            SyncPlayAction.Ping -> "Ping"
            SyncPlayAction.New -> "New"
            SyncPlayAction.Join -> "Join"
            SyncPlayAction.Leave -> "Leave"
            SyncPlayAction.SetNewQueue -> "SetNewQueue"
            SyncPlayAction.SetPlaylistItem -> "SetPlaylistItem"
            SyncPlayAction.Pause -> "Pause"
            SyncPlayAction.Unpause -> "Unpause"
            SyncPlayAction.Seek -> "Seek"
            SyncPlayAction.Correct -> "Correct"
            SyncPlayAction.Stop -> "Stop"
            SyncPlayAction.NextItem -> "NextItem"
            SyncPlayAction.PreviousItem -> "PreviousItem"
            SyncPlayAction.Queue -> "Queue"
            SyncPlayAction.RemoveFromPlaylist -> "RemoveFromPlaylist"
            SyncPlayAction.MovePlaylistItem -> "MovePlaylistItem"
            SyncPlayAction.SetShuffleMode -> "SetShuffleMode"
            SyncPlayAction.SetRepeatMode -> "SetRepeatMode"
            SyncPlayAction.Ready -> "Ready"
            SyncPlayAction.Buffering -> "Buffering"
        }

    private fun SyncPlayRequest.toWireBody() = buildJsonObject {
        groupName?.let { put("GroupName", it) }
        groupId?.let { put("GroupId", it) }
        playlistItemId?.let { put("PlaylistItemId", it) }
        when (action) {
            SyncPlayAction.Ping -> put("Ping", pingMs ?: 0)
            SyncPlayAction.SetNewQueue -> {
                put("PlayingQueue", JsonArray(queueItemIds.map(::JsonPrimitive)))
                put("PlayingItemPosition", index ?: 0)
                put("StartPositionTicks", (positionMs ?: 0) * 10_000)
            }
            SyncPlayAction.Queue -> {
                put("ItemIds", JsonArray(itemIds.map(::JsonPrimitive)))
                put("Mode", if (queueNext) "QueueNext" else "Queue")
            }
            SyncPlayAction.RemoveFromPlaylist -> {
                if (playlistItemIds.isNotEmpty())
                    put("PlaylistItemIds", JsonArray(playlistItemIds.map(::JsonPrimitive)))
                put("ClearPlaylist", clearPlaylist)
                put("ClearPlayingItem", clearPlayingItem)
            }
            SyncPlayAction.SetShuffleMode ->
                put("Mode", if (shuffleMode == SyncPlayShuffleMode.Shuffle) "Shuffle" else "Sorted")
            SyncPlayAction.SetRepeatMode ->
                put("Mode", repeatMode?.name ?: SyncPlayRepeatMode.RepeatNone.name)
            SyncPlayAction.Seek,
            SyncPlayAction.Correct -> positionMs?.let { put("PositionTicks", it * 10_000) }
            SyncPlayAction.NextItem,
            SyncPlayAction.PreviousItem -> Unit
            SyncPlayAction.Ready,
            SyncPlayAction.Buffering -> {
                whenEpochMs?.let {
                    put("When", Instant.fromEpochMilliseconds(it).toString())
                }
                positionMs?.let { put("PositionTicks", it * 10_000) }
                isPlaying?.let { put("IsPlaying", it) }
            }
            SyncPlayAction.MovePlaylistItem -> index?.let { put("NewIndex", it) }
            SyncPlayAction.New,
            SyncPlayAction.Join,
            SyncPlayAction.Leave,
            SyncPlayAction.SetPlaylistItem,
            SyncPlayAction.Pause,
            SyncPlayAction.Unpause -> Unit
            SyncPlayAction.Stop -> Unit
        }
    }

    override suspend fun load(url: String) = readMusicArtwork(url, client)

    private fun auth(deviceId: String, token: String? = null) =
        "MediaBrowser Client=\"Bell\", Device=\"${deviceName().encodeURLParameter()}\", DeviceId=\"$deviceId\", Version=\"0.1.0\"" +
            (token?.let { ", Token=\"$it\"" } ?: "")

    fun normalizeServer(value: String): String {
        val url = Url(value.trim().let { if ("://" in it) it else "http://$it" })
        musicRequire(
            url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS,
            MusicErrorKind.InvalidServerScheme,
        )
        musicRequire(
            url.host.isNotBlank() &&
                url.user.isNullOrBlank() &&
                url.password.isNullOrBlank() &&
                url.parameters.isEmpty() &&
                url.fragment.isEmpty(),
            MusicErrorKind.InvalidServer,
        )
        return url.toString().trimEnd('/')
    }

    override suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        val base = normalizeServer(server)
        val result =
            client
                .post("$base/Users/AuthenticateByName") {
                    header(HttpHeaders.Authorization, auth(deviceId))
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("Username", username)
                            put("Pw", password)
                        }
                    )
                }
                .body<Authentication>()
        return Session(base, result.token, result.user, deviceId, serverId = result.serverId)
    }

    override suspend fun authorizeQuickConnect(session: Session, code: String): Boolean =
        client
            .post("${session.server}/QuickConnect/Authorize") {
                authenticate(session)
                parameter("code", code)
            }
            .body()

    override suspend fun quickConnectEnabled(session: Session): Boolean =
        client.get("${session.server}/QuickConnect/Enabled").body()

    @Serializable
    private data class Devices(@SerialName("Items") val items: List<AccountDevice> = emptyList())

    override suspend fun listDevices(session: Session): List<AccountDevice> =
        client
            .get("${session.server}/Devices") {
                authenticate(session)
                parameter("userId", session.user.id)
            }
            .body<Devices>()
            .items

    override suspend fun removeDevice(session: Session, id: String) {
        require(id != session.deviceId)
        client.delete("${session.server}/Devices") {
            authenticate(session)
            parameter("id", id)
        }
    }

    override suspend fun updatePassword(session: Session, current: String, replacement: String) {
        client.post("${session.server}/Users/Password") {
            authenticate(session)
            parameter("userId", session.user.id)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("CurrentPw", current)
                    put("NewPw", replacement)
                }
            )
        }
    }

    override suspend fun updateAvatar(session: Session, jpeg: ByteArray) {
        client.post("${session.server}/Users/${session.user.id}/Images/Primary") {
            authenticate(session)
            contentType(ContentType.Image.JPEG)
            setBody(Base64.encode(jpeg))
        }
    }

    override suspend fun changeServerAddress(session: Session, address: String): Session {
        val candidate = normalizeServer(address)
        suspend fun publicInfo(server: String): JsonObject =
            client.get("$server/System/Info/Public").body()
        val replacement = publicInfo(candidate)
        val replacementId = replacement["Id"]?.jsonPrimitive?.contentOrNull
        val originalId =
            session.serverId.takeIf(String::isNotBlank)
                ?: if (candidate == session.server) replacementId
                else publicInfo(session.server)["Id"]?.jsonPrimitive?.contentOrNull
        musicRequire(
            !originalId.isNullOrBlank() && originalId == replacementId,
            MusicErrorKind.InvalidServer,
        )
        val updated =
            session.copy(
                server = candidate,
                serverId = originalId.orEmpty(),
                serverName = replacement["ServerName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        profile(updated)
        return updated
    }

    private fun HttpRequestBuilder.authenticate(s: Session) {
        header(HttpHeaders.Authorization, auth(s.deviceId, s.token))
    }

    override suspend fun items(
        s: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> {
        val result = mutableListOf<Item>()
        do {
            val page =
                client
                    .get("${s.server}/Items") {
                        authenticate(s)
                        parameter("UserId", s.user.id)
                        parameter("IncludeItemTypes", type)
                        parameter("Recursive", true)
                        parameter(
                            "Fields",
                            "Genres,DateCreated,CanDelete,Overview,PrimaryImageAspectRatio,SortName" +
                                if (type == "Playlist" || type == "MusicAlbum")
                                    ",DateLastMediaAdded"
                                else "",
                        )
                        parameter(
                            "SortBy",
                            if (parent != null) "ParentIndexNumber,IndexNumber,SortName"
                            else "SortName",
                        )
                        parameter("SortOrder", "Ascending")
                        parameter("StartIndex", result.size)
                        parameter("Limit", 200)
                        parent?.let { parameter("ParentId", it) }
                        search?.takeIf { it.isNotBlank() }?.let { parameter("SearchTerm", it) }
                        if (favorites) parameter("Filters", "IsFavorite")
                    }
                    .body<Items>()
            result += page.items
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result
    }

    override suspend fun lyrics(s: Session, id: String): LyricDocument =
        try {
            client.get("${s.server}/Audio/$id/Lyrics") { authenticate(s) }.body()
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.NotFound) LyricDocument() else throw e
        }

    override suspend fun lyricDocument(s: Session, id: String): JsonObject =
        try {
            client.get("${s.server}/Audio/$id/Lyrics") { authenticate(s) }.body()
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.NotFound) buildJsonObject {} else throw e
        }

    override suspend fun playlistTracks(s: Session, id: String): List<Item> =
        client
            .get("${s.server}/Playlists/$id/Items") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Fields", "PrimaryImageAspectRatio")
            }
            .body<Items>()
            .items

    override suspend fun offlinePlaylistTracks(s: Session, id: String): List<Item> =
        playlistTracks(s, id)

    override suspend fun offlineItems(
        s: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> = items(s, type, parent, search, favorites)

    override suspend fun query(
        s: Session,
        type: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ): List<Item> =
        client
            .get("${s.server}/Items") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Recursive", true)
                parameter("IncludeItemTypes", type)
                parameter("SortBy", sort)
                parameter("SortOrder", if (descending) "Descending" else "Ascending")
                parameter("Limit", limit)
                parameter("Fields", "Genres,DateCreated,CanDelete,Overview,PrimaryImageAspectRatio")
                extra.forEach { (key, value) -> parameter(key, value) }
            }
            .body<Items>()
            .items

    override suspend fun recommendations(s: Session): List<Item> =
        client
            .get("${s.server}/Items/Suggestions") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Type", "MusicAlbum")
                parameter("Limit", 16)
                parameter("Fields", "PrimaryImageAspectRatio")
            }
            .body<Items>()
            .items

    override suspend fun genres(s: Session): List<Item> {
        val result = mutableListOf<Item>()
        do {
            val page =
                client
                    .get("${s.server}/MusicGenres") {
                        authenticate(s)
                        parameter("UserId", s.user.id)
                        parameter("Fields", "PrimaryImageAspectRatio")
                        parameter("Limit", 200)
                        parameter("StartIndex", result.size)
                        parameter("EnableTotalRecordCount", true)
                        parameter("SortBy", "SortName")
                        parameter("EnableImages", true)
                    }
                    .body<Items>()
            result += page.items
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result.distinctBy { it.id }
    }

    override suspend fun mix(s: Session, seed: String): List<Item> =
        client
            .get("${s.server}/Items/$seed/InstantMix") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Limit", 30)
                parameter("Fields", "Genres,CanDelete,PrimaryImageAspectRatio")
            }
            .body<Items>()
            .items

    override suspend fun search(s: Session, term: String, favorites: Boolean): List<Item> {
        if (favorites)
            return query(
                s,
                "Audio,MusicAlbum,MusicArtist,Playlist",
                limit = 80,
                extra = mapOf("SearchTerm" to term, "Filters" to "IsFavorite"),
            )
        val hints =
            client
                .get("${s.server}/Search/Hints") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter("SearchTerm", term)
                    parameter(
                        "IncludeItemTypes",
                        "Audio,MusicAlbum,MusicArtist,Playlist,MusicGenre",
                    )
                    parameter("IncludePeople", false)
                    parameter("IncludeStudios", false)
                    parameter("IncludeArtists", true)
                    parameter("IncludeGenres", true)
                    parameter("Limit", 80)
                }
                .body<SearchHints>()
                .items
        val items = byIds(s, hints.map { it.id }).associateBy { it.id }
        return hints.map { items[it.id] ?: it }
    }

    override suspend fun byIds(s: Session, ids: List<String>): List<Item> =
        ids.distinct().chunked(80).flatMap { batch ->
            query(
                s,
                "MusicAlbum,Audio,Playlist,MusicArtist,MusicGenre",
                limit = batch.size,
                extra = mapOf("Ids" to batch.joinToString(",")),
            )
        }

    override suspend fun item(s: Session, id: String): Item =
        client
            .get("${s.server}/Items/$id") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter(
                    "Fields",
                    "People,Genres,CanDelete,DateCreated,SortName,Overview,MediaSources,MediaStreams,ProviderIds,Tags,Studios,ExternalUrls,PrimaryImageAspectRatio",
                )
            }
            .body()

    override suspend fun itemDocument(s: Session, id: String): JsonObject =
        client
            .get("${s.server}/Items/$id") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter(
                    "Fields",
                    "People,Genres,CanDelete,DateCreated,SortName,Overview,MediaSources,MediaStreams,ProviderIds,Tags,Studios,ExternalUrls,PrimaryImageAspectRatio",
                )
            }
            .body()

    override suspend fun artists(s: Session): List<Item> {
        val result = mutableListOf<Item>()
        do {
            val page =
                client
                    .get("${s.server}/Artists") {
                        authenticate(s)
                        parameter("UserId", s.user.id)
                        parameter("SortBy", "SortName")
                        parameter("SortOrder", "Ascending")
                        parameter("Fields", "SortName,Genres,PrimaryImageAspectRatio")
                        parameter("StartIndex", result.size)
                        parameter("Limit", 200)
                        parameter("EnableImages", true)
                        parameter("EnableUserData", true)
                    }
                    .body<Items>()
            result += page.items.map { it.copy(type = "MusicArtist") }
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result
    }

    override fun avatar(s: Session, tag: String?): String =
        URLBuilder("${s.server}/UserImage")
            .apply {
                parameters.append("userId", s.user.id)
                parameters.append("api_key", s.token)
                tag?.let { parameters.append("tag", it) }
            }
            .buildString()

    override suspend fun profile(s: Session): UserProfile =
        client.get("${s.server}/Users/${s.user.id}") { authenticate(s) }.body()

    override suspend fun playlistInfo(s: Session, id: String): PlaylistInfo =
        client.get("${s.server}/Playlists/$id/Users/${s.user.id}") { authenticate(s) }.body()

    private suspend fun preferenceDocument(s: Session): JsonObject =
        client
            .get("${s.server}/DisplayPreferences/jellify.music") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Client", "Jellify")
            }
            .body()

    override suspend fun preferences(s: Session): LibraryPreferences {
        val custom = preferenceDocument(s)["CustomPrefs"] as? JsonObject ?: JsonObject(emptyMap())
        fun strings(key: LibraryPreferenceKey): List<String>? =
            custom[key.value]?.jsonPrimitive?.contentOrNull?.let { encoded ->
                runCatching { wireJson.decodeFromString<List<String>>(encoded) }
                    .getOrDefault(emptyList())
            }
        return LibraryPreferences(
            pinIds = strings(LibraryPreferenceKey.Pins).orEmpty(),
            searchHistoryIds = strings(LibraryPreferenceKey.SearchHistory).orEmpty(),
            librarySections = strings(LibraryPreferenceKey.LibrarySections),
        )
    }

    override suspend fun savePreferences(
        s: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    ) {
        val original = preferenceDocument(s)
        val old = original["CustomPrefs"] as? JsonObject ?: JsonObject(emptyMap())
        val custom =
            old.toMutableMap().apply {
                this[key.value] = JsonPrimitive(wireJson.encodeToString(values))
            }
        client.post("${s.server}/DisplayPreferences/jellify.music") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Client", "Jellify")
            contentType(ContentType.Application.Json)
            setBody(
                JsonObject(
                    original.toMutableMap().apply { this["CustomPrefs"] = JsonObject(custom) }
                )
            )
        }
    }

    override suspend fun suggestLess(s: Session, id: String) {
        client.post("${s.server}/UserItems/$id/Rating") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Likes", false)
        }
    }

    override suspend fun addToPlaylist(s: Session, id: String, ids: List<String>) {
        client.post("${s.server}/Playlists/$id/Items") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Ids", ids.joinToString(","))
        }
    }

    override suspend fun createPlaylist(s: Session, name: String, ids: List<String>): String {
        val result =
            client
                .post("${s.server}/Playlists") {
                    authenticate(s)
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("Name", name)
                            put("UserId", s.user.id)
                            put("MediaType", "Audio")
                            put("IsPublic", false)
                            put("Ids", JsonArray(ids.map(::JsonPrimitive)))
                        }
                    )
                }
                .body<JsonObject>()
        return result["Id"]!!.jsonPrimitive.content
    }

    override suspend fun setPlaylistCover(s: Session, id: String, jpeg: ByteArray) {
        client.post("${s.server}/Items/$id/Images/Primary") {
            authenticate(s)
            contentType(ContentType.Image.JPEG)
            setBody(kotlin.io.encoding.Base64.encode(jpeg))
        }
    }

    override suspend fun renamePlaylist(s: Session, item: Item, name: String) {
        client.post("${s.server}/Playlists/${item.id}") {
            authenticate(s)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("Name", name) })
        }
    }

    override suspend fun deleteItem(s: Session, id: String) {
        client.delete("${s.server}/Items/$id") { authenticate(s) }
    }

    override fun stream(s: Session, id: String, quality: AudioQuality): String {
        val bitrate = quality.bitrate ?: return stream(s, id)
        return URLBuilder("${s.server}/Audio/$id/stream.aac")
            .apply {
                parameters.append("static", "false")
                parameters.append("audioCodec", "aac")
                parameters.append("audioBitRate", bitrate.toString())
                parameters.append("enableAutoStreamCopy", "false")
                parameters.append("enableAudioVbrEncoding", "false")
                parameters.append("api_key", s.token)
                parameters.append("deviceId", s.deviceId)
            }
            .buildString()
    }

    override fun stream(s: Session, id: String): String =
        URLBuilder("${s.server}/Audio/$id/stream")
            .apply {
                parameters.append("static", "true")
                parameters.append("api_key", s.token)
                parameters.append("deviceId", s.deviceId)
            }
            .buildString()

    override fun image(s: Session, item: Item, width: Int): String =
        URLBuilder(
                "${s.server}/Items/${if (item.type == "Audio" && item.imageTags["Primary"] == null) item.albumId ?: item.id else item.id}/Images/Primary"
            )
            .apply {
                parameters.append("maxWidth", width.toString())
                parameters.append("quality", "90")
                parameters.append("api_key", s.token)
            }
            .buildString()

    override fun artworkUrl(s: Session, item: Item, width: Int): String = image(s, item, width)

    override suspend fun favorite(s: Session, item: Item, value: Boolean) {
        val path = "${s.server}/Users/${s.user.id}/FavoriteItems/${item.id}"
        if (value) client.post(path) { authenticate(s) }
        else client.delete(path) { authenticate(s) }
    }

    override suspend fun report(
        s: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
    ) {
        client.post("${s.server}/Sessions/Playing$event") {
            authenticate(s)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("ItemId", item.id)
                    put("PositionTicks", position * 10_000)
                    put("IsPaused", paused)
                    put("CanSeek", true)
                    put("PlayMethod", "DirectStream")
                }
            )
        }
    }
}

fun JellyfinApi.repositories() =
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
