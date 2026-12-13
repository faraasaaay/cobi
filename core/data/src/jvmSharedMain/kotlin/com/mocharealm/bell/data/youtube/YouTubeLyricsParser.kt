// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.LyricLine
import com.mocharealm.bell.domain.model.LyricTrack
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Ported from BitChord `YouTubeLyrics.kt` and adapted to Bell's [LyricDocument]
 * (where timestamps use 100 ns ticks: `ticks = ms * 10_000`).
 */
internal object YouTubeLyricsParser {
    private const val TICKS_PER_MS = 10_000L

    suspend fun fetchLyrics(
        videoId: String,
        httpClient: HttpClient? = null,
    ): LyricDocument {
        val next = try {
            if (httpClient != null) Innertube.next(videoId, httpClient = httpClient)
            else Innertube.next(videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return LyricDocument()
        }
        val endpoint = next.objectsNamed("tabRenderer")
            .firstOrNull { it.youtubeStrings().any { text -> text.equals("Lyrics", ignoreCase = true) } }
            ?.objectsNamed("browseEndpoint")?.firstOrNull()
            ?: next.objectsNamed("tabRenderer").drop(1).firstNotNullOfOrNull {
                it.objectsNamed("browseEndpoint").firstOrNull()
            }
            ?: return LyricDocument()
        val browseId = (endpoint["browseId"] as? JsonPrimitive)?.contentOrNull
            ?: return LyricDocument()
        val params = (endpoint["params"] as? JsonPrimitive)?.contentOrNull

        // The web client is answered with the plain description shelf even
        // when the track has timed lyrics; only the mobile client gets the
        // timedLyricsModel. Ask as the phone first, then fall back to the
        // shelf it returns (if any) or the web client's, which always has it.
        val mobile = try {
            if (httpClient != null) Innertube.browseMobile(browseId, params, httpClient = httpClient)
            else Innertube.browseMobile(browseId, params)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        mobile?.let(::timedLyrics)?.let { return LyricDocument(tracks = listOf(LyricTrack(type = "Main", lines = it))) }
        mobile?.let(::plainLyrics)?.let { return LyricDocument(tracks = listOf(LyricTrack(type = "Main", lines = it))) }
        val web = try {
            if (httpClient != null) Innertube.browse(browseId, params, httpClient = httpClient)
            else Innertube.browse(browseId, params)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val plain = web?.let(::plainLyrics) ?: return LyricDocument()
        return LyricDocument(tracks = listOf(LyricTrack(type = "Main", lines = plain)))
    }

    /** YouTube Music's timed lyrics, where the track has them. */
    internal fun timedLyrics(page: JsonObject): List<LyricLine>? {
        val data = findArray(page, "timedLyricsData") ?: return null
        return data.mapNotNull { element ->
            val line = element as? JsonObject ?: return@mapNotNull null
            val text = (line["lyricLine"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val cue = line["cueRange"] as? JsonObject ?: return@mapNotNull null
            val startMs = (cue["startTimeMilliseconds"] as? JsonPrimitive)
                ?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            val endMs = (cue["endTimeMilliseconds"] as? JsonPrimitive)
                ?.contentOrNull?.toLongOrNull()
            LyricLine(
                text = text,
                start = startMs * TICKS_PER_MS,
                end = endMs?.let { it * TICKS_PER_MS },
            )
        }.sortedBy { it.start ?: 0L }.takeIf { it.isNotEmpty() }
    }

    /** The untimed description shelf the web client gets; null ticks map to Bell Unsynced. */
    internal fun plainLyrics(page: JsonObject): List<LyricLine>? {
        val shelf = page.objectsNamed("musicDescriptionShelfRenderer").firstOrNull()
            ?: return null
        val text = shelf["description"]?.youtubeStrings()?.joinToString("").orEmpty().trim()
        return text.lineSequence().map(String::trim).filter(String::isNotEmpty)
            .map { LyricLine(text = it) }
            .toList()
            .takeIf { it.isNotEmpty() }
    }

    private fun findArray(element: JsonElement, name: String): JsonArray? = when (element) {
        is JsonObject -> (element[name] as? JsonArray)
            ?: element.values.firstNotNullOfOrNull { findArray(it, name) }
        is JsonArray -> element.firstNotNullOfOrNull { findArray(it, name) }
        else -> null
    }

    private fun JsonElement.objectsNamed(name: String): Sequence<JsonObject> = sequence {
        when (this@objectsNamed) {
            is JsonObject -> for ((key, value) in this@objectsNamed) {
                if (key == name && value is JsonObject) yield(value)
                yieldAll(value.objectsNamed(name))
            }
            is JsonArray -> for (value in this@objectsNamed) yieldAll(value.objectsNamed(name))
            else -> Unit
        }
    }

    private fun JsonElement.youtubeStrings(): List<String> = when (this) {
        is JsonPrimitive -> contentOrNull?.let(::listOf).orEmpty()
        is JsonArray -> flatMap { it.youtubeStrings() }
        is JsonObject -> {
            val direct = (this["text"] as? JsonPrimitive)?.contentOrNull
                ?: (this["simpleText"] as? JsonPrimitive)?.contentOrNull
            direct?.let(::listOf) ?: values.flatMap { it.youtubeStrings() }
        }
    }
}
