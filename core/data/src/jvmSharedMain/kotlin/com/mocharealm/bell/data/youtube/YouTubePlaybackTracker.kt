// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Registers plays against the signed-in account's YouTube Music history via
 * playback, ATR, and watchtime pings. Ported from BitChord `PlaybackTracker.kt`
 * and driven by Bell's `PlaybackRepository.report(session, event, item, position, paused)`.
 */
internal class YouTubePlaybackTracker(
    private val httpClient: HttpClient? = null,
    private val signatureTimestampProvider: suspend (String) -> Int? = {
        StreamResolver.signatureTimestamp(it)
    },
) {
    private class ActivePlay(
        val videoId: String,
        val cpn: String,
        val tracking: Innertube.PlaybackTracking,
    ) {
        var reportedSeconds = 0L
        var atrSent = false
    }

    private val lock = Mutex()
    private var active: ActivePlay? = null

    suspend fun report(
        event: String,
        videoId: String,
        positionMs: Long,
        paused: Boolean,
    ) {
        if (!VIDEO_ID.matches(videoId)) return
        if (Innertube.cookie == null) return
        val positionSeconds = (positionMs / 1000L).coerceAtLeast(0L)
        when (event) {
            "" -> onStarted(videoId)
            "/Progress" -> onProgress(videoId, positionSeconds, paused)
            "/Stopped" -> onStopped(videoId, positionSeconds)
        }
    }

    private suspend fun onStarted(videoId: String) = lock.withLock {
        if (active?.videoId == videoId) return@withLock
        active?.let { previous ->
            runCatching { flushWatchtimeLocked(previous, previous.reportedSeconds, final = true) }
            active = null
        }
        val sts = signatureTimestampProvider(videoId) ?: run {
            TrackLog.w(TAG, "no signature timestamp yet for $videoId; skipping playback report")
            return@withLock
        }
        val tracking = try {
            if (httpClient != null) {
                Innertube.playbackTracking(videoId, sts, httpClient = httpClient)
            } else {
                Innertube.playbackTracking(videoId, sts)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TrackLog.w(TAG, "playbackTracking failed for $videoId: ${e.message}")
            null
        } ?: return@withLock

        val fresh = ActivePlay(videoId, Innertube.newCpn(), tracking)
        try {
            if (httpClient != null) {
                Innertube.pingPlayback(tracking.playbackUrl, fresh.cpn, httpClient = httpClient)
            } else {
                Innertube.pingPlayback(tracking.playbackUrl, fresh.cpn)
            }
            active = fresh
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TrackLog.w(TAG, "pingPlayback failed for $videoId: ${e.message}")
        }
    }

    private suspend fun onProgress(videoId: String, positionSeconds: Long, paused: Boolean) =
        lock.withLock {
            val current = active ?: return@withLock
            if (current.videoId != videoId) return@withLock
            if (!current.atrSent && positionSeconds >= current.tracking.atrAfterSeconds) {
                val atrUrl = current.tracking.atrUrl
                current.atrSent = true
                if (atrUrl != null) {
                    runCatching {
                        if (httpClient != null) {
                            Innertube.pingAtr(atrUrl, current.cpn, httpClient = httpClient)
                        } else {
                            Innertube.pingAtr(atrUrl, current.cpn)
                        }
                    }.onFailure { if (it is CancellationException) throw it }
                }
            }
            if (!paused && positionSeconds - current.reportedSeconds >= REPORT_INTERVAL_SECONDS) {
                runCatching { flushWatchtimeLocked(current, positionSeconds, final = false) }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }

    private suspend fun onStopped(videoId: String, positionSeconds: Long) =
        withContext(NonCancellable) {
            lock.withLock {
                val current = active ?: return@withLock
                if (current.videoId != videoId) return@withLock
                active = null
                runCatching { flushWatchtimeLocked(current, positionSeconds, final = true) }
            }
        }

    private suspend fun flushWatchtimeLocked(
        target: ActivePlay,
        positionSeconds: Long,
        final: Boolean,
    ) {
        val url = target.tracking.watchtimeUrl ?: return
        if (!final && positionSeconds <= target.reportedSeconds) return
        if (httpClient != null) {
            Innertube.pingWatchtime(url, target.cpn, positionSeconds, final, httpClient = httpClient)
        } else {
            Innertube.pingWatchtime(url, target.cpn, positionSeconds, final)
        }
        target.reportedSeconds = maxOf(target.reportedSeconds, positionSeconds)
    }

    internal fun resetForTest() {
        active = null
    }

    private companion object {
        const val TAG = "BitChord"
        const val REPORT_INTERVAL_SECONDS = 30L
        val VIDEO_ID = Regex("""[A-Za-z0-9_-]{11}""")
    }
}
