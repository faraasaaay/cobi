// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import java.util.concurrent.ConcurrentHashMap

/**
 * Minimal BitChord NerdStats stub for YouTube stream resolution telemetry.
 */
object NerdStats {
    private const val MAX_REMEMBERED = 64
    private val picked = ConcurrentHashMap<String, Int>()

    fun onStreamPicked(videoId: String, kbps: Int, @Suppress("UNUSED_PARAMETER") source: String? = null) {
        if (kbps > 0) {
            if (picked.size >= MAX_REMEMBERED) picked.clear()
            picked[videoId] = kbps
        }
    }

    fun pickedBitrateKbps(videoId: String?): Int? = videoId?.let { picked[it] }
}
