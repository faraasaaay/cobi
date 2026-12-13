// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.network.StreamPreResolver
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.atomicMediaText
import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.data.playback.mediaScope
import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.repository.AppDebugLog
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.domain.repository.StreamRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Account-scoped, durable media/metadata. Stream cache eviction never deletes explicit downloads.
 */
class FileMediaLibrary(
    private val root: File,
    val audioCache: StreamingAudioCache,
    private val legacyImport: suspend (Session, Item, File) -> Boolean = { _, _, _ -> false },
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val offlineMediaSource: OfflineMediaSource? = null,
    private val networkIsCellular: (() -> Boolean)? = null,
    private val phoneStorageLow: (() -> Boolean)? = null,
) : LocalMediaLibrary, PlaybackCheckpointStore {
    @Serializable
    private data class Record(
        val item: Item,
        val updated: Long = 0,
        val audio: Boolean = false,
        val members: List<Item>? = null,
        val lastLocalPlayMs: Long = 0,
    )

    @Serializable
    private data class DownloadRequest(val item: Item, val tracks: List<Item> = emptyList())

    @Serializable private data class Index(val entries: Map<String, Record> = emptyMap())

    private class Account(val folder: File) {
        val lock = Mutex()
        @Volatile
        var requests = runCatching {
            wireJson.decodeFromString<Map<String, DownloadRequest>>(
                File(folder, "downloads.json").readText()
            )
        }
            .getOrDefault(emptyMap())
        var playbackStamp = runCatching {
            wireJson
                .decodeFromString<PlaybackCheckpoint>(File(folder, "playback.json").readText())
                .capturedAt
        }
            .getOrDefault(0)
        @Volatile
        var index = runCatching {
            wireJson.decodeFromString<Index>(File(folder, "index.json").readText())
        }
            .getOrDefault(Index())
        var artworkLimitBytes = Long.MAX_VALUE
        val art =
            ConcurrentHashMap<String, Long>().apply {
                File(folder, "art")
                    .listFiles()
                    ?.filter { it.extension == "image" && it.length() > 16 }
                    ?.forEach { put(it.name, it.lastModified()) }
            }

        fun directory(id: String) = File(folder, "items/" + mediaHash(id)).apply { mkdirs() }
    }

    @Volatile private var audioDelivery = AudioDeliveryPolicy()

    override fun setAudioDelivery(policy: AudioDeliveryPolicy) {
        audioDelivery = policy
    }

    override val supportsCellularDelivery: Boolean
        get() = networkIsCellular != null

    override val supportsDownloadOptimization: Boolean
        get() = phoneStorageLow != null

    private fun isCellular() = networkIsCellular?.invoke() == true

    override fun canDownloadNow(): Boolean = audioDelivery.cellularDownloads || !isCellular()

    private val accounts = ConcurrentHashMap<String, Account>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val artworkLocks = ConcurrentHashMap<String, Mutex>()
    private val refreshLock = Mutex()
    private val requestLocks = ConcurrentHashMap<String, Mutex>()
    private val runningDownloads = ConcurrentHashMap<String, Job>()
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()
    private val imported = ConcurrentHashMap.newKeySet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    override val downloadProgress = progress.asStateFlow()
    private val changes = MutableStateFlow(0)
    override val revision = changes.asStateFlow()

    private suspend fun account(s: Session) =
        withContext(Dispatchers.IO) {
            accounts.computeIfAbsent(mediaScope(s)) { Account(File(root, it).apply { mkdirs() }) }
        }

    private fun remote() =
        checkNotNull(offlineMediaSource) {
            "Offline media operations require an OfflineMediaSource"
        }

    private fun audioSource(
        streams: StreamRepository,
        session: Session,
        item: Item,
        quality: AudioQuality,
    ): PlaybackSource {
        val originalKey = mediaScope(session) + "/" + item.id
        val key = quality.bitrate?.let { "$originalKey/aac-$it" } ?: originalKey
        return PlaybackSource(streams.stream(session, item.id, quality), key)
    }

    private suspend fun put(a: Account, record: Record) =
        a.lock.withLock {
            val current = a.index.entries[record.item.id]
            val present =
                File(a.folder, "items/" + mediaHash(record.item.id) + "/audio.media").let {
                    it.isFile && it.length() > 0
                }
            val merged =
                record.copy(
                    audio = (record.audio || current?.audio == true) && present,
                    members = record.members ?: current?.members,
                    lastLocalPlayMs = maxOf(record.lastLocalPlayMs, current?.lastLocalPlayMs ?: 0),
                )
            a.index = Index(a.index.entries + (record.item.id to merged))
            atomicMediaText(File(a.folder, "index.json"), wireJson.encodeToString(a.index))
            changes.update { it + 1 }
        }

    override suspend fun source(
        streams: StreamRepository,
        session: Session,
        item: Item,
    ): PlaybackSource =
        withContext(Dispatchers.IO) {
            val a = account(session)
            val target = File(a.directory(item.id), "audio.media")
            if (a.index.entries[item.id]?.audio == true && target.isFile && target.length() > 0)
                return@withContext PlaybackSource(
                    target.toURI().toString(),
                    mediaScope(session) + "/" + item.id,
                )
            if (
                downloadLocks[mediaScope(session) + item.id]?.isLocked != true &&
                    imported.add(mediaScope(session) + item.id) &&
                    legacyImport(session, item, target) &&
                    target.length() > 0
            ) {
                put(a, a.index.entries[item.id]?.copy(audio = true) ?: Record(item, audio = true))
                scope.launch { runCatching { metadata(remote(), session, item) } }
                return@withContext PlaybackSource(
                    target.toURI().toString(),
                    mediaScope(session) + "/" + item.id,
                )
            }
            val delivery = audioDelivery
            val cellular = isCellular()
            val quality = if (cellular) delivery.cellular else delivery.wifi
            AppDebugLog.d(
                "MediaLib",
                "source(${item.id}) quality=$quality cellular=$cellular preResolve=${streams is StreamPreResolver}",
            )
            (streams as? StreamPreResolver)?.preResolve(session, item.id, quality)
            val source = audioSource(streams, session, item, quality)
            audioCache.completed(source)?.let {
                AppDebugLog.d("MediaLib", "source(${item.id}) hit completed disk cache")
                return@withContext source.copy(url = it.toURI().toString())
            }
            if (quality == AudioQuality.Original || isSeekableGoogleVideo(source.url)) {
                return@withContext source
            }
            // Jellyfin's progressive transcoder does not promise stable byte ranges for seeks.
            val entry = audioCache.entry(source)
            entry.acquire()
            try {
                source.copy(url = entry.awaitComplete().toURI().toString())
            } finally {
                entry.release()
            }
        }

    override suspend fun prefetch(session: Session, item: Item) {
        val source = source(remote(), session, item)
        if (!source.url.startsWith("file:")) audioCache.prefetch(source)
    }

    override fun downloaded(session: Session) =
        accounts[mediaScope(session)]
            ?.index
            ?.entries
            ?.values
            ?.filter { it.audio }
            ?.map { it.item.id }
            ?.toSet()
            .orEmpty()

    override suspend fun setCacheLimits(
        session: Session,
        artworkBytes: Long,
        streamingBytes: Long,
    ) {
        withContext(Dispatchers.IO) {
            val account = account(session)
            val artworkRemoved =
                account.lock.withLock {
                    account.artworkLimitBytes = artworkBytes
                    trimArtwork(account)
                }
            audioCache.setMaximumBytes(streamingBytes)
            if (artworkRemoved) changes.update { it + 1 }
        }
    }

    private fun trimArtwork(account: Account, keep: File? = null): Boolean {
        val files =
            File(account.folder, "art")
                .listFiles()
                .orEmpty()
                .filter { it.extension == "image" }
                .sortedBy { it.lastModified() }
        var bytes = files.sumOf { it.length() }
        var removed = false
        for (file in files) {
            if (bytes <= account.artworkLimitBytes) break
            if (file == keep) continue
            val size = file.length()
            if (file.delete()) {
                bytes -= size
                account.art.remove(file.name)
                removed = true
            }
        }
        return removed
    }

    override suspend fun storageUsage(session: Session): LocalStorageUsage =
        withContext(Dispatchers.IO) {
            val folder = File(root, mediaScope(session))
            val files = folder.walkTopDown().filter { it.isFile }.toList()
            val artFolder = File(folder, "art").toPath()
            val downloadedBytes = files.filter { it.name == "audio.media" }.sumOf { it.length() }
            val artworkBytes =
                files.filter { it.toPath().startsWith(artFolder) }.sumOf { it.length() }
            val otherBytes =
                files
                    .filter {
                        it.name != "audio.media" && !it.toPath().startsWith(artFolder)
                    }
                    .sumOf { it.length() }
            LocalStorageUsage(
                downloadedBytes = downloadedBytes,
                streamingCacheBytes = audioCache.storageBytes(),
                artworkCacheBytes = artworkBytes,
                otherBytes = otherBytes,
            )
        }

    override fun downloadedCollections(session: Session): Set<String> {
        val a = accounts[mediaScope(session)] ?: return emptySet()
        val downloaded = downloaded(session)
        return a.index.entries.values
            .filter {
                it.members?.isNotEmpty() == true && it.members.all { song -> song.id in downloaded }
            }
            .map { it.item.id }
            .toSet()
    }

    override suspend fun cancelDownload(session: Session, item: Item) {
        val a = account(session)
        a.lock.withLock {
            a.requests = a.requests - item.id
            atomicMediaText(File(a.folder, "downloads.json"), wireJson.encodeToString(a.requests))
        }
        runningDownloads[mediaScope(session) + item.id]?.cancelAndJoin()
    }

    override suspend fun recordDownloadedPlayback(session: Session, id: String) {
        withContext(Dispatchers.IO) {
            val account = account(session)
            account.lock.withLock {
                val record = account.index.entries[id] ?: return@withLock
                if (!record.audio) return@withLock
                account.index =
                    Index(
                        account.index.entries +
                            (id to record.copy(lastLocalPlayMs = System.currentTimeMillis()))
                    )
                atomicMediaText(
                    File(account.folder, "index.json"),
                    wireJson.encodeToString(account.index),
                )
            }
        }
    }

    override suspend fun optimizeDownloads(session: Session, protectedItems: () -> Set<String>?) {
        withContext(Dispatchers.IO) {
            val storageLow = phoneStorageLow ?: return@withContext
            if (!storageLow() || protectedItems() == null) return@withContext
            val account = account(session)
            val ordered =
                account.lock.withLock {
                    account.index.entries.values
                        .asSequence()
                        .filter { it.audio }
                        .map { it.item.id to lastPlayed(it) }
                        .sortedWith(
                            compareBy<Pair<String, Long>> { it.second }
                                .thenBy { downloadedAudio(account, it.first).lastModified() }
                                .thenBy { it.first }
                        )
                        .toList()
                }
            var released = 0L
            var removed = 0
            for ((id, playedAt) in ordered) {
                currentCoroutineContext().ensureActive()
                if (removed >= 16 || released >= 256L * 1024 * 1024 || !storageLow()) break
                val lock = downloadLocks.computeIfAbsent(mediaScope(session) + id) { Mutex() }
                if (!lock.tryLock()) continue
                try {
                    val bytes =
                        account.lock.withLock {
                            val protected = protectedItems() ?: return@withContext
                            val record = account.index.entries[id] ?: return@withLock 0L
                            if (
                                !record.audio ||
                                    lastPlayed(record) != playedAt ||
                                    id in protected ||
                                    record.item.albumId in protected ||
                                    protected.any { key ->
                                        account.index.entries[key]?.members?.any { it.id == id } ==
                                            true
                                    } ||
                                    account.requests.values.any { request ->
                                        request.item.id == id ||
                                            request.tracks.any { it.id == id } ||
                                            account.index.entries[request.item.id]?.members?.any {
                                                it.id == id
                                            } == true
                                    }
                            )
                                return@withLock 0L
                            val audio = downloadedAudio(account, id)
                            val size = audio.length()
                            if (size == 0L || !storageLow() || !audio.delete()) return@withLock 0L
                            account.index =
                                Index(account.index.entries + (id to record.copy(audio = false)))
                            atomicMediaText(
                                File(account.folder, "index.json"),
                                wireJson.encodeToString(account.index),
                            )
                            size
                        }
                    if (bytes > 0) {
                        released += bytes
                        removed++
                        changes.update { it + 1 }
                    }
                } finally {
                    lock.unlock()
                }
            }
        }
    }

    private fun downloadedAudio(account: Account, id: String) =
        File(account.folder, "items/${mediaHash(id)}/audio.media")

    private fun lastPlayed(record: Record): Long {
        val serverPlay =
            record.item.userData.lastPlayed?.let { date ->
                runCatching { Instant.parse(date).toEpochMilli() }.getOrNull()
            } ?: 0
        return maxOf(serverPlay, record.lastLocalPlayMs)
    }

    override suspend fun removeDownload(session: Session, item: Item) =
        withContext(Dispatchers.IO) {
            val a = account(session)
            requestLocks
                .computeIfAbsent(mediaScope(session) + item.id) { Mutex() }
                .withLock {
                    val ids =
                        if (item.type == "Audio") setOf(item.id)
                        else a.index.entries[item.id]?.members.orEmpty().map { it.id }.toSet()
                    for (id in ids) downloadLocks
                        .computeIfAbsent(mediaScope(session) + id) { Mutex() }
                        .withLock {
                            a.lock.withLock {
                                val audio = File(a.directory(id), "audio.media")
                                check(!audio.exists() || audio.delete()) {
                                    "Unable to remove downloaded audio"
                                }
                                File(audio.parentFile, "audio.media.new").let { pending ->
                                    check(!pending.exists() || pending.delete()) {
                                        "Unable to remove incomplete audio"
                                    }
                                }
                                a.index.entries[id]?.let { record ->
                                    a.index =
                                        Index(a.index.entries + (id to record.copy(audio = false)))
                                }
                                atomicMediaText(
                                    File(a.folder, "index.json"),
                                    wireJson.encodeToString(a.index),
                                )
                            }
                        }
                    a.lock.withLock {
                        a.requests = a.requests.filterKeys { it != item.id && it !in ids }
                        atomicMediaText(
                            File(a.folder, "downloads.json"),
                            wireJson.encodeToString(a.requests),
                        )
                    }
                    changes.update { it + 1 }
                }
        }

    override fun image(session: Session, item: Item): String? {
        val a = accounts[mediaScope(session)] ?: return null
        val detailed = a.index.entries[item.id]?.item ?: item
        val candidates =
            if (detailed.type == "Audio") {
                if (detailed.imageTags["Primary"] == null)
                    listOfNotNull(detailed.albumId, detailed.id)
                else listOfNotNull(detailed.id, detailed.albumId)
            } else listOf(detailed.id)
        for (id in candidates.distinct()) {
            val file = File(a.folder, "art/" + mediaHash(id) + ".image")
            if (file.isFile && file.length() > 16)
                return file.toURI().toString() + "#" + file.lastModified()
        }
        return null
    }

    private suspend fun cacheArtwork(
        api: OfflineMediaSource,
        s: Session,
        a: Account,
        item: Item,
        force: Boolean = false,
    ): Boolean {
        return artworkLocks
            .computeIfAbsent(mediaScope(s) + item.id) { Mutex() }
            .withLock {
                val art = File(a.folder, "art/" + mediaHash(item.id) + ".image")
                if (!force && art.isFile && art.length() > 16) return@withLock true
                for (width in listOf(1200, 600)) {
                    try {
                        val bytes = api.load(api.artworkUrl(s, item, width))
                        check(bytes.size > 16) { "Empty artwork response" }
                        a.lock.withLock {
                            art.parentFile?.mkdirs()
                            val pending = File(art.parentFile, art.name + ".new")
                            pending.writeBytes(bytes)
                            java.nio.file.Files.move(
                                pending.toPath(),
                                art.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            )
                            a.art[art.name] = art.lastModified()
                            trimArtwork(a, keep = art)
                        }
                        changes.update { it + 1 }
                        return@withLock true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {}
                }
                art.isFile && art.length() > 16
            }
    }

    private suspend fun ensureArtwork(
        api: OfflineMediaSource,
        s: Session,
        a: Account,
        item: Item,
        force: Boolean = false,
    ) {
        val album =
            item.albumId?.let { id ->
                a.index.entries[id]?.item ?: Item(id, item.album.orEmpty(), "MusicAlbum")
            }
        if (item.type == "Audio" && item.imageTags["Primary"] == null && album != null)
            cacheArtwork(api, s, a, album, force)
        else if (!cacheArtwork(api, s, a, item, force) && album != null)
            cacheArtwork(api, s, a, album)
    }

    override suspend fun offlineLibrary(session: Session): SavedLibrary =
        withContext(Dispatchers.IO) {
            val local = account(session)
            val records = local.index.entries.values.toList()
            val songs =
                records
                    .filter {
                        it.audio &&
                            it.item.type == "Audio" &&
                            File(local.folder, "items/" + mediaHash(it.item.id) + "/audio.media")
                                .let { file -> file.isFile && file.length() > 0 }
                    }
                    .map { it.item }
            val ids = songs.map { it.id }.toSet()
            val albums =
                records
                    .filter {
                        it.item.type == "MusicAlbum" &&
                            (songs.any { song -> song.albumId == it.item.id } ||
                                it.members.orEmpty().any { song -> song.id in ids })
                    }
                    .map { it.item }
            val playlists =
                records
                    .filter {
                        it.item.type == "Playlist" &&
                            it.members.orEmpty().any { song -> song.id in ids }
                    }
                    .map { it.item }
            val named =
                (songs.flatMap { it.artistItems } + albums.flatMap { it.albumArtists }).distinctBy {
                    it.id
                }
            val knownArtists =
                records.filter { it.item.type == "MusicArtist" }.associate { it.item.id to it.item }
            val artists =
                named
                    .map { knownArtists[it.id] ?: Item(it.id, it.name, "MusicArtist") }
                    .ifEmpty {
                        songs
                            .flatMap { it.artists }
                            .distinct()
                            .map { Item("offline-artist:$it", it, "MusicArtist") }
                    }
            SavedLibrary(albums, songs, playlists, artists)
        }

    override suspend fun item(session: Session, id: String) =
        account(session).index.entries[id]?.item

    override suspend fun tracks(session: Session, id: String) =
        account(session).index.entries[id]?.members

    override suspend fun lyrics(session: Session, id: String): LyricDocument? =
        withContext(Dispatchers.IO) {
            runCatching {
                wireJson.decodeFromString<LyricDocument>(
                    File(account(session).directory(id), "lyrics.json").readText()
                )
            }
                .getOrNull()
        }

    private suspend fun metadata(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        members: List<Item>? = null,
    ): Record =
        withContext(Dispatchers.IO) {
            val a = account(s)
            locks
                .computeIfAbsent(mediaScope(s) + item.id) { Mutex() }
                .withLock {
                    val itemDocument =
                        if (item.id.startsWith("jellify-"))
                            wireJson.encodeToJsonElement(item) as JsonObject
                        else api.itemDocument(s, item.id)
                    val detailed = wireJson.decodeFromJsonElement<Item>(itemDocument)
                    val lyricDocument =
                        if (item.type == "Audio") api.lyricDocument(s, item.id) else null
                    val lyric = lyricDocument?.let {
                        wireJson.decodeFromJsonElement<LyricDocument>(it)
                    }
                    val old = a.index.entries[item.id]
                    val record =
                        Record(
                            detailed,
                            System.currentTimeMillis(),
                            old?.audio == true,
                            members ?: old?.members,
                        )
                    val folder = a.directory(item.id)
                    a.lock.withLock {
                        atomicMediaText(
                            File(folder, "item.json"),
                            itemDocument.toString(),
                        )
                        if (lyricDocument != null)
                            atomicMediaText(
                                File(folder, "lyrics.json"),
                                lyricDocument.toString(),
                            )
                    }
                    ensureArtwork(
                        api,
                        s,
                        a,
                        detailed,
                        detailed.imageTags["Primary"] != old?.item?.imageTags?.get("Primary"),
                    )
                    put(a, record)
                    record
                }
        }

    private suspend fun collection(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        provided: List<Item>,
    ): Record {
        val members =
            if (
                provided.isNotEmpty() &&
                    (item.id.startsWith("jellify-") ||
                        item.type !in listOf("MusicAlbum", "Playlist"))
            )
                provided
            else if (item.type == "Playlist") api.offlinePlaylistTracks(s, item.id)
            else api.offlineItems(s, "Audio", parent = item.id)
        return metadata(api, s, item, members)
    }

    private suspend fun track(
        api: OfflineMediaSource,
        s: Session,
        item: Item,
        includeAlbum: Boolean,
        onProgress: (Float) -> Unit = {},
    ) =
        downloadLocks
            .computeIfAbsent(mediaScope(s) + item.id) { Mutex() }
            .withLock {
                fun update(fraction: Float) {
                    progress.update { it + (item.id to fraction) }
                    onProgress(fraction)
                }
                update(0f)
                try {
                    val record = metadata(api, s, item)
                    val a = account(s)
                    if (includeAlbum)
                        record.item.albumId?.let { id ->
                            if (a.index.entries[id] == null)
                                collection(
                                    api,
                                    s,
                                    Item(id, record.item.album.orEmpty(), "MusicAlbum"),
                                    emptyList(),
                                )
                        }
                    val target = File(a.directory(item.id), "audio.media")
                    if (!target.isFile || target.length() == 0L) {
                        val quality = audioDelivery.download
                        val imported =
                            quality == AudioQuality.Original && legacyImport(s, record.item, target)
                        if (!imported) {
                            (api as? StreamPreResolver)?.preResolve(s, record.item.id, quality)
                            val entry = audioCache.entry(audioSource(api, s, record.item, quality))
                            entry.acquire()
                            try {
                                val source = coroutineScope {
                                    val monitor = launch {
                                        while (isActive) {
                                            update(entry.downloadFraction())
                                            delay(100)
                                        }
                                    }
                                    try {
                                        entry.awaitComplete()
                                    } finally {
                                        monitor.cancel()
                                    }
                                }
                                val pending = File(target.parentFile, "audio.media.new")
                                source.inputStream().use { input ->
                                    pending.outputStream().use { input.copyTo(it) }
                                }
                                java.nio.file.Files.move(
                                    pending.toPath(),
                                    target.toPath(),
                                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                )
                            } finally {
                                entry.release()
                            }
                        }
                    }
                    check(target.length() > 0) { "下载文件为空" }
                    put(a, record.copy(audio = true))
                    update(1f)
                } finally {
                    progress.update { it - item.id }
                }
            }

    override suspend fun download(
        session: Session,
        item: Item,
        tracks: List<Item>,
    ) =
        withContext(Dispatchers.IO) {
            val api = remote()
            val a = account(session)
            val request = DownloadRequest(item, tracks)
            a.lock.withLock {
                a.requests = a.requests + (item.id to request)
                atomicMediaText(
                    File(a.folder, "downloads.json"),
                    wireJson.encodeToString(a.requests),
                )
            }
            performDownload(api, session, request)
        }

    private suspend fun performDownload(
        api: OfflineMediaSource,
        session: Session,
        request: DownloadRequest,
    ) {
        if (!canDownloadNow()) return
        requestLocks
            .computeIfAbsent(mediaScope(session) + request.item.id) { Mutex() }
            .withLock {
                if (account(session).requests[request.item.id] != request) return@withLock
                diagnostics.record(DiagnosticCode.DownloadStarted)
                try {
                    coroutineScope {
                        val key = mediaScope(session) + request.item.id
                        val owner = currentCoroutineContext()[Job]!!
                        runningDownloads[key] = owner
                        try {
                            if (request.item.type == "Audio")
                                track(api, session, request.item, true)
                            else {
                                progress.update { it + (request.item.id to 0f) }
                                try {
                                    val record =
                                        collection(api, session, request.item, request.tracks)
                                    val members = record.members.orEmpty()
                                    for ((index, song) in members.withIndex()) track(
                                        api,
                                        session,
                                        song,
                                        false,
                                    ) { fraction ->
                                        progress.update {
                                            it +
                                                (request.item.id to
                                                    (index + fraction) /
                                                        members.size.coerceAtLeast(1))
                                        }
                                    }
                                } finally {
                                    progress.update { it - request.item.id }
                                }
                            }
                            val a = account(session)
                            a.lock.withLock {
                                a.requests = a.requests - request.item.id
                                atomicMediaText(
                                    File(a.folder, "downloads.json"),
                                    wireJson.encodeToString(a.requests),
                                )
                            }
                        } finally {
                            runningDownloads.remove(key, owner)
                        }
                    }
                    diagnostics.record(DiagnosticCode.DownloadCompleted)
                } catch (e: CancellationException) {
                    diagnostics.record(DiagnosticCode.DownloadCancelled)
                    throw e
                } catch (e: Exception) {
                    diagnostics.record(DiagnosticCode.DownloadFailure, e::class.simpleName)
                    throw e
                }
            }
    }

    override suspend fun refresh(session: Session, force: Boolean) =
        withContext(Dispatchers.IO) {
            val api = remote()
            refreshLock.withLock {
                val a = account(session)
                val now = System.currentTimeMillis()
                val records =
                    a.index.entries.values.filter {
                        force || now - it.updated >= 6 * 60 * 60 * 1000L
                    }
                for (record in records) {
                    try {
                        if (record.members != null)
                            collection(api, session, record.item, emptyList())
                        else metadata(api, session, record.item)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {} // Keep a complete previous snapshot while offline.
                }
                // Missing/empty artwork is repaired even when six-hour metadata is still fresh.
                for (record in a.index.entries.values) {
                    if (record.audio || record.members != null) {
                        val item = record.item
                        val ownId =
                            if (item.type == "Audio" && item.imageTags["Primary"] == null)
                                item.albumId ?: item.id
                            else item.id
                        val file = File(a.folder, "art/" + mediaHash(ownId) + ".image")
                        if (!file.isFile || file.length() <= 16)
                            ensureArtwork(api, session, a, item)
                    }
                }
                for (request in a.requests.values) {
                    if (requestLocks[mediaScope(session) + request.item.id]?.isLocked == true)
                        continue
                    try {
                        performDownload(api, session, request)
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        if (a.requests.containsKey(request.item.id)) throw e
                    } catch (_: Exception) {}
                }
            }
        }

    override suspend fun loadPlayback(session: Session): PlaybackCheckpoint? =
        withContext(Dispatchers.IO) {
            val checkpoint = File(account(session).folder, "playback.json")
            if (!checkpoint.isFile) return@withContext null
            val saved =
                try {
                    wireJson.decodeFromString<PlaybackCheckpoint>(checkpoint.readText())
                } catch (e: Exception) {
                    diagnostics.record(
                        DiagnosticCode.PlaybackCheckpointCorrupt,
                        e::class.simpleName,
                    )
                    return@withContext null
                }
            if (
                (saved.queue.isNotEmpty() && saved.index !in saved.queue.indices) ||
                    (saved.queue.isEmpty() && saved.index != -1)
            ) {
                diagnostics.record(DiagnosticCode.PlaybackCheckpointInvalid)
                return@withContext null
            }
            val keysValid =
                saved.queueKeys.size == saved.queue.size &&
                    saved.queueKeys.all { it > 0 } &&
                    saved.queueKeys.distinct().size == saved.queueKeys.size
            val unshuffledKeysValid =
                saved.unshuffledKeys.isEmpty() ||
                    (saved.unshuffledKeys.size == saved.queue.size &&
                        saved.unshuffledKeys.distinct().size == saved.unshuffledKeys.size &&
                        saved.unshuffledKeys.toSet() == saved.queueKeys.toSet())
            saved.copy(
                positionMs = saved.positionMs.coerceAtLeast(0),
                queueKeys = saved.queueKeys.takeIf { keysValid }.orEmpty(),
                history = saved.history?.distinctBy { it.key },
                unshuffledKeys =
                    saved.unshuffledKeys.takeIf { keysValid && unshuffledKeysValid }.orEmpty(),
            )
        }

    override suspend fun savePlayback(session: Session, checkpoint: PlaybackCheckpoint) =
        withContext(Dispatchers.IO) {
            val a = account(session)
            a.lock.withLock {
                if (checkpoint.capturedAt == 0L || checkpoint.capturedAt >= a.playbackStamp) {
                    atomicMediaText(
                        File(a.folder, "playback.json"),
                        wireJson.encodeToString(checkpoint),
                    )
                    a.playbackStamp = checkpoint.capturedAt
                }
            }
        }

    override suspend fun loadLibrary(session: Session): SavedLibrary? =
        withContext(Dispatchers.IO) {
            runCatching {
                wireJson.decodeFromString<SavedLibrary>(
                    File(account(session).folder, "library.json").readText()
                )
            }
                .getOrNull()
        }

    override suspend fun saveLibrary(session: Session, library: SavedLibrary) =
        withContext(Dispatchers.IO) {
            val a = account(session)
            a.lock.withLock {
                atomicMediaText(File(a.folder, "library.json"), wireJson.encodeToString(library))
            }
        }

    private fun isSeekableGoogleVideo(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return false
        return host.equals("googlevideo.com", ignoreCase = true) ||
            host.endsWith(".googlevideo.com", ignoreCase = true)
    }

    override fun close() {
        scope.cancel()
        audioCache.close()
    }
}
